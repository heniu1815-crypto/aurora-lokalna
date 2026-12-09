package dev.nanochat

import org.json.JSONArray
import org.json.JSONObject
import java.net.IDN
import java.net.URI
import java.net.URLEncoder
import java.util.Locale

internal enum class WebSearchProvider(val title: String, val keyHost: String? = null) {
    WIKIPEDIA("Wikipedia PL"),
    BRAVE("Brave Search","api.search.brave.com"),
    SEARXNG("SearXNG"),
    TAVILY("Tavily","api.tavily.com"),
    EXA("Exa","api.exa.ai"),
    DUCKDUCKGO("DuckDuckGo (SearXNG)"),
    ;
    val viaSear: Boolean get() = this == SEARXNG || this == DUCKDUCKGO
    val needsKey: Boolean get() = keyHost != null
}

internal enum class WebSearchRecency(val title: String, val brave: String, val sear: String, val google: String) {
    ANY("Dowolna data", "", "", ""),
    DAY("Ostatnia doba", "pd", "day", "d"),
    WEEK("Ostatni tydzień", "pw", "week", "w"),
    MONTH("Ostatni miesiąc", "pm", "month", "m"),
    YEAR("Ostatni rok", "py", "year", "y"),
}

internal data class WebSearchHit(
    val title: String,
    val url: String,
    val host: String,
    val excerpt: String,
    val date: String? = null,
)

internal data class WebSearchOutcome(
    val provider: WebSearchProvider,
    val hits: List<WebSearchHit>,
    val warning: String? = null,
)

internal object WebSearchLogic {
    const val BRAVE_HOST = "api.search.brave.com"
    private const val BRAVE = "https://$BRAVE_HOST/res/v1/web/search"
    private const val WIKI = "https://pl.wikipedia.org/w/api.php"
    private const val BROWSER = "https://www.google.com/search"

    fun normalizedQuery(value: String): String {
        val safe = value.trim().replace(Regex("[\\p{Cntrl}\\u2028\\u2029]+"), " ")
            .replace(Regex("\\s+"), " ")
        require(safe.isNotBlank() && safe.length <= 280) { "Wpisz maksymalnie 280 znaków zapytania." }
        return safe
    }

    private fun hostName(value: String): String? {
        val ascii = runCatching { IDN.toASCII(value.trimEnd('.'), IDN.USE_STD3_ASCII_RULES).lowercase(Locale.ROOT) }
            .getOrNull() ?: return null
        if (ascii.length !in 4..253 || !ascii.contains('.') || ascii.last().isDigit() || ascii.any { it == ':' }) return null
        if (ascii.endsWith(".localhost") || ascii.endsWith(".local") || ascii.endsWith(".internal") ||
            ascii.endsWith(".lan") || ascii.endsWith(".home") || ascii.endsWith(".test") ||
            ascii.endsWith(".invalid") || ascii.endsWith(".example") || ascii.endsWith(".onion") ||
            ascii.matches(Regex("[0-9.]+")) || ascii.split('.').any { label -> label.length !in 1..63 ||
                    label.first() == '-' || label.last() == '-' || !label.all { it in 'a'..'z' || it in '0'..'9' || it == '-' } })
            return null
        return ascii
    }

    fun siteHost(value: String): String {
        if (value.isBlank()) return ""
        val domain = hostName(value.trim())
        requireNotNull(domain) { "Podaj samą domenę, np. gov.pl, bez https:// i ścieżki." }
        return domain
    }

    /** No private aliases, credentials, query, fragments or guessed non-standard routes. */
    fun searEndpoint(value: String): String {
        val url = try { URI(value.trim()) } catch (_: Exception) { null }
        require(url != null && url.scheme.equals("https", true) && url.host != null &&
            url.rawUserInfo == null && url.rawQuery == null && url.rawFragment == null &&
            (url.port == -1 || url.port == 443)) {
            "Podaj publiczny adres HTTPS instancji bez danych logowania, zapytania ani fragmentu."
        }
        val host = hostName(url.host) ?: error("Instancja musi mieć publiczną nazwę domenową.")
        require(host != BRAVE_HOST) { "Adres SearXNG musi wskazywać Twoją instancję." }
        val trimmed = url.rawPath.orEmpty().trimEnd('/')
        require(trimmed.length <= 240 && (trimmed.isEmpty() || trimmed.startsWith('/')) &&
            trimmed.split('/').drop(1).all { segment ->
                segment.isNotEmpty() && segment != "." && segment != ".." && segment.matches(Regex("[A-Za-z0-9._~-]+"))
            }) { "Użyj adresu instancji lub jej zwykłej ścieżki /search." }
        val path = if (trimmed.endsWith("/search")) trimmed else "$trimmed/search"
        return "https://$host$path"
    }

