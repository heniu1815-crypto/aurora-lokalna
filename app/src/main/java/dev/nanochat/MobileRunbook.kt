package dev.nanochat

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class RunbookFieldKind(val label: String, val max: Int, val file: Boolean = false) {
    FILE("Plik tekstowy", 100, true), OFFER("Plik oferty", 100, true), CSV("Plik CSV", 100, true), QUERY("Publiczna fraza wyszukiwania", 200),
    URL("Publiczny adres HTTPS", 500), COLUMN("Dokładna nazwa kolumny", 100), CALC("Działanie", 120),
    DRAFT("Wskazówki do raportu", 500), MANUAL("Krok ręczny", 500),
}

data class RunbookField(val id: String, val label: String, val kind: RunbookFieldKind)
data class RunbookStep(val action: MissionAction, val fields: List<String>, val option: String = "")
data class MobileRunbook(val id: String, val title: String, val fields: List<RunbookField>,
                        val steps: List<RunbookStep>, val createdAt: Long, val offlineWire: String? = null)

internal object MobileRunbooks {
    const val FIELD_LIMIT = 24
    private val fileName = Regex("""[^/\\\p{Cntrl}]{1,93}\.(?i:md|txt|csv)""")
    private val fieldId = Regex("""p(?:[1-9]|1\d|2[0-4])""")
    private val displayFormat = Regex("""[\p{L}\p{N}\p{P}\p{Zs}]{3,72}""")
    private const val GENERIC_DRAFT = "Opracuj po polsku czytelny wynik na podstawie wykonanych kroków. Wskaż braki; nie wymyślaj danych."

    fun capture(name: String, mission: Mission, now: Long = System.currentTimeMillis()): MobileRunbook {
        require(mission.steps.size in 1..MissionPlan.LIMIT) { "Plan ma niedozwoloną liczbę kroków." }
        require(!OfferMission.isPilot(mission) || OfferMission.hasShape(mission) && mission.steps.all { it.status == MissionStatus.DONE })
        require(mission.steps.none { it.status == MissionStatus.RUN }) { "Najpierw zatrzymaj wykonywane zadanie." }
        val slots = mutableListOf<RunbookField>()
        val fileSlots = linkedMapOf<String, String>()
        fun add(kind: RunbookFieldKind, label: String): String {
            require(slots.size < FIELD_LIMIT) { "Schemat ma zbyt wiele pól. Uprość plan." }
            val id = "p" + (slots.size + 1)
            slots += RunbookField(id, label, kind)
            return id
        }
        fun file(old: String, kind: RunbookFieldKind, label: String): String {
            require(if (kind == RunbookFieldKind.OFFER) OfferMission.accepts(old) else fileName.matches(old))
            val known = fileSlots[old]
            if (known == null) return add(kind, label).also { fileSlots[old] = it }
            val i = slots.indexOfFirst { it.id == known }
            if (kind == RunbookFieldKind.CSV && slots[i].kind == RunbookFieldKind.FILE) {
                slots[i] = slots[i].copy(kind = RunbookFieldKind.CSV)
            }
            return known
        }
        val plans = mission.steps.mapIndexed { index, step ->
            val n = index + 1
            val valid = MissionPlan.checked(step)
            fun slot(kind: RunbookFieldKind, hint: String = kind.label) = add(kind, "Krok $n · $hint")
            fun bind(old: String, label: String = "Plik", kind: RunbookFieldKind = RunbookFieldKind.FILE) =
                file(old, kind, "Krok $n · $label")
            when (valid.action) {
                MissionAction.OFFER_SCAN -> RunbookStep(valid.action, OfferMission.files(valid.input).mapIndexed { i, file ->
                    bind(file, "Oferta " + (i + 1), RunbookFieldKind.OFFER)
                })
                MissionAction.OFFER_REPORT -> RunbookStep(valid.action, emptyList())
                MissionAction.READ -> RunbookStep(valid.action, listOf(bind(valid.input, "Plik źródłowy")))
                MissionAction.DIFF -> RunbookStep(valid.action, valid.input.lines().mapIndexed { i, input ->
                    bind(input, if (i == 0) "Pierwsza wersja" else "Druga wersja")
                })
                MissionAction.DATA -> {
                    val args = JSONObject(valid.input)
                    val op = args.getString("op")
                    val fields = mutableListOf(bind(args.getString("source"), "Dane źródłowe CSV", RunbookFieldKind.CSV))
                    if (op == "reconcile") fields += bind(args.getString("other"), "Drugi plik CSV", RunbookFieldKind.CSV)
                    if (op != "profile") fields += slot(RunbookFieldKind.COLUMN, "Nazwa kolumny klucza")
                    if (op == "group") fields += slot(RunbookFieldKind.COLUMN, "Nazwa kolumny wartości")
                    RunbookStep(valid.action, fields.toList(), op)
                }
                MissionAction.CHECKLIST -> {
                    val args = JSONObject(valid.input)
                    val documents = args.getJSONArray("documents")
                    RunbookStep(valid.action, listOf(bind(args.getString("requirements"), "Wymagania")) +
                        List(documents.length()) { i -> bind(documents.getString(i), "Dokument " + (i + 1)) })
                }
                MissionAction.SEARCH -> RunbookStep(valid.action, listOf(slot(RunbookFieldKind.QUERY)))
                MissionAction.PAGE -> RunbookStep(valid.action, listOf(slot(RunbookFieldKind.URL)))
                MissionAction.CALC -> RunbookStep(valid.action, listOf(slot(RunbookFieldKind.CALC)))
                MissionAction.MANUAL -> RunbookStep(valid.action, listOf(slot(RunbookFieldKind.MANUAL)))
                MissionAction.DRAFT -> RunbookStep(valid.action, listOf(slot(RunbookFieldKind.DRAFT)))
                MissionAction.EXPORT -> RunbookStep(valid.action, emptyList(), valid.input)
            }
        }
        return validated(MobileRunbook(UUID.randomUUID().toString(), name.trim(), slots.toList(), plans, now))
    }

