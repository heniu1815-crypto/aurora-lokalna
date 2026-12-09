package dev.nanochat

import java.net.URI
import java.net.URLDecoder
import java.text.Normalizer
import java.util.Locale

internal object WebQuality {
    private val parts = Regex("[\\p{L}\\p{N}]+")
    private val accents = Regex("\\p{M}+")
    private val model = Regex("(?i)(?=.*[a-z])(?=.*[0-9])[a-z0-9]{3,30}")
    private val ignored = setOf("czy","jak","jaki","jaka","jakie","dla","gdzie","oraz","przez","tego","jest","ktory","ktora","ktore",
        "polska","polsce","eur","pln","wiecej","lista","kiedy","moze","znajdz","wyszukaj","szukaj","kupic","najtaniej","oferty",
        "cena","cenie","specyfikacja","parametry","porownanie","recenzja","opinia","opinie","najlepszy","najlepsza","site","com",
        "the","and","for","with","find","review","reviews","official","vs")
    private val noisePath = Regex("(?i)(?:^|/)(?:search|szukaj|login|logowanie|signin|sign-in|checkout|logout|register|signup)(?:/|$)")
    private val noisyTitle = Regex("(?iu)^(?:reklama|advertisement|sponsored|wyniki wyszukiwania|search results|access denied|just a moment)(?:\\s|$|:)")
    private val tracking = setOf("gclid","fbclid","msclkid","dclid","yclid","srsltid","mc_cid","mc_eid")
    private fun tokens(text: String): Set<String> = parts.findAll(
        Normalizer.normalize(text.lowercase(Locale.ROOT),Normalizer.Form.NFD).replace(accents,"").replace('ł','l')
    ).map { it.value }.filter { it.length >= 2 }.take(1000).toSet()
    private fun decode(s: String) = runCatching { URLDecoder.decode(s,"UTF-8") }.getOrDefault(s)
    private fun queryTerms(query: String) = tokens(query.replace(Regex("(?i)\\bsite:[^ ]+"), " "))
        .filter { it.length >= 3 && it !in ignored && it.any(Char::isLetter) }.take(12)
    private fun contains(term: String, candidates: Set<String>): Boolean = term in candidates ||
        term.length >= 6 && !model.matches(term) && candidates.any {
            it.length >= 5 && !model.matches(it) && it.take(5) == term.take(5)
        }

    private fun relevance(query: String, heading: String, detail: String): Int? {
        val q = queryTerms(query)
        if (q.isEmpty()) return 0
        val strong = tokens(heading)
        val more = tokens(detail)
        val ids = q.filter(model::matches)
        if (ids.isNotEmpty() && ids.none { it in strong || it in more }) return null
        // A sibling model in the title/path is not the searched model even if
        // the summary happens to mention a shared CPU or the intended product.
        fun family(x: String): String? = Regex("^([a-z]{2,6})[0-9]{2,}[a-z0-9]*$").matchEntire(x)?.groupValues?.get(1)
        if (ids.any { id -> id !in strong && family(id)?.let { f ->
                strong.any { c -> c !in ids && family(c) == f }
            } == true }) return null
        val nStrong=q.count { contains(it,strong) }
        val nMore=q.count { contains(it,more) }
        val matched=q.count { contains(it,strong) || contains(it,more) }
        val needed = if (q.size >= 6) 2 else 1
        if (matched < needed || nStrong == 0 && nMore < 2 && q.size > 1) return null
        return nStrong*5 + nMore*2
    }

    fun canonical(raw: String): String? {
        val (url) = WebSearchLogic.resultTarget(raw) ?: return null
        val uri = URI(url)
        val path=uri.rawPath.orEmpty()
        if(noisePath.containsMatchIn(decode(path)) || uri.host in setOf("duckduckgo.com","www.google.com","search.yahoo.com","www.bing.com")
            && (path == "/" || path == "/l/")) return null
        val clean=uri.rawQuery?.split('&')?.filter {
            val key=decode(it.substringBefore('=')).lowercase(Locale.ROOT)
            key !in tracking && !key.startsWith("utm_")
        }?.joinToString("&").orEmpty()
        return "https://"+uri.host+path+(if(clean.isNotBlank()) "?$clean" else "")
    }
    fun relevantPage(query: String, article: ReaderArticle): Boolean = !noisyTitle.containsMatchIn(article.title) &&
        relevance(query,article.title + " " + decode(URI(article.url).rawPath.orEmpty()),article.text.take(12_000)) != null

    fun filter(query: String, result: WebSearchOutcome): WebSearchOutcome {
        val seen=hashSetOf<String>()
        val ranked=result.hits.mapIndexedNotNull { order,h ->
            val url = canonical(h.url) ?: return@mapIndexedNotNull null
            if (noisyTitle.containsMatchIn(h.title)) return@mapIndexedNotNull null
            val score=relevance(query,h.title + " " + decode(URI(url).rawPath.orEmpty()),h.excerpt)
                ?: return@mapIndexedNotNull null
            if (!seen.add(url.lowercaseHostOnly())) return@mapIndexedNotNull null
            (score*2-order) to h.copy(url=url)
        }.sortedByDescending { it.first }.map { it.second }
        val removed=result.hits.size-ranked.size
        val labels=listOfNotNull(result.warning,
            if (removed > 0) "Filtr dopasowania odrzucił $removed z " + result.hits.size + " wyników." else null)
        return result.copy(hits=ranked,warning=labels.joinToString(" ").ifBlank { null })
    }
    private fun String.lowercaseHostOnly(): String {
        val uri=URI(this)
        return uri.host.removePrefix("www.")+uri.rawPath.orEmpty().trimEnd('/')+"?"+uri.rawQuery.orEmpty()
    }
}
