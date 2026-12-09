package dev.nanochat

import android.util.AtomicFile
import java.io.File
import java.util.UUID

/** Builder requests are explicit. Ordinary exports and the existing benchmark still use their usual routes. */
object FactoryRequests {
    private val native = portableWordRegex("""^(?:zbuduj|stwórz|utwórz|zrób|przygotuj)\s+(?:mi\s+)?(?:w fabryce\s+)?(?:(?:nowe\s+)?narzędzie|porównywarkę)\b""")
    private val shipping = portableWordRegex("""\b(?:dostaw|wysyłk)\p{L}*\b.{0,75}\braz\b.{0,36}\bsklep\p{L}*\b|\braz\b.{0,18}\b(?:na|za)\s+(?:każdy\s+)?sklep\p{L}*\b""")
    private val cap = portableWordRegex("""\b(?:budżet|budżetu)\s*(?:to|wynosi|=|:)?\s*(\d{1,8}(?:[.,]\d{1,2})?)\b""")
    const val HELP = "Wpisz /fabryka i opisz narzędzie do tabeli. Podaj nazwy kolumn, regułę oraz wynik. /fabryka bez opisu pokazuje zapisane narzędzia."
    fun brief(request: String): String? {
        val text = request.trim()
        if (text.startsWith("/fabryka", true) &&
            (text.length == 8 || text.getOrNull(8)?.isWhitespace() == true)) return text.drop(8).trim()
        return text.takeIf { native.containsMatchIn(it) }
    }
    fun readyRecipe(brief: String): FactoryProgram.Recipe? {
        // A known template is available without a text model only when the user explicitly
        // selects it. A natural-language brief is never silently replaced by the template.
        val keyword = brief.trim().lowercase(java.util.Locale.ROOT)
        if (keyword != "porównywarka ofert" && keyword != "porownywarka ofert") return null
        return offers("450")
    }
    fun suggestedTemplate(brief: String): FactoryProgram.Recipe? {
        val text = brief.trim()
        val key = text.lowercase(java.util.Locale.ROOT)
        if (!key.contains("porównywark") || !key.contains("ofert") || !shipping.containsMatchIn(text)) return null
        // Only offer the known recipe if the user can see and accept its exact rules.
        return offers(cap.find(text)?.groupValues?.get(1) ?: "450")
    }
    private fun offers(budget: String) = FactoryProgram.parse(
        """{"title":"Porównywarka ofert","fields":[["Oferta","text"],["Sklep","text"],["Cena","number"],["Dostawa","number"]],"budget":"$budget","steps":[["once","Opłata","Oferta","Sklep","Dostawa"],["add","Koszt","Cena","Opłata"],["sum","Łącznie","Oferta","Koszt"],["limit","Łącznie"],["sort","Łącznie","asc"]]}""",
    )
}

data class FactoryLayout(val title: String, val chart: Boolean = true, val numberColumn: String? = null)

data class FactoryDoc(
    val id: String,
    val sequence: Int,
    val history: List<FactoryProgram.Recipe>,
    val input: String,
    val budget: String,
    val layout: FactoryLayout,
    val redo: List<FactoryProgram.Recipe> = emptyList(),
) {
    val recipe get() = history.last()
    val key get() = "$id:$sequence"
}

sealed interface FactoryPanel {
    val project: String
    data class Library(override val project: String, val entries: List<Pair<String, String>>) : FactoryPanel
    data class Candidate(
        override val project: String,
        val recipe: FactoryProgram.Recipe,
        val checks: FactoryProgram.Check,
        val replaces: FactoryDoc?,
        val fromTemplate: Boolean = false,
        val comparison: Pair<FactoryProgram.Table, FactoryProgram.Table>? = null,
    ) : FactoryPanel
    data class Studio(override val project: String, val doc: FactoryDoc, val files: List<String>) : FactoryPanel
}

