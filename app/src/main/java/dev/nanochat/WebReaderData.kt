package dev.nanochat

import java.net.URI
import java.text.Normalizer
import java.util.Locale

internal data class ReaderArticle(val url: String, val title: String, val paragraphs: List<String>, val clipped: Boolean) {
    val text: String get() = paragraphs.joinToString("\n\n")
}
internal data class ReaderMatch(val article: ReaderArticle, val snippets: List<String>)
internal data class ReaderDifference(val first: String, val second: String, val firstSnippet: String, val secondSnippet: String)
internal data class ReaderComparison(val query: String, val matches: List<ReaderMatch>, val differences: List<ReaderDifference>) {
    fun notes(markdown: Boolean): String = buildString {
        val heading = if (markdown) "## " else ""
        fun literal(value: String): String = if (markdown) buildString {
            for (c in value) when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '\\', '`', '*', '_', '[', ']', '{', '}', '|' -> append('\\').append(c)
                else -> append(c)
            }
        } else value
        append(if (markdown) "# " else "").appendLine("Porównanie źródeł")
        if (query.isNotBlank()) appendLine("Fraza: " + literal(query))
        appendLine("Cytaty z publicznego tekstu stron. To nie jest weryfikacja prawdziwości publikacji.")
        for (result in matches) {
            appendLine()
            append(heading).appendLine(literal(result.article.title))
            appendLine(if (markdown) "<${result.article.url}>" else result.article.url)
            if (result.snippets.isEmpty()) appendLine("Nie znaleziono fragmentu pasującego do frazy.")
            for (snippet in result.snippets) appendLine(if (markdown) "> " + literal(snippet) else "„$snippet”")
            if (result.article.clipped) appendLine("Analiza obejmuje początek dostępnego tekstu.")
        }
        if (differences.isNotEmpty()) {
            appendLine().append(heading).appendLine("Różne liczby w podobnie sformułowanych fragmentach")
            for (signal in differences) {
                appendLine("„${literal(signal.first)}” / „${literal(signal.second)}”. Sprawdź datę, jednostkę i kontekst.")
                appendLine("„${literal(signal.firstSnippet)}”")
                appendLine("„${literal(signal.secondSnippet)}”")
            }
        }
    }
}

internal object WebReaderRules {
    private const val MAX_PARAGRAPHS = 170
    private const val MAX_TEXT = 27_000
    private const val MAX_TAG = 6_000
    private data class Frame(val name: String, val rank: Int, val hidden: Boolean)
    private data class Chunk(val rank: Int, val text: String)
    private data class Token(val name: String, val closing: Boolean, val attrs: String)
    private val spaces = Regex("[\\p{Z}\\s]+")
    private val chars = Regex("[\\p{L}\\p{N}]+")
    private val accents = Regex("\\p{M}+")
    private val titleTag = Regex("""(?is)<title(?:\s[^>]{0,800})?>\s*([^<]{1,450})</title\s*>""")
    private val notFree = Regex("""(?i)["']isAccessibleForFree["']\s*:\s*["']?false\b""")
    private val restricted = Regex("""(?i)(?:^|[\s_-])(?:metered-content|article-paywall|premium-paywall|paywall-content|paywall-locked|paid-content|piano-paywall)(?:$|[\s_-])""")
    private val blockedContent = Regex("""(?i)(?:^|[\s_-])(?:navigation|cookie|cookiebanner|advert|advertisement|sponsor|sidebar|related|comments|newsletter|noscript|social|share|modal|popover|recommendations|breadcrumb|ads?|pagination|paywall|login|register|gdpr|consent)(?:$|[\s_-])""")
    private val tagName = Regex("""^/?([a-zA-Z][a-zA-Z0-9:-]{0,40})(?=\s|/|$)""")
    private val attributes = Regex("""(?i)\b([a-z][a-z0-9_-]*)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'>]+))""")
    private val hiddenStyle = Regex("""(?i)(?:^|;)\s*(?:display\s*:\s*none|visibility\s*:\s*hidden)\b""")
    private val hiddenAttr = Regex("""(?i)(?:^|\s)hidden(?:\s|=|/|$)""")
    private val entity = Regex("""&(#x[0-9a-f]{1,8}|#\d{1,8}|[a-z][a-z0-9]{1,20});""", RegexOption.IGNORE_CASE)
    private val raw = setOf("script", "style", "textarea", "template", "svg", "math", "iframe", "object", "noscript", "title")
    private val hidden = setOf("head", "nav", "footer", "aside", "form", "menu", "details", "input", "select", "button", "base", "meta", "link", "dialog")
    private val void = setOf("area","base","br","col","embed","hr","img","input","link","meta","param","source","track","wbr")
    private val blocks = setOf("article","main","h1","h2","h3","h4","section","div","p","li","table","tr","blockquote","pre","dd","dt","figcaption","br","hr")
    private val named = mapOf(
        "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ",
        "ndash" to "–", "mdash" to "—", "hellip" to "…", "laquo" to "«", "raquo" to "»",
        "ldquo" to "“", "rdquo" to "”", "lsquo" to "‘", "rsquo" to "’", "bdquo" to "„",
        "aogon" to "ą", "cacute" to "ć", "eogon" to "ę", "lstrok" to "ł", "nacute" to "ń",
        "oacute" to "ó", "sacute" to "ś", "zacute" to "ź", "zdot" to "ż", "zdotabove" to "ż",
        "euro" to "€", "pound" to "£", "copy" to "©", "reg" to "®", "bull" to "•",
        "shy" to "", "times" to "×"
    )
    private val boundary = Regex("""(?<=[.!?])\s+(?=[\p{Lu}\p{N}„"“])""")
    private val numbers = Regex("""(?<![\p{L}\p{N}])([+-]?\d+(?:[.,]\d+)?)(?:\s*(%|zł|pln|eur|€|\$|km|mb|gb|kg|mg|ms))?(?![\p{L}\p{N}])""", RegexOption.IGNORE_CASE)
    private val boilerplate = Regex("""(?i)^(?:reklama\b|advertisement\b|czytaj także\s*:?$|zobacz też\s*:?$|materiał partnerski\s*:?$|udostępnij\s*:?$|zapisz się do newslettera\b|related articles\s*:?$|share this\b|skip to content\b)""")

