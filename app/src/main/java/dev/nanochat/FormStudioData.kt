package dev.nanochat

import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.UUID

internal const val FORM_STUDIO_BYTES = 1_048_576
internal const val FORM_MAX_FIELDS = 18
internal const val FORM_MAX_TEMPLATES = 30
internal const val FORM_MAX_DRAFTS = 40

internal enum class FormFieldType(val label: String, val max: Int, val hint: String? = null) {
    TEXT("Krótki tekst", 240),
    MULTILINE("Tekst wielowierszowy", 3_000),
    DATE("Data", 10, "DD.MM.RRRR"),
    NUMBER("Liczba", 36, "Np. 1234,56 (bez jednostki)"),
    BOOLEAN("Tak / Nie", 3)
}
internal const val FORM_ID_PATTERN = "^[a-zA-Z0-9_-]{1,60}$"
internal data class FormField(val id: String, val label: String, val type: FormFieldType, val required: Boolean)
internal data class FormTemplate(val id: String, val title: String, val subtitle: String, val fields: List<FormField>)
internal data class FormDraft(val id: String, val name: String, val form: FormTemplate, val values: Map<String, String>, val touchedAt: Long)
internal data class FormStudioState(val templates: List<FormTemplate>, val drafts: List<FormDraft>)
internal fun formId(): String = UUID.randomUUID().toString()

internal object FormStudioLogic {
    private val idPattern = Regex(FORM_ID_PATTERN)
    private val decimal = Regex("^[+-]?[0-9]{1,22}(?:[.,][0-9]{1,10})?$")
    private val dateFormat = DateTimeFormatter.ofPattern("dd.MM.uuuu").withResolverStyle(ResolverStyle.STRICT)
    private fun safeCodePoint(cp: Int) = (!Character.isISOControl(cp) || cp == 10 || cp == 9) &&
        cp !in 0x202A..0x202E && cp !in 0x2066..0x2069 && cp !in 0xD800..0xDFFF
    private fun safe(s: String) = s.codePoints().allMatch(::safeCodePoint)
    fun sanitizeTyping(s: String): String = buildString {
        s.replace("\r\n", "\n").replace('\r', '\n').codePoints()
            .filter(::safeCodePoint).forEach { appendCodePoint(it) }
    }
    private fun hasLabel(text: String, max: Int) = text.isNotBlank() && text.length <= max && safe(text) && '\n' !in text && '\t' !in text
    private fun isValidDate(s: String): Boolean = runCatching { LocalDate.parse(s, dateFormat).year in 1..9999 }.getOrDefault(false)

    fun templateError(form: FormTemplate): String? {
        if (!idPattern.matches(form.id)) return "Nieprawidłowy identyfikator szablonu."
        if (!hasLabel(form.title, 100)) return "Podaj tytuł szablonu (maks. 100 znaków)."
        if (form.subtitle.length > 240 || !safe(form.subtitle)) return "Opis szablonu jest za długi albo zawiera niedozwolone znaki."
        if (form.fields.size !in 1..FORM_MAX_FIELDS) return "Szablon musi mieć 1–$FORM_MAX_FIELDS pól."
        if (form.fields.any { !idPattern.matches(it.id) || !hasLabel(it.label, 80) }) return "Każde pole musi mieć nazwę (maks. 80 znaków)."
        if (form.fields.map { it.id }.toSet().size != form.fields.size ||
            form.fields.map { it.label.trim().lowercase(java.util.Locale.ROOT) }.toSet().size != form.fields.size)
            return "Nazwy pól muszą być różne."
        return null
    }

    fun fieldError(field: FormField, raw: String): String? {
        val value = raw.trim()
        if (raw.length > field.type.max || !safe(raw)) return "Za długa albo nieprawidłowa wartość."
        if (value.isBlank()) return if (field.required) "Uzupełnij wymagane pole." else null
        return when (field.type) {
            FormFieldType.TEXT -> if ('\n' in raw || '\t' in raw) "Wpisz jedną linię tekstu." else null
            FormFieldType.MULTILINE -> null
            FormFieldType.DATE -> if (!isValidDate(value)) "Wpisz prawidłową datę DD.MM.RRRR." else null
            FormFieldType.NUMBER -> if (!decimal.matches(value)) "Wpisz liczbę, np. 1234,56." else null
            FormFieldType.BOOLEAN -> if (value != "Tak" && value != "Nie") "Wybierz Tak albo Nie." else null
        }
    }

    fun normalized(field: FormField, raw: String): String {
        if (raw.isBlank()) return ""
        val value = raw.trim()
        return when (field.type) {
            FormFieldType.NUMBER -> if (decimal.matches(value)) BigDecimal(value.replace(',', '.')).toPlainString().replace('.', ',') else value
            else -> value
        }
    }

    fun draftShapeError(draft: FormDraft): String? {
        if (!idPattern.matches(draft.id) || !hasLabel(draft.name, 100) || draft.touchedAt < 0L)
            return "Podaj prawidłową nazwę szkicu (maks. 100 znaków)."
        val fields = draft.form.fields.associateBy { it.id }
        if (draft.values.any { (key, raw) -> fields[key]?.let { raw.length <= it.type.max && safe(raw) } != true })
            return "Szkic zawiera nieprawidłowe dane."
        return templateError(draft.form)
    }

