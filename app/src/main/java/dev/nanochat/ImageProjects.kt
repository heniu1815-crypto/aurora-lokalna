package dev.nanochat

import org.json.JSONArray
import org.json.JSONObject

/**
 * A versioned layer stack. Generated / imported source PNG is not modified.
 * Every export points straight to the original and carries its own timeline.
 */
data class ImageProject(
    val source: String,
    val history: List<ImageEdit> = listOf(ImageEdit()),
    val cursor: Int = 0,
) {
    val spec: ImageEdit get() = history[cursor]
    val canUndo: Boolean get() = cursor > 0
    val canRedo: Boolean get() = cursor < history.lastIndex

    fun undo() = if (canUndo) copy(cursor = cursor - 1) else this
    fun redo() = if (canRedo) copy(cursor = cursor + 1) else this
    fun edit(edited: ImageEdit): ImageProject {
        val valid = edited.valid()
        if (valid == spec) return this
        val updated = (history.take(cursor + 1) + valid).takeLast(MAX_HISTORY)
        return copy(history = updated, cursor = updated.lastIndex)
    }

    companion object {
        internal const val MAX_HISTORY = 24
        fun start(source: String) = ImageProject(source)
    }
}

internal object ImageProjectJson {
    fun encode(project: ImageProject) = JSONObject()
        .put("version", 1).put("source", project.source).put("cursor", project.cursor)
        .put("history", JSONArray().apply {
            for (edit in project.history) put(JSONObject()
                .put("turns", edit.turns).put("mirror", edit.mirror).put("zoom", edit.zoom.toDouble())
                .put("panX", edit.panX.toDouble()).put("panY", edit.panY.toDouble())
                .put("brightness", edit.brightness.toDouble()).put("contrast", edit.contrast.toDouble())
                .put("saturation", edit.saturation.toDouble()).put("format", edit.format.name)
                .put("captions", JSONArray().apply {
                    for (cap in edit.captions) put(JSONObject()
                        .put("text", cap.text).put("x", cap.x.toDouble()).put("y", cap.y.toDouble())
                        .put("size", cap.size.toDouble()).put("color", cap.color.name)
                        .put("font", cap.font.name).put("background", cap.background))
                }))
        }).toString()

    fun decode(raw: String): ImageProject {
        val data = JSONObject(raw)
        require(data.getInt("version") == 1) { "Nieznana wersja projektu obrazu." }
        val revisions = data.getJSONArray("history")
        val cursor = data.getInt("cursor")
        require(revisions.length() in 1..ImageProject.MAX_HISTORY && cursor in 0 until revisions.length())
        val history = List(revisions.length()) { index ->
            val item = revisions.getJSONObject(index)
            val captions = item.getJSONArray("captions")
            require(captions.length() <= 5)
            ImageEdit(
                turns = item.getInt("turns"), mirror = item.getBoolean("mirror"),
                zoom = item.getDouble("zoom").toFloat(), panX = item.getDouble("panX").toFloat(),
                panY = item.getDouble("panY").toFloat(), brightness = item.getDouble("brightness").toFloat(),
                contrast = item.getDouble("contrast").toFloat(), saturation = item.getDouble("saturation").toFloat(),
                format = ImageFormat.valueOf(item.getString("format")),
                captions = List(captions.length()) { i ->
                    val cap = captions.getJSONObject(i)
                    ImageCaption(text = cap.getString("text"), x = cap.getDouble("x").toFloat(),
                        y = cap.getDouble("y").toFloat(), size = cap.getDouble("size").toFloat(),
                        color = CaptionColor.valueOf(cap.getString("color")), font = CaptionFont.valueOf(cap.getString("font")),
                        background = cap.getBoolean("background"))
                }
            ).valid()
        }
        return ImageProject(data.getString("source"), history, cursor)
    }
}

