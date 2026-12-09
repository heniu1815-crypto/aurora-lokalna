package dev.nanochat

/**
 * Small Markdown renderer for local, inert artifacts. Only these routines emit
 * markup: user/model bytes are never interpreted as HTML/CSS/attributes/URLs.
 */
object ArtifactRenderer {
    const val MAX_INPUT_BYTES = 128 * 1024
    const val MAX_HTML_BYTES = 2 * 1024 * 1024
    internal const val POLICY = "default-src 'none'; script-src 'none'; style-src 'unsafe-inline'; " +
        "img-src 'none'; font-src 'none'; object-src 'none'; frame-src 'none'; connect-src 'none'; " +
        "media-src 'none'; worker-src 'none'; base-uri 'none'; form-action 'none'"
    private const val CSP = "<meta http-equiv=\"Content-Security-Policy\" content=\"$POLICY\">"

    private val heading = Regex("""^(#{1,6})[ \t]+(.+)$""")
    private val fence = Regex("""^( {0,3})(`{3,}|~{3,})\s*([^ ~`\t]*)\s*$""")
    private val bullet = Regex("""^ {0,3}(?:([-+*])|(\d{1,9})[.)])[ \t]+(.*)$""")
    private val rule = Regex("""^(?:(?:-[ \t]*){3,}|(?:\*[ \t]*){3,}|(?:_[ \t]*){3,})$""")
    private val specCell = Regex(""":?-{3,}:?""")
    private val quote = Regex("""^ {0,3}> ?(.*)$""")
    // Left-to-right tokenization; plain text, links, images and raw HTML are escaped.
    private val inline = Regex("""`([^`\r\n]{1,2048})`|\*\*([^*\r\n]{1,2048})\*\*|__([^_\r\n]{1,2048})__|(?<!\*)\*([^*\r\n]{1,2048})\*(?!\*)""")

    fun renderDocument(markdown: String): String {
        val title = markdown.lineSequence().firstOrNull { it.trimStart().startsWith("# ") }
            ?.trim()?.removePrefix("# ") ?: "Artefakt Aurory"
        return render(markdown, title)
    }