    /** A result is only offered to the built-in reader (or browser) as a public HTTPS URL. */
    fun resultTarget(value: String): Pair<String, String>? {
        if (value.length !in 9..2048 || value.any { it.isISOControl() || it == '\\' }) return null
        val parsed = try { URI(value) } catch (_: Exception) { return null }
        val rawHost = parsed.host ?: return null
        if (!parsed.scheme.equals("https", true) || parsed.rawUserInfo != null ||
            (parsed.port != -1 && parsed.port != 443)) return null
        val host = hostName(rawHost) ?: return null
        // Build from separately validated authority; never keep a credential-bearing or ambiguous authority.
        val normalized = "https://$host" + parsed.rawPath.orEmpty().ifEmpty { "/" } +
            (parsed.rawQuery?.let { "?$it" } ?: "") + (parsed.rawFragment?.let { "#$it" } ?: "")
        return normalized to host
    }

    fun requestUrl(
        provider: WebSearchProvider,
        query: String,
        site: String = "",
        recency: WebSearchRecency = WebSearchRecency.ANY,
        instance: String? = null,
    ): String {
        val value = normalizedQuery(query)
        val host = if (provider == WebSearchProvider.WIKIPEDIA) "" else siteHost(site)
        val searched = if (host.isBlank()) value else "site:$host $value"
        return when (provider) {
            WebSearchProvider.WIKIPEDIA -> url(WIKI,
                "action" to "query", "list" to "search", "srnamespace" to "0", "srsearch" to value,
                "srlimit" to "12", "srprop" to "snippet|timestamp", "format" to "json", "formatversion" to "2")
            WebSearchProvider.BRAVE -> url(BRAVE, "q" to searched, "count" to "12", "country" to "PL",
                "search_lang" to "pl", "text_decorations" to "false", "safesearch" to "moderate",
                "freshness" to recency.brave, "result_filter" to "web")
            WebSearchProvider.TAVILY -> "https://api.tavily.com/search"
            WebSearchProvider.EXA -> "https://api.exa.ai/search"
            WebSearchProvider.SEARXNG, WebSearchProvider.DUCKDUCKGO -> url(searEndpoint(instance ?: error("Dodaj adres SearXNG w ustawieniach wyszukiwania.")),
                "q" to searched, "format" to "json", "language" to "pl-PL",
                "categories" to "general", "safesearch" to "1", "time_range" to recency.sear,
                "engines" to if (provider == WebSearchProvider.DUCKDUCKGO) "duckduckgo" else "")
        }
    }

    fun requestBody(provider: WebSearchProvider, query: String, site: String, recency: WebSearchRecency): String? {
        if (provider !in setOf(WebSearchProvider.TAVILY,WebSearchProvider.EXA)) return null
        val body = JSONObject().put("query",normalizedQuery(query))
        val host = siteHost(site)
        if (provider == WebSearchProvider.TAVILY) {
            body.put("search_depth","basic").put("max_results",12).put("include_answer",false)
                .put("include_raw_content",false).put("include_images",false).put("auto_parameters",false)
            if (recency != WebSearchRecency.ANY) body.put("time_range",recency.name.lowercase(Locale.ROOT))
            if (host.isNotBlank()) body.put("include_domains",JSONArray(listOf(host)))
        } else {
            body.put("type","auto").put("numResults",12)
            if (host.isNotBlank()) body.put("includeDomains",JSONArray(listOf(host)))
            val days = when(recency) {
                WebSearchRecency.ANY -> null
                WebSearchRecency.DAY -> 1L
                WebSearchRecency.WEEK -> 7L
                WebSearchRecency.MONTH -> 30L
                WebSearchRecency.YEAR -> 365L
            }
            if (days != null) body.put("startPublishedDate",java.time.Instant.now().minus(days,
                java.time.temporal.ChronoUnit.DAYS).toString())
        }
        return body.toString()
    }

