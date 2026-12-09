package dev.nanochat

import org.junit.Assert.*
import org.junit.Test

class WebReaderDataTest {
    private val url = "https://example.com/news"

    @Test fun staticReaderPrefersArticleAndDropsInteractiveAndHiddenChrome() {
        val page = """
            <!doctype html><html><head><title>Tytuł zapasowy</title></head>
            <body><nav>MENU PUBLICZNE Z LINKAMI I NIECHCIANĄ REKLAMĄ DLA CZYTELNIKÓW</nav>
            <main><div>INNY WIDOCZNY SZUM POZA TREŚCIĄ ARTYKUŁU. Nie wstawiaj go do porównania.</div>
            <article><h1>Łódź i oferta</h1>
              <p data-x=">">Mieszkańcy Łodzi mogą przeczytać nowy raport. Cena biletu w dni robocze oraz w niedzielę wynosi 5 zł.</p>
              <p>W najnowszym raporcie nazwę zapisano jako &Lstrok;&oacute;d&zacute; i dokładnie <b>10%</b> oznaczono kolorem.</p>
              <script>var message = "<p>TAJNY NIEPUBLICZNY TEKST Z KODU JAVASCRIPT</p>";</script>
              <div aria-hidden="true">NIE WYŚWIETLAJ TEGO BARDZO DŁUGIEGO UKRYTEGO FRAGMENTU.</div>
              <p style="display: none">POKAZYWANIE TEGO W CYTACIE BYŁOBY BŁĘDEM ORAZ PRZECIEKIEM.</p>
              <div class="cookie-consent">PLIKI COOKIE I INNE RZECZY KTÓRYCH NIE MA W ARTYKULE</div>
              <p>Główny tekst zachowuje polskie znaki i znajduje się na stronie bez konieczności logowania.</p>
            </article></main></body></html>
        """.trimIndent()
        val article = WebReaderRules.extract(url, "text/html;charset=utf-8", page)
        assertEquals("Łódź i oferta", article.title)
        assertTrue(article.text.contains("raporcie nazwę zapisano jako Łódź i dokładnie 10%"))
        assertTrue(article.text.contains("Cena biletu w dni robocze oraz w niedzielę wynosi 5 zł."))
        for (excluded in listOf("PLIKI COOKIE", "TAJNY", "POKAZYWANIE", "UKRYTEGO", "INNY WIDOCZNY", "MENU PUBLICZNE")) {
            assertFalse("Unexpected: $excluded", excluded in article.text)
        }
    }

    @Test fun comparisonKeepsExactQuoteAndRequiresSameMetricForNumericSignal() {
        val first = "Cena biletu w dni robocze oraz w niedzielę wynosi 5 zł."
        val second = first.replace("5 zł", "7 zł")
        val unrelated = "Przeciętna kwota dopłaty w dni wolne oraz w niedzielę wynosi 9 zł."
        val result = WebReaderRules.compare(listOf(
            ReaderArticle(url, "A", listOf(first), false),
            ReaderArticle("https://example.org/", "B", listOf(second), false),
            ReaderArticle("https://example.net/", "C", listOf(unrelated), false),
        ), "Cena biletu")
        assertEquals(listOf(first), result.matches[0].snippets)
        assertEquals(listOf(second), result.matches[1].snippets)
        assertTrue(result.matches[2].snippets.isEmpty())
        assertEquals(1, result.differences.size)
        assertEquals(setOf("5 zł", "7 zł"), setOf(result.differences.single().first, result.differences.single().second))
        assertTrue(result.notes(true).contains("> $first"))
        assertTrue(result.notes(false).contains("„$first”"))
    }

    @Test fun refusesAccessControlsInsteadOfMiningHtml() {
        val content = "<article><p>Model nie może cytować właściwego artykułu, który jest celowo oznaczony jako dostępny tylko dla płacących.</p></article>"
        for (input in listOf(
            """<script type="application/ld+json">{"isAccessibleForFree":false}</script>""" + content,
            """<div class="article-paywall">Uzyskaj dostęp</div>""" + content,
        )) {
            val result = runCatching { WebReaderRules.extract(url, "text/html", input) }
            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull()?.message?.contains("nie omija") == true)
        }
    }

    @Test fun urlAndPlainTextAreBounded() {
        for (bad in listOf("http://example.org", "https://foo@example.org", "https://example.org:8080/", "https://example.com/\nfoo")) {
            assertTrue(bad, runCatching { WebReaderRules.url(bad) }.isFailure)
        }
        assertEquals(url, WebReaderRules.url("$url#details"))
        val large = (1..500).joinToString("\n") { "W próbce numer $it treść ma bezpieczny ustalony limit oraz ustalony koniec cytowania." }
        val text = WebReaderRules.extract(url, "text/plain", large)
        assertTrue(text.clipped)
        assertTrue(text.paragraphs.size <= 170)
        assertFalse(WebReaderRules.compare(listOf(text), "żółw lądowy").matches.single().snippets.isNotEmpty())
    }

    @Test fun singleAndMultipleHandoffsKeepThreeEditableSlots() {
        assertEquals(listOf(url, "", ""), WebReaderRules.seeds(url))
        val second = "https://example.net/"
        val third = "https://example.org/"
        assertEquals(listOf(url, second, third), WebReaderRules.seeds("  $url  \n$second\n\n$url\n$third\nhttps://ignored.example"))
    }

    @Test fun escapedMarkdownCannotExportPageMarkupAsRemoteContent() {
        val snippet = "Widzisz tekst <img src='https://example.org/a'> i zapis ![klik](https://example.org/b)."
        val article = ReaderArticle(url, "Tytuł <img>", listOf(snippet), false)
        val note = ReaderComparison("", listOf(ReaderMatch(article, listOf(snippet))), emptyList()).notes(true)
        assertFalse(note.contains("<img "))
        assertFalse(note.contains("![klik]("))
        assertTrue(note.contains("<$url>"))
    }
}
