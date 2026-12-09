package dev.nanochat

import org.json.JSONArray
import org.json.JSONObject
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import java.io.StringReader
import java.net.URI
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import javax.xml.parsers.SAXParserFactory

internal const val WEB_FEED_SOURCE_MAX = 512 * 1024
internal const val WEB_FEED_CACHE_MAX = 2 * 1024 * 1024
internal const val WEB_FEED_LIMIT = 12
internal const val WEB_FEED_HISTORY = 40
internal const val WEB_FEED_PARSE_ITEMS = 60

internal data class WebFeedEntry(
    val title: String, val url: String, val sourceId: String?, val date: Long?, val summary: String,
    val read: Boolean = false
)
internal data class WebFeedParsed(val title: String, val entries: List<WebFeedEntry>)
internal data class WebFeedSubscription(
    val id: String, val url: String, val title: String,
    val fetchedAt: Long? = null, val entries: List<WebFeedEntry> = emptyList()
)

internal object WebFeedUrls {
    fun https(raw: String): String? = runCatching {
        require(raw.length in 9..2048 && raw.none { it.isISOControl() || it == '\\' || it.isWhitespace() })
        val uri = URI(raw).normalize()
        require(uri.scheme.equals("https", true) && uri.userInfo == null && !uri.host.isNullOrBlank() &&
            !uri.isOpaque && (uri.port == -1 || uri.port == 443))
        val host = uri.host.lowercase(Locale.ROOT)
        require(host.length in 4..253 && '.' in host && !host.last().isDigit() && host.split('.').all {
            it.length in 1..63 && it.first().isLetterOrDigit() && it.last().isLetterOrDigit() &&
                it.all { c -> c.isLetterOrDigit() || c == '-' }
        } && listOf(".local", ".internal", ".localhost", ".lan", ".home", ".onion").none(host::endsWith))
        URI(buildString {
            append("https://").append(host)
            append(uri.rawPath?.ifEmpty { "/" } ?: "/")
            uri.rawQuery?.let { append('?').append(it) }
            uri.rawFragment?.let { append('#').append(it) }
        }).toASCIIString().also { require(it.length <= 2048) }
    }.getOrNull()

    fun subscription(raw: String): String? = https(raw)?.substringBefore('#')

    fun relative(base: String, raw: String): String? {
        val link = raw.trim()
        if (link.isEmpty() || link.startsWith('#')) return null
        return runCatching { URI(base).resolve(URI(link)).toString() }.getOrNull()?.let(::https)
    }
}

internal object WebFeedParser {
    private val unsafeMarkup = Regex("<!\\s*(?:doctype|entity)\\b", RegexOption.IGNORE_CASE)
    private val declarationEncoding = Regex("(?i)^\\s*<\\?xml\\s+[^?]{0,160}?encoding\\s*=\\s*[\"']([a-z0-9._-]+)[\"']")
    private val legacy = setOf("iso-8859-1", "iso-8859-2", "windows-1252", "windows-1250", "us-ascii")
    private val stripTag = Regex("</?[A-Za-z][^<>]{0,300}>")
    private val entities = mapOf("&nbsp;" to " ", "&#160;" to " ", "&amp;" to "&", "&lt;" to "<", "&gt;" to ">", "&quot;" to "\"")
    private val whitespace = Regex("\\s+")

    private fun decode(bytes: ByteArray): String {
        require(bytes.size in 1..WEB_FEED_SOURCE_MAX) { "Kanał przekracza limit rozmiaru." }
        val utf16 = when {
            bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() -> StandardCharsets.UTF_16
            bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() -> StandardCharsets.UTF_16
            bytes.size >= 2 && bytes[0] == 0.toByte() && bytes[1] == '<'.code.toByte() -> StandardCharsets.UTF_16BE
            bytes.size >= 2 && bytes[1] == 0.toByte() && bytes[0] == '<'.code.toByte() -> StandardCharsets.UTF_16LE
            else -> null
        }
        val prefix = String(bytes, 0, bytes.size.coerceAtMost(220), StandardCharsets.ISO_8859_1)
        val declared = declarationEncoding.find(prefix)?.groupValues?.get(1)?.lowercase(Locale.ROOT)
        val charset = utf16 ?: when {
            declared in legacy -> Charset.forName(checkNotNull(declared))
            declared == null || declared == "utf-8" || declared == "utf8" -> StandardCharsets.UTF_8
            else -> throw IllegalArgumentException("Nieobsługiwane kodowanie XML.")
        }
        return try {
            charset.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF")
        } catch (_: java.nio.charset.CharacterCodingException) { throw IllegalArgumentException("Nieprawidłowe kodowanie XML.") }
    }

