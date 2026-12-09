package dev.nanochat

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.Normalizer
import java.util.Locale
import java.util.UUID
import kotlin.math.sqrt

data class MemoryEntry(
    val id: String, val text: String, val createdAt: Long,
    val source: String = "Pamięć lokalna", val updatedAt: Long = createdAt,
    val approvedSource: MemoryProposalSource? = null,
)
data class MemoryMatch(val entry: MemoryEntry, val semantic: Boolean)

internal class AuroraMemory(
    private val file: File,
    private val modelId: String = "unversioned",
    private val embedding: (String) -> FloatArray?,
) {
    private data class Stored(val entry: MemoryEntry, val vector: FloatArray?)
    private var entries: List<Stored>? = null
    private var pending: List<MemoryProposal> = emptyList()
    private var embeddedForThisRun = false

    @Synchronized fun list(): List<MemoryEntry> = load().map { it.entry }

    /** Drafts are deliberately not vectorized and never enter [search]. */
    @Synchronized fun proposals(): List<MemoryProposal> {
        load()
        return pending.toList()
    }

    @Synchronized fun propose(text: String, source: MemoryProposalSource): MemoryProposal {
        val cleaned = validateProposalText(text)
        val current = load()
        pending.firstOrNull { it.text == cleaned && it.source == source }?.let { return it }
        require(pending.size < MAX_PROPOSALS) { "Masz 24 propozycje. Zatwierdź lub odrzuć którąś z nich." }
        val proposal = MemoryProposal(UUID.randomUUID().toString(), cleaned, source, System.currentTimeMillis())
        save(current, listOf(proposal) + pending)
        return proposal
    }

    @Synchronized fun approveProposal(id: String, reviewedText: String): MemoryEntry {
        val cleaned = validateProposalText(reviewedText)
        val current = load()
        val proposal = pending.firstOrNull { it.id == id } ?: error("Propozycja nie jest już dostępna.")
        val remaining = pending.filterNot { it.id == id }
        val identical = current.firstOrNull { normalize(it.entry.text) == normalize(cleaned) }
        if (identical != null) {
            save(current, remaining)
            return identical.entry
        }
        require(current.size < MAX_ENTRIES) { "Pamięć jest pełna. Propozycja nadal czeka na decyzję." }
        val entry = MemoryEntry(nextId(current), cleaned, System.currentTimeMillis(),
            proposal.source.label, approvedSource = proposal.source)
        // One atomic replacement: no state where draft is gone but the approved entry was not written.
        save(listOf(Stored(entry, vector(cleaned))) + current, remaining)
        return entry
    }

    @Synchronized fun rejectProposal(id: String): Boolean {
        val current = load()
        val remaining = pending.filterNot { it.id == id }
        if (remaining.size == pending.size) return false
        save(current, remaining)
        return true
    }

    private fun nextId(existing: List<Stored>): String =
        generateSequence { UUID.randomUUID().toString().take(8) }.first { candidate ->
            existing.none { it.entry.id == candidate }
        }

    @Synchronized fun add(text: String, source: String = "Wpis ręczny"): MemoryEntry {
        val cleaned = text.trim()
        require(cleaned.length in 3..MAX_TEXT) { "Wpis musi zawierać od 3 do $MAX_TEXT znaków." }
        val existing = load()
        existing.firstOrNull { normalize(it.entry.text) == normalize(cleaned) }?.let { return it.entry }
        require(existing.size < MAX_ENTRIES) { "Pamięć mieści $MAX_ENTRIES wpisów. Najpierw usuń niepotrzebny wpis." }
        val entry = MemoryEntry(nextId(existing), cleaned, System.currentTimeMillis(), source.trim().take(100).ifBlank { "Wpis ręczny" })
        save(listOf(Stored(entry, vector(cleaned))) + existing)
        return entry
    }

    @Synchronized fun edit(id: String, text: String): MemoryEntry {
        val cleaned = text.trim()
        require(cleaned.length in 3..MAX_TEXT) { "Wpis musi zawierać od 3 do $MAX_TEXT znaków." }
        val records = load()
        val key = id.trim().lowercase(Locale.ROOT)
        val old = records.firstOrNull { it.entry.id == key } ?: error("Nie znaleziono wpisu.")
        require(records.none { it.entry.id != key && normalize(it.entry.text) == normalize(cleaned) }) {
            "Taki wpis jest już zapisany w pamięci."
        }
        if (old.entry.text == cleaned) return old.entry
        val updated = old.entry.copy(text = cleaned, updatedAt = System.currentTimeMillis())
        save(records.map { if (it.entry.id == key) Stored(updated, vector(cleaned)) else it })
        return updated
    }

    @Synchronized fun invalidate() { entries = null; pending = emptyList(); embeddedForThisRun = false }

    @Synchronized fun remove(id: String): Boolean {
        val records = load()
        val remaining = records.filterNot { it.entry.id == id.trim().lowercase(Locale.ROOT) }
        if (remaining.size == records.size) return false
        save(remaining)
        return true
    }

    @Synchronized fun clear() { save(emptyList(), emptyList()) }

    @Synchronized fun search(query: String, limit: Int = 3): List<MemoryMatch> {
        val normalizedQuery = normalize(query.take(640))
        val q = tokens(normalizedQuery)
        val current = load()
        if (q.isEmpty() || current.isEmpty()) return emptyList()
        val queryVector = vector(query.take(640))
        val records = if (queryVector != null && !embeddedForThisRun) {
            val missing = current.filter { it.vector == null }
            val updated = current.map { entry ->
                if (entry in missing) entry.copy(vector = vector(entry.entry.text)) else entry
            }
            if (updated.zip(current).any { (after, before) -> after.vector != null && before.vector == null }) save(updated)
            embeddedForThisRun = true
            updated
        } else current
        return records.mapNotNull { item ->
            val w = tokens(normalize(item.entry.text))
            if (w.isEmpty()) return@mapNotNull null
            val shared = q.count { a -> w.any { b -> related(a, b) } }
            val lexical = shared.toDouble() / sqrt(q.size.toDouble() * w.size)
            val v = item.vector
            val semantic = if (queryVector != null && v != null && v.size == queryVector.size) {
                queryVector.indices.sumOf { (queryVector[it] * v[it]).toDouble() }
            } else 0.0
            // Without a convincing relationship, leave the memory out of the model context.
            if (shared == 0 && semantic < 0.50 || shared == 1 && lexical < 0.16 && semantic < 0.44) null
            else (maxOf(lexical, semantic) + 0.12 * lexical) to MemoryMatch(item.entry, semantic >= 0.50)
        }.sortedWith(compareByDescending<Pair<Double, MemoryMatch>> { it.first }.thenByDescending { it.second.entry.createdAt })
            .take(limit.coerceIn(1, 25)).map { it.second }
    }

    private fun vector(text: String): FloatArray? = runCatching { embedding(text) }.getOrNull()?.let { input ->
        if (input.isEmpty() || input.size > MAX_VECTOR || input.any { !it.isFinite() }) return@let null
        val norm = sqrt(input.sumOf { (it * it).toDouble() })
        if (norm < 1e-8 || !norm.isFinite()) null else FloatArray(input.size) { (input[it] / norm).toFloat() }
    }

    private fun load(): List<Stored> {
        entries?.let { return it }
        if (!file.exists()) return emptyList<Stored>().also { entries = it }
        require(file.length() <= MAX_BYTES) { "Nie można odczytać zbyt dużego pliku pamięci." }
        val root = JSONObject(file.readText())
        require(root.getInt("schema") == 1) { "Nieobsługiwany format pamięci." }
        val compatible = root.optString("embedding") == modelId
        val arr = root.getJSONArray("entries")
        require(arr.length() <= MAX_ENTRIES) { "Pamięć przekracza dozwolony rozmiar." }
        val drafts = root.optJSONArray("proposals")
        require(drafts == null || drafts.length() <= MAX_PROPOSALS) { "Lista propozycji przekracza dozwolony rozmiar." }
        val proposalRows = if (drafts == null) emptyList() else List(drafts.length()) { i -> MemoryProposal.decode(drafts.getJSONObject(i)) }
        require(proposalRows.map { it.id }.distinct().size == proposalRows.size) { "Powtórzony identyfikator propozycji." }
        return List(arr.length()) { i ->
            val row = arr.getJSONObject(i)
            val created = row.getLong("createdAt")
            val entry = MemoryEntry(row.getString("id"), row.getString("text"), created,
                row.optString("source", "Starszy wpis").take(100), row.optLong("updatedAt", created),
                row.optJSONObject("approvedSource")?.let(MemoryProposalSource::decode))
            require(entry.id.matches(Regex("[a-f0-9]{8}")) && entry.text.length in 3..MAX_TEXT)
            val a = row.optJSONArray("vector")?.takeIf { compatible && it.length() in 1..MAX_VECTOR }
            val vector = a?.let { FloatArray(it.length()) { i -> it.getDouble(i).toFloat() } }
                ?.takeIf { v -> v.all { it.isFinite() } }
            Stored(entry, vector)
        }.also { entries = it; pending = proposalRows }
    }

    private fun save(items: List<Stored>, proposals: List<MemoryProposal> = pending) {
        val rows = JSONArray()
        for ((entry, v) in items) {
            val row = JSONObject().put("id", entry.id).put("text", entry.text).put("createdAt", entry.createdAt)
                .put("source", entry.source).put("updatedAt", entry.updatedAt)
            entry.approvedSource?.let { row.put("approvedSource", it.encode()) }
            if (v != null) row.put("vector", JSONArray().apply {
                // Compact JSON and sufficient precision for ranking.
                for (value in v) put(kotlin.math.round(value.toDouble() * 1_000_000) / 1_000_000)
            })
            rows.put(row)
        }
        val json = JSONObject().put("schema", 1).put("embedding", modelId).put("entries", rows)
            .put("proposals", JSONArray(proposals.map(MemoryProposal::encode))).toString()
        val parent = checkNotNull(file.parentFile)
        check(parent.mkdirs() || parent.isDirectory) { "Nie można utworzyć folderu pamięci." }
        val bytes = json.toByteArray(Charsets.UTF_8)
        check(bytes.size <= MAX_BYTES) { "Pamięć przekracza dozwolony rozmiar." }
        val tmp = File.createTempFile("aurora-memory-", ".part", parent)
        try {
            tmp.outputStream().use { it.write(bytes); it.fd.sync() }
            check(tmp.renameTo(file)) { "Nie udało się zapisać pamięci." }
        } finally { tmp.delete() }
        entries = items
        pending = proposals
    }

    companion object {
        const val MAX_ENTRIES = 120
        const val MAX_PROPOSALS = 24
        const val MAX_TEXT = 420
        private const val MAX_VECTOR = 1024
        private const val MAX_BYTES = 2L * 1024 * 1024
        private val marks = Regex("\\p{M}+")
        private val words = Regex("[\\p{L}\\p{N}]+")
        private val stop = setOf("czy", "jaka", "jaki", "jakie", "jest", "jestem", "dla", "tego", "moja", "moje", "mój",
            "mnie", "twoj", "znasz", "prosze", "powiedz", "mam", "zapisz", "zapisalem", "pamietasz", "kiedy", "gdzie",
            "oraz", "sie", "ten", "tez", "juz", "tak", "nie", "to", "na", "co", "po", "od", "tym", "tych", "jak")
        internal fun normalize(s: String) = Normalizer.normalize(s.lowercase(Locale.ROOT).replace('ł', 'l'), Normalizer.Form.NFD)
            .replace(marks, "").replace(Regex("\\s+"), " ")
        private fun tokens(s: String): Set<String> = words.findAll(s).map { it.value }
            .filter { it.length >= 2 && it !in stop }.take(100).toSet()
        private fun related(a: String, b: String) = a == b || a.length >= 5 && b.length >= 5 &&
            a.take(5) == b.take(5) && (a.length - b.length in -4..4)
    }
}