    fun captureOffline(name: String, mission: Mission, now: Long = System.currentTimeMillis()): MobileRunbook {
        val wire = MissionRecipes.capture(mission)
        val (fields, steps) = offlineLayout(wire)
        return validated(MobileRunbook(UUID.randomUUID().toString(), name.trim(), fields, steps, now, wire))
    }

    private fun offlineLayout(wire: String): Pair<List<RunbookField>, List<RunbookStep>> {
        val fields = MissionRecipes.slots(wire).mapIndexed { i, slot ->
            RunbookField("p" + (i + 1), slot.label,
                if (slot.kind == MissionRecipes.SlotKind.PROJECT_FILE) RunbookFieldKind.FILE else RunbookFieldKind.CALC)
        }
        var index = 0
        val steps = MissionRecipes.actions(wire).map { (action, option) ->
            val count = when (action) {
                MissionAction.CALC, MissionAction.READ -> 1
                MissionAction.DIFF -> 2
                else -> 0
            }
            RunbookStep(action, List(count) { fields[index++].id }, option)
        }
        return fields to steps
    }

    /** Rebind only explicit fields through typed coercion. No original text or authorizations are copied. */
    fun instantiate(recipe: MobileRunbook, values: Map<String, String>, available: Set<String>): Mission {
        val safe = validated(recipe)
        safe.offlineWire?.let { wire ->
            require(values.keys == safe.fields.map(RunbookField::id).toSet()) { "Uzupełnij dokładnie wymagane pola przepisu." }
            val slots = MissionRecipes.slots(wire)
            val bound = slots.zip(safe.fields).associate { (slot, field) -> slot.key to values.getValue(field.id) }
            val chosen = safe.fields.filter { it.kind.file }.map { values.getValue(it.id).trim() }.toSet()
            return MissionRecipes.preview(wire, bound, available.intersect(chosen))
        }
        require(values.keys.all { id -> safe.fields.any { it.id == id } }) { "Schemat zawiera nieznane pole." }
        val checked = safe.fields.associate { f ->
            val value = values[f.id].orEmpty().trim()
            require(value.length <= f.kind.max && value.none(Char::isISOControl)) { "Nieprawidłowe pole: " + f.label }
            when {
                f.kind.file -> {
                    require(value in available && acceptsFile(f, value)) { "Wybierz istniejący plik w polu: " + f.label }
                    f.id to value
                }
                f.kind == RunbookFieldKind.DRAFT -> f.id to value.ifEmpty { GENERIC_DRAFT }
                f.kind == RunbookFieldKind.URL -> f.id to WebReaderRules.url(value)
                else -> {
                    require(value.isNotEmpty()) { "Uzupełnij pole: " + f.label }
                    f.id to value
                }
            }
        }
        val steps = safe.steps.map { s ->
            val p = s.fields.map(checked::getValue)
            val input = when (s.action) {
                MissionAction.OFFER_REPORT -> OfferMission.REPORT_INPUT
                MissionAction.OFFER_SCAN, MissionAction.DIFF -> p.joinToString("\n")
                MissionAction.DATA -> JSONObject().put("op", s.option).put("source", p[0]).apply {
                    when (s.option) {
                        "reconcile" -> { put("other", p[1]); put("key", p[2]) }
                        "group" -> { put("key", p[1]); put("value", p[2]) }
                    }
                }.toString()
                MissionAction.CHECKLIST -> JSONObject().put("requirements", p[0]).put("documents", JSONArray(p.drop(1))).toString()
                MissionAction.EXPORT -> s.option
                else -> p.single()
            }
            val title = if (s.action == MissionAction.EXPORT) "Zapisz nowy plik " + s.option.uppercase(java.util.Locale.ROOT)
                else s.action.label
            MissionPlan.checked(MissionStep(s.action, title, input))
        }
        // Consent dialogs display the exact current public inputs and do not receive this entire local goal.
        val goal = buildList {
            add("Schemat: " + safe.title)
            safe.fields.filter { it.kind.file || it.kind == RunbookFieldKind.URL }.forEach { add(checked.getValue(it.id)) }
        }.joinToString("\n")
        require(goal.length <= MissionPlan.GOAL) { "Nazwy plików lub adresy są za długie. Uprość schemat." }
        steps.forEach { MissionPlan.checked(it, goal) }
        return MissionPlan.new(goal, steps, active = false)
    }

