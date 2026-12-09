package dev.nanochat

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class WebFeedInstrumentedTest {
    @Test fun androidParserAndExplicitLocalSubscriptionsStayInTheirProject() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(ctx.cacheDir, "rss-smoke-${UUID.randomUUID()}")
        val a = Workspace(File(root, "first/workspace"))
        val b = Workspace(File(root, "second/workspace"))
        try {
            val (id, rows) = WebFeedStore(a).add("https://example.com/feed")
            assertEquals(id, rows.single().id)
            assertNull(rows.single().fetchedAt)
            assertEquals(rows, WebFeedStore(a).load())
            assertTrue(WebFeedStore(b).load().isEmpty())
            val feed = """<rss><channel><title>Żółć &amp; echo</title><item><title>Łabędź</title><link>https://example.com/a</link></item></channel></rss>"""
            val parsed = WebFeedParser.parse(feed.encodeToByteArray(), rows.single().url)
            assertEquals("Żółć & echo", parsed.title)
            assertEquals("Łabędź", parsed.entries.single().title)
            val bad = """<!DOCTYPE feed [<!ENTITY x SYSTEM "file:///data/local/tmp/private">]><feed><title>&x;</title></feed>"""
            assertTrue(runCatching { WebFeedParser.parse(bad.encodeToByteArray(), rows.single().url) }.isFailure)
            assertTrue(WebFeedStore(a).remove(id).isEmpty())
        } finally { root.deleteRecursively() }
    }
}
