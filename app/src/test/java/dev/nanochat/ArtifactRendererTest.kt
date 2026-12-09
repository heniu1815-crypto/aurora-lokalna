package dev.nanochat

import org.junit.Assert.*
import org.junit.Test

class ArtifactRendererTest {
    @Test fun rendersDocumentAndPolishText() {
        val html = ArtifactRenderer.render(
            "# Zażółć gęślą jaźń\n\n- **Tak**\n- *Nie*\n\n3. Trzeci\n4. Czwarty\n\n> Cytat\n\n~~~html\n<x> & \"ł\"\n~~~",
            "Łódź"
        )
        assertTrue(html.contains("<title>Łódź</title>"))
        assertTrue(html.contains("<h1>Zażółć gęślą jaźń</h1>"))
        assertTrue(html.contains("<li><strong>Tak</strong></li>\n<li><em>Nie</em></li>"))
        assertTrue(html.contains("<ol start=\"3\">"))
        assertTrue(html.contains("<blockquote><p>Cytat</p></blockquote>"))
        assertTrue(html.contains("<pre><code>&lt;x&gt; &amp; &quot;ł&quot;</code></pre>"))
    }

    @Test fun tablesAlignAndRespectEscapedPipes() {
        val html = ArtifactRenderer.render("| Nazwa | Liczba |\n| :--- | ---: |\n| dosłownie \\| | 27 |\n\nKoniec.")
        assertTrue(html.contains("<th scope=\"col\" class=\"right\">Liczba</th>"))
        assertTrue(html.contains("<td>dosłownie |</td><td class=\"right\">27</td>"))
        assertTrue(html.contains("<p>Koniec.</p>"))
    }

    @Test fun maliciousInputsAreInert() {
        val html = ArtifactRenderer.render(
            """</style><script>alert('a')</script>
                |
                |<img src=x onerror=alert(1)> [klik](javascript:alert(1)) <a href="https://example.com">link</a>
                |
                |<meta http-equiv="refresh" content="0;url=https://example.com">
                |
                |&#60;script&#62;
                |""".trimMargin(), "</title><script>x</script>"
        )
        assertFalse(html.contains("<script"))
        assertFalse(html.contains("<img"))
        assertFalse(html.contains("<a "))
        assertFalse(html.contains("<meta http-equiv=\"refresh"))
        assertTrue(html.contains("&amp;#60;script&amp;#62;"))
        assertTrue(html.contains("default-src 'none'; script-src 'none'"))
    }

    @Test fun validatesBlankAndUtf8ByteLimit() {
        assertTrue(runCatching { ArtifactRenderer.render("   \n") }.isFailure)
        assertTrue(runCatching { ArtifactRenderer.render("ł".repeat(ArtifactRenderer.MAX_INPUT_BYTES / 2 + 1)) }.isFailure)
        assertTrue(ArtifactRenderer.render("<".repeat(ArtifactRenderer.MAX_INPUT_BYTES)).contains("&lt;"))
    }

    @Test fun fenceOfWrongTypeDoesNotCloseBlock() {
        val html = ArtifactRenderer.render("~~~md\n```\n# kod\n~~~\n\n## Po kodzie")
        assertTrue(html.contains("<pre><code>```\n# kod</code></pre>"))
        assertTrue(html.contains("<h2>Po kodzie</h2>"))
    }
}
