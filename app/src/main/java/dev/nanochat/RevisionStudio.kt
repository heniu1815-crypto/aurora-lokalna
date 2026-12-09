package dev.nanochat

import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.UUID

data class RevisionReceipt(
    val source: String, val candidate: String, val sourceSha256: String, val candidateSha256: String,
    val createdAt: Long,
)

data class RevisionBackup(
    val id: String, val source: String, val sourceSha256: String, val appliedSha256: String,
    val createdAt: Long,
)

enum class RevisionLineKind { UNCHANGED, ADDED, REMOVED, HIDDEN }
data class RevisionLine(val kind: RevisionLineKind, val text: String)

data class RevisionReview(
    val source: String, val candidate: String, val sourceSha256: String, val candidateSha256: String,
    val lines: List<RevisionLine>, val removed: Int, val added: Int, val previewLimited: Boolean,
    val mayApply: Boolean,
)

internal object RevisionDiff {
    data class Result(val lines: List<RevisionLine>, val removed: Int, val added: Int, val limited: Boolean)
    private const val MAX_LINES = 240
    private const val MAX_CELLS = 1_000_000L

    fun compare(left: String, right: String): Result {
        // Preserve CR / LF distinctions; each final line may be empty (trailing newline).
        val a = split(left)
        val b = split(right)
        var prefix = 0
        while (prefix < minOf(a.size, b.size) && a[prefix] == b[prefix]) prefix++
        var suffix = 0
        while (suffix < minOf(a.size, b.size) - prefix && a[a.lastIndex - suffix] == b[b.lastIndex - suffix]) suffix++
        val x = a.subList(prefix, a.size - suffix)
        val y = b.subList(prefix, b.size - suffix)
        val limited = (x.size + 1L) * (y.size + 1L) > MAX_CELLS
        var removed = 0
        var added = 0
        var clipped = false
        val shown = mutableListOf<RevisionLine>()
        fun emit(kind: RevisionLineKind, content: String) {
            when (kind) { RevisionLineKind.ADDED -> added++; RevisionLineKind.REMOVED -> removed++; else -> Unit }
            if (shown.size < MAX_LINES) {
                val lineLimit = 600
                val display = content.replace("\r\n", "␍␊").replace("\r", "␍").replace("\n", "␊")
                    .replace("\u0000", "␀")
                if (display.length > lineLimit) clipped = true
                shown += RevisionLine(kind, display.take(lineLimit) + if (display.length > lineLimit) "…" else "")
            } else clipped = true
        }
        fun hidden(count: Int) { if (count > 0) emit(RevisionLineKind.HIDDEN, "$count bez zmian") }
        if (x.isEmpty() && y.isEmpty()) return Result(emptyList(), 0, 0, false)
        hidden((prefix - 2).coerceAtLeast(0))
        for (i in maxOf(0, prefix - 2) until prefix) emit(RevisionLineKind.UNCHANGED, a[i])
        if (limited) {
            x.forEach { emit(RevisionLineKind.REMOVED, it) }
            y.forEach { emit(RevisionLineKind.ADDED, it) }
        } else {
            val width = y.size + 1
            val lcs = IntArray((x.size + 1) * width)
            for (i in x.indices.reversed()) for (j in y.indices.reversed()) {
                lcs[i * width + j] = if (x[i] == y[j]) 1 + lcs[(i + 1) * width + j + 1]
                else maxOf(lcs[(i + 1) * width + j], lcs[i * width + j + 1])
            }
            var i = 0
            var j = 0
            var unchanged = 0
            fun flushUnchanged() { hidden(unchanged); unchanged = 0 }
            while (i < x.size || j < y.size) {
                if (i < x.size && j < y.size && x[i] == y[j]) { unchanged++; i++; j++ }
                else if (i < x.size && (j == y.size || lcs[(i + 1) * width + j] >= lcs[i * width + j + 1])) {
                    flushUnchanged(); emit(RevisionLineKind.REMOVED, x[i++])
                } else { flushUnchanged(); emit(RevisionLineKind.ADDED, y[j++]) }
            }
            flushUnchanged()
        }
        for (i in b.size - suffix until minOf(b.size - suffix + 2, b.size)) emit(RevisionLineKind.UNCHANGED, b[i])
        hidden((suffix - 2).coerceAtLeast(0))
        return Result(shown, removed, added, clipped || limited)
    }

    private fun split(s: String): List<String> {
        if (s.isEmpty()) return emptyList()
        val out = ArrayList<String>()
        var start = 0
        var i = 0
        while (i < s.length) {
            val c = s[i++]
            if (c == '\r' && s.getOrNull(i) == '\n') i++
            if (c == '\r' || c == '\n') { out += s.substring(start, i); start = i }
        }
        if (start < s.length) out += s.substring(start)
        return out
    }
}

