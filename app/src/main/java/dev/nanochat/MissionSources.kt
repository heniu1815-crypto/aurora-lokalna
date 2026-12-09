package dev.nanochat

import java.net.URI
import java.text.Normalizer
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal data class MissionSource(val link: String,val title: String)
internal data class MissionRead(
    val articles: List<ReaderArticle>, val attempted: Int, val failed: Int, val target: Int,
)

internal object MissionSources {
    const val TARGET = 3
    const val MAX_ATTEMPTS = 6
    private val words = Regex("[\\p{L}\\p{N}]+")
    private val marks = Regex("\\p{M}+")
    private fun tokens(text: String): Set<String> = words.findAll(
        Normalizer.normalize(text.lowercase(Locale.ROOT),Normalizer.Form.NFD).replace(marks,"").replace('ł','l')
    ).map { it.value }.filter { it.length >= 3 }.take(40).toSet()
    private val multi = setOf("co.uk","org.uk","com.au","co.jp","com.pl","org.pl","net.pl","gov.pl","edu.pl","com.br")
    fun family(rawHost: String): String {
        val parts = rawHost.lowercase(Locale.ROOT).trim('.').split('.')
        val last = parts.takeLast(2).joinToString(".")
        return if (last in multi && parts.size > 2) parts.takeLast(3).joinToString(".") else last
    }

    /** Provider order matters most; match query terms in title/path to break close ties. */
    fun rank(query: String, results: List<MissionSource>): List<String> {
        val wanted = tokens(query)
        val paths = results.take(20).mapIndexedNotNull { order,r ->
            val (url,host) = WebSearchLogic.resultTarget(r.link) ?: return@mapIndexedNotNull null
            val path = URI(url).rawPath.orEmpty()
            if (Regex("(?i)\\.(?:zip|tar|gz|apk|exe|docx|xlsx|pdf|jpg|png)$").containsMatchIn(path) ||
                path.split('/').any { it.lowercase(Locale.ROOT) in setOf("login","signin","checkout","logout","register","subscribe") })
                return@mapIndexedNotNull null
            val score = order*3 - tokens(r.title + " " + path).count { it in wanted }.coerceAtMost(6)*2
            Triple(url.substringBefore('#'),family(host),score)
        }.distinctBy { it.first }.sortedBy { it.third }
        val representative = paths.distinctBy { it.second }
        return (representative + paths.filter { it !in representative }).map { it.first }.take(MAX_ATTEMPTS)
    }

    suspend fun read(
        links: List<String>,
        sourceTarget: Int,
        progress: (attempted: Int, read: Int, limit: Int) -> Unit,
        fetch: suspend (String) -> ReaderArticle,
    ): MissionRead {
        val valid = links.distinct().take(MAX_ATTEMPTS)
        val target = sourceTarget.coerceIn(1,TARGET)
        val articles = mutableListOf<ReaderArticle>()
        var attempts = 0
        var failures = 0
        for (link in valid) {
            currentCoroutineContext().ensureActive()
            if (articles.size >= target) break
            attempts++
            progress(attempts,articles.size,valid.size)
            try {
                val a = fetch(link)
                require(URI(a.url).host != null)
                if (articles.any { it.url.substringBefore('#') == a.url.substringBefore('#') }) continue
                articles += a
            } catch (e: CancellationException) { throw e }
            catch (e: PrivacyNetworkBlocked) { throw e }
            catch (_: Exception) { failures++ }
        }
        return MissionRead(articles.toList(),attempts,failures,target)
    }
}
