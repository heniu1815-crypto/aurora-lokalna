package dev.nanochat

import java.io.File
import java.util.UUID

/** Both app processes derive the same private directory independently; IPC carries only a basename. */
internal object TpuTrialFiles {
    const val MAX_BYTES = 12L * 1024 * 1024 * 1024
    private val stagePattern = Regex("tpu-import-[0-9a-f]{32}[.]litertlm")
    private val oldStagePattern = Regex("tpu-import--?[0-9]{1,20}[.](part|litertlm)")
    private val installedPattern = Regex("[0-9a-f]{64}[.]litertlm")

    fun isStaging(name: String): Boolean = stagePattern.matches(name) || oldStagePattern.matches(name)
    fun isInstalled(name: String): Boolean = installedPattern.matches(name)

    fun createStage(directory: File): File {
        val token = UUID.randomUUID().toString().replace("-", "")
        val output = File(directory, "tpu-import-$token.litertlm")
        check(output.createNewFile()) { "Nie udało się utworzyć tymczasowej kopii modelu TPU." }
        return output
    }

    fun resolve(directory: File, name: String): File {
        require(isStaging(name) || isInstalled(name)) { "Nieprawidłowa nazwa kopii testowej TPU." }
        // Android may expose the app data directory under different textual paths.
        // Resolve its alias, but never accept a redirected or external model file.
        val root = directory.canonicalFile
        val expected = File(root, name)
        val actual = expected.canonicalFile
        check(actual == expected && actual.parentFile == root) {
            "Kopia testowa TPU wskazuje na inny plik."
        }
        check(actual.isFile) { "Proces testowy nie znalazł prywatnej kopii modelu TPU." }
        check(actual.length() in 16..MAX_BYTES) { "Kopia testowa TPU ma nieprawidłowy rozmiar." }
        return actual
    }
}