    fun acceptsFile(f: RunbookField, name: String): Boolean = when (f.kind) {
        RunbookFieldKind.OFFER -> OfferMission.accepts(name)
        RunbookFieldKind.CSV -> fileName.matches(name) && name.endsWith(".csv", true)
        else -> f.kind.file && fileName.matches(name)
    }

    fun summarize(recipe: MobileRunbook): String = recipe.steps.joinToString(" → ") {
        if (it.action == MissionAction.EXPORT) "Nowy " + it.option.uppercase(java.util.Locale.ROOT) else it.action.label
    }

    fun encode(r: MobileRunbook): String = validated(r).let { x ->
        JSONObject().put("v", if (x.offlineWire == null) 1 else 2).put("id", x.id).put("title", x.title).put("createdAt", x.createdAt)
            .apply { x.offlineWire?.let { put("offlineWire", it) } }
            .put("fields", JSONArray(x.fields.map { f ->
                JSONObject().put("id", f.id).put("kind", f.kind.name).put("label", f.label)
            }))
            .put("steps", JSONArray(x.steps.map { s ->
                JSONObject().put("action", s.action.name).put("option", s.option).put("fields", JSONArray(s.fields))
            })).toString()
    }

    fun decode(raw: String): MobileRunbook {
        val x = JSONObject(raw)
        val version = x.getInt("v")
        require(version in 1..2)
        require(x.has("offlineWire") == (version == 2))
        val fields = x.getJSONArray("fields")
        val steps = x.getJSONArray("steps")
        require(fields.length() in 0..FIELD_LIMIT && steps.length() in 1..MissionPlan.LIMIT)
        return validated(MobileRunbook(
            x.getString("id"), x.getString("title"),
            List(fields.length()) { i -> fields.getJSONObject(i).let { f ->
                RunbookField(f.getString("id"), f.getString("label"), RunbookFieldKind.valueOf(f.getString("kind")))
            } },
            List(steps.length()) { i -> steps.getJSONObject(i).let { s ->
                val refs = s.getJSONArray("fields")
                require(refs.length() in 0..FIELD_LIMIT)
                RunbookStep(MissionAction.valueOf(s.getString("action")), List(refs.length(), refs::getString), s.getString("option"))
            } },
            x.getLong("createdAt"), if (version == 2) x.getString("offlineWire") else null,
        ))
    }

