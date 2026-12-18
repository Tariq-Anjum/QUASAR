package dev.localnotes.core.backup

import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.PushbackInputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class BackupError(message: String) : IOException(message)

/** The key made from a backup password. Keeping it (not the password) lets daily backups run without asking. */
class BackupKey(val salt: ByteArray, val bytes: ByteArray)

/**
 * A password-locked file. The key comes from the password with Argon2id; the content is AES-256-GCM in 64 KB
 * pieces, each numbered and the last one marked, so a changed, shortened or reordered file does not open.
 *
 * Layout: magic, salt (16), Argon2 memory KiB / passes / lanes (4 each), file nonce (32), then the pieces.
 * All of that header is authenticated with every piece. Each file has its own key, made from the nonce.
 */
object BackupFile {
    private val MAGIC = "QUASAR1\n".toByteArray()
    const val HEADER_BYTES = 8 + 16 + 12 + 32
    private const val PIECE = 64 * 1024
    private const val TAG = 16
    private const val MEMORY_KIB = 64 * 1024 // RFC 9106, second recommended option
    private const val PASSES = 3
    private const val LANES = 4

    fun newKey(password: String): BackupKey {
        val salt = random(16)
        return BackupKey(salt, derive(password, salt))
    }

    /** Closing the returned stream finishes the file; without that it does not open again. */
    fun encrypt(key: BackupKey, out: OutputStream): OutputStream {
        val header = ByteArrayOutputStream(HEADER_BYTES).also { bytes ->
            DataOutputStream(bytes).apply {
                write(MAGIC); write(key.salt); writeInt(MEMORY_KIB); writeInt(PASSES); writeInt(LANES); write(random(32))
            }
        }.toByteArray()
        out.write(header)
        return Sealer(out, Pieces(key.bytes, header, Cipher.ENCRYPT_MODE))
    }

    fun decrypt(password: String, input: InputStream): InputStream =
        open(input, { salt -> derive(password, salt) })

    /** Opens a file just made with [key]: used to check a backup before it is trusted. */
    fun decrypt(key: BackupKey, input: InputStream): InputStream = open(input, { key.bytes }, wipe = false)

    private fun open(input: InputStream, key: (ByteArray) -> ByteArray, wipe: Boolean = true): InputStream {
        val header = ByteArray(HEADER_BYTES)
        if (readFully(input, header) < HEADER_BYTES || !header.copyOf(MAGIC.size).contentEquals(MAGIC)) {
            throw BackupError("That isn't a QUASAR backup.")
        }
        val fields = DataInputStream(header.inputStream(MAGIC.size, HEADER_BYTES - MAGIC.size))
        val salt = ByteArray(16).also(fields::readFully)
        val memory = fields.readInt()
        val passes = fields.readInt()
        val lanes = fields.readInt()
        // The header is not checked until the first piece opens, so a bad file must not ask for endless work.
        if (memory != MEMORY_KIB || passes != PASSES || lanes != LANES) throw BackupError("This backup is damaged.")
        val bytes = key(salt)
        return try {
            Opener(PushbackInputStream(input), Pieces(bytes, header, Cipher.DECRYPT_MODE))
        } finally {
            if (wipe) bytes.fill(0)
        }
    }

    private fun derive(password: String, salt: ByteArray): ByteArray {
        val params = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id).withVersion(Argon2Parameters.ARGON2_VERSION_13)
            .withSalt(salt).withMemoryAsKB(MEMORY_KIB).withIterations(PASSES).withParallelism(LANES).build()
        val input = password.toByteArray(Charsets.UTF_8)
        return try {
            ByteArray(32).also { out -> Argon2BytesGenerator().apply { init(params) }.generateBytes(input, out) }
        } finally {
            input.fill(0)
        }
    }

    private fun random(size: Int) = ByteArray(size).also(SecureRandom()::nextBytes)

    private fun readFully(input: InputStream, into: ByteArray): Int {
        var total = 0
        while (total < into.size) {
            val n = input.read(into, total, into.size - total)
            if (n < 0) break
            total += n
        }
        return total
    }

    private class Pieces(master: ByteArray, private val header: ByteArray, private val mode: Int) {
        private val key = Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(master, "HmacSHA256"))
            update("quasar backup file".toByteArray())
            SecretKeySpec(doFinal(header), "AES")
        }
        private var count = 0L

        fun next(data: ByteArray, size: Int, last: Boolean): ByteArray {
            val nonce = ByteBuffer.allocate(12).putInt(if (last) 1 else 0).putLong(count++).array()
            return Cipher.getInstance("AES/GCM/NoPadding").run {
                init(mode, key, GCMParameterSpec(TAG * 8, nonce))
                updateAAD(header)
                doFinal(data, 0, size)
            }
        }
    }

    private class Sealer(out: OutputStream, private val pieces: Pieces) : FilterOutputStream(out) {
        private val buffer = ByteArray(PIECE)
        private var filled = 0
        private var closed = false

        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

        override fun write(b: ByteArray, off: Int, len: Int) {
            var from = off
            while (from < off + len) {
                if (filled == PIECE) seal(last = false) // only when more follows, so the last piece is known
                val n = minOf(PIECE - filled, off + len - from)
                b.copyInto(buffer, filled, from, from + n)
                filled += n
                from += n
            }
        }

        private fun seal(last: Boolean) {
            out.write(pieces.next(buffer, filled, last))
            filled = 0
        }

        override fun close() {
            if (closed) return
            closed = true
            out.use { seal(last = true) }
        }
    }

    private class Opener(private val input: PushbackInputStream, private val pieces: Pieces) : InputStream() {
        private val sealed = ByteArray(PIECE + TAG)
        private var plain = ByteArray(0)
        private var at = 0
        private var ended = false
        private var first = true

        private fun fill(): Boolean {
            while (at == plain.size) {
                if (ended) return false
                val size = readFully(input, sealed)
                val peek = input.read()
                if (peek >= 0) input.unread(peek)
                ended = peek < 0
                plain = try {
                    if (size < TAG) throw GeneralSecurityException() // cut off
                    pieces.next(sealed, size, ended)
                } catch (_: GeneralSecurityException) {
                    throw BackupError(if (first) "Wrong password, or the backup is damaged." else "This backup is damaged or incomplete.")
                }
                first = false
                at = 0
            }
            return true
        }

        override fun read(): Int = if (fill()) plain[at++].toInt() and 0xff else -1

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (!fill()) return -1
            val n = minOf(len, plain.size - at)
            plain.copyInto(b, off, at, at + n)
            at += n
            return n
        }

        override fun close() = input.close()
    }
}