    private fun clean(raw: String, max: Int): String {
        // Descriptions are often escaped HTML. Never render HTML in the panel.
        var text = raw.take(4600).replace(stripTag, " ")
        entities.forEach { (k, v) -> text = text.replace(k, v) }
        return whitespace.replace(text.filter { !it.isISOControl() || it == '\n' || it == '\r' || it == '\t' }, " ")
            .trim().take(max).trimEnd()
    }

    internal fun date(raw: String): Long? {
        val text = raw.trim()
        if (text.isEmpty() || text.length > 120) return null
        val parsed = runCatching { Instant.parse(text) }.getOrNull()
            ?: runCatching { OffsetDateTime.parse(text).toInstant() }.getOrNull()
            ?: runCatching { ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant() }.getOrNull()
            ?: runCatching { LocalDate.parse(text).atStartOfDay().toInstant(ZoneOffset.UTC) }.getOrNull()
        val ms = runCatching { parsed?.toEpochMilli() }.getOrNull() ?: return null
        return ms.takeIf { it in -2208988800000L..7258118400000L } // 1900..2200, no malformed extreme dates.
    }

    fun parse(bytes: ByteArray, source: String): WebFeedParsed {
        val url = WebFeedUrls.subscription(source) ?: throw IllegalArgumentException("Adres kanału musi używać HTTPS.")
        val decoded = decode(bytes)
        require(!unsafeMarkup.containsMatchIn(decoded)) { "Kanał odrzucono: DTD i definicje encji są zabronione." }
        // A character reader avoids reinterpreting a provider-controlled encoding after the scan.
        val factory = SAXParserFactory.newInstance().apply {
            isNamespaceAware = true
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
            runCatching { setXIncludeAware(false) }
        }
        val handler = Reader(url)
        val parser = factory.newSAXParser().xmlReader
        parser.contentHandler = handler
        parser.errorHandler = handler
        parser.entityResolver = handler
        try {
            parser.parse(InputSource(StringReader(decoded)))
        } catch (e: SAXException) {
            throw IllegalArgumentException("Nie udało się odczytać RSS/Atom: ${e.message?.take(160) ?: "niepoprawny XML"}.")
        }
        return handler.result()
    }

    private class Field(val key: String, val depth: Int, val base: String) {
        val raw = StringBuilder()
    }
    private data class Candidate(var title: String = "", var link: String? = null, var idUrl: String? = null,
        var id: String? = null, var strongDate: Long? = null, var fallbackDate: Long? = null,
        var summary: String = "", var temporarySummary: String = "")

    private class Reader(private val source: String) : DefaultHandler() {
        private var root: String? = null
        private val trail = ArrayDeque<Pair<String, String>>()
        private var elements = 0
        private var section = 0
        private var feedTitle = ""
        private var current: Candidate? = null
        private var entryDepth = 0
        private var capture: Field? = null
        private val entries = mutableListOf<WebFeedEntry>()
        private val seen = hashSetOf<String>()
        private val seenIds = hashSetOf<Pair<String, String>>()

        override fun resolveEntity(publicId: String?, systemId: String?): InputSource =
            throw SAXException("Encje zewnętrzne są zabronione")

