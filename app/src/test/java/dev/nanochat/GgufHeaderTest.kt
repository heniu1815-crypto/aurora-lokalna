package dev.nanochat

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class GgufHeaderTest {
    private fun ByteArrayOutputStream.num(value: Long, bytes: Int) {
        write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(value).array().copyOf(bytes))
    }

    private fun ByteArrayOutputStream.str(value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        num(bytes.size.toLong(), 8)
        write(bytes)
    }

    private fun ByteArrayOutputStream.header(format: Long = 3, tensors: Long = 12, metadata: Long = 2) {
        write("GGUF".toByteArray())
        num(format, 4)
        num(tensors, 8)
        num(metadata, 8)
    }

    private fun ByteArrayOutputStream.arch(name: String = "qwen2") {
        str("general.architecture")
        num(8, 4)
        str(name)
    }

    private fun fixture(block: ByteArrayOutputStream.() -> Unit) =
        ByteArrayOutputStream().apply(block).toByteArray().inputStream()

    @Test fun readsHeaderAndChecksBatchedStringMetadata() {
        val result = GgufHeader.validateStandalone(fixture {
            header()
            arch()
            str("tokenizer.ggml.tokens"); num(9, 4); num(8, 4); num(3, 8)
            str(""); str("żółty"); str("model")
            write(17)
        })
        assertEquals(3, result.formatVersion)
        assertEquals(12L, result.tensorCount)
        assertEquals(2L, result.metadataCount)
    }

    @Test fun rejectsHeaderSpoofTruncationAndOutOfBoundsCounts() {
        val cases = listOf(
            fixture { write("GGUF".toByteArray()) },
            fixture { header(format = 5) },
            fixture { header(tensors = 0) },
            fixture { header(metadata = 999_999) },
            fixture { header(tensors = -1) },
            "This is not a GGUF file.".toByteArray().inputStream(),
        )
        cases.forEach { assertTrue(runCatching { GgufHeader.readHeader(it) }.isFailure) }
    }

    @Test fun rejectsSplitProjectorAndAdapter() {
        val split = fixture { header(); arch(); str("split.count"); num(2, 4); num(2, 2) }
        val projector = fixture { header(metadata = 1); arch("clip") }
        val adapter = fixture { header(); arch(); str("general.type"); num(8, 4); str("adapter") }
        for (case in listOf(split, projector, adapter)) {
            assertTrue(runCatching { GgufHeader.validateStandalone(case) }.isFailure)
        }
    }

    @Test fun rejectsMaliciousMetadataLengthsAndUnknownTypes() {
        val giant = fixture {
            header(); arch(); str("payload"); num(8, 4); num(1L shl 45, 8)
        }
        val badType = fixture {
            header(); arch(); str("payload"); num(999, 4); num(1, 8)
        }
        val badArray = fixture {
            header(); arch(); str("payload"); num(9, 4); num(1, 4); num(-1, 8)
        }
        for (case in listOf(giant, badType, badArray)) {
            assertTrue(runCatching { GgufHeader.validateStandalone(case) }.isFailure)
        }
    }
}
