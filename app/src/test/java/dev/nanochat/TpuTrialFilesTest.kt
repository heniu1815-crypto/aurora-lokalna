package dev.nanochat

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class TpuTrialFilesTest {
    @Test fun resolvesAndroidStyleDirectoryAliasThatOldCheckRejected() = withRoot { root ->
        val data = File(root, "real-data").apply { mkdir() }
        val modelDirectory = File(data, "models").apply { mkdir() }
        val alias = Files.createSymbolicLink(File(root, "platform-alias").toPath(), data.toPath()).toFile()
        val viaAlias = File(alias, "models")
        val copied = TpuTrialFiles.createStage(viaAlias).apply { writeBytes(ByteArray(64)) }
        assertNotEquals("Old validation rejected this path", copied, copied.canonicalFile)
        assertEquals(File(modelDirectory, copied.name).canonicalFile, TpuTrialFiles.resolve(viaAlias, copied.name))
        assertEquals(copied.canonicalFile, TpuTrialFiles.resolve(modelDirectory, copied.name))
    }

    @Test fun handlesInstalledAndLegacySignedStagingNames() = withRoot { root ->
        for (name in listOf("a".repeat(64) + ".litertlm", "tpu-import--87321.litertlm")) {
            val file = File(root, name).apply { writeBytes(ByteArray(64)) }
            assertEquals(file.canonicalFile, TpuTrialFiles.resolve(root, name))
        }
    }

    @Test fun stillRejectsDirectoryEscapesAndSymlinkedModel() = withRoot { root ->
        val privateDir = File(root, "models").apply { mkdir() }
        val external = File(root, "elsewhere.litertlm").apply { writeBytes(ByteArray(64)) }
        val aliasName = "a".repeat(64) + ".litertlm"
        Files.createSymbolicLink(File(privateDir, aliasName).toPath(), external.toPath())
        assertThrows(IllegalArgumentException::class.java) { TpuTrialFiles.resolve(privateDir, "../elsewhere.litertlm") }
        assertThrows(IllegalArgumentException::class.java) { TpuTrialFiles.resolve(privateDir, external.absolutePath) }
        assertThrows(IllegalStateException::class.java) { TpuTrialFiles.resolve(privateDir, aliasName) }
    }

    @Test fun reportsMissingAndIncompleteFilesSeparately() = withRoot { root ->
        val staged = TpuTrialFiles.createStage(root)
        assertTrue(TpuTrialFiles.isStaging(staged.name))
        val incomplete = assertThrows(IllegalStateException::class.java) { TpuTrialFiles.resolve(root, staged.name) }
        assertTrue(incomplete.message.orEmpty().contains("rozmiar"))
        assertTrue(staged.delete())
        val missing = assertThrows(IllegalStateException::class.java) { TpuTrialFiles.resolve(root, staged.name) }
        assertTrue(missing.message.orEmpty().contains("nie znalazł"))
    }

    private fun withRoot(block: (File) -> Unit) {
        val root = Files.createTempDirectory("aurora-tpu-test-").toFile()
        try { block(root) } finally { root.deleteRecursively() }
    }
}