        override fun startElement(uri: String?, local: String?, qName: String?, attributes: Attributes) {
            val name = local?.ifEmpty { qName.orEmpty().substringAfter(':') }.orEmpty().lowercase(Locale.ROOT)
            if (++elements > 20_000 || trail.size >= 32 || attributes.length > 36) throw SAXException("Zbyt złożony XML")
            val inherited = trail.lastOrNull()?.second ?: source
            val base = attributes.getValue("http://www.w3.org/XML/1998/namespace", "base")
                ?.let { WebFeedUrls.relative(inherited, it) } ?: inherited
            val parent = trail.lastOrNull()?.first.orEmpty()
            trail.addLast(name to base)
            val depth = trail.size
            if (depth == 1) {
                if (name !in setOf("rss", "feed", "rdf")) throw SAXException("Odpowiedź nie jest kanałem RSS/Atom")
                root = name
                return
            }
            if (depth == 2 && name == "channel" && root in setOf("rss", "rdf")) section = depth
            val entryHere = (root == "feed" && name == "entry" && depth == 2) ||
                (root == "rss" && name == "item" && parent == "channel" && depth == 3) ||
                (root == "rdf" && name == "item" && depth == 2)
            if (entryHere && current == null && entries.size < WEB_FEED_PARSE_ITEMS) {
                current = Candidate(); entryDepth = depth; return
            }
            if (current == null && feedTitle.isEmpty() && name == "title" &&
                ((root == "feed" && depth == 2) || (section > 0 && depth == section + 1))) {
                capture = Field("feed-title", depth, base)
            }
            val item = current ?: return
            if (depth != entryDepth + 1) return
            if (name == "link") {
                val href = attributes.getValue("href")
                val rel = attributes.getValue("rel")?.lowercase(Locale.ROOT)
                val type = attributes.getValue("type")?.substringBefore(';')?.lowercase(Locale.ROOT)
                if (href != null) {
                    if (item.link == null && (rel == null || rel == "alternate") && (type == null || type in setOf("text/html", "application/xhtml+xml")))
                        item.link = WebFeedUrls.relative(base, href)
                    return
                }
            }
            if (name == "guid" && attributes.getValue("isPermaLink").equals("false", ignoreCase = true)) {
                capture = Field("id_only", depth, base)
            } else if (name in setOf("title", "link", "id", "guid", "published", "pubdate", "date", "updated", "summary", "description", "content", "encoded")) {
                capture = Field(name, depth, base)
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            val field = capture ?: return
            val remaining = 4600 - field.raw.length
            if (remaining > 0) field.raw.append(ch, start, length.coerceAtMost(remaining))
        }

        override fun endElement(uri: String?, local: String?, qName: String?) {
            val depth = trail.size
            val field = capture
            if (field != null && field.depth == depth) {
                capture = null
                val raw = field.raw.toString().trim()
                if (field.key == "feed-title") feedTitle = clean(raw, 140)
                current?.let { item ->
                    when (field.key) {
                        "title" -> if (item.title.isEmpty()) item.title = clean(raw, 180)
                        "link" -> if (item.link == null) item.link = WebFeedUrls.relative(field.base, raw)
                        "guid", "id", "id_only" -> if (item.id == null) {
                            item.id = raw.take(200).takeIf { it.isNotBlank() }
                            if (field.key == "guid") item.idUrl = WebFeedUrls.https(raw)
                        }
                        "published", "pubdate", "date" -> if (item.strongDate == null) item.strongDate = date(raw)
                        "updated" -> item.fallbackDate = date(raw)
                        "summary", "description" -> if (item.summary.isEmpty()) item.summary = clean(raw, 360)
                        "content", "encoded" -> if (item.temporarySummary.isEmpty()) item.temporarySummary = clean(raw, 360)
                    }
                }
            }
            if (current != null && depth == entryDepth) {
                val item = checkNotNull(current)
                current = null
                entryDepth = 0
                val u = (item.link ?: item.idUrl)?.let(WebFeedUrls::https)
                if (u != null && u !in seen && item.id?.let { URI(u).host to it }?.let(seenIds::add) != false) {
                    seen += u
                    entries += WebFeedEntry(item.title.ifBlank { "Artykuł bez tytułu" }, u, item.id,
                        item.strongDate ?: item.fallbackDate, item.summary.ifBlank { item.temporarySummary })
                }
            }
            if (section == depth) section = 0
            trail.removeLast()
        }

        fun result() = WebFeedParsed(feedTitle, entries.toList())
    }
}

internal object WebFeedHistory {
    fun merge(old: WebFeedSubscription, current: WebFeedParsed, now: Long): WebFeedSubscription {
        val knownByUrl = old.entries.associateBy { it.url }
        val knownById = old.entries.filter { it.sourceId != null }.groupBy { it.sourceId }.mapNotNull { (k, list) ->
            list.singleOrNull()?.let { k to it }
        }.toMap()
        val distinctIncomingIds = current.entries.mapNotNull { it.sourceId }.groupingBy { it }.eachCount()
        val consumedUrls = hashSetOf<String>()
        val added = current.entries.mapNotNull { entry ->
            if (!consumedUrls.add(entry.url)) return@mapNotNull null
            val known = knownByUrl[entry.url] ?: entry.sourceId?.takeIf { distinctIncomingIds[it] == 1 }
                ?.let(knownById::get)?.takeIf { sameOrigin(it.url, entry.url) }
            if (known != null) consumedUrls.add(known.url)
            entry.copy(read = known?.read == true, date = entry.date ?: known?.date)
        }
        val history = old.entries.filter { consumedUrls.add(it.url) }
        val byDate = compareByDescending<WebFeedEntry> { it.date ?: Long.MIN_VALUE }
        // Keep explicitly refreshed edition first so a new undated entry can displace old history.
        val ranked = (added.sortedWith(byDate) + history.sortedWith(byDate))
            .take(WEB_FEED_HISTORY).sortedWith(byDate)
        return old.copy(title = current.title.ifBlank { old.title }, entries = ranked, fetchedAt = now)
    }