    fun render(markdown: String, title: String = "Artefakt Aurory"): String {
        require(markdown.isNotBlank()) { "Podaj treść artefaktu." }
        require(markdown.length <= MAX_INPUT_BYTES && markdown.toByteArray().size <= MAX_INPUT_BYTES) {
            "Artefakt może zawierać do 128 KiB Markdown."
        }
        val cleanTitle = title.filterNot(Char::isISOControl).trim().take(100).ifBlank { "Artefakt Aurory" }
        val lines = markdown.replace("\r\n", "\n").replace('\r', '\n').lines()
        val out = StringBuilder(markdown.length + CSS.length + 256)
        out.append("<!doctype html><html lang=\"pl\"><head><meta charset=\"utf-8\">")
            .append(CSP).append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
            .append("<meta name=\"color-scheme\" content=\"light dark\"><title>")
            .appendEscaped(cleanTitle).append("</title><style>").append(CSS)
            .append("</style></head><body><main><article>")

        fun marker(i: Int) = lines.getOrNull(i)?.let(fence::matchEntire)
        fun table(i: Int): Pair<List<String>, List<String>>? {
            val headings = tableCells(lines.getOrNull(i) ?: return null) ?: return null
            val specs = tableCells(lines.getOrNull(i + 1) ?: return null) ?: return null
            if (headings.size != specs.size || specs.any { !specCell.matches(it) }) return null
            return headings to specs
        }
        fun isBlock(i: Int): Boolean {
            val line = lines[i]
            return line.isBlank() || marker(i) != null || heading.matches(line) ||
                rule.matches(line.trim()) || bullet.matches(line) || quote.matches(line) || table(i) != null
        }
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (line.isBlank()) { i++; continue }
            val opening = marker(i)
            val h = heading.matchEntire(line)
            val list = bullet.matchEntire(line)
            val headers = if ('|' in line) table(i) else null
            when {
                opening != null -> {
                    val delim = opening.groupValues[2]
                    out.append("<pre><code>")
                    i++
                    var first = true
                    while (i < lines.size) {
                        val closing = marker(i)
                        if (closing != null && closing.groupValues[3].isEmpty() &&
                            closing.groupValues[2].first() == delim.first() && closing.groupValues[2].length >= delim.length) {
                            i++; break
                        }
                        if (!first) out.append('\n')
                        out.appendEscaped(lines[i++])
                        first = false
                    }
                    out.append("</code></pre>\n")
                }
                h != null -> {
                    val level = h.groupValues[1].length
                    out.append("<h$level>").appendInline(h.groupValues[2].replace(Regex("""\s+#+\s*$"""), ""))
                        .append("</h$level>\n")
                    i++
                }
                rule.matches(line.trim()) -> { out.append("<hr>\n"); i++ }
                headers != null -> {
                    out.append("<div class=\"table-scroll\" role=\"region\" aria-label=\"Tabela\" tabindex=\"0\"><table><thead><tr>")
                    headers.first.forEachIndexed { column, text ->
                        out.append("<th scope=\"col\"").alignment(headers.second[column]).append('>')
                            .appendInline(text).append("</th>")
                    }
                    out.append("</tr></thead><tbody>")
                    i += 2
                    while (i < lines.size) {
                        val cells = tableCells(lines[i]) ?: break
                        if (cells.size != headers.first.size) break
                        out.append("<tr>")
                        cells.forEachIndexed { column, text ->
                            out.append("<td").alignment(headers.second[column]).append('>')
                                .appendInline(text).append("</td>")
                        }
                        out.append("</tr>\n")
                        i++
                    }
                    out.append("</tbody></table></div>\n")
                }
                list != null -> {
                    val start = list.groupValues[2].toIntOrNull()
                    val ordered = start != null
                    val tag = if (ordered) "ol" else "ul"
                    out.append("<$tag")
                    if (start != null && start != 1) out.append(" start=\"").append(start).append('"')
                    out.append('>')
                    while (i < lines.size) {
                        val item = bullet.matchEntire(lines[i]) ?: break
                        if (item.groupValues[2].isNotEmpty() != ordered || rule.matches(lines[i].trim())) break
                        out.append("<li>").appendInline(item.groupValues[3]).append("</li>\n")
                        i++
                    }
                    out.append("</$tag>\n")
                }
                quote.matches(line) -> {
                    out.append("<blockquote><p>")
                    var first = true
                    while (i < lines.size) {
                        val q = quote.matchEntire(lines[i]) ?: break
                        if (!first) out.append("<br>")
                        out.appendInline(q.groupValues[1])
                        first = false
                        i++
                    }
                    out.append("</p></blockquote>\n")
                }
                else -> {
                    out.append("<p>").appendInline(line.trimStart())
                    i++
                    while (i < lines.size && !isBlock(i)) {
                        out.append(if (lines[i - 1].endsWith("  ")) "<br>" else " ")
                            .appendInline(lines[i].trimStart())
                        i++
                    }
                    out.append("</p>\n")
                }
            }
        }
        val html = out.append("</article></main></body></html>").toString()
        require(html.length <= MAX_HTML_BYTES && html.toByteArray().size <= MAX_HTML_BYTES) { "Podgląd jest za duży." }
        return html
    }

    private fun tableCells(line: String): List<String>? {
        if ('|' !in line || line.isBlank()) return null
        val s = line.trim()
        val cells = mutableListOf<String>()
        val cell = StringBuilder()
        val first = if (s.startsWith('|')) 1 else 0
        var sawSeparator = false
        var i = first
        while (i < s.length) {
            when {
                s[i] == '\\' && s.getOrNull(i + 1) == '|' -> { cell.append('|'); i += 2 }
                s[i] == '|' -> {
                    cells.add(cell.toString().trim())
                    if (cells.size > 24) return null
                    sawSeparator = true
                    cell.clear()
                    i++
                }
                else -> cell.append(s[i++])
            }
        }
        if (cell.isNotEmpty() || !s.endsWith('|')) cells.add(cell.toString().trim())
        return cells.takeIf { sawSeparator && it.size in 2..24 }
    }

    private fun StringBuilder.alignment(spec: String): StringBuilder =
        when {
            spec.startsWith(':') && spec.endsWith(':') -> append(" class=\"center\"")
            spec.endsWith(':') -> append(" class=\"right\"")
            else -> this
        }

    private fun StringBuilder.appendInline(text: String): StringBuilder {
        var offset = 0
        for (match in inline.findAll(text)) {
            appendEscaped(text.substring(offset, match.range.first))
            val groups = match.groupValues
            val index = (1..4).first { groups[it].isNotEmpty() }
            val tag = if (index == 1) "code" else if (index < 4) "strong" else "em"
            append("<$tag>").appendEscaped(groups[index]).append("</$tag>")
            offset = match.range.last + 1
        }
        return appendEscaped(text.substring(offset))
    }

    private fun StringBuilder.appendEscaped(text: String): StringBuilder {
        for (char in text) when (char) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&#39;")
            '\t', '\n' -> append(char)
            else -> if (!char.isISOControl()) append(char)
        }
        return this
    }

    private val CSS = """
        :root{color-scheme:light dark;--paper:#f9f8f3;--ink:#20241f;--muted:#535a53;--line:#d5d9cd;--wash:#efefe8;--accent:#245746}
        @media(prefers-color-scheme:dark){:root{--paper:#181c18;--ink:#ecede5;--muted:#b7beb3;--line:#465047;--wash:#262d27;--accent:#a9dabf}}
        *{box-sizing:border-box}
        body{margin:0;background:var(--paper);color:var(--ink);font:1rem/1.65 system-ui,-apple-system,sans-serif;overflow-wrap:anywhere}
        main{max-width:48rem;margin:auto;padding:clamp(1rem,5vw,3rem)}
        h1,h2,h3,h4,h5,h6{line-height:1.26;letter-spacing:-.02em;margin:1.4em 0 .45em}
        h1{font-size:clamp(1.7rem,6vw,2.4rem)}h2{font-size:1.5rem}h3{font-size:1.22rem}
        article>:first-child{margin-top:0}p,ul,ol{margin:.75rem 0 1rem}li+li{margin-top:.25em}
        hr{border:0;border-bottom:1px solid var(--line);margin:1.4rem 0}
        blockquote{margin:1rem 0;padding:.1rem .7rem .1rem 1rem;border-inline-start:3px solid var(--accent);color:var(--muted)}
        code{background:var(--wash);padding:.12em .3em;border-radius:4px;font-family:ui-monospace,monospace;font-size:.88em}
        pre{overflow:auto;background:var(--wash);padding:1rem;border:1px solid var(--line);border-radius:8px;line-height:1.5}
        pre code{padding:0;overflow-wrap:normal;word-break:normal}
        .table-scroll{overflow:auto;border:1px solid var(--line);border-radius:8px;margin:1.2rem 0}
        table{width:100%;border-collapse:collapse;font-size:.94rem}th,td{text-align:start;padding:.55rem .7rem}
        th{background:var(--wash)}tr+tr td,tbody td{border-block-start:1px solid var(--line)}
        thead+tbody tr+tr td{border-block-start:1px solid var(--line)}
        .right{text-align:right}.center{text-align:center}:focus-visible{outline:2px solid var(--accent);outline-offset:-2px}
        @media print{:root{color-scheme:light;--paper:#fff;--ink:#181c18;--muted:#454a45;--wash:#f3f4f1;--line:#ccd2c9;--accent:#245746}main{max-width:none;padding:.25in}pre,.table-scroll{overflow:visible}}
    """.trimIndent()
}
