package dev.nanochat

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class WebFeedTest {
    @Test fun rssDatesDedupAndPlainSummaries() {
        val rss = """<?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0"><channel>
              <title>Życie &amp; kultura</title>
              <item><title>Między światami</title><link>https://EXAMPLE.COM:443/news?id=1</link>
                <guid>ab</guid><pubDate>Sun, 06 Dec 2026 10:11:12 GMT</pubDate>
                <description><![CDATA[<em>łódź&nbsp;&amp; las</em>]]></description></item>
              <item><title>Duplikat</title><link>https://example.com/news?id=1</link></item>
              <item><title>Również duplikat</title><link>https://example.com/news?id=2</link><guid>ab</guid></item>
              <item><title>Meta</title><link>file:///data/content</link></item>
            </channel></rss>""".trimIndent()
        val feed = WebFeedParser.parse(rss.encodeToByteArray(), "https://example.com/feed")
        assertEquals("Życie & kultura", feed.title)
        val article = feed.entries.single()
        assertEquals("https://example.com/news?id=1", article.url)
        assertEquals("Między światami", article.title)
        assertEquals("łódź & las", article.summary)
        assertEquals(Instant.parse("2026-12-06T10:11:12Z").toEpochMilli(), article.date)
    }

    @Test fun atomUsesRedirectBaseAndAlternateLinkOnly() {
        val atom = """<feed xmlns="http://www.w3.org/2005/Atom" xml:base="/articles/">
            <title>Wiadomości</title><link rel="self" href="/feed"/>
            <entry xml:base="2026/"><title>Raport</title><id>tag:abc,2026:x</id>
              <updated>2026-12-04T15:00:00+01:00</updated>
              <published>2026-12-03T11:00:00+01:00</published>
              <link rel="enclosure" href="secrets.zip"/>
              <link rel="alternate" href="news.html" type="text/html"/>
              <content type="xhtml"><div xmlns="http://www.w3.org/1999/xhtml">Zdanie <b>pierwsze</b>.</div></content>
            </entry></feed>"""
        val article = WebFeedParser.parse(atom.encodeToByteArray(), "https://news.example/redirected/feed").entries.single()
        assertEquals("https://news.example/articles/2026/news.html", article.url)
        assertEquals("Zdanie pierwsze.", article.summary)
        assertEquals(Instant.parse("2026-12-03T10:00:00Z").toEpochMilli(), article.date)
    }

    @Test fun rejectsEntityExpansionLimitsAndDisallowedLinks() {
        val entity = """<?xml version="1.0"?><!DOCTYPE rss [<!ENTITY token SYSTEM "file:///etc/passwd">]>
            <rss><channel><title>&token;</title></channel></rss>"""
        val encoded = entity.toByteArray(Charsets.UTF_16LE)
        assertTrue(runCatching { WebFeedParser.parse(encoded, "https://test.example/feed") }.exceptionOrNull()!!.message!!.contains("DTD"))
        val deep = "<rss><channel>" + "<item>".repeat(40) + "</item>".repeat(40) + "</channel></rss>"
        assertTrue(runCatching { WebFeedParser.parse(deep.encodeToByteArray(), "https://test.example/feed") }.isFailure)
        assertTrue(runCatching { WebFeedParser.parse(ByteArray(WEB_FEED_SOURCE_MAX + 1), "https://test.example/feed") }.isFailure)
        assertNull(WebFeedUrls.https("https://127.0.0.1/"))
        assertNull(WebFeedUrls.https("https://setup.local/"))
        assertNull(WebFeedUrls.https("https://example.com:8443/"))
        assertNull(WebFeedUrls.https("https://user:pass@example.com/"))
        assertEquals("https://example.com/feed?x=%C5%81", WebFeedUrls.subscription("https://Example.com:443/feed?x=%C5%81#abc"))
    }

    @Test fun updatesKeepReadFlagsAndOfflineHistory() {
        val sub = WebFeedCodec.new("https://test.example/feed")
        val item = WebFeedEntry("Wczoraj", "https://test.example/wczoraj", "id-1", 500L, "", true)
        val older = WebFeedEntry("Archiwum", "https://test.example/archiwum", "id-0", 350L, "", true)
        val next = WebFeedParsed("Ciekawostki", listOf(
            item.copy(url = "https://test.example/wczoraj-zmienione", title = "Poprawiony", read = false),
            WebFeedEntry("Teraz", "https://test.example/dzis", "id-2", 600L, "Nowe!")
        ))
        val merged = WebFeedHistory.merge(sub.copy(entries = listOf(item, older)), next, 2000L)
        assertEquals(listOf("Teraz", "Poprawiony", "Archiwum"), merged.entries.map { it.title })
        assertEquals(listOf(false, true, true), merged.entries.map { it.read })
        assertEquals(listOf(merged), WebFeedCodec.decode(WebFeedCodec.encode(listOf(merged))))
    }

    @Test fun cachedHistoryRemainsBoundedWithoutDroppingNewUndatedItems() {
        val sub = WebFeedCodec.new("https://example.com/feed")
        val old = (1..WEB_FEED_HISTORY).map {
            WebFeedEntry("Arch $it", "https://example.com/arch/$it", "arch-$it", it.toLong(), "", true)
        }
        val fresh = WebFeedEntry("Bez daty", "https://example.com/nowy", "nowy", null, "Otwórz")
        val saved = WebFeedHistory.merge(sub.copy(entries = old), WebFeedParsed("Kanał", listOf(fresh)), 3000L)
        assertEquals(WEB_FEED_HISTORY, saved.entries.size)
        assertTrue(fresh in saved.entries)
    }
}
