package dev.localnotes.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Records the microphone straight into a 16 kHz mono WAV file, the format the
 * speech-to-text engine reads, so no conversion is needed afterwards.
 */
class Recorder {
    @Volatile private var running = false

    val isRecording get() = running

    /** Records until [stop] is called. [onLevel] gets a 0..1 loudness value for the meter. */
    @SuppressLint("MissingPermission") // The screen asks for the microphone first.
    suspend fun record(out: File, onLevel: (Float) -> Unit = {}) = withContext(Dispatchers.IO) {
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(min, RATE))
        val buf = ShortArray(RATE / 10)
        RandomAccessFile(out, "rw").use { f ->
            f.setLength(0)
            f.write(ByteArray(44)) // header filled in at the end
            var bytes = 0L
            running = true
            rec.startRecording()
            try {
                while (running && isActive) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n <= 0) continue
                    val bb = ByteBuffer.allocate(n * 2).order(ByteOrder.LITTLE_ENDIAN)
                    var peak = 0
                    for (i in 0 until n) { bb.putShort(buf[i]); peak = maxOf(peak, kotlin.math.abs(buf[i].toInt())) }
                    f.write(bb.array()); bytes += n * 2
                    onLevel(peak / 32768f)
                }
            } finally {
                running = false
                rec.stop(); rec.release()
                f.seek(0); f.write(wavHeader(bytes))
            }
        }
    }

    fun stop() { running = false }

    companion object {
        const val RATE = 16_000

        fun wavHeader(dataBytes: Long): ByteArray = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt((36 + dataBytes).toInt()); put("WAVE".toByteArray())
            put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(1); putInt(RATE); putInt(RATE * 2)
            putShort(2); putShort(16)
            put("data".toByteArray()); putInt(dataBytes.toInt())
        }.array()

        /** Reads a 16-bit mono WAV into the -1..1 float samples the engine wants. */
        fun readSamples(file: File): FloatArray {
            val bytes = file.readBytes()
            if (bytes.size <= 44) return FloatArray(0)
            val bb = ByteBuffer.wrap(bytes, 44, bytes.size - 44).order(ByteOrder.LITTLE_ENDIAN)
            return FloatArray((bytes.size - 44) / 2) { bb.short / 32768f }
        }
    }
}