/** App-private workspace sidecars; append/edit tool text is not an authorization source. */
internal class RevisionStudio(private val project: File, private val resolve: (String) -> File, private val maxBytes: Int) {
    private val receiptDir = File(project, ".aurora-version-studio")
    private val idPattern = Regex("[a-f0-9]{32}")
    private val hashPattern = Regex("[a-f0-9]{64}")

    fun record(receipt: RevisionReceipt) {
        ensureDir()
        val sidecar = proposalFile(receipt.candidate)
        check(!sidecar.exists()) { "Propozycja została już odnotowana." }
        atomic(sidecar, JSONObject()
            .put("schema", 1).put("type", "proposal").put("source", receipt.source).put("candidate", receipt.candidate)
            .put("sourceSha256", receipt.sourceSha256).put("candidateSha256", receipt.candidateSha256)
            .put("createdAt", receipt.createdAt).toString().toByteArray(Charsets.UTF_8))
    }

    fun proposals(): List<RevisionReceipt> = sidecars(".proposal.json").mapNotNull { file ->
        runCatching { readReceipt(file) }.getOrNull()?.takeIf {
            runCatching { proposalFile(it.candidate) == file && validFile(it.source).isFile && validFile(it.candidate).isFile }.getOrDefault(false)
        }
    }

    fun backups(): List<RevisionBackup> = sidecars(".backup.json").mapNotNull { file ->
        runCatching { readBackup(file) }.getOrNull()?.takeIf {
            file == backupFile(it.id, ".backup.json") && runCatching {
                val saved = backupFile(it.id, ".original")
                saved.isFile && !Files.isSymbolicLink(saved.toPath())
            }.getOrDefault(false)
        }
    }

    fun compare(source: String, candidate: String): RevisionReview {
        require(source != candidate) { "Wybierz dwa różne pliki." }
        val a = snapshot(validFile(source))
        val b = snapshot(validFile(candidate))
        val aHash = sha256(a)
        val bHash = sha256(b)
        val known = runCatching { readReceipt(proposalFile(candidate)) }.getOrNull()
        val auth = known != null && known.source == source && known.candidate == candidate &&
            known.sourceSha256 == aHash && known.candidateSha256 == bHash && aHash != bHash
        val d = RevisionDiff.compare(decode(a), decode(b))
        return RevisionReview(source, candidate, aHash, bHash, d.lines, d.removed, d.added, d.limited, auth && !d.limited)
    }

    fun apply(review: RevisionReview): RevisionBackup {
        val known = runCatching { readReceipt(proposalFile(review.candidate)) }.getOrNull()
            ?: error("Brak lokalnego potwierdzenia pochodzenia propozycji.")
        require(review.source != review.candidate && known.source == review.source && known.candidate == review.candidate &&
            known.sourceSha256 == review.sourceSha256 && known.candidateSha256 == review.candidateSha256) {
            "Przejrzana wersja nie odpowiada lokalnej propozycji."
        }
        val source = validFile(known.source)
        val proposal = validFile(known.candidate)
        val before = snapshot(source)
        val after = snapshot(proposal)
        check(sha256(before) == known.sourceSha256 && sha256(after) == known.candidateSha256 &&
            known.sourceSha256 != known.candidateSha256) { "Co najmniej jeden plik zmienił się od czasu propozycji. Niczego nie zastąpiono." }
        check(!RevisionDiff.compare(decode(before), decode(after)).limited) {
            "Zmiany są zbyt duże dla pełnego podglądu. Niczego nie zastąpiono."
        }
        val id = UUID.randomUUID().toString().replace("-", "")
        val backup = RevisionBackup(id, known.source, known.sourceSha256, known.candidateSha256, System.currentTimeMillis())
        val dataFile = backupFile(id, ".original")
        check(!dataFile.exists() && !backupFile(id, ".backup.json").exists())
        // Data and its receipt must survive before the source may change.
        atomic(dataFile, before)
        check(sha256(snapshot(dataFile)) == backup.sourceSha256) { "Nie udało się potwierdzić kopii oryginału." }
        atomic(backupFile(id, ".backup.json"), JSONObject().put("schema", 1).put("type", "backup")
            .put("id", id).put("source", backup.source).put("sourceSha256", backup.sourceSha256)
            .put("appliedSha256", backup.appliedSha256).put("createdAt", backup.createdAt).toString().toByteArray(Charsets.UTF_8))
        // Directory entries are durable before the original is atomically replaced.
        FileChannel.open(receiptDir.toPath(), StandardOpenOption.READ).use { it.force(true) }
        FileChannel.open(project.toPath(), StandardOpenOption.READ).use { it.force(true) }
        check(sha256(snapshot(source)) == backup.sourceSha256 && sha256(snapshot(proposal)) == backup.appliedSha256) {
            "Zmieniono pliki podczas zapisu kopii. Niczego nie zastąpiono."
        }
        atomic(source, after)
        return backup
    }

