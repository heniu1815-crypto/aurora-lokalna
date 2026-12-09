package dev.nanochat

import java.io.File
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Trial and cleanup of a staged model are done before any selection state is written. The
 * caller owns the engine lock and guarantees that the publication path is not a working model.
 * If the commit outcome cannot be read back, keep both possible files; never unlink weights
 * that the durable selection may already reference.
 */
internal object ModelCandidateSwitch {
    suspend fun <T> activate(
        staged: File,
        destination: File,
        entry: T,
        probe: suspend (File) -> Unit,
        beforeCommit: () -> Unit,
        writeSelection: (T) -> Unit,
        readSelection: () -> T?,
    ): T {
        require(staged.parentFile == destination.parentFile && staged != destination && staged.isFile)
        probe(staged)
        currentCoroutineContext().ensureActive()
        beforeCommit()
        check(!destination.exists() || destination.delete()) {
            "Nie można zastąpić nieaktywnej kopii modelu."
        }
        check(staged.renameTo(destination)) { "Nie udało się zapisać sprawdzonego modelu." }
        syncParent(destination)
        // Do not introduce any suspend point between publication, durable index commit and
        // returning the verified result to the lock holder. A failed write is recoverable if
        // the authoritative on-disk read is already the requested selection.
        val failure = try { writeSelection(entry); null } catch (e: Exception) { e }
        if (readSelection() != entry) {
            throw IllegalStateException("Nie potwierdzono zapisu wyboru modelu. Pliki zachowano.", failure)
        }
        return entry
    }

    private fun syncParent(file: File) {
        // File bytes were fd.sync'ed during staging. Some filesystems reject directory fsync;
        // AtomicFile still protects against a killed app, not every abrupt power failure.
        try { FileChannel.open(checkNotNull(file.parentFile).toPath(), StandardOpenOption.READ).use { it.force(true) } }
        catch (_: java.io.IOException) { }
        catch (_: UnsupportedOperationException) { }
    }
}
