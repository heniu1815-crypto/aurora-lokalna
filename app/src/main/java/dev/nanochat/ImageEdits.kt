package dev.nanochat

enum class CaptionColor(val label: String, val argb: Int) {
    WHITE("Biały", -1), BLACK("Czarny", 0xff161616.toInt()),
    YELLOW("Żółty", 0xffffdf54.toInt()), RED("Czerwony", 0xffff5252.toInt()),
    BLUE("Niebieski", 0xff65c4ff.toInt())
}
enum class CaptionFont(val label: String, val family: String) {
    BOLD("Gruby", "sans-serif"), SERIF("Szeryfowy", "serif"), MONO("Mono", "monospace")
}
data class ImageCaption(
    val text: String = "",
    val x: Float = .5f,
    val y: Float = .86f,
    val size: Float = .09f,
    val color: CaptionColor = CaptionColor.WHITE,
    val font: CaptionFont = CaptionFont.BOLD,
    val background: Boolean = true,
)
enum class ImageFormat(val label: String, val width: Int, val height: Int) {
    ORIGINAL("Rozmiar oryginału", 0, 0), SQUARE("Kwadrat 1:1", 1080, 1080),
    YOUTUBE("YouTube 16:9", 1280, 720), VERTICAL("Pion 9:16", 1080, 1920)
}

internal data class ImageGeometry(
    val width: Int, val height: Int, val scale: Float, val translateX: Float, val translateY: Float
) {
    companion object {
        fun calculate(sourceWidth: Int, sourceHeight: Int, edit: ImageEdit, maxEdge: Int? = null): ImageGeometry {
            val w0 = if (edit.turns % 2 == 1) sourceHeight else sourceWidth
            val h0 = if (edit.turns % 2 == 1) sourceWidth else sourceHeight
            val outW = if (edit.format == ImageFormat.ORIGINAL) w0 else edit.format.width
            val outH = if (edit.format == ImageFormat.ORIGINAL) h0 else edit.format.height
            val reduction = maxEdge?.let { minOf(1f, it.toFloat() / maxOf(outW, outH)) } ?: 1f
            val w = Math.round(outW * reduction).coerceAtLeast(16)
            val h = Math.round(outH * reduction).coerceAtLeast(16)
            val scale = maxOf(w.toFloat() / w0, h.toFloat() / h0) * edit.zoom
            return ImageGeometry(w, h, scale,
                w / 2f + (.5f - edit.panX) * (w0 * scale - w).coerceAtLeast(0f),
                h / 2f + (.5f - edit.panY) * (h0 * scale - h).coerceAtLeast(0f))
        }
    }
}

data class ImageEdit(
    val turns: Int = 0,
    val mirror: Boolean = false,
    val zoom: Float = 1f,
    val panX: Float = .5f,
    val panY: Float = .5f,
    val brightness: Float = 0f,
    val contrast: Float = 1f,
    val saturation: Float = 1f,
    val captions: List<ImageCaption> = emptyList(),
    val format: ImageFormat = ImageFormat.ORIGINAL,
) {
    fun valid(): ImageEdit = copy(
        turns = Math.floorMod(turns, 4), zoom = zoom.checked(1f, 3f),
        panX = panX.checked(0f, 1f), panY = panY.checked(0f, 1f),
        brightness = brightness.checked(-.4f, .4f), contrast = contrast.checked(.5f, 1.65f),
        saturation = saturation.checked(0f, 2f),
        captions = captions.take(5).map {
            it.copy(text = it.text.take(240), size = it.size.checked(.035f, .20f),
                x = it.x.checked(0f, 1f), y = it.y.checked(0f, 1f))
        }
    )
    private fun Float.checked(low: Float, high: Float): Float =
        if (isFinite()) coerceIn(low, high) else (low + high) / 2f
}

internal object CaptionRequest {
    private val slash = Regex("""(?iu)^/napis(?=\s|$)\s*""")
    private val command = Regex("""(?iu)^\s*(?:(?:auroro|aurora)[,!]?\s+)?(?:(?:proszę|prosze),?\s+)?(?:dodaj|nałóż|nalóz|naloz|wstaw|umieść|umiesc|osadź|osadz)\s+(?:mi\s+)?(?:(?:na\s+(?:tym\s+)?(?:zdjęciu|zdjeciu|obrazie|obrazku|grafice)\s+)?)(?:napis|tekst)\b""")
    private val quotes = Regex("""(?s)„(.*?)”|«(.*?)»|"(.*?)" """.trimEnd())
    fun parse(input: String): ImageCaption? {
        val t = input.trim()
        slash.find(t)?.let { return ImageCaption(text = t.substring(it.range.last + 1).trim()) }
        val front = command.find(t) ?: return null
        val rest = t.substring(front.range.last + 1).trim()
        val quote = quotes.find(rest)
        val text = quote?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }?.takeIf { it.isNotBlank() }
            ?: return ImageCaption()
        val placement = (rest.substring(0, quote.range.first) + " " + rest.substring(quote.range.last + 1)).lowercase(java.util.Locale.ROOT)
        val x = when {
            Regex("lew|lewo").containsMatchIn(placement) -> .26f
            Regex("praw").containsMatchIn(placement) -> .74f
            else -> .5f
        }
        val y = when {
            Regex("gór|gor").containsMatchIn(placement) -> .14f
            Regex("środk|srodk|centrum").containsMatchIn(placement) -> .5f
            else -> .86f
        }
        val color = when {
            Regex("czarn").containsMatchIn(placement) -> CaptionColor.BLACK
            Regex("żół|zol|zół").containsMatchIn(placement) -> CaptionColor.YELLOW
            Regex("czerwon").containsMatchIn(placement) -> CaptionColor.RED
            Regex("niebiesk").containsMatchIn(placement) -> CaptionColor.BLUE
            else -> CaptionColor.WHITE
        }
        return ImageCaption(text = text, x = x, y = y, color = color)
    }
}