/** Typed chat edits operate on editable layers, not a resampled/exported bitmap. */
internal data class CaptionProjectCommand(
    val layer: Int?,
    private val moveX: Float?,
    private val moveY: Float?,
    private val sizeFactor: Float?,
    private val undoEdit: Boolean = false,
    private val redoEdit: Boolean = false,
    private val format: ImageFormat? = null,
) {
    fun applyTo(project: ImageProject): ImageProject {
        if (undoEdit) {
            require(project.canUndo) { "Brak zmiany obrazu do cofnięcia." }
            return project.undo()
        }
        if (redoEdit) {
            require(project.canRedo) { "Brak zmiany obrazu do ponowienia." }
            return project.redo()
        }
        val state = project.spec
        format?.let { return project.edit(state.copy(format = it)) }
        val layerIndex = layer?.minus(1) ?: state.captions.lastIndex
        val current = state.captions.getOrNull(layerIndex) ?: error(
            "Nie ma tej edytowalnej warstwy napisu. Najpierw dodaj napis w edytorze."
        )
        return project.edit(state.copy(captions = state.captions.toMutableList().apply {
            this[layerIndex] = current.copy(
                x = moveX?.let { current.x + it } ?: current.x,
                y = moveY?.let { current.y + it } ?: current.y,
                size = sizeFactor?.let { current.size * it } ?: current.size,
            )
        }))
    }

    companion object {
        private fun normalized(s: String) = java.text.Normalizer.normalize(s.lowercase(java.util.Locale.ROOT), java.text.Normalizer.Form.NFD)
            .replace("ł", "l").replace(Regex("\\p{M}"), "").trim()
        private val request = Regex("""^(?:auroro[,!]?\s+)?(?:prosze[,]?\s+)?(?:przesun|podnies|opusc|zmniejsz|powieksz)\s+(?:mi\s+)?(?:napis|tytul|tekst)\b""")

        fun parse(input: String): CaptionProjectCommand? {
            val value = normalized(input)
            if (value.matches(Regex("""^(?:/cofnij-obraz|cofnij (?:ostatnia )?edycje obrazu)[.!]?$"""))) {
                return CaptionProjectCommand(null, null, null, null, undoEdit = true)
            }
            if (value.matches(Regex("""^(?:/ponow-obraz|ponow (?:ostatnia )?edycje obrazu)[.!]?$"""))) {
                return CaptionProjectCommand(null, null, null, null, redoEdit = true)
            }
            val output = Regex("""^(?:/format-obrazu|(?:ustaw|zmien) format obrazu(?: na)?|eksportuj obraz jako)\s+(oryginal|youtube(?: 16:9)?|16:9|kwadrat(?: 1:1)?|1:1|pion(?: 9:16)?|9:16)[.!]?$""").matchEntire(value)
            if (output != null) {
                val format = when {
                    output.groupValues[1] == "oryginal" -> ImageFormat.ORIGINAL
                    output.groupValues[1].startsWith("youtube") || output.groupValues[1] == "16:9" -> ImageFormat.YOUTUBE
                    output.groupValues[1].startsWith("kwadrat") || output.groupValues[1] == "1:1" -> ImageFormat.SQUARE
                    else -> ImageFormat.VERTICAL
                }
                return CaptionProjectCommand(null, null, null, null, format = format)
            }
            val front = request.find(value) ?: return null
            val rest = value.substring(front.range.last + 1)
            val layer = Regex("""^\s+(?:nr\.?\s+)?(\d{1,2})\b""").find(rest)?.groupValues?.get(1)?.toIntOrNull()
            val x: Float? = when {
                Regex("""\b(?:w lewo|na lewo|bardziej w lewo)\b""").containsMatchIn(rest) -> -.12f
                Regex("""\b(?:w prawo|na prawo|bardziej w prawo)\b""").containsMatchIn(rest) -> .12f
                else -> null
            }
            val y: Float? = when {
                front.value.contains("podnies") || Regex("""\b(?:wyzej|w gore|do gory)\b""").containsMatchIn(rest) -> -.12f
                front.value.contains("opusc") || Regex("""\b(?:nizej|w dol|do dolu)\b""").containsMatchIn(rest) -> .12f
                else -> null
            }
            val factor: Float? = when {
                Regex("""\bzmniejsz\b""").containsMatchIn(value) -> .8f
                Regex("""\bpowieksz\b""").containsMatchIn(value) -> 1.25f
                else -> null
            }
            return if (x != null || y != null || factor != null) CaptionProjectCommand(layer, x, y, factor) else null
        }
    }
}
