package dev.nanochat

import org.junit.Assert.*
import org.junit.Test
import java.security.MessageDigest
import java.util.concurrent.CancellationException

class ChecklistAgentToolTest {
    private val request = """{"requirements":"wymagania.md","documents":["oferta.txt","zalacznik.md"]}"""

    private fun result(requirements: String, offer: String?, annex: String? = "") =
        ChecklistAgentTool.run(request) {
            when (it) {
                "wymagania.md" -> requirements
                "oferta.txt" -> offer ?: error("brak")
                "zalacznik.md" -> annex ?: error("brak")
                else -> error("Nieoczekiwany odczyt: $it")
            }
        }

    @Test fun canonicalOrderAndOnlyExplicitProjectFiles() {
        val reordered = """ { "documents": ["oferta.txt", "zalacznik.md"], "requirements": "wymagania.md" } """
        assertEquals(request, ChecklistAgentTool.canonical(reordered))
        assertEquals(listOf("wymagania.md", "oferta.txt", "zalacznik.md"), ChecklistAgentTool.files(reordered))
        val seen = mutableListOf<String>()
        ChecklistAgentTool.run(request) {
            seen += it
            if (it == "wymagania.md") "Port USB-C" else "Port USB-C"
        }
        assertEquals(ChecklistAgentTool.files(request), seen)
        assertEquals(listOf("w.md", "a.txt"), ChecklistAgentTool.files("""{"requirements":"w.md","documents":["a.txt"]}"""))
    }

    @Test fun supportsLabelsCheckboxesPolishUnicodeWhitespaceAndLineProvenance() {
        val requirements = "# Kryteria\n- [ ] [Zestaw głośnomówiący] :: Zażółć gęślą\n- [x] 16 GB"
        val exact = "ZAŻÓŁĆ\u00a0  GE\u0328S\u0301LA\u0328"
        val report = result(requirements, "## Strona 12\r\n\r\nna opakowaniu: $exact\r\nPamięć: 16 GB\r\n")
        assertTrue(report.contains("1. **Zestaw głośnomówiący** (fraza: Zażółć gęślą) — Trafienie tekstowe"))
        assertTrue(report.contains("2. **16 GB** — Trafienie tekstowe"))
        assertTrue(report.contains("oferta.txt, wiersz 3, s. 12 wg nagłówka"))
        assertTrue(report.contains("na opakowaniu: $exact"))
        assertFalse(report.contains("> Wynik częściowy:"))
    }

    @Test fun respectsTokenBoundariesAndNeverJoinsSeparateLines() {
        val report = result("TPU\nSzybkie Wi-Fi", "XTPU\nTPU7\nSzybkie\nWi-Fi\nJest Szybkie Wi-Fimax.")
        assertTrue(report.contains("1. **TPU** — Brak dowodu tekstowego"))
        assertTrue(report.contains("2. **Szybkie Wi-Fi** — Brak dowodu tekstowego"))
        assertFalse(report.contains("> Wynik częściowy:"))
    }

    @Test fun prioritizesPossibleNegationButNeverRulesOnCompliance() {
        val report = result("[Pamięć] :: RAM ECC", "Podano RAM ECC.\nPrzykład: nie zapewnia RAM ECC.", "Brak RAM ECC po wymianie.")
        assertTrue(report.contains("Trafienie tekstowe: wiersze 3, pliki 2"))
        assertTrue(report.contains("Możliwe zaprzeczenie") && report.contains("Przykład: nie zapewnia RAM ECC."))
        assertTrue(report.contains("nie ocena spełnienia wymagań"))
    }

    @Test fun missingOrClippedInputHasPartialCoverageMarkerAndNoCutWordMatch() {
        val prefix = "pierwszy wiersz\n"
        val offer = prefix + "x".repeat(48_000 - prefix.length - 4) + " abcdef"
        val report = result("abc\npierwszy wiersz", offer, null)
        assertTrue(report.lineSequence().any { it.startsWith("> Wynik częściowy:") })
        assertTrue(report.contains("oferta.txt · częściowo"))
        assertTrue(report.contains("zalacznik.md · niedostępny"))
        assertTrue(report.contains("1. **abc** — Brak dowodu"))
        assertTrue(report.contains("2. **pierwszy wiersz** — Trafienie tekstowe"))
        val allMissing = result("abc", null, null)
        assertTrue(allMissing.contains("Nie sprawdzono: brak dostępnych dokumentów"))
    }

    @Test fun verifiedDigestOfExactAccessibleUtf8AndLiteralUntrustedQuote() {
        val offer = "Zażółć\r\nOpis modułu: <script>\u202e[przykład]</script>\r\n"
        val digest = MessageDigest.getInstance("SHA-256").digest(offer.toByteArray()).joinToString("") { "%02x".format(it) }
        val report = result("Opis modułu", offer)
        assertTrue(report.contains(digest))
        assertTrue(report.contains("wiersz 2"))
        assertTrue(report.contains("&lt;script&gt;[U+202E]"))
        assertFalse(report.contains("<script>"))
    }

    @Test fun reportBudgetKeepsEveryCriterionStatusAndSignalsShortenedDisplay() {
        val suffix = "B".repeat(100)
        val lines = (1..30).map { "$it moduł raportowy $suffix" }
        val requirements = lines.mapIndexed { i, line -> "[Kryterium-${i+1} ${"etykieta ".repeat(14)}] :: $line" }.joinToString("\n")
        val docs = lines.joinToString("\n") { "Nie potwierdzono ${"parametr ".repeat(15)} $it" }
        val report = result(requirements, docs, docs)
        assertTrue(report.length < 12_000)
        assertEquals(30, report.lineSequence().count { Regex("^\\d+\\. ").containsMatchIn(it) && it.contains("Trafienie tekstowe") })
        assertTrue(report.contains("Skrócono wyświetlanie"))
        assertFalse(report.contains("> Wynik częściowy:"))
    }

    @Test fun validationRejectsTraversalWrongTypesDuplicatesAndExcessCriteria() {
        val invalid = listOf(
            """{"requirements":"../wymagania.md","documents":["oferta.txt"]}""",
            """{"requirements":"wymagania.md","documents":["wymagania.md"]}""",
            """{"requirements":"wymagania.md","documents":"oferta.txt"}""",
            """{"requirements":"wymagania.md","documents":["oferta.pdf"]}""",
            """{"requirements":"wymagania.md","documents":["OFERTA.TXT","oferta.txt"]}""",
            """{"requirements":"wymagania.md","requirements":"drugi.md","documents":["oferta.txt"]}""",
            """{"requirements":"wymagania.md","documents":["oferta.txt"],"mode":"zgodność"}""",
        )
        invalid.forEach { raw ->
            assertTrue(raw, runCatching { ChecklistAgentTool.run(raw) { fail("Nie należy czytać pliku"); "" } }.isFailure)
            assertTrue(raw, runCatching { ChecklistAgentTool.canonical(raw) }.isFailure)
        }
        assertTrue(runCatching { result((1..31).joinToString("\n") { "Punkt $it" }, "") }.isFailure)
    }

    @Test fun cancellationPropagatesWithoutMisreportingAnUnavailableDocument() {
        val error = runCatching {
            ChecklistAgentTool.run(request) { if (it == "wymagania.md") "abc" else throw CancellationException() }
        }.exceptionOrNull()
        assertTrue(error is CancellationException)
    }
}