    fun seeds(initial: String): ArrayList<String> = ArrayList(
        initial.lineSequence().map { it.trim().take(2048) }.filter { it.isNotBlank() }.distinct().take(3).toList()
    ).apply { while (size < 3) add("") }

    fun url(rawUrl: String): String {
        val value = rawUrl.trim()
        require(value.length in 9..2048 && value.none { it.isWhitespace() || it.isISOControl() || it in "<>\\\"" }) {
            "Podaj poprawny publiczny adres HTTPS."
        }
        val uri = runCatching { URI(value) }.getOrNull()
        require(uri != null && uri.scheme.equals("https", true) && uri.host != null && uri.userInfo == null &&
            uri.port in listOf(-1, 443)) { "Podaj publiczny adres HTTPS bez danych logowania." }
        return value.substringBefore('#')
    }

    private fun visible(value: String) = spaces.replace(value.filterNot { c ->
        c.isISOControl() && !c.isWhitespace() || c in '\u202A'..'\u202E' || c in '\u2066'..'\u2069'
    }, " ").trim()

    private fun decode(value: String) = entity.replace(value) {
        val entityName = it.groupValues[1]
        if (entityName.startsWith('#')) {
            val number = if (entityName.startsWith("#x", true)) entityName.drop(2).toIntOrNull(16)
            else entityName.drop(1).toIntOrNull()
            if (number != null && Character.isValidCodePoint(number) && number !in 0xD800..0xDFFF &&
                (number >= 32 || number in setOf(9, 10, 13))) String(Character.toChars(number)) else ""
        } else {
            val decoded = named[entityName.lowercase(Locale.ROOT)]
            if (decoded != null && entityName.firstOrNull()?.isUpperCase() == true && decoded.length == 1 && decoded[0].isLetter())
                decoded.uppercase(Locale.ROOT)
            else decoded ?: it.value
        }
    }

    private fun parseTag(value: String): Token? {
        val inside = value.trim()
        val name = tagName.find(inside) ?: return null
        return Token(name.groupValues[1].lowercase(Locale.ROOT), inside.startsWith('/'), inside.drop(name.value.length))
    }

    private fun nextTagEnd(source: String, start: Int): Int {
        var quote: Char? = null
        for (i in start until minOf(start + MAX_TAG, source.length)) {
            val c = source[i]
            if (quote != null) {
                if (quote == c) quote = null
            } else if (c == '\'' || c == '"') quote = c
            else if (c == '>') return i
            else if (c == '<') return -1
        }
        return -1
    }

