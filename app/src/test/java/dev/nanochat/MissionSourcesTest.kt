package dev.nanochat

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class MissionSourcesTest {
    @Test fun relevantPublicResultsDiversifyDomainsAndRemoveDuplicates() {
        val rows=listOf(
            MissionSource("https://www.one.com.pl/product#part","Example purchase"),
            MissionSource("https://shop.one.com.pl/details","Example details"),
            MissionSource("https://www.one.com.pl/product#another","Example purchase"),
            MissionSource("https://two.org/docs","Example docs"),
            MissionSource("https://three.org/page","Example report"),
            MissionSource("https://two.org/login","Example login"),
            MissionSource("https://two.org/x.pdf","Example PDF"),
            MissionSource("http://insecure.example/docs","Example docs"),
            MissionSource("https://localhost/docs","Example docs"),
        )
        val chosen=MissionSources.rank("example",rows)
        assertEquals(4,chosen.size)
        assertEquals(3,chosen.take(3).map { MissionSources.family(java.net.URI(it).host) }.distinct().size)
        assertFalse(chosen.any { "#" in it || "/login" in it || it.endsWith(".pdf") })
    }

    @Test fun blockedPageAutomaticallyFallsBackAndStopsAfterThreeReadableSources() = runBlocking {
        val urls=(1..7).map { "https://example.org/page/" + it }
        val tried = mutableListOf<String>()
        val result=MissionSources.read(urls,3,{ _,_,_-> }) { u ->
            tried+=u
            if (u.endsWith("/1") || u.endsWith("/4")) error("HTTP 403")
            ReaderArticle(u,"Tytuł",listOf("Test źródła"),false)
        }
        assertEquals(urls.take(5),tried)
        assertEquals(2,result.failed)
        assertEquals(3,result.articles.size)
        assertTrue(result.articles.all { it.url in tried })
    }

    @Test fun offlinePolicyAbortsWithoutTryingAnotherSource() = runBlocking {
        var attempts = 0
        val blocked = runCatching {
            MissionSources.read(listOf("https://example.org/a","https://example.org/b"), 2, { _,_,_ -> }) {
                attempts++
                throw PrivacyNetworkBlocked()
            }
        }.exceptionOrNull()
        assertTrue(blocked is PrivacyNetworkBlocked)
        assertEquals(1, attempts)
    }

    @Test fun downloadAttemptBudgetIsHardEvenWithFailures() = runBlocking {
        val urls=(1..15).map { "https://sub.example.org/page/" + it }
        val result=MissionSources.read(urls,3,{ _,_,_-> }) { error("Unavailable") }
        assertEquals(6,result.attempted)
        assertEquals(6,result.failed)
        assertTrue(result.articles.isEmpty())
    }

    @Test fun redirectDuplicatesAreNotCountedAsMultipleSources()=runBlocking {
        val list=(1..3).map { "https://example.com/redirect/" + it }
        val r=MissionSources.read(list,3,{ _,_,_-> }) {
            ReaderArticle("https://example.com/destination","Kopia",listOf("Treść jest ta sama"),false)
        }
        assertEquals(1,r.articles.size)
        assertEquals(3,r.attempted)
    }
}
