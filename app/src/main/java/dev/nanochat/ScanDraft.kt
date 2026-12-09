package dev.nanochat

internal enum class ScanFinish(val label: String) {
    ORIGINAL("Kolor"), GRAY("Szarość"), DOCUMENT("Wzmocnij tekst")
}

internal data class ScanPage(
    val id: String,
    val turns: Int = 0,
    val finish: ScanFinish = ScanFinish.ORIGINAL,
) {
    fun serialize(): String = "$id:$turns:${finish.name}"

    companion object {
        const val MAX_PAGES = 12
        val ID = Regex("[a-f0-9]{32}")
        fun parse(value: String): ScanPage? {
            val (id, turns, finish) = value.split(':').takeIf { it.size == 3 } ?: return null
            val count = turns.toIntOrNull()?.takeIf { it in 0..3 } ?: return null
            val appearance = ScanFinish.entries.singleOrNull { it.name == finish } ?: return null
            return if (ID.matches(id)) ScanPage(id, count, appearance) else null
        }
    }
}

internal fun List<ScanPage>.moveScanPage(index: Int, move: Int): List<ScanPage> {
    val to = index + move
    if (index !in indices || to !in indices) return this
    return toMutableList().apply { add(to, removeAt(index)) }
}

internal data class ScanBox(val left: Float, val top: Float, val right: Float, val bottom: Float)

internal fun fitScanPage(width: Int, height: Int, pageWidth: Int, pageHeight: Int, padding: Int = 14): ScanBox {
    require(width > 0 && height > 0 && padding >= 0 && pageWidth > 2 * padding && pageHeight > 2 * padding)
    val ratio = minOf((pageWidth - 2 * padding).toFloat() / width, (pageHeight - 2 * padding).toFloat() / height)
    val halfWidth = width * ratio / 2f
    val halfHeight = height * ratio / 2f
    return ScanBox(pageWidth / 2f - halfWidth, pageHeight / 2f - halfHeight, pageWidth / 2f + halfWidth, pageHeight / 2f + halfHeight)
}

internal fun normalizedScanText(text: String): String = buildString {
    var previousWasSpace = false
    for (char in text) {
        if (char == '\u0000' || (char.isISOControl() && char != '\n' && char != '\t')) continue
        if (char.isWhitespace() && char != '\n') {
            if (!previousWasSpace) append(' ')
            previousWasSpace = true
        } else {
            append(char)
            previousWasSpace = false
        }
    }
}.trim()
