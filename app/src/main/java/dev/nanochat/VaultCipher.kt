package dev.nanochat

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Bounded memory password-encrypted stream. Fixed-format v1; all data and the final record are authenticated. */
internal object VaultCipher {
    private val MAGIC = byteArrayOf(65, 85, 82, 79, 82, 65, 1, 0)
    private const val CHUNK = 64 * 1024
    private const val TAG = 16
    private const val SALT = 16
    private const val PREFIX = 8
    private const val HEADER = 8 + SALT + PREFIX
    private const val MAX_RECORDS = 8192
    private const val ROUNDS = 310_000

    private class State(val header: ByteArray, password: CharArray) {
        private val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        private val key: SecretKey
        private var seq = 0

        init {
            require(password.size in 8..128) { "Hasło musi mieć 8–128 znaków." }
            val spec = PBEKeySpec(password, header.copyOfRange(8, 8 + SALT), ROUNDS, 256)
            try {
                val secret = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
                try { key = SecretKeySpec(secret, "AES") } finally { secret.fill(0) }
            } finally { spec.clearPassword() }
        }

        fun crypt(mode: Int, bytes: ByteArray, count: Int, length: Int): ByteArray {
            require(seq < MAX_RECORDS) { "Kopia przekracza dozwolony rozmiar." }
            val nonce = ByteBuffer.allocate(12).put(header, 8 + SALT, PREFIX).putInt(seq).array()
            val fields = ByteBuffer.allocate(8).putInt(seq++).putInt(length).array()
            cipher.init(mode, key, GCMParameterSpec(TAG * 8, nonce))
            cipher.updateAAD(header)
            cipher.updateAAD(fields)
            return cipher.doFinal(bytes, 0, count)
        }
    }

    fun encrypt(output: OutputStream, password: CharArray): OutputStream {
        val header = ByteArray(HEADER).also {
            SecureRandom().nextBytes(it)
            MAGIC.copyInto(it)
        }
        val state = State(header, password)
        val out = DataOutputStream(output)
        out.write(header)
        return object : OutputStream() {
            private val buffer = ByteArray(CHUNK)
            private var used = 0
            private var closed = false

            private fun push(length: Int) {
                val encrypted = state.crypt(Cipher.ENCRYPT_MODE, buffer, length, length)
                out.writeInt(length)
                out.write(encrypted)
                buffer.fill(0, 0, length)
                used = 0
            }

            override fun write(b: Int) {
                check(!closed)
                buffer[used++] = b.toByte()
                if (used == CHUNK) push(used)
            }
            override fun write(b: ByteArray, off: Int, len: Int) {
                check(!closed)
                require(off >= 0 && len >= 0 && off <= b.size - len)
                var pos = off
                while (pos < off + len) {
                    val n = minOf(CHUNK - used, off + len - pos)
                    b.copyInto(buffer, used, pos, pos + n)
                    used += n
                    pos += n
                    if (used == CHUNK) push(used)
                }
            }
            override fun close() {
                if (closed) return
                closed = true
                try {
                    if (used > 0) push(used)
                    push(0)
                } finally { buffer.fill(0); out.close() }
            }
        }
    }

    internal interface Verifiable { fun verifyEnd() }

    fun decrypt(input: InputStream, password: CharArray): InputStream {
        val source = DataInputStream(input)
        val header = ByteArray(HEADER)
        source.readFully(header)
        require(header.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) { "To nie jest obsługiwana kopia Aurory." }
        val state = State(header, password)

        return object : InputStream(), Verifiable {
            private var buffer = ByteArray(0)
            private var pos = 0
            private var done = false
            private var verified = false

            private fun next(): Boolean {
                if (done) return false
                if (pos < buffer.size) return true
                buffer.fill(0)
                val len = source.readInt()
                require(len in 0..CHUNK) { "Uszkodzona lub niepełna kopia." }
                val record = ByteArray(len + TAG)
                source.readFully(record)
                buffer = try { state.crypt(Cipher.DECRYPT_MODE, record, record.size, len) }
                catch (_: javax.crypto.AEADBadTagException) {
                    throw SecurityException("Nieprawidłowe hasło albo uszkodzona kopia.")
                }
                done = len == 0
                pos = 0
                return !done
            }

            override fun read(): Int = if (next()) buffer[pos++].toInt() and 255 else -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                require(off >= 0 && len >= 0 && off <= b.size - len)
                if (len == 0) return 0
                if (!next()) return -1
                val n = minOf(len, buffer.size - pos)
                buffer.copyInto(b, off, pos, pos + n); pos += n
                return n
            }
            override fun verifyEnd() {
                if (verified) return
                val discard = ByteArray(CHUNK)
                try {
                    while (read(discard) >= 0) { /* Verify all chunks, including the final marker. */ }
                    if (!done || source.read() != -1) throw EOFException("Uszkodzona lub niepełna kopia.")
                    verified = true
                } finally { discard.fill(0) }
            }
            override fun close() { buffer.fill(0); source.close() }
        }
    }
}