    /** Credentials are allowed only at fixed, authenticated search endpoints. */
    fun permitsRequest(uri: URI, headers: Map<String,String>, jsonBody: String?): Boolean {
        if (headers.isEmpty()) return jsonBody == null
        if (headers.size != 1 || !uri.scheme.equals("https",true) || uri.rawUserInfo != null ||
            uri.port !in setOf(-1,443) || uri.rawFragment != null) return false
        val (name,value) = headers.entries.single()
        fun key(v: String) = v.length in 8..256 && v.all { it in '!'..'~' }
        fun post() = jsonBody != null && jsonBody.toByteArray(Charsets.UTF_8).size in 2..8192 &&
            uri.rawQuery == null && uri.rawPath == "/search"
        return when (uri.host?.lowercase(Locale.ROOT)) {
            BRAVE_HOST -> uri.rawPath == "/res/v1/web/search" && name == "X-Subscription-Token" && key(value) && jsonBody == null
            "api.tavily.com" -> post() && name == "Authorization" && value.startsWith("Bearer ") && key(value.drop(7))
            "api.exa.ai" -> post() && name == "x-api-key" && key(value)
            else -> false
        }
    }

    fun duckBrowserUrl(query: String, site: String = ""): String {
        val domain=siteHost(site)
        val q=normalizedQuery(query)
        return url("https://duckduckgo.com/", "q" to if(domain.isBlank()) q else "site:$domain $q", "kl" to "pl-pl")
    }

    fun browserUrl(query: String, site: String, recency: WebSearchRecency): String {
        val domain = siteHost(site)
        val value = normalizedQuery(query)
        val combined = if (domain.isBlank()) value else "site:$domain $value"
        return url(BROWSER, "q" to combined, "hl" to "pl", "tbs" to recency.google.takeIf { it.isNotBlank() }?.let { "qdr:$it" }.orEmpty())
    }

