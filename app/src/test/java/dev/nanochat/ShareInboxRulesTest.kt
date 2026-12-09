package dev.nanochat

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class ShareInboxRulesTest {
    @Test fun signatureOverridesMisleadingFilename() {
        assertEquals("pdf", ShareInboxRules.kind("fake.docx", "text/plain", "%PDF-1.4".toByteArray()))
        assertNull(ShareInboxRules.kind("fake.pdf", "application/pdf", "<html>unsafe".toByteArray()))
        assertNull(ShareInboxRules.kind("x.txt", "text/plain", byteArrayOf(0, 5)))
    }

    @Test fun namesStripPathsAndHiddenControls() {
        assertEquals("Żółć 23.pdf", ShareInboxRules.displayName("../x\\Żółć 23.\u202Epdf"))
        assertEquals("Załącznik", ShareInboxRules.displayName("..."))
    }

    @Test fun slashAndUrlOnlyBecomeQuotedData() {
        val normalized = ShareInboxRules.quote("/web https://example.com\r\n/usuń")
        assertFalse(normalized.startsWith("/"))
        assertTrue(normalized.contains("\n> /web https://example.com\n> /usuń"))
    }

    @Test fun boundedCopyDoesNotWriteLastOverflowingChunk() {
        val exact = ByteArrayOutputStream()
        assertEquals(5L, ShareInboxRules.copy(ByteArrayInputStream("Plik!".toByteArray()), exact, 5))
        val overflow = ByteArrayOutputStream()
        assertTrue(runCatching { ShareInboxRules.copy(ByteArrayInputStream(ByteArray(8192)), overflow, 5) }.isFailure)
        assertEquals(0, overflow.size())
    }

    @Test fun rejectsNonUtf8Bytes() {
        assertTrue(runCatching { ShareInboxRules.verifyText(byteArrayOf(0x80.toByte())) }.isFailure)
        ShareInboxRules.verifyText("Żółć".toByteArray())
    }

    @Test fun atomicPublicationKeepsExistingFileAndPublishesOnlyCompleteStage() {
        val directory = Files.createTempDirectory("aurora-share-qa").toFile()
        try {
            val stage = directory.resolve(".qa.pending").apply { writeText("Gotowa kopia") }
            val old = directory.resolve("oryginał.txt").apply { writeText("Bez zmiany") }
            assertTrue(runCatching { ShareInboxRules.publishCopy(stage, old) }.isFailure)
            assertEquals("Bez zmiany", old.readText())
            assertEquals("Gotowa kopia", stage.readText())
            val destination = directory.resolve("kopia.txt")
            ShareInboxRules.publishCopy(stage, destination)
            assertEquals("Gotowa kopia", destination.readText())
            assertFalse(stage.exists())
        } finally {
            directory.deleteRecursively()
        }
    }
}
