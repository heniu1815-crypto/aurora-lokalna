package dev.nanochat

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.net.URI
import java.net.URLDecoder

class WebSearchLogicTest {
    @Test fun wikipediaIsExplicitlyPolishArticleSearchWithNoOtherNetworkSearch() {
        val link = URI(WebSearchLogic.requestUrl(WebSearchProvider.WIKIPEDIA, "Łódź & tramwaje", "gov.pl", WebSearchRecency.WEEK))
        assertEquals("pl.wikipedia.org", link.host)
        assertEquals("/w/api.php", link.path)
        val args = parameters(link)
        assertEquals("search", args["list"])
        assertEquals("0", args["srnamespace"])
        assertEquals("Łódź & tramwaje", args["srsearch"])
        assertFalse(args.containsKey("freshness"))
        assertFalse(args.containsKey("site"))
    }

    @Test fun braveUsesFixedTlsEndpointAndEncodesQueryAndFilters() {
        val link = URI(WebSearchLogic.requestUrl(WebSearchProvider.BRAVE, "kot&count=500", "GOV.PL", WebSearchRecency.MONTH))
        val args = parameters(link)
        assertEquals("https", link.scheme)
        assertEquals("api.search.brave.com", link.host)
        assertEquals("/res/v1/web/search", link.path)
        assertEquals("site:gov.pl kot&count=500", args["q"])
        assertEquals("12", args["count"])
        assertEquals("pm", args["freshness"])
        assertEquals("pl", args["search_lang"])
        assertFalse(link.toString().contains("Subscription"))
    }

    @Test fun searxIsOnlyConfiguredPublicHttpsWithJsonAndTimeRange() {
        val endpoint = "https://wyszukiwarka.example.org/wlasny/"
        val link = URI(WebSearchLogic.requestUrl(WebSearchProvider.SEARXNG, "przykład",
            recency = WebSearchRecency.WEEK, instance = endpoint))
        assertEquals("wyszukiwarka.example.org", link.host)
        assertEquals("/wlasny/search", link.path)
        assertEquals("json", parameters(link)["format"])
        assertEquals("week", parameters(link)["time_range"])
        assertEquals("https://wyszukiwarka.example.org/search", WebSearchLogic.searEndpoint("https://wyszukiwarka.example.org/search/"))
        assertTrue(runCatching { WebSearchLogic.requestUrl(WebSearchProvider.SEARXNG, "próba") }.isFailure)
    }

    @Test fun providerEndpointsRejectLocalAndAmbiguousAddresses() {
        val bad = listOf("http://search.example.org", "https://localhost", "https://127.0.0.1",
            "https://test.local", "https://test.internal", "https://[::1]",
            "https://search.example.org:8443", "https://u:sekret@search.example.org",
            "https://search.example.org/path?other=1", "https://search.example.org/search#hide",
            "https://search.example.org/%2e%2e/search", "https://search.example.org/../search",
            "https://api.search.brave.com/res/v1/web")
        bad.forEach { value -> assertTrue(value, runCatching { WebSearchLogic.searEndpoint(value) }.isFailure) }
        assertTrue(runCatching { WebSearchLogic.siteHost("https://gov.pl") }.isFailure)
        assertEquals("xn--d-uga0v4h.pl", WebSearchLogic.siteHost("Łódź.pl"))
    }

    @Test fun braveParsesOnlyHttpsSiteHitsAndDeduplicatesByTarget() {
        val out = WebSearchLogic.parse(WebSearchProvider.BRAVE, """
            {"type":"search","web":{"results":[
             {"title":"<b>Dobry tytuł</b>","url":"https://www.gov.pl/temat","description":"Ważne &amp; nowe","page_age":"2026-04-04T00:00:00"},
             {"title":"Duplikat","url":"https://www.gov.pl/temat#a"},
             {"title":"Fałszywa domena","url":"https://gov.pl.example.org"},
             {"title":"Fałszywa etykieta","url":"https://nogov.pl"},
             {"title":"HTTP","url":"http://gov.pl"},
             {"title":"Hasło","url":"https://gov.pl@evil.example.org"},
             {"title":"Pętla","url":"https://localhost/"},
             {"title":"Drugi poprawny wynik","url":"https://gov.pl:443/urzad"}]}}
        """.trimIndent(), "gov.pl")
        assertEquals(2, out.hits.size)
        assertEquals("Dobry tytuł", out.hits[0].title)
        assertEquals("Ważne & nowe", out.hits[0].excerpt)
        assertEquals("2026-04-04", out.hits[0].date)
        assertEquals("https://gov.pl/urzad", out.hits[1].url)
    }

    @Test fun wikipediaParsesPageIdsAndEditsAndSearShowsProviderWarning() {
        val w = WebSearchLogic.parse(WebSearchProvider.WIKIPEDIA, """
            {"query":{"search":[{"pageid":891,"title":"Łódź","snippet":"Miasto <span class='searchmatch'>Łódź</span>","timestamp":"2026-02-01T22:54:08Z"},{"pageid":-5,"title":"Błędny"}]}}
        """.trimIndent())
        assertEquals("https://pl.wikipedia.org/?curid=891", w.hits.single().url)
        assertEquals("Miasto Łódź", w.hits.single().excerpt)
        assertEquals("2026-02-01", w.hits.single().date)
        val s = WebSearchLogic.parse(WebSearchProvider.SEARXNG, """
            {"unresponsive_engines":[["engine","timeout"]],"results":[{"title":"Znalezione","url":"https://strona.example.net","content":"Wynik","publishedDate":null}]}
        """.trimIndent())
        assertEquals("strona.example.net", s.hits.single().host)
        assertNull(s.hits.single().date)
        assertTrue(s.warning.orEmpty().contains("Część silników"))
    }

    @Test fun browserFallbackStandsApartAndFiltersNeverBecomeNewParameters() {
        val uri = URI(WebSearchLogic.browserUrl("Łódź&q=fałszywe", "gov.pl", WebSearchRecency.YEAR))
        assertEquals("www.google.com", uri.host)
        val args = parameters(uri)
        assertEquals("site:gov.pl Łódź&q=fałszywe", args["q"])
        assertEquals("qdr:y", args["tbs"])
        assertEquals(3, args.size)
    }

    @Test fun snippetsStayPlainAndUntrustedAndMalformedResultsDoNotPass() {
        val source = "<script>alert(9)</script>A ‮B <b>C</b> &lt;class&gt; &#x141;"
        val clean = WebSearchText.visible(source, 100)
        assertEquals("A B C <class> Ł", clean)
        assertFalse(clean.contains("alert"))
        assertTrue(runCatching { WebSearchLogic.parse(WebSearchProvider.SEARXNG, JSONObject().put("error", "sekret").toString()) }.isFailure)
        assertTrue(runCatching { WebSearchLogic.parse(WebSearchProvider.WIKIPEDIA, """{"web":{"results":[]}}""") }.isFailure)
    }

    private fun parameters(uri: URI): Map<String, String> = uri.rawQuery.split('&').associate {
        it.substringBefore('=') to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8")
    }
}
