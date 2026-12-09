package dev.nanochat

import org.junit.Assert.*
import java.io.*
import org.junit.Test

class TensorTpuRuntimeTest {
    @Test fun gateAcceptsG6AndRejectsOtherVendorsAndGenerations() {
        assertTrue(TensorTpuRuntime.isGoogleG6("Google", "GS601", "", ""))
        assertTrue(TensorTpuRuntime.isGoogleG6("Google", "", "malibu", ""))
        assertTrue(TensorTpuRuntime.isGoogleG6("Google", "unknown", "", "Pixel 11 Pro XL"))
        assertFalse(TensorTpuRuntime.isGoogleG6("Google", "Tensor G5", "", "Pixel 10"))
        assertFalse(TensorTpuRuntime.isGoogleG6("Other", "Tensor G6", "malibu", "Pixel 11"))
        assertTrue(TensorTpuRuntime.compatibleSocMetadata("Google_LGA101"))
        assertFalse(TensorTpuRuntime.compatibleSocMetadata("Google_Tensor_G5"))
    }

    @Test fun staticContextIsNeverOverriddenAndDynamicContextIsBounded() {
        assertEquals(TensorTpuContextProfile(4096, null), TensorTpuRuntime.contextProfile(4096, false, 8192))
        assertEquals(TensorTpuContextProfile(8192, null), TensorTpuRuntime.contextProfile(32768, false, 8192))
        assertEquals(TensorTpuContextProfile(8192, 8192), TensorTpuRuntime.contextProfile(32768, true, 8192))
        assertThrows(IllegalStateException::class.java) { TensorTpuRuntime.contextProfile(0, false, 8192) }
    }

    @Test fun refusesGgufMagicAndCountsUtf8PolishBytes() {
        assertTrue(TensorTpuRuntime.isLiteRtMagic("LITERTLM".toByteArray()))
        assertFalse(TensorTpuRuntime.isLiteRtMagic("GGUF".toByteArray()))
        assertEquals(103, TensorTpuRuntime.upperTokenBound("a", "łżó"))
        assertEquals(2, TensorTpuRuntime.bundles.map { it.sha256 }.toSet().size)
        assertTrue(TensorTpuRuntime.bundles.all { it.sha256.matches(Regex("[0-9a-f]{64}")) })
    }

    @Test fun customNameIsDisplayOnlyAndHandlesBadProviderNames() {
        assertEquals("Nemotron Bolt", TensorTpuRuntime.customModelName("sdcard/Foo/Nemotron Bolt.LiteRTLM"))
        assertEquals("A-B", TensorTpuRuntime.customModelName("A-\u202eB\n.litertlm"))
        assertEquals("Własny model TPU", TensorTpuRuntime.customModelName(null))
        assertEquals(96, TensorTpuRuntime.customModelName("a".repeat(200)).length)
    }

    @Test fun persistsCustomAndDecodesOriginalPinnedSelection() {
        val custom = TensorTpuModelSnapshot("Bolt", 5_000_000_001, "a".repeat(64), 4096, custom = true)
        val direct = makeRecord { TensorTpuRuntime.writeRecord(it, custom) }
        assertEquals(custom, read(direct))
        val first = TensorTpuRuntime.bundles.first()
        assertEquals(first.snapshot(4096), read(makeRecord {
            it.writeInt(1); it.writeUTF(first.sha256); it.writeInt(4096)
        }))
        assertEquals(first.snapshot(), read(makeRecord { TensorTpuRuntime.writeRecord(it, first.snapshot()) }))
    }

    @Test fun refusesUnsafeCustomRecords() {
        val model = TensorTpuModelSnapshot("Bolt", 10_000_000, "a".repeat(64), 4096, custom = true)
        assertNull(read(makeRecord { TensorTpuRuntime.writeRecord(it, model.copy(version = "../sentinel")) }))
        assertNull(read(makeRecord { TensorTpuRuntime.writeRecord(it, model.copy(contextTokens = 65536)) }))
        assertNull(read(makeRecord { TensorTpuRuntime.writeRecord(it, model.copy(sizeBytes = 2)) }))
        assertThrows(IllegalStateException::class.java) {
            read(makeRecord { TensorTpuRuntime.writeRecord(it, model); it.writeByte(7) })
        }
    }

    private fun makeRecord(write: (DataOutputStream) -> Unit): ByteArray =
        ByteArrayOutputStream().let { bytes -> DataOutputStream(bytes).use(write); bytes.toByteArray() }
    private fun read(bytes: ByteArray) = DataInputStream(bytes.inputStream()).use { TensorTpuRuntime.readRecord(it) }
}