    fun undo(request: RevisionBackup) {
        val proven = readBackup(backupFile(request.id, ".backup.json"))
        require(proven == request) { "Kopia nie odpowiada wybranej wersji." }
        val source = validFile(proven.source)
        val backup = snapshot(backupFile(proven.id, ".original"))
        require(sha256(backup) == proven.sourceSha256) { "Kopia została zmieniona. Niczego nie przywrócono." }
        require(sha256(snapshot(source)) == proven.appliedSha256) {
            "Bieżący plik nie odpowiada zaakceptowanej wersji lub cofnięto ją wcześniej. Niczego nie zastąpiono."
        }
        atomic(source, backup)
    }

    private fun validFile(name: String): File {
        val file = resolve(name)
        require(file.extension.lowercase(java.util.Locale.ROOT) in setOf("md", "txt", "csv")) { "Wybierz plik Markdown, TXT albo CSV." }
        require(!Files.isSymbolicLink(file.toPath())) { "Nie można użyć dowiązania jako wersji." }
        return file
    }

    private fun snapshot(file: File): ByteArray {
        require(!Files.isSymbolicLink(file.toPath()) && file.isFile && file.length() <= maxBytes) { "Brak tekstu lub plik przekracza 128 KiB." }
        val data = ByteArray(maxBytes + 1)
        val count = file.inputStream().use { input ->
            var used = 0
            while (used < data.size) {
                val n = input.read(data, used, data.size - used)
                if (n <= 0) break
                used += n
            }
            used
        }
        require(count <= maxBytes) { "Plik przekracza 128 KiB." }
        return data.copyOf(count)
    }

    private fun decode(bytes: ByteArray): String = try {
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: java.nio.charset.CharacterCodingException) { throw IllegalArgumentException("Plik nie jest poprawnym tekstem UTF-8.") }

    private fun ensureDir() {
        check((receiptDir.isDirectory || receiptDir.mkdirs()) && !Files.isSymbolicLink(receiptDir.toPath()) &&
            receiptDir.canonicalFile.parentFile == project.canonicalFile) { "Nie można otworzyć chronionego folderu wersji." }
    }

    private fun sidecars(suffix: String): List<File> {
        if (!receiptDir.exists()) return emptyList()
        ensureDir()
        return receiptDir.listFiles().orEmpty().filter {
            it.name.endsWith(suffix) && it.isFile && !Files.isSymbolicLink(it.toPath())
        }.sortedByDescending { it.lastModified() }.take(100)
    }

    private fun proposalFile(candidate: String): File {
        ensureDir()
        return File(receiptDir, sha256(candidate.toByteArray(Charsets.UTF_8)) + ".proposal.json")
    }

    private fun backupFile(id: String, tail: String): File {
        ensureDir()
        require(idPattern.matches(id)) { "Nieprawidłowy identyfikator kopii." }
        return File(receiptDir, id + tail)
    }

    private fun readSidecar(file: File, type: String): JSONObject {
        require(file.isFile && !Files.isSymbolicLink(file.toPath()) && file.length() in 1..8192)
        return JSONObject(file.readText(Charsets.UTF_8)).also { req ->
            require(req.getInt("schema") == 1 && req.getString("type") == type)
        }
    }
    private fun readReceipt(file: File): RevisionReceipt = readSidecar(file, "proposal").let {
        RevisionReceipt(it.getString("source"), it.getString("candidate"), readHash(it, "sourceSha256"),
            readHash(it, "candidateSha256"), it.getLong("createdAt"))
    }
    private fun readBackup(file: File): RevisionBackup = readSidecar(file, "backup").let {
        RevisionBackup(it.getString("id"), it.getString("source"), readHash(it, "sourceSha256"),
            readHash(it, "appliedSha256"), it.getLong("createdAt"))
    }
    private fun readHash(json: JSONObject, field: String) = json.getString(field).also { require(hashPattern.matches(it)) }
    private fun atomic(dest: File, bytes: ByteArray) {
        check(!Files.isSymbolicLink(dest.toPath())) { "Nie wolno zastępować dowiązania." }
        val temp = File.createTempFile(".revision-", ".part", dest.parentFile)
        try {
            temp.outputStream().use { it.write(bytes); it.fd.sync() }
            Files.move(temp.toPath(), dest.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally { temp.delete() }
    }
}
