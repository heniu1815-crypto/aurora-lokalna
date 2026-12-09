package dev.nanochat

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.UUID

/**
 * Project-private recovery for one exact mission export. The verified stage and prepared receipt
 * are committed before attempting publication. Publication is a same-volume atomic rename guarded by the app-private writer lock.
 * Hard links are not available on all Android app-data filesystems.
 * Identical recovered exports never rerender and never make an extra visible file.
 */
internal class MissionExportJournal private constructor(
    private val workspace: File,
    private val failpoint: (Commit) -> Unit,
    private val targetLock: Any,
) {
    constructor(workspace: File, failpoint: (Commit) -> Unit = {}) :
        this(workspace, failpoint, Workspace.projectWriteLock(workspace))
    enum class Commit { STAGE_DURABLE, RECEIPT_DURABLE, ARTIFACT_PUBLISHED, STAGE_REMOVED }
    data class Published(val bytes: Long, val recovered: Boolean)
    private data class Receipt(val input: String, val artifact: String, val bytes: Long) {
        fun encode() = "$SIGNATURE\n$input\n$artifact\n$bytes"
        companion object {
            fun read(file: File): Receipt {
                require(file.ordinary() && file.length() in 135L..220L) {
                    "Nieprawidłowy rejestr eksportu. Istniejących plików nie zmieniono."
                }
                val lines = file.readText(Charsets.US_ASCII).split('\n')
                require(lines.size == 4 && lines.first() == SIGNATURE &&
                    HASH.matches(lines[1]) && HASH.matches(lines[2])) {
                    "Uszkodzony rejestr eksportu. Istniejących plików nie zmieniono."
                }
                val bytes = lines[3].toLongOrNull() ?: error("Uszkodzony rozmiar eksportu.")
                require(bytes in 1..MAX_ARTIFACT)
                return Receipt(lines[1], lines[2], bytes)
            }
        }
    }

    /**
     * [render] must produce a new file at the supplied private path.
     * [verify] validates format/structure before those exact bytes get a durable receipt.
     */
    fun publish(
        missionId: String,
        step: Int,
        format: String,
        body: String,
        render: (File) -> Unit,
        verify: (File) -> Unit,
    ): Published = io { synchronized(PROCESS_LOCK) { synchronized(targetLock) {
        require(missionId.length == 36 && UUID.fromString(missionId).toString() == missionId)
        require(step in 1..8 && format in FORMATS)
        // Android may alias /data/user/0 and /data/data. Resolve the app-owned directory
        // before requiring strict identity of our children; reject a symlink at the workspace leaf.
        require(directory(workspace))
        val root = workspace.canonicalFile
        val parent = checkNotNull(root.parentFile)
        val transactions = File(parent, "mission-exports-v1")
        val run = File(transactions, missionId)
        val current = File(run, step.toString())
        listOf(transactions, run, current).forEach { folder ->
            require(folder.canonicalFile == folder) { "Nieprawidłowy folder rejestru eksportu." }
            if (!directory(folder)) {
                if (!folder.mkdir()) check(directory(folder)) { "Nie można przygotować rejestru eksportu." }
                syncDirectory(checkNotNull(folder.parentFile))
            }
        }
        check(current.canonicalFile == current)
        val final = File(root, "Aurora-zadanie-" + missionId.take(12) + "-" + step + "." + format)
        check(final.canonicalFile == final) { "Cel eksportu nie jest zwykłą ścieżką projektu." }
        val input = sha256("Aurora Mission EXPORT v1\n$missionId\n$step\n$format\n${final.name}\n$body".encodeToByteArray())
        val lock = File(current, "lock").toPath()
        FileChannel.open(lock, StandardOpenOption.CREATE, StandardOpenOption.WRITE, NOFOLLOW_LINKS).use { channel ->
            channel.lock().use {
                commit(current, final, input, format, render, verify)
            }
        }
    } } }

    /**
     * Recover a prepared UTF-8 snapshot without reopening any mutable source.
     * Calls publish again for the same exact receipt: neither unprepared stage bytes nor
     * unrelated existing files are recoverable as evidence.
     */
    fun recoverText(missionId: String, step: Int, limit: Int, verifyBody: (String) -> Unit): String? =
        io { synchronized(PROCESS_LOCK) { synchronized(targetLock) inner@ {
            require(missionId.length == 36 && UUID.fromString(missionId).toString() == missionId)
            require(step in 1..8 && limit in 1..131_072)
            val root = workspace.canonicalFile
            val journal = File(checkNotNull(root.parentFile), "mission-exports-v1/$missionId/$step")
            val prepared = File(journal, "prepared")
            if (!prepared.present()) return@inner null
            check(journal.canonicalFile == journal && directory(journal) && directory(workspace))
            val receipt = Receipt.read(prepared)
            check(receipt.bytes <= limit) { "Zapisany odczyt przekracza limit." }
            val name = "Aurora-zadanie-" + missionId.take(12) + "-" + step + ".md"
            val final = File(root, name)
            val file = if (final.present()) final else File(journal, "stage.md")
            check(matches(file, receipt)) { "Zachowany odczyt nie odpowiada dziennikowi. Nie użyto bieżących plików zamiast niego." }
            // Read only the bounded number of bytes accepted by the receipt, rejecting changes
            // between hashing and read. The target directory is private to the application.
            val bytes = ByteArray(receipt.bytes.toInt())
            Files.newInputStream(file.toPath(), StandardOpenOption.READ, NOFOLLOW_LINKS).use { input ->
                var offset = 0
                while (offset < bytes.size) {
                    val count = input.read(bytes, offset, bytes.size - offset)
                    check(count > 0) { "Odczyt zmienił się podczas weryfikacji." }
                    offset += count
                }
                check(input.read() == -1 && sha256(bytes) == receipt.artifact) { "Odczyt zmienił się podczas weryfikacji." }
            }
            val body = Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString()
            verifyBody(body)
            publish(missionId, step, "md", body, render = { error("Brak przygotowanego odczytu.") },
                verify = { error("Brak przygotowanego odczytu.") })
            body
        } } }

    private fun commit(
        journal: File, final: File, input: String, format: String, render: (File) -> Unit, verify: (File) -> Unit,
    ): Published {
        val stage = File(journal, "stage.$format")
        val prepared = File(journal, "prepared")
        val temporary = File(journal, "prepared.tmp")
        var recovered = false
        val receipt = if (prepared.present()) {
            recovered = true
            Receipt.read(prepared).also {
                check(it.input == input) {
                    "Wynik lub format zmienił się po rozpoczęciu eksportu. Dodaj nowy krok; istniejących plików nie zmieniono."
                }
            }
        } else {
            check(!final.present()) {
                "Plik już istnieje bez pasującego rejestru eksportu. Zachowano oryginał. Dodaj nowy krok eksportu."
            }
            // No receipt means the prior rendering never committed. Remove only our controlled
            // private names (including possible AtomicFile remnants); never touch workspace data.
            for (file in listOf(stage, File(stage.path + ".new"), File(stage.path + ".bak"), temporary)) {
                Files.deleteIfExists(file.toPath())
            }
            render(stage)
            check(stage.ordinary() && stage.length() in 1..MAX_ARTIFACT) { "Nie udało się przygotować pliku eksportu." }
            verify(stage)
            RandomAccessFile(stage, "rw").use { it.fd.sync() }
            val result = Receipt(input, sha256(stage), stage.length())
            syncDirectory(journal)
            failpoint(Commit.STAGE_DURABLE)
            // CREATE_NEW protects against an unexpected symlink or stale destination.
            FileChannel.open(temporary.toPath(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, NOFOLLOW_LINKS).use {
                val data = java.nio.ByteBuffer.wrap(result.encode().encodeToByteArray())
                while (data.hasRemaining()) it.write(data)
                it.force(true)
            }
            try {
                moveNew(temporary, prepared)
            } catch (e: IOException) {
                throw IOException("Nie zapisano rejestru eksportu. Ponów krok; nie nadpisano żadnego pliku.", e)
            }
            syncDirectory(journal)
            failpoint(Commit.RECEIPT_DURABLE)
            result
        }
        if (final.present()) {
            check(matches(final, receipt)) {
                "Plik docelowy jest inny niż zapisany eksport. Zachowano go bez zmian."
            }
        } else {
            check(matches(stage, receipt)) {
                "Brak oryginalnego pliku i zgodnej kopii roboczej. Dodaj nowy krok eksportu."
            }
            try {
                moveNew(stage, final)
            } catch (_: FileAlreadyExistsException) {
                // An existing file may be accepted only if it matches the durable receipt.
                check(matches(final, receipt)) { "Nazwa eksportu jest już zajęta. Istniejącego pliku nie zmieniono." }
            } catch (e: IOException) {
                throw IOException("Nie udostępniono pliku bez ryzyka nadpisania. Zachowano etap do wznowienia.", e)
            }
            syncDirectory(checkNotNull(final.parentFile))
            check(matches(final, receipt)) {
                "Zapisany plik nie odpowiada rejestrowi. Nie zmieniono istniejących plików."
            }
            failpoint(Commit.ARTIFACT_PUBLISHED)
        }
        // Repeatable cleanup after successful publication. The prepared receipt remains, so
        // removal of the final document after this step cannot cause an automatic rerender.
        Files.deleteIfExists(stage.toPath())
        Files.deleteIfExists(temporary.toPath())
        syncDirectory(journal)
        failpoint(Commit.STAGE_REMOVED)
        return Published(receipt.bytes, recovered)
    }

    private fun matches(file: File, receipt: Receipt): Boolean =
        file.ordinary() && file.length() == receipt.bytes && sha256(file) == receipt.artifact

    companion object {
        private val PROCESS_LOCK = Any()
        private const val SIGNATURE = "AURORA-MISSION-EXPORT/1"
        private const val MAX_ARTIFACT = 10_000_000L
        private val HASH = Regex("[0-9a-f]{64}")
        private val FORMATS = setOf("pdf", "docx", "xlsx", "csv", "html", "md", "txt")
        private inline fun <T> io(action: () -> T): T = try {
            action()
        } catch (e: IOException) {
            throw IllegalStateException("Nie udało się bezpiecznie zapisać lub odzyskać eksportu. Ponów krok; nie nadpisano istniejących plików.", e)
        } catch (e: UnsupportedOperationException) {
            throw IllegalStateException("Pamięć nie obsługuje bezpiecznego zapisu eksportu. Nie nadpisano istniejących plików.", e)
        }
        private fun moveNew(source: File, target: File) {
            // ATOMIC_MOVE may replace on some providers, so never rely on no-replace flags.
            // These are private paths; callers hold the cross-process journal lock and (for
            // workspace-visible files) the same lock used by other Workspace writers.
            if (target.present()) throw FileAlreadyExistsException("Cel już istnieje.")
            Files.move(source.toPath(), target.toPath(), ATOMIC_MOVE)
        }
        private fun File.present() = Files.exists(toPath(), NOFOLLOW_LINKS)
        private fun File.ordinary() = Files.isRegularFile(toPath(), NOFOLLOW_LINKS)
        private fun directory(file: File) = Files.isDirectory(file.toPath(), NOFOLLOW_LINKS)
        private fun syncDirectory(file: File) {
            // Some Android filesystems/providers cannot open directories as FileChannels.
            // File payloads/receipts are synced independently; process-kill recovery still works.
            try { FileChannel.open(file.toPath(), StandardOpenOption.READ).use { it.force(true) } }
            catch (_: IOException) {}
            catch (_: UnsupportedOperationException) {}
        }
        private fun sha256(bytes: ByteArray) = hex(MessageDigest.getInstance("SHA-256").digest(bytes))
        private fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(16 * 1024)
                var total = 0L
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= MAX_ARTIFACT) { "Plik przekracza limit rejestru eksportu." }
                    digest.update(buffer, 0, count)
                }
            }
            return hex(digest.digest())
        }
        private fun hex(bytes: ByteArray) = buildString(bytes.size * 2) {
            val alphabet = "0123456789abcdef"
            bytes.forEach { append(alphabet[(it.toInt() ushr 4) and 15]); append(alphabet[it.toInt() and 15]) }
        }
    }
}
