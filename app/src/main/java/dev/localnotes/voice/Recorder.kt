package dev.localnotes.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

class Recorder {
    @Volatile private var stopping = false

    @SuppressLint("MissingPermission") // VoiceCaptureActivity checks permission before starting.
    suspend fun record(out: File, onLevel: (Float) -> Unit) = withContext(Dispatchers.IO) {
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(min, RATE))
        val samples = ShortArray(RATE / 10)
        val buffer = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        try {
            RandomAccessFile(out, "rw").use { file ->
                file.setLength(0)
                file.write(ByteArray(44))
                try {
                    rec.startRecording()
                    check(rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "Couldn't start recording." }
                    while (!stopping && isActive) {
                        val size = rec.read(samples, 0, samples.size)
                        check(size > 0) { "The microphone stopped." }
                        buffer.clear()
                        var peak = 0
                        for (i in 0 until size) {
                            buffer.putShort(samples[i])
                            peak = maxOf(peak, abs(samples[i].toInt()))
                        }
                        file.write(buffer.array(), 0, size * 2)
                        onLevel(peak / 32768f)
                    }
                } finally {
                    val size = file.length() - 44
                    file.seek(0)
                    file.write(wavHeader(size))
                    file.fd.sync()
                }
            }
        } finally {
            rec.release()
        }
    }

    fun stop() { stopping = true }

    companion object {
        private const val RATE = 16_000

        private fun wavHeader(dataBytes: Long): ByteArray = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt((36 + dataBytes).toInt()); put("WAVE".toByteArray())
            put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(1); putInt(RATE); putInt(RATE * 2)
            putShort(2); putShort(16)
            put("data".toByteArray()); putInt(dataBytes.toInt())
        }.array()

        suspend fun readChunks(file: File, consume: suspend (FloatArray) -> Unit) {
            RandomAccessFile(file, "r").use { wav ->
                check(wav.length() > 44) { "There's no sound in this recording." }
                wav.seek(44)
                val bytes = ByteArray(RATE * 2 * 120)
                while (wav.filePointer < wav.length() - 1) {
                    val size = minOf(bytes.size.toLong(), wav.length() - wav.filePointer).toInt()
                    wav.readFully(bytes, 0, size)
                    val buffer = ByteBuffer.wrap(bytes, 0, size).order(ByteOrder.LITTLE_ENDIAN)
                    consume(FloatArray(size / 2) { buffer.short / 32768f })
                }
            }
        }
    }
}
