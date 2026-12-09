package dev.nanochat

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Locale

/** Quotes from fetched pages, not search-provider snippets or model output. */
object MissionEvidence {
    const val SOURCES_PER_STEP = 3
    private const val QUOTES_PER_SOURCE = 2
    private const val TITLE_LENGTH = 100
    private const val QUOTE_LENGTH = 300
    private const val MAX_REPORT_SOURCES = 24
    private const val SCOPE = "Cytaty to dosłowne fragmenty odczytanych stron. Mogą być skrócone. Aurora nie streszcza ich ani nie potwierdza twierdzeń."
    private fun allowed(c: Char) = !c.isISOControl() && c !in '\u202A'..'\u202E' && c !in '\u2066'..'\u2069'

    data class Source(val url: String, val title: String, val excerpts: List<String>, val clipped: Boolean) {
        init {
            require(url.length <= 1_000 && url == WebReaderRules.url(url) && url.none { it in "‘’“”[]" } && url.all(::allowed))
            require(title.length in 1..TITLE_LENGTH && title.all(::allowed))
            require(excerpts.size in 1..QUOTES_PER_SOURCE && excerpts.distinct() == excerpts &&
                excerpts.all { it.length in 1..QUOTE_LENGTH && it.all(::allowed) })
        }
    }

    data class Quote internal constructor(val source: Source, val excerpt: String) {
        init { require(excerpt in source.excerpts) }
        val id: String = MessageDigest.getInstance("SHA-256")
            .digest((source.url + '\u0000' + excerpt).encodeToByteArray()).take(6)
            .joinToString(prefix = "E-", separator = "") { "%02X".format(Locale.ROOT, it) }
    }

    private fun prefix(value: String, cap: Int): String {
        if (value.length <= cap) return value
        val first = value.take(cap).dropLastWhile(Char::isHighSurrogate)
        return first.substringBeforeLast(' ', first).takeIf { it.length > cap / 2 } ?: first
    }

    internal fun collect(matches: List<ReaderMatch>): List<Source> = matches.take(SOURCES_PER_STEP)
        .mapNotNull { (article, matches) ->
            // Assert substring provenance before shortening: a comparison fallback can choose
            // an actual paragraph, but cannot create or normalize a purported quotation here.
            val paragraphs = article.paragraphs
            val excerpts = (matches + paragraphs.take(2)).filter { candidate ->
                candidate.isNotBlank() && candidate.all(::allowed) && paragraphs.any { it.contains(candidate) }
            }.map { prefix(it, QUOTE_LENGTH) }.distinct().take(QUOTES_PER_SOURCE)
            if (excerpts.isEmpty()) return@mapNotNull null
            val title = prefix(article.title.filter(::allowed).ifBlank { "Strona bez tytułu" }, TITLE_LENGTH)
            runCatching { Source(article.url, title, excerpts, article.clipped) }.getOrNull()
        }.distinctBy { it.url }

    fun encode(sources: List<Source>): JSONArray {
        require(sources.size <= SOURCES_PER_STEP && sources.distinctBy(Source::url).size == sources.size)
        return JSONArray(sources.map { source ->
            JSONObject().put("url", source.url).put("title", source.title)
                .put("excerpts", JSONArray(source.excerpts)).put("clipped", source.clipped)
        })
    }

    fun decode(encoded: JSONArray?): List<Source> {
        if (encoded == null) return emptyList()
        require(encoded.length() <= SOURCES_PER_STEP)
        return List(encoded.length()) { i ->
            val item = encoded.getJSONObject(i)
            require(item.keys().asSequence().toSet() == setOf("url", "title", "excerpts", "clipped"))
            val excerpts = item.getJSONArray("excerpts")
            require(excerpts.length() in 1..QUOTES_PER_SOURCE)
            Source(item.getString("url"), item.getString("title"), List(excerpts.length(), excerpts::getString),
                item.get("clipped") as? Boolean ?: error("Niepoprawny zapis źródła."))
        }.also { require(it.distinctBy(Source::url).size == it.size) }
    }

    fun quotes(sources: List<Source>): List<Quote> {
        // The whole accepted source ledger is rendered; no model ranks or paraphrases it.
        require(sources.size <= MAX_REPORT_SOURCES)
        return sources.flatMap { source -> source.excerpts.map { excerpt -> Quote(source, excerpt) } }
            .distinctBy { it.id }
    }

    fun ledger(quotes: List<Quote>, coverage: String): String = report(quotes, coverage, "Rejestr cytatów")

    fun report(quotes: List<Quote>, coverage: String, heading: String = "Raport ze źródłami"): String =
        buildString {
            appendLine("# $heading")
            appendLine()
            appendLine(coverage)
            appendLine(SCOPE)
            appendLine()
            appendLine("## Cytaty dosłowne")
            quotes.groupBy { it.source }.forEach { (source, entries) ->
                appendLine()
                appendLine("Strona: ${source.title}")
                appendLine("Adres: ${source.url}")
                if (source.clipped) appendLine("Odczyt strony mógł nie objąć całej treści.")
                entries.forEach { appendLine("[${it.id}] „${it.excerpt}”") }
            }
        }.trim()

    fun table(quotes: List<Quote>, coverage: String): String {
        val headers = listOf("Rodzaj", "ID cytatu", "Fragment", "Tytuł źródła", "Adres źródła", "Zakres")
        val fields = quotes.map { quote -> listOf("Cytat ze strony", quote.id, quote.excerpt, quote.source.title, quote.source.url,
            "$coverage $SCOPE" + if (quote.source.clipped) " Odczyt strony skrócono." else "") }
        return (listOf(headers) + fields).joinToString("\n") { row ->
            row.joinToString(";") { value -> "\"${value.replace("\"", "\"\"")}\"" }
        }
    }
}
