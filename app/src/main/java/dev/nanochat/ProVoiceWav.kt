package dev.nanochat

import java.io.EOFException
import java.io.InputStream

/** Bounded WAV decoder for the offline system recognizer's PCM audio-source API. */
internal object ProVoiceWav {
    const val SAMPLE_RATE = 16_000
    private const val BYTES_PER_SECOND = SAMPLE_RATE * 2
    private const val MAX_PCM = BYTES_PER_SECOND * 180
    private const val MAX_HEADERS = 64 * 1024
    private val formatError = "Wybierz WAV PCM: mono, 16 bitów, 16 kHz, maksymalnie 3 minuty."

    fun decode(raw: InputStream): ByteArray {
        try {
        val input = raw.buffered()
        fun readExact(count: Int): ByteArray {
            val value = ByteArray(count)
            var cursor = 0
            while (cursor < count) {
                val n = input.read(value, cursor, count - cursor)
                if (n <= 0) throw EOFException()
                cursor += n
            }
            return value
        }
        fun skipExact(count: Int) {
            var pending = count.toLong()
            while (pending != 0L) {
                val delta = input.skip(pending)
                if (delta <= 0) {
                    if (input.read() < 0) throw EOFException()
                    pending--
                } else pending -= delta
            }
        }
        val header = readExact(12)
        require(header.ascii(0) == "RIFF" && header.ascii(8) == "WAVE") { formatError }
        val declared = header.uint(4)
        require(declared in 36L..(MAX_PCM + MAX_HEADERS).toLong()) { formatError }
        var remaining = declared - 4L
        var headers = 12L
        var checked = false
        while (remaining >= 8) {
            val chunk = readExact(8)
            val length = chunk.uint(4)
            val padded = length + (length and 1L)
            remaining -= 8 + padded
            require(remaining >= 0L && headers <= MAX_HEADERS) { formatError }
            when (chunk.ascii(0)) {
                "fmt " -> {
                    require(!checked && length in 16..40) { formatError }
                    val fmt = readExact(length.toInt())
                    require(fmt.ushort(0) == 1 && fmt.ushort(2) == 1 && fmt.uint(4) == SAMPLE_RATE.toLong() &&
                        fmt.uint(8) == BYTES_PER_SECOND.toLong() && fmt.ushort(12) == 2 && fmt.ushort(14) == 16) { formatError }
                    if (padded != length) skipExact(1)
                    checked = true
                }
                "data" -> {
                    require(checked && length in 2L..MAX_PCM.toLong() && length % 2 == 0L) { formatError }
                    return readExact(length.toInt())
                }
                else -> {
                    require(headers + padded <= MAX_HEADERS) { formatError }
                    skipExact(padded.toInt())
                }
            }
            headers += 8 + padded
        }
        throw IllegalArgumentException(formatError)
    } catch (e: EOFException) {
        throw IllegalArgumentException("Plik WAV jest niekompletny.", e)
    }
    }

    private fun ByteArray.ascii(offset: Int) = String(this, offset, 4, Charsets.US_ASCII)
    private fun ByteArray.ushort(offset: Int) = (this[offset].toInt() and 255) or ((this[offset + 1].toInt() and 255) shl 8)
    private fun ByteArray.uint(offset: Int) = ushort(offset).toLong() or (ushort(offset + 2).toLong() shl 16)
}