    private fun url(base: String, vararg params: Pair<String, String>) = params.filter { it.second.isNotEmpty() }
        .joinToString(prefix = "$base?", separator = "&") { "${it.first}=${encode(it.second)}" }
    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    fun parse(provider: WebSearchProvider, body: String, site: String = ""): WebSearchOutcome {
        val root = JSONObject(body)
        require(root.opt("error") == null || root.isNull("error")) { "Usługa nie zwróciła wyników wyszukiwania." }
        val array: JSONArray = when (provider) {
            WebSearchProvider.WIKIPEDIA -> root.optJSONObject("query")?.optJSONArray("search")
            WebSearchProvider.BRAVE -> root.optJSONObject("web")?.optJSONArray("results")
                ?: root.optString("type").takeIf { it == "search" }?.let { JSONArray() }
            WebSearchProvider.SEARXNG, WebSearchProvider.DUCKDUCKGO, WebSearchProvider.TAVILY,
            WebSearchProvider.EXA -> root.optJSONArray("results")
        } ?: error("Odpowiedź nie zawiera listy wyników w oczekiwanym formacie JSON.")
        val strictSite = if (provider == WebSearchProvider.WIKIPEDIA) "" else siteHost(site)
        val seen = hashSetOf<String>()
        val hits = ArrayList<WebSearchHit>()
        for (i in 0 until minOf(array.length(), 60)) {
            val item = array.optJSONObject(i) ?: continue
            if (provider == WebSearchProvider.DUCKDUCKGO && !duckResult(item)) continue
            val title = WebSearchText.visible(item.optString("title"), 170)
            if (title.isBlank()) continue
            val resultUrl = if (provider == WebSearchProvider.WIKIPEDIA) {
                val id = item.optLong("pageid", -1)
                if (id <= 0) continue
                "https://pl.wikipedia.org/?curid=$id"
            } else item.optString("url")
            val (url, host) = resultTarget(resultUrl) ?: continue
            if (strictSite.isNotEmpty() && host != strictSite && !host.endsWith(".$strictSite")) continue
            if (!seen.add(url.substringBefore('#'))) continue
            val excerptValue = when (provider) {
                WebSearchProvider.WIKIPEDIA -> item.optString("snippet")
                WebSearchProvider.BRAVE -> item.optString("description")
                WebSearchProvider.SEARXNG, WebSearchProvider.DUCKDUCKGO, WebSearchProvider.TAVILY -> item.optString("content")
                WebSearchProvider.EXA -> ""
            }
            val dateValue = when (provider) {
                WebSearchProvider.WIKIPEDIA -> item.optString("timestamp")
                WebSearchProvider.BRAVE -> item.optString("page_age")
                WebSearchProvider.SEARXNG, WebSearchProvider.DUCKDUCKGO, WebSearchProvider.EXA -> item.optString("publishedDate")
                WebSearchProvider.TAVILY -> item.optString("published_date")
            }
            val date = Regex("^([12]\\d{3}-[01]\\d-[0-3]\\d)(?:$|T| )").find(dateValue)?.groupValues?.getOrNull(1)
            hits += WebSearchHit(title, url, host, WebSearchText.visible(excerptValue, 360), date)
            if (hits.size == 12) break
        }
        val warning = when {
            provider == WebSearchProvider.DUCKDUCKGO && hits.isEmpty() ->
                "Brak wyników potwierdzonych jako DuckDuckGo. Sprawdź, czy silnik duckduckgo i format json są włączone w SearXNG."
            provider.viaSear && (root.optJSONArray("unresponsive_engines")?.length() ?: 0) > 0 ->
                "Część silników wybranej instancji nie odpowiedziała."
            hits.isEmpty() && array.length() > 0 ->
                if (strictSite.isNotBlank()) "Nie znaleziono wyników w podanej domenie z bezpiecznym adresem HTTPS."
                else "Usługa zwróciła wyniki bez obsługiwanych adresów HTTPS."
            else -> null
        }
        return WebSearchOutcome(provider, hits, warning)
    }
    private fun duckResult(item: JSONObject): Boolean {
        val direct = item.optString("engine").lowercase(Locale.ROOT)
        val out = item.optJSONArray("engines")
        val sources = if (out != null) (0 until minOf(out.length(),32)).map { out.optString(it).lowercase(Locale.ROOT) }
            .filter { it.isNotBlank() } else emptyList()
        return (direct == "duckduckgo" || "duckduckgo" in sources) &&
            (direct.isBlank() || direct == "duckduckgo") && sources.all { it == "duckduckgo" }
    }

}

internal object WebSearchText {
    private val blocks = Regex("(?is)<(?:script|style|iframe)\\b[^>]{0,800}>.*?(?:</(?:script|style|iframe)\\s*>|\\z)")
    private val tags = Regex("(?s)</?[A-Za-z!][^>]{0,800}>")
    private val entities = Regex("&(#x[0-9A-Fa-f]{1,6}|#[0-9]{1,7}|[A-Za-z]{2,9});")
    private val space = Regex("\\s+")

    fun visible(raw: String, limit: Int): String {
        if (raw.equals("null", true)) return ""
        val noTags = raw.take(5000).replace(blocks, " ").replace(tags, "")
        val entitiesDecoded = entities.replace(noTags) { match ->
            val entity = match.groupValues[1]
            when (entity.lowercase(Locale.ROOT)) {
                "amp" -> "&"; "lt" -> "<"; "gt" -> ">"; "quot" -> "\""; "apos" -> "'"; "nbsp" -> " "; "ndash" -> "–"; "mdash" -> "—"; "hellip" -> "…"
                else -> {
                    val point = if (entity.startsWith("#x", true)) entity.drop(2).toIntOrNull(16)
                        else if (entity.startsWith('#')) entity.drop(1).toIntOrNull() else null
                    if (point == null || !Character.isValidCodePoint(point) || point in 0xd800..0xdfff) match.value
                    else String(Character.toChars(point))
                }
            }
        }
        return entitiesDecoded.map { c ->
            when {
                c.isISOControl() || c in '\u2028'..'\u202e' || c in '\u2066'..'\u2069' || c in listOf('\u061c', '\u200e', '\u200f') -> ' '
                else -> c
            }
        }.joinToString("").replace(space, " ").trim().take(limit).trimEnd()
    }
}