/** App-private, per-project state. Layout and data are not part of recipe history. */
internal class FactoryStore(workspace: File) {
    private val root = File(workspace, ".factory-v1")
    private val idPattern = Regex("[a-f0-9]{32}")
    private val lock = Workspace.projectWriteLock(workspace)
    private fun file(id: String): File {
        require(idPattern.matches(id)) { "Nieprawidłowy identyfikator narzędzia." }
        return File(root, "$id.json").also {
            check(root.canonicalFile.parentFile == workspaceDir && it.canonicalFile.parentFile == root.canonicalFile)
        }
    }
    private val workspaceDir = workspace.canonicalFile
    fun list(): List<Pair<String, String>> = synchronized(lock) {
        root.listFiles().orEmpty().filter { it.isFile && it.extension == "json" && idPattern.matches(it.nameWithoutExtension) }
            .sortedByDescending { it.lastModified() }.take(30).mapNotNull { f ->
                runCatching { load(f.nameWithoutExtension).let { it.id to it.layout.title } }.getOrNull()
            }
    }
    fun load(id: String): FactoryDoc = synchronized(lock) {
        val target = file(id)
        val data = AtomicFile(target).openRead().use { input ->
            val bytes = ByteArray(384_001)
            var end = 0
            while (end < bytes.size) {
                val n = input.read(bytes, end, bytes.size - end)
                if (n <= 0) break
                end += n
            }
            require(end in 1 until bytes.size) { "Przekroczono limit zapisu projektu." }
            bytes.copyOf(end)
        }
        decodeFactoryDoc(id, data)
    }
    fun approve(program: FactoryProgram.Recipe, previous: FactoryDoc?): FactoryDoc = synchronized(lock) {
        FactoryProgram.check(program)
        val doc = if (previous != null) {
            val current = load(previous.id)
            require(current.sequence == previous.sequence) { "Projekt zmienił się. Otwórz jego bieżącą wersję." }
            current.copy(sequence = current.sequence + 1, history = (current.history + program).takeLast(6), redo = emptyList(),
                budget = program.budget?.let { current.budget.ifBlank { it } } ?: current.budget)
        } else {
            check((root.listFiles()?.count { it.extension == "json" } ?: 0) < 24) { "Limit: 24 narzędzia w projekcie." }
            val id = UUID.randomUUID().toString().replace("-", "")
            FactoryDoc(id, 1, listOf(program), program.header(), program.budget.orEmpty(), FactoryLayout(program.title))
        }
        save(doc)
    }
    fun edit(old: FactoryDoc, input: String, budget: String, layout: FactoryLayout): FactoryDoc = synchronized(lock) {
        val current = load(old.id)
        require(current.sequence == old.sequence) { "Projekt został zmieniony. Otwórz ponownie." }
        FactoryProgram.run(current.recipe, input, budget)
        save(current.copy(sequence = current.sequence + 1, input = input, budget = budget, layout = layout))
    }
    fun undo(old: FactoryDoc): FactoryDoc = synchronized(lock) {
        val current = load(old.id)
        require(current.sequence == old.sequence && current.history.size >= 2) { "Brak poprzedniej wersji." }
        val history = current.history.dropLast(1)
        save(current.copy(sequence = current.sequence + 1, history = history,
            redo = listOf(current.recipe) + current.redo,
            budget = history.last().budget?.let { current.budget.ifBlank { it } } ?: current.budget))
    }
    fun redo(old: FactoryDoc): FactoryDoc = synchronized(lock) {
        val current = load(old.id)
        require(current.sequence == old.sequence && current.redo.isNotEmpty()) { "Brak reguły do ponowienia." }
        val next = current.redo.first()
        save(current.copy(sequence = current.sequence + 1, history = current.history + next,
            redo = current.redo.drop(1), budget = next.budget?.let { current.budget.ifBlank { it } } ?: current.budget))
    }
    fun remove(old: FactoryDoc) = synchronized(lock) {
        val current = load(old.id)
        require(current.sequence == old.sequence) { "Projekt zmienił się. Otwórz ponownie." }
        val target = file(old.id)
        AtomicFile(target).delete()
        check(!target.exists()) { "Nie udało się usunąć projektu." }
    }

