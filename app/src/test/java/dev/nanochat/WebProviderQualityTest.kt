package dev.nanochat

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.net.URI

class WebProviderQualityTest {
    @Test fun tavilyUsesBasicBearerPostAndSafeOptions() {
        val p=WebSearchProvider.TAVILY
        val endpoint=URI(WebSearchLogic.requestUrl(p,"Minisforum UM870 Slim"))
        val body=WebSearchLogic.requestBody(p,"Minisforum UM870 Slim","minisforum.com",WebSearchRecency.WEEK)!!
        val b=JSONObject(body)
        assertEquals("api.tavily.com",endpoint.host)
        assertEquals("/search",endpoint.path)
        assertEquals("basic",b.getString("search_depth"))
        assertEquals("week",b.getString("time_range"))
        assertFalse(b.getBoolean("include_answer"))
        assertFalse(b.getBoolean("include_raw_content"))
        assertEquals("minisforum.com",b.getJSONArray("include_domains").getString(0))
        assertTrue(WebSearchLogic.permitsRequest(endpoint,mapOf("Authorization" to "Bearer tvly-test-key"),body))
        assertFalse(WebSearchLogic.permitsRequest(URI("https://api.tavily.com.example.org/search"),mapOf("Authorization" to "Bearer tvly-test-key"),body))
        assertFalse(WebSearchLogic.permitsRequest(URI("https://api.tavily.com/search?x=1"),mapOf("Authorization" to "Bearer tvly-test-key"),body))
        assertFalse(WebSearchLogic.permitsRequest(endpoint,mapOf("Authorization" to "Bearer tvly-test-key"),null))
        assertFalse(WebSearchLogic.permitsRequest(endpoint,mapOf("Authorization" to "Bearer wrong\r\nX-Key: injected"),body))
        assertFalse(WebSearchLogic.permitsRequest(endpoint,emptyMap(),body))
    }

    @Test fun exaUsesItsOwnKeyAndEndpoint() {
        val p=WebSearchProvider.EXA
        val url=URI(WebSearchLogic.requestUrl(p,"AICore"))
        val body=WebSearchLogic.requestBody(p,"AICore","developers.google.com",WebSearchRecency.DAY)!!
        assertEquals("api.exa.ai",url.host)
        assertEquals("developers.google.com",JSONObject(body).getJSONArray("includeDomains").getString(0))
        assertTrue(JSONObject(body).has("startPublishedDate"))
        assertTrue(WebSearchLogic.permitsRequest(url,mapOf("x-api-key" to "exa-test-key"),body))
        assertFalse(WebSearchLogic.permitsRequest(url,mapOf("X-Subscription-Token" to "brave-test-key"),body))
    }

    @Test fun duckDuckGoRequestsOnlyOneSearxngEngineAndRejectsOtherProvenance() {
        val p=WebSearchProvider.DUCKDUCKGO
        val request=WebSearchLogic.requestUrl(p,"AICore",instance="https://searx.example.com")
        assertTrue("engines=duckduckgo" in request && "format=json" in request)
        val all=WebSearchLogic.parse(p,"""{"results":[
          {"title":"Jeden","url":"https://example.com/1","engine":"duckduckgo","engines":["duckduckgo"]},
          {"title":"Dwa","url":"https://example.com/2","engine":"bing","engines":["duckduckgo","bing"]},
          {"title":"Trzy","url":"https://example.com/3","engine":"google"},
          {"title":"Cztery","url":"https://example.com/4"}
        ]}""")
        assertEquals(listOf("Jeden"),all.hits.map { it.title })
        assertEquals("duckduckgo.com",URI(WebSearchLogic.duckBrowserUrl("AICore")).host)
    }

    @Test fun exactMinisforumQueryRejectsSiblingProductsAndTrackingDuplicates() {
        val example="""{"results":[
          {"title":"Minisforum UM890 Pro","url":"https://minisforum.com/products/um890","content":"Porównanie z UM870 Slim 8745H"},
          {"title":"Reklama: Mini PC","url":"https://example.com/ad","content":"UM870 8745H"},
          {"title":"Minisforum UM870 Slim Ryzen 7 8745H","url":"https://www.minisforum.com/products/minisforum-um870-slim?utm_source=abc","content":"AMD Ryzen 7 8745H"},
          {"title":"Minisforum UM870 Slim","url":"https://minisforum.com/products/minisforum-um870-slim?gclid=tracker","content":"AMD Ryzen"},
          {"title":"Ranking suszarek","url":"https://example.com/suszarki","content":"Porównanie cen"}
        ]}"""
        val result=WebQuality.filter("Minisforum UM870 Slim Ryzen 7 8745H",WebSearchLogic.parse(WebSearchProvider.TAVILY,example))
        assertEquals(1,result.hits.size)
        assertEquals("www.minisforum.com",result.hits.single().host)
        assertFalse("utm_" in result.hits.single().url)
        assertTrue(result.warning!!.contains("4 z 5"))
    }

    @Test fun rejectsLoginAndOffTopicResultPagesAfterFetch() {
        val article=ReaderArticle("https://example.com/view","Logowania i konta",listOf("Zaloguj się lub utwórz profil."),false)
        assertFalse(WebQuality.relevantPage("Android ML Kit GenAI AICore",article))
        assertNull(WebQuality.canonical("https://example.com/logowanie?mode=1"))
        val official=ReaderArticle("https://developers.google.com/ml-kit/genai","Overview of the ML Kit GenAI APIs",
            listOf("AICore may block requests with the app in the background."),false)
        assertTrue(WebQuality.relevantPage("Android ML Kit GenAI AICore działanie w tle",official))
    }

    @Test fun exaSchemaWorksWithoutRequestingProviderGeneratedFacts() {
        val result=WebSearchLogic.parse(WebSearchProvider.EXA,"""{"results":[
            {"url":"https://developers.google.com/ml-kit/genai","title":"ML Kit GenAI","publishedDate":"2026-12-01T00:00:00Z","text":"not used"}
        ]}""")
        assertEquals("",result.hits.single().excerpt)
        assertEquals("2026-12-01",result.hits.single().date)
    }
}