    private fun sameOrigin(a: String, b: String) = runCatching {
        URI(a).host.equals(URI(b).host, true)
    }.getOrDefault(false)
}

internal object WebFeedCodec {
    fun new(url: String): WebFeedSubscription = WebFeedSubscription(UUID.randomUUID().toString(), url, URI(url).host)
    fun encode(subscriptions: List<WebFeedSubscription>): ByteArray {
        require(subscriptions.size <= WEB_FEED_LIMIT) { "Limit to $WEB_FEED_LIMIT kanałów w projekcie." }
        val body = JSONArray()
        subscriptions.forEach { sub ->
            body.put(JSONObject().put("id", sub.id).put("url", sub.url).put("title", sub.title)
                .put("fetched", sub.fetchedAt ?: JSONObject.NULL).put("items", JSONArray().apply {
                    sub.entries.forEach { e ->
                        put(JSONObject().put("title", e.title).put("url", e.url).put("id", e.sourceId ?: JSONObject.NULL)
                            .put("date", e.date ?: JSONObject.NULL).put("summary", e.summary).put("read", e.read))
                    }
                }))
        }
        return JSONObject().put("v", 1).put("subscriptions", body).toString().encodeToByteArray()
            .also { require(it.size <= WEB_FEED_CACHE_MAX) { "Pamięć kanałów osiągnęła limit. Usuń niepotrzebny kanał." } }
    }

    fun decode(data: ByteArray): List<WebFeedSubscription> {
        require(data.size in 1..WEB_FEED_CACHE_MAX)
        val root = JSONObject(data.decodeToString(throwOnInvalidSequence = true))
        require(root.getInt("v") == 1)
        val array = root.getJSONArray("subscriptions")
        require(array.length() <= WEB_FEED_LIMIT)
        val feeds = (0 until array.length()).map { i ->
            val sub = array.getJSONObject(i)
            val url = sub.getString("url")
            require(url == WebFeedUrls.subscription(url))
            val items = sub.getJSONArray("items")
            require(items.length() <= WEB_FEED_HISTORY)
            val entries = (0 until items.length()).map { j ->
                val item = items.getJSONObject(j)
                val article = item.getString("url")
                require(article == WebFeedUrls.https(article))
                val sourceId = if (item.isNull("id")) null else item.getString("id").take(200)
                val date = if (item.isNull("date")) null else item.getLong("date")
                WebFeedEntry(item.getString("title").take(180), article, sourceId, date, item.getString("summary").take(360), item.getBoolean("read"))
            }
            require(entries.distinctBy { it.url }.size == entries.size)
            WebFeedSubscription(UUID.fromString(sub.getString("id")).toString(), url, sub.getString("title").take(140),
                if (sub.isNull("fetched")) null else sub.getLong("fetched"), entries)
        }
        require(feeds.distinctBy { it.id }.size == feeds.size && feeds.distinctBy { it.url }.size == feeds.size)
        return feeds
    }
}