    private fun validated(r: MobileRunbook): MobileRunbook {
        require(UUID.fromString(r.id).toString() == r.id && r.createdAt > 0) { "Nieprawidłowy identyfikator schematu." }
        require(displayFormat.matches(r.title)) { "Nadaj nazwę od 3 do 72 znaków." }
        require(r.fields.size <= FIELD_LIMIT && r.steps.size in 1..MissionPlan.LIMIT) { "Nieprawidłowy rozmiar schematu." }
        r.offlineWire?.let { wire ->
            val (fields, steps) = offlineLayout(wire)
            require(r.fields == fields && r.steps == steps) { "Niedozwolony krok w przepisie offline." }
        }
        require(r.steps.first().action != MissionAction.EXPORT) { "Zapis pliku wymaga wcześniejszego wyniku." }
        require(r.fields.map { it.id }.distinct().size == r.fields.size && r.fields.all {
            fieldId.matches(it.id) && it.label.length in 3..100 && it.label.none(Char::isISOControl)
        }) { "Nieprawidłowe pola schematu." }
        if (r.steps.any { it.action in setOf(MissionAction.OFFER_SCAN, MissionAction.OFFER_REPORT) }) {
            require(r.steps.map { it.action } == listOf(MissionAction.OFFER_SCAN, MissionAction.OFFER_REPORT, MissionAction.EXPORT) &&
                r.steps.last().option == "pdf") { "Nieprawidłowy schemat porównania ofert." }
        }
        val kinds = r.fields.associate { it.id to it.kind }
        require(r.steps.flatMap { it.fields }.toSet() == kinds.keys) { "Nieprawidłowe powiązania schematu." }
        for (s in r.steps) {
            val p = s.fields.map(kinds::getValue)
            require(s.action in setOf(MissionAction.DATA, MissionAction.EXPORT) || s.option.isEmpty())
            require(when (s.action) {
                MissionAction.OFFER_SCAN -> p.size in OfferMission.MIN..OfferMission.MAX && p.all { it == RunbookFieldKind.OFFER } &&
                    s.fields.distinct().size == p.size
                MissionAction.OFFER_REPORT -> p.isEmpty()
                MissionAction.READ -> p.size == 1 && p.all { it.file && it != RunbookFieldKind.OFFER }
                MissionAction.DIFF -> p.size == 2 && p.all { it.file && it != RunbookFieldKind.OFFER } && s.fields.distinct().size == 2
                MissionAction.DATA -> when (s.option) {
                    "profile" -> p == listOf(RunbookFieldKind.CSV)
                    "group" -> p == listOf(RunbookFieldKind.CSV, RunbookFieldKind.COLUMN, RunbookFieldKind.COLUMN)
                    "reconcile" -> p == listOf(RunbookFieldKind.CSV, RunbookFieldKind.CSV, RunbookFieldKind.COLUMN) &&
                        s.fields.distinct().size == 3
                    else -> false
                }
                MissionAction.CHECKLIST -> p.size in 2..(ChecklistAgentTool.MAX_DOCUMENTS + 1) && p.all { it.file && it != RunbookFieldKind.OFFER } && s.fields.distinct().size == p.size
                MissionAction.SEARCH -> p == listOf(RunbookFieldKind.QUERY)
                MissionAction.PAGE -> p == listOf(RunbookFieldKind.URL)
                MissionAction.CALC -> p == listOf(RunbookFieldKind.CALC)
                MissionAction.DRAFT -> p == listOf(RunbookFieldKind.DRAFT)
                MissionAction.MANUAL -> p == listOf(RunbookFieldKind.MANUAL)
                MissionAction.EXPORT -> p.isEmpty() && s.option in MissionPlan.formats
            }) { "Niedozwolony krok w schemacie." }
        }
        return r
    }
}
