package dev.nanochat

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardOpenOption
import java.security.MessageDigest

/** App-owned transaction log; ZIP contents cannot name this private directory or supply a receipt. */
internal class VaultRestoreJournal(
    root: File,
    private val maximumEntries: Int,
    private val resolve: (String) -> File,
    private val crash: (Commit, Int) -> Unit = { _, _ -> },
) {
    enum class Commit { PREPARED, LINKED, COMMITTED, MANIFEST_REMOVED }
    private val base = root.canonicalFile
    private val directory = File(base, "vault-restore-journal-v1")
    private val manifest = File(directory, "prepared")
    private val committed = File(directory, "committed")
    private data class Row(val name: String, val ordinal: Int, val size: Long, val sha: String)

    fun begin(): File {
        require(Files.isDirectory(base.toPath(), NOFOLLOW_LINKS))
        check(directory.mkdir()) { "Nie udało się przygotować odtwarzania kopii." }
        syncDir(base)
        return directory
    }

    /** Caller passes only NEW files calculated after authenticated decrypt and archive validation. */
    fun publish(additions: List<Pair<String, File>>): Int {
        require(additions.size <= maximumEntries && additions.map { it.first }.distinct().size == additions.size)
        if (additions.isEmpty()) { cleanup(); return 0 }
        val rows = additions.map { (name, stage) ->
            require(stage.parentFile == directory && stage.name.matches(ORDINAL) && regular(stage))
            require(stage.length() in 0..MAX_STAGE)
            syncFile(stage)
            Row(name, stage.name.toInt(), stage.length(), hash(stage))
        }
        check(rows.map { it.ordinal }.distinct().size == rows.size)
        val targets = rows.map { resolve(it.name) }
        writeDone(manifest, JSONObject().put("schema",1).put("files", JSONArray(rows.map {
            JSONObject().put("name",it.name).put("ordinal",it.ordinal).put("length",it.size).put("sha256",it.sha)
        })).toString())
        crash(Commit.PREPARED, 0)
        rows.zip(targets).forEachIndexed { index, (row, oldTarget) ->
            val stage = staged(row)
            check(matches(stage,row)) { "Plik roboczy odtwarzania nie przeszedł sprawdzenia." }
            // Revalidate the allowlist and path in case a parent changed since preparation.
            val target = resolve(row.name)
            check(target == oldTarget)
            ensureDirectory(checkNotNull(target.parentFile))
            Files.createLink(target.toPath(), stage.toPath()) // atomic no-replace
            syncDir(checkNotNull(target.parentFile))
            crash(Commit.LINKED, index + 1)
        }
        writeDone(committed, COMMIT_MAGIC)
        crash(Commit.COMMITTED, rows.size)
        // The outcome is committed even if housekeeping cannot finish this time.
        // On the next start the marker (or absence of prepared) prevents rollback.
        try { cleanup() } catch (_: java.io.IOException) {}
        return rows.size
    }

    /** Roll back an interrupted restore, only by deleting exact links we can prove we installed. */
    fun recover(): Int {
        if (!exists(directory)) return 0
        check(Files.isDirectory(directory.toPath(), NOFOLLOW_LINKS) && directory.canonicalFile == directory) {
            "Nieprawidłowy prywatny rejestr odtwarzania."
        }
        if (exists(committed)) {
            check(regular(committed) && committed.length() == COMMIT_MAGIC.length.toLong() &&
                committed.readText() == COMMIT_MAGIC) { "Uszkodzony znacznik odtwarzania kopii." }
            cleanup() // transaction finished; committed workspace files must survive
            return 0
        }
        if (!exists(manifest)) { cleanup(); return 0 } // decryption/validation did not commit
        val rows = readRows()
        // Resolve every destination first. Invalid journal metadata must not partially remove files.
        val pairs = rows.map { it to resolve(it.name) }
        var removed = 0
        for ((row, target) in pairs.asReversed()) {
            val stage = staged(row)
            // Content equality alone is insufficient: an identical independent file is not ours.
            // If either copy was modified, leave the user's current data in place.
            if (regular(target) && regular(stage) && Files.isSameFile(target.toPath(), stage.toPath()) &&
                matches(target,row)) {
                if (Files.deleteIfExists(target.toPath())) {
                    syncDir(checkNotNull(target.parentFile))
                    removed++
                }
            }
        }
        cleanup()
        return removed
    }

    private fun readRows(): List<Row> {
        require(regular(manifest) && manifest.length() in 1..1_600_000L) { "Uszkodzony rejestr odtwarzania kopii." }
        val json = JSONObject(manifest.readText())
        require(json.keys().asSequence().toSet() == setOf("schema","files") && json.getInt("schema") == 1)
        val list = json.getJSONArray("files")
        require(list.length() in 1..maximumEntries)
        return List(list.length()) { i ->
            val entry = list.getJSONObject(i)
            require(entry.keys().asSequence().toSet() == setOf("name","ordinal","length","sha256"))
            Row(entry.getString("name"), entry.getInt("ordinal"), entry.getLong("length"), entry.getString("sha256")).also {
                require(it.name.length in 1..230 && it.ordinal in 0 until maximumEntries &&
                    it.size in 0..MAX_STAGE && SHA.matches(it.sha))
            }
        }.also { rows ->
            require(rows.map { it.name }.distinct().size == rows.size && rows.map { it.ordinal }.distinct().size == rows.size)
        }
    }

    private fun cleanup() {
        // Remove the undo authority before any other file (especially the committed marker).
        // If the process dies during cleanup, recovery will not roll back a finished restore.
        Files.deleteIfExists(manifest.toPath())
        syncDir(directory)
        crash(Commit.MANIFEST_REMOVED, 0)
        Files.walk(directory.toPath()).use { paths ->
            paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
        }
        syncDir(base)
    }

    private fun writeDone(file: File, data: String) {
        val temp = File(directory,file.name + ".tmp")
        FileOutputStream(temp).use { it.write(data.encodeToByteArray()); it.fd.sync() }
        Files.createLink(file.toPath(),temp.toPath())
        syncDir(directory)
        // The fixed temp names stay private until transaction cleanup, which also handles kills.
    }

    private fun ensureDirectory(folder: File) {
        if (Files.isDirectory(folder.toPath(), NOFOLLOW_LINKS)) return
        val parent = checkNotNull(folder.parentFile)
        ensureDirectory(parent)
        if (!folder.mkdir()) check(Files.isDirectory(folder.toPath(), NOFOLLOW_LINKS))
        syncDir(parent)
    }

    private fun staged(row: Row) = File(directory,row.ordinal.toString())
    private fun matches(file: File, row: Row) =
        regular(file) && file.length() == row.size && hash(file) == row.sha

    companion object {
        private const val COMMIT_MAGIC = "AURORA-VAULT-RESTORE-COMMITTED/1"
        private const val MAX_STAGE = 55L * 1024 * 1024
        private val SHA = Regex("[0-9a-f]{64}")
        private val ORDINAL = Regex("0|[1-9][0-9]{0,3}")
        private fun exists(file: File) = Files.exists(file.toPath(), NOFOLLOW_LINKS)
        private fun regular(file: File) = Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS)
        private fun syncFile(file: File) = FileChannel.open(file.toPath(), StandardOpenOption.WRITE, NOFOLLOW_LINKS).use { it.force(true) }
        private fun syncDir(file: File) {
            try { FileChannel.open(file.toPath(), StandardOpenOption.READ).use { it.force(true) } }
            catch (_: java.io.IOException) {} // only directory sync is best effort across Android filesystems
            catch (_: UnsupportedOperationException) {}
        }
        private fun hash(file: File): String {
            val sha = MessageDigest.getInstance("SHA-256")
            file.inputStream().buffered().use { input ->
                val bytes = ByteArray(32 * 1024)
                var total = 0L
                while (true) {
                    val count = input.read(bytes)
                    if (count < 0) break
                    total += count
                    check(total <= MAX_STAGE) { "Plik rejestru jest za duży." }
                    sha.update(bytes,0,count)
                }
            }
            return sha.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
