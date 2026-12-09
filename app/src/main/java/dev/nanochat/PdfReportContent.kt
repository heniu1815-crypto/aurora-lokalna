package dev.nanochat

/** Explicit text and a formatted report are different export contracts. */
internal data class PdfReportContent(val text: String, val headings: List<Heading>) {
    data class Heading(val start: Int, val end: Int, val level: Int)

    companion object {
        private val heading = Regex("""^(#{1,6})[ \t]+(\S.*)$""")
        private val emphasis = Regex("""\*\*([^*\r\n]+)\*\*""")
        private val bullet = Regex("""^[-*][ \t]+""")
        private val fence = Regex("""^[ \t]*(\x60{3,}|~{3,}).*$""")

        fun prepare(source: String, literal: Boolean): PdfReportContent {
            if (literal) return PdfReportContent(source.ifBlank { " " }, emptyList())
            val sections = mutableListOf<Heading>()
            val body = StringBuilder()
            var fenceMarker: String? = null
            var lines = 0
            source.lineSequence().forEach { line ->
                if (lines++ > 0) body.append('\n')
                val marker = fence.matchEntire(line)?.groupValues?.get(1)
                val open = fenceMarker
                if (open != null) {
                    if (marker != null && marker.length >= open.length && marker.first() == open.first() &&
                        line.trim() == marker) fenceMarker = null
                    body.append(line)
                } else if (marker != null) {
                    fenceMarker = marker
                    body.append(line)
                } else {
                    val m = heading.matchEntire(line)
                    val content = m?.groupValues?.get(2) ?: bullet.replaceFirst(line, "• ")
                    val start = body.length
                    body.append(emphasis.replace(content) { it.groupValues[1] })
                    if (m != null && body.length > start) sections.add(Heading(start, body.length, m.groupValues[1].length))
                }
            }
            return PdfReportContent(body.toString().ifBlank { " " }, sections)
        }
    }
}