    fun extract(resolvedUrl: String, mime: String, content: String): ReaderArticle {
        val source = url(resolvedUrl)
        val type = mime.substringBefore(';').trim().lowercase(Locale.ROOT)
        require(type in setOf("text/html", "application/xhtml+xml", "text/plain", "")) {
            "Ten adres nie zwrócił publicznego artykułu HTML ani tekstu."
        }
        val host = URI(source).host
        if (type == "text/plain") {
            val paragraphs = content.lineSequence().map(::visible).filter { it.length >= 15 }.take(MAX_PARAGRAPHS + 1).toList()
            return assemble(source, host, paragraphs, paragraphs.size > MAX_PARAGRAPHS)
        }
        require(!notFree.containsMatchIn(content)) {
            "Strona oznacza treść jako płatną. Czytnik nie omija ograniczeń dostępu."
        }
        val firstTitle = titleTag.find(content)?.groupValues?.get(1)?.let { visible(decode(it)).take(250) }.orEmpty()
        var mainTitle = ""
        val states = mutableListOf<Frame>()
        val chunks = mutableListOf<Chunk>()
        val buffer = StringBuilder()
        var clipped = false
        var paywall = false
        fun frame() = states.lastOrNull()
        fun append(text: String) {
            if (frame()?.hidden == true) return
            val room = 2500 - buffer.length
            if (text.length > room) clipped = true
            if (room > 0) buffer.append(text, 0, minOf(room, text.length))
        }
        fun flush() {
            if (buffer.isEmpty()) return
            val text = visible(decode(buffer.toString()))
            buffer.clear()
            if (text.isNotBlank() && states.any { it.name == "h1" } && mainTitle.isBlank()) {
                mainTitle = text.take(250)
            }
            if (text.length >= 32 && !boilerplate.containsMatchIn(text)) chunks += Chunk(frame()?.rank ?: 0, text)
        }

        var cursor = 0
        while (cursor < content.length && chunks.size < MAX_PARAGRAPHS * 4) {
            val start = content.indexOf('<', cursor)
            if (start < 0) { append(content.substring(cursor)); cursor = content.length; break }
            if (start > cursor) append(content.substring(cursor, start))
            if (content.startsWith("<!--", start)) {
                val end = content.indexOf("-->", start + 4)
                cursor = if (end < 0) content.length else end + 3
                continue
            }
            val end = nextTagEnd(content, start + 1)
            if (end < 0) {
                // A literal less-than in prose is text; bad markup does not authorize anything.
                append("<")
                cursor = start + 1
                continue
            }
            val token = parseTag(content.substring(start + 1, end))
            cursor = end + 1
            if (token == null) continue
            val name = token.name
            if (!token.closing && name in raw) {
                flush()
                val needle = "</$name"
                var closing = content.indexOf(needle, cursor, ignoreCase = true)
                while (closing >= 0 && content.getOrNull(closing + needle.length)?.let { it != '>' && !it.isWhitespace() } == true) {
                    closing = content.indexOf(needle, closing + needle.length, ignoreCase = true)
                }
                val tail = if (closing < 0) -1 else nextTagEnd(content, closing + needle.length)
                cursor = if (tail < 0) content.length else tail + 1
                continue
            }
            if (token.closing) {
                val index = states.indexOfLast { it.name == name }
                if (index >= 0) {
                    if (name in blocks || states.last().hidden != (states.getOrNull(index - 1)?.hidden == true)) flush()
                    while (states.size > index) states.removeAt(states.lastIndex)
                }
                continue
            }
            if (name in setOf("td", "th") && states.any { it.name == "tr" } && buffer.isNotEmpty()) append(" | ")
            val attrs = attributes.findAll(token.attrs).associate { m ->
                m.groupValues[1].lowercase(Locale.ROOT) to m.groupValues.drop(2).firstOrNull(String::isNotEmpty).orEmpty().take(900)
            }
            val marks = listOfNotNull(attrs["class"], attrs["id"], attrs["role"], attrs["aria-label"]).joinToString(" ")
            if (restricted.containsMatchIn(marks)) paywall = true
            val concealed = (frame()?.hidden == true) || name in hidden || blockedContent.containsMatchIn(marks) ||
                attrs["aria-hidden"].equals("true", true) || hiddenStyle.containsMatchIn(attrs["style"].orEmpty()) ||
                hiddenAttr.containsMatchIn(token.attrs)
            if (name in blocks || concealed != (frame()?.hidden == true)) flush()
            if (name == "p" && frame()?.name == "p") states.removeAt(states.lastIndex)
            if (name in void || token.attrs.trimEnd().endsWith('/') && name.contains(':')) continue
            if (states.size >= 100) {
                clipped = true
                break
            }
            val rank = maxOf(frame()?.rank ?: 0, when (name) { "article" -> 2; "main" -> 1; else -> 0 })
            states += Frame(name, rank, concealed)
        }
        flush()
        require(!paywall) { "Strona zawiera blokadę dostępu. Czytnik nie omija logowania ani płatnego dostępu." }
        val hasArticle = chunks.any { it.rank == 2 && it.text.length >= 80 }
        val hasMain = chunks.any { it.rank >= 1 && it.text.length >= 70 }
        val filtered = chunks.filter { !hasArticle && !hasMain || it.rank >= if (hasArticle) 2 else 1 }
            .map { it.text }.distinct()
        val title = mainTitle.ifBlank { firstTitle.ifBlank { host } }
        return assemble(source, title, filtered, clipped || cursor < content.length)
    }