    private fun save(doc: FactoryDoc): FactoryDoc {
        require(doc.sequence in 1..100_000)
        require(doc.layout.title.length in 1..65 && doc.layout.title.none(Char::isISOControl))
        require(doc.budget.length <= 24 && doc.input.toByteArray().size <= FactoryProgram.MAX_INPUT)
        require(doc.layout.numberColumn == null || doc.layout.numberColumn.length <= 40 && doc.layout.numberColumn.none(Char::isISOControl))
        if (!root.isDirectory) check(root.mkdirs())
        val target = AtomicFile(file(doc.id))
        val data = org.json.JSONObject().put("version", 1).put("id", doc.id).put("sequence", doc.sequence)
            .put("history", org.json.JSONArray(doc.history.map { it.encoded })).put("input", doc.input)
            .put("budget", doc.budget).put("title", doc.layout.title).put("chart", doc.layout.chart)
            .put("numberColumn", doc.layout.numberColumn.orEmpty())
            .put("redo", org.json.JSONArray(doc.redo.map { it.encoded })).toString().toByteArray(Charsets.UTF_8)
        decodeFactoryDoc(doc.id, data)
        val out = target.startWrite()
        try { out.write(data); target.finishWrite(out) }
        catch (e: Exception) { target.failWrite(out); throw e }
        return doc
    }
}

/** Shared restore/read validation. A saved CSV may intentionally need repair after a rule change. */
internal fun decodeFactoryDoc(id: String, data: ByteArray): FactoryDoc {
    require(id.matches(Regex("[a-f0-9]{32}")) && data.size in 1..384_000)
    val root = StrictJson.parse(data.decodeToString(throwOnInvalidSequence = true)) as? JsonValue.Obj
        ?: error("Nieprawidłowy zapis Fabryki.")
    val o = root.fields
    val required = setOf("version", "id", "sequence", "history", "input", "budget", "title", "chart", "numberColumn")
    require(o.keys == required || o.keys == required + "redo") { "Nieprawidłowe pola Fabryki." }
    fun str(key: String) = (o[key] as? JsonValue.Str)?.value ?: error("Nieprawidłowy tekst w zapisie Fabryki.")
    require(o["version"] == JsonValue.Scalar("1") && str("id") == id)
    val sequence = (o["sequence"] as? JsonValue.Scalar)?.raw?.toIntOrNull()?.takeIf { it in 1..100_000 }
        ?: error("Nieprawidłowa wersja Fabryki.")
    fun recipes(key: String, min: Int): List<FactoryProgram.Recipe> {
        val a = (o[key] as? JsonValue.Arr)?.items ?: error("Nieprawidłowa historia Fabryki.")
        require(a.size in min..6)
        return a.map { FactoryProgram.parse((it as? JsonValue.Str)?.value ?: error("Nieprawidłowa reguła Fabryki.")) }
    }
    val history = recipes("history", 1)
    val redo = if ("redo" in o) recipes("redo", 0) else emptyList()
    require(history.size + redo.size in 1..minOf(sequence, 6))
    val input = str("input").also { require(it.toByteArray().size <= FactoryProgram.MAX_INPUT) }
    val budget = str("budget").also { require(it.length <= 24 && it.none(Char::isISOControl)) }
    val title = str("title").also { require(it.length in 1..65 && it.none(Char::isISOControl)) }
    val metric = str("numberColumn").also { require(it.length <= 40 && it.none(Char::isISOControl)) }
    val chart = when (o["chart"]) {
        JsonValue.Scalar("true") -> true
        JsonValue.Scalar("false") -> false
        else -> error("Nieprawidłowy wygląd Fabryki.")
    }
    return FactoryDoc(id, sequence, history, input, budget, FactoryLayout(title, chart, metric.ifBlank { null }), redo)
}
