package dev.nanochat

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class ProVoiceWavTest {
    private fun sample(rate: Int = 16_000, channels: Int = 1, dataSize: Int = 8): ByteArray =
        ByteBuffer.allocate(52).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()).putInt(44).put("WAVEfmt ".toByteArray()).putInt(16)
            putShort(1).putShort(channels.toShort()).putInt(rate).putInt(rate * channels * 2)
            putShort((channels * 2).toShort()).putShort(16)
            put("data".toByteArray()).putInt(dataSize)
            put(byteArrayOf(3, 0, 4, 0, 5, 0, 6, 0))
        }.array()

    @Test fun acceptsLocalPcmAndReadsDataOnly() {
        assertArrayEquals(byteArrayOf(3, 0, 4, 0, 5, 0, 6, 0), ProVoiceWav.decode(sample().inputStream()))
    }
    @Test fun rejectsStereoWrongRateAndTruncatedFiles() {
        for (invalid in listOf(sample(channels = 2), sample(rate = 44_100), sample().copyOf(49), sample(dataSize = Int.MAX_VALUE))) {
            try { ProVoiceWav.decode(invalid.inputStream()); fail("Malformed WAV accepted") }
            catch (_: IllegalArgumentException) { }
        }
    }
    @Test fun absentTimestampIsNotInvented() {
        assertEquals("[--:--] Polskie słowa", ProVoiceNotes.transcript(listOf(VoiceNotePart(-1, "Polskie słowa"))))
    }
}