    private fun assemble(url: String, title: String, paragraphs: List<String>, clipped: Boolean): ReaderArticle {
        val allowed = ArrayList<String>()
        var count = 0
        for (paragraph in paragraphs.take(MAX_PARAGRAPHS)) {
            if (count + paragraph.length > MAX_TEXT) break
            count += paragraph.length + 2
            allowed.add(paragraph)
        }
        val joined = allowed.joinToString(" ")
        require(joined.length >= 70) { "Nie znaleziono czytelnego tekstu. Strona może wymagać JavaScriptu, logowania lub zgody." }
        require(!(joined.length < 800 && Regex("""(?i)verify (?:that )?you are (?:a )?human|enable javascript and cookies|sprawdź, czy jesteś człowiekiem|complete the captcha""").containsMatchIn(joined))) {
            "Strona żąda weryfikacji. Czytnik jej nie omija."
        }
        return ReaderArticle(url, title, allowed, clipped || allowed.size < paragraphs.size)
    }

    private fun fold(text: String) = Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(accents, "").replace('ł', 'l')
    private fun terms(text: String) = chars.findAll(fold(text)).map { it.value }.filter { it.length >= 2 }.toList()
    private fun literalPhrase(text: String) = terms(text).joinToString(" ")

    private fun snippets(article: ReaderArticle): List<String> = article.paragraphs.flatMap { paragraph ->
        boundary.split(paragraph).map { sentence ->
            if (sentence.length > 420) sentence.take(420).substringBeforeLast(' ', sentence.take(420))
            else sentence
        }
    }.filter { it.length >= 27 }.distinct().take(300).ifEmpty { article.paragraphs.take(3) }

    fun compare(articles: List<ReaderArticle>, phrase: String): ReaderComparison {
        val query = visible(phrase).take(200)
        val keys = terms(query).filterNot { it in setOf("ile","jest","oraz","czy","tego","jaki","jaka","jakie","jak","dla","sie","bardziej") }.distinct().take(14)
        val cleanQuery = literalPhrase(query)
        val matches = articles.take(3).map { article ->
            val candidates = snippets(article)
            val chosen = if (query.isBlank()) candidates.take(2) else candidates.mapIndexedNotNull { i, quote ->
                val candidate = terms(quote)
                val literal = cleanQuery.isNotBlank() && (" " + candidate.joinToString(" ") + " ").contains(" $cleanQuery ")
                val matched = keys.count { term -> candidate.any { word ->
                    word == term || term.length >= 5 && word.startsWith(term.dropLast(2)) && word.length >= term.length - 1
                } }
                if (literal || matched > 0 && matched * 2 >= keys.size) {
                    Triple(quote, if (literal) 40 + matched else matched, i)
                } else null
            }.sortedWith(compareByDescending<Triple<String, Int, Int>> { it.second }.thenBy { it.third })
                .map { it.first }.take(3)
            ReaderMatch(article, chosen)
        }
        val different = mutableListOf<ReaderDifference>()
        for (i in matches.indices) for (j in 0 until i) {
            for (a in matches[i].snippets) for (b in matches[j].snippets) {
                val (first, second) = changedNumbers(a, b) ?: continue
                different += ReaderDifference(first, second, a, b)
            }
        }
        return ReaderComparison(query, matches, different.distinct().take(4))
    }

    private fun changedNumbers(a: String, b: String): Pair<String, String>? {
        val x = numbers.findAll(a).toList().singleOrNull() ?: return null
        val y = numbers.findAll(b).toList().singleOrNull() ?: return null
        val xUnit = x.groupValues[2].lowercase(Locale.ROOT).replace("pln", "zł").replace("eur", "€")
        val yUnit = y.groupValues[2].lowercase(Locale.ROOT).replace("pln", "zł").replace("eur", "€")
        if (xUnit.isBlank() || xUnit != yUnit) return null
        val scoreA = terms(a.replaceRange(x.range, " __NUMBER__ "))
        val scoreB = terms(b.replaceRange(y.range, " __NUMBER__ "))
        if (scoreA.size < 6 || scoreA != scoreB) return null
        val first = x.groupValues[1].replace(',', '.').toBigDecimalOrNull()
        val second = y.groupValues[1].replace(',', '.').toBigDecimalOrNull()
        if (first == null || second == null || first.compareTo(second) == 0) return null
        return x.value.trim() to y.value.trim()
    }
}