    fun incomplete(draft: FormDraft) = draft.form.fields.mapNotNull { f ->
        fieldError(f, draft.values[f.id].orEmpty())?.let { f.label to it }
    }

    fun displayFields(draft: FormDraft, includeEmpty: Boolean = false): List<Pair<String, String>> =
        draft.form.fields.mapNotNull { f ->
            val raw = draft.values[f.id].orEmpty()
            if (raw.isBlank() && !includeEmpty) null else f.label to normalized(f, raw)
        }

    fun builtIns() = listOf(
        FormTemplate("builtin_protokol", "Protokół", "Zapis ustaleń, przebiegu i czynności do wykonania.", listOf(
            FormField("data", "Data", FormFieldType.DATE, true),
            FormField("temat", "Temat", FormFieldType.TEXT, true),
            FormField("uczestnicy", "Uczestnicy", FormFieldType.MULTILINE, false),
            FormField("ustalenia", "Ustalenia", FormFieldType.MULTILINE, true),
            FormField("dzialania", "Dalsze działania", FormFieldType.MULTILINE, false)
        )),
        FormTemplate("builtin_notatka", "Notatka", "Krótki dokument do zachowania lub udostępnienia.", listOf(
            FormField("temat", "Temat", FormFieldType.TEXT, true),
            FormField("data", "Data", FormFieldType.DATE, false),
            FormField("tresc", "Treść", FormFieldType.MULTILINE, true),
            FormField("dzialania", "Dalsze działania", FormFieldType.MULTILINE, false)
        )),
        FormTemplate("builtin_oferta", "Oferta", "Zakres, cena i warunki oferty.", listOf(
            FormField("adresat", "Adresat", FormFieldType.TEXT, true),
            FormField("data", "Data", FormFieldType.DATE, true),
            FormField("zakres", "Zakres oferty", FormFieldType.MULTILINE, true),
            FormField("kwota", "Kwota", FormFieldType.NUMBER, true),
            FormField("waluta", "Waluta (np. PLN)", FormFieldType.TEXT, true),
            FormField("warunki", "Warunki i uwagi", FormFieldType.MULTILINE, false)
        ))
    )
}

internal object FormStudioCodec {
    fun encode(state: FormStudioState): ByteArray = JSONObject().put("v", 1)
        .put("templates", JSONArray().apply { state.templates.forEach { put(templateJson(it)) } })
        .put("drafts", JSONArray().apply {
            state.drafts.forEach { draft ->
                put(JSONObject().put("id", draft.id).put("name", draft.name).put("form", templateJson(draft.form))
                    .put("values", JSONObject().apply { draft.values.forEach { (k, v) -> put(k, v) } }).put("touchedAt", draft.touchedAt))
            }
        }).toString().encodeToByteArray().also { require(it.size <= FORM_STUDIO_BYTES) { "Brak miejsca w lokalnym studio. Usuń niepotrzebny szkic." } }

    fun decode(data: ByteArray): FormStudioState {
        require(data.size in 1..FORM_STUDIO_BYTES)
        val raw = JSONObject(data.decodeToString(throwOnInvalidSequence = true))
        require(raw.getInt("v") == 1) { "Nieznana wersja studia formularzy." }
        val templates = raw.getJSONArray("templates").mapBound(FORM_MAX_TEMPLATES) { parseTemplate(it) }
        val drafts = raw.getJSONArray("drafts").mapBound(FORM_MAX_DRAFTS) { record ->
            val form = parseTemplate(record.getJSONObject("form"))
            val values = record.getJSONObject("values")
            require(values.length() <= FORM_MAX_FIELDS)
            FormDraft(record.getString("id"), record.getString("name"), form,
                values.keys().asSequence().associateWith { key -> values.getString(key) }, record.getLong("touchedAt")
            ).also { check(FormStudioLogic.draftShapeError(it) == null) { "Uszkodzony szkic formularza." } }
        }
        require(templates.distinctBy { it.id }.size == templates.size && drafts.distinctBy { it.id }.size == drafts.size)
        return FormStudioState(templates, drafts)
    }

    private fun templateJson(form: FormTemplate) = JSONObject().put("id", form.id).put("title", form.title).put("subtitle", form.subtitle)
        .put("fields", JSONArray().apply { form.fields.forEach {
            put(JSONObject().put("id", it.id).put("label", it.label).put("type", it.type.name).put("required", it.required))
        } })

    private fun parseTemplate(record: JSONObject) = FormTemplate(
        record.getString("id"), record.getString("title"), record.getString("subtitle"),
        record.getJSONArray("fields").mapBound(FORM_MAX_FIELDS) { field ->
            FormField(field.getString("id"), field.getString("label"), FormFieldType.valueOf(field.getString("type")), field.getBoolean("required"))
        }
    ).also { check(FormStudioLogic.templateError(it) == null) { "Uszkodzony szablon formularza." } }

    private fun <T> JSONArray.mapBound(max: Int, block: (JSONObject) -> T): List<T> {
        require(length() <= max)
        return (0 until length()).map { block(getJSONObject(it)) }
    }
}

internal fun validateFormStudioBackup(bytes: ByteArray) { FormStudioCodec.decode(bytes) }
