package dev.nanochat

import org.junit.Assert.*
import org.junit.Test
import java.security.MessageDigest

class DataAgentToolTest {
    private val profile = """{"op":"profile","source":"Zażółć.CSV"}"""
    private val group = """{"op":"group","source":"kwoty.csv","key":"Grupa","value":"Kwota netto"}"""
    private val reconcile = """{"op":"reconcile","source":"lewy.csv","other":"prawy.csv","key":"id"}"""

    @Test fun canonicalSchemaExactAndPathsAreRejectedBeforeAnyRead() {
        assertEquals(profile, DataAgentTool.canonical("""{ "source":"Zażółć.CSV", "op":"profile" }"""))
        assertEquals(listOf("lewy.csv","prawy.csv"), DataAgentTool.files(reconcile))
        assertEquals(group, DataAgentTool.canonical(group))
        val bad = listOf("""{"op":"profile","source":"../lewy.csv"}""",
            """{"op":"profile","source":"folder\\lewy.csv"}""",
            """{"op":"profile","source":"a.csv","source":"b.csv"}""",
            """{"op":"group","source":"a.csv","key":"x","value":2}""",
            """{"op":"profile","source":"a.csv","other":"b.csv"}""",
            """{"op":"reconcile","source":"a.csv","other":"a.csv","key":"x"}""")
        bad.forEach { raw ->
            var called = false
            assertTrue(runCatching { DataAgentTool.run(raw) { called = true; "" } }.isFailure)
            assertFalse(called)
        }
    }

    @Test fun profileHandlesBomQuotedMultilineAndReportsActualRecordsAndMissing() {
        val content = "\uFEFFid;\"Opis;a\";Cena\r\n" +
            "1;\"wiersz 1\r\nwiersz 2\"\" z cudzysłowem\";1,20\r\n" +
            "2;;\r\n2;;\r\n3;bez ceny\r\n4;x;5,2;nadmiar\r\n"
        val output = DataAgentTool.run(profile) { content }
        assertTrue(output.contains("5 rekordów danych"))
        assertTrue(output.contains("Braki w komórkach: 5; rekordy o innej szerokości: 2; nadmiarowe komórki: 1."))
        assertTrue(output.contains("Identyczne rekordy: 1 powtórzeń ponad pierwszy zapis"))
        assertTrue(output.contains("rek. 3 (linia 4), rek. 4 (linia 5)"))
        assertTrue(output.contains("rek. 5 (linia 6): 2 kolumn"))
        assertTrue(output.contains("„Opis;a”"))
        val hash = MessageDigest.getInstance("SHA-256").digest(content.encodeToByteArray()).joinToString("") { "%02x".format(it) }
        assertTrue(output.contains("SHA-256 tekstu UTF-8: $hash"))
    }

    @Test fun groupWithPolishDecimalCommaNbspAndNoFormulaExecution() {
        val text = "Grupa;Kwota netto\nA;1\u00A0234,56\nA;-234,56\nA;+0,03\n" +
            "a;0,2\nA;=SUM(1,2)\nA;\n;99,9\nB;Niepodana\n"
        val output = DataAgentTool.run(group) { text }
        assertTrue(output.contains("„A”: rekordy 5, użyte 3, puste 1, nieliczbowe 1; suma 1000,03, min -234,56, max 1234,56"))
        assertTrue(output.contains("„a”: rekordy 1, użyte 1"))
        assertTrue(output.contains("Suma wszystkich liczb z niepustym kluczem: 1000,23."))
        assertTrue(output.contains("rekordy bez grupy: 1"))
        assertTrue(output.lines().any { it.startsWith("> Wynik częściowy:") })
        assertFalse(output.contains("=SUM"))
    }

    @Test fun reconcileNeverSilentlyJoinsDuplicateKeysOrNormalizesLeadingZero() {
        val left = "id,Zapas,tylkoA\r\n001,7,A\r\n02,2,B\r\nX,5,B\r\nX,6,B\r\n,Y,D\r\n7,\"stary, tekst\",C"
        val right = "Zapas\tid\ttylkoB\n8\t001\tA\n3\t2\tB\n6\tX\tB\nnowy\t7\tC"
        val output = DataAgentTool.run(reconcile) { if (it == "lewy.csv") left else right }
        assertTrue(output.contains("Dopasowane pojedyncze klucze: 2; zmienione rekordy: 2"))
        assertTrue(output.contains("Tylko w A: 1; tylko w B: 1."))
        assertTrue(output.contains("Duplikaty klucza: A 1 (2 rekordów), B 0 (0 rekordów)."))
        assertTrue(output.contains("„X” · A: rek. 4 (linia 4), rek. 5 (linia 5) · B: rek. 4 (linia 4)"))
        assertTrue(output.contains("„02”: rek. 3"))
        assertTrue(output.contains("„2”: rek. 3"))
        assertTrue(output.contains("„Zapas”: „stary, tekst” → „nowy”"))
        assertTrue(output.lines().any { it.startsWith("> Wynik częściowy:") })
    }

    @Test fun malformedHeadersAndNonRfcQuotesFailWithDeterministicDiagnosis() {
        val wrongWidth = "Grupa;Kwota netto\nA\nB;2"
        assertTrue(runCatching { DataAgentTool.run(group) { wrongWidth } }
            .exceptionOrNull()!!.message!!.contains("rekord 2, linia 2"))
        val ambiguous = "Grupa;Kwota netto,Data\nA;3,2025"
        assertTrue(runCatching { DataAgentTool.run(group) { ambiguous } }
            .exceptionOrNull()!!.message!!.contains("niejednoznaczny separator"))
        assertTrue(runCatching { DataAgentTool.run(profile) { "a,b\n1,\"otwarty" } }.isFailure)
        assertTrue(runCatching { DataAgentTool.run(profile) { "a,b\n1,\"tekst\"x" } }.isFailure)
        assertTrue(runCatching { DataAgentTool.run(group) { "Grupa;Grupa\nA;1" } }.isFailure)
        assertTrue(runCatching { DataAgentTool.run(profile) { "a,b\n1,2\n".plus("ą".repeat(66_000)) } }.isFailure)
    }

    @Test fun displayLimitDoesNotLowerCoverageOrDropCounts() {
        val text = "Grupa;Kwota netto\n" + (1..80).joinToString("\n") { i ->
            "Grupa-$i-${"#".repeat(65)};1,00"
        }
        val output = DataAgentTool.run(group) { text }
        assertTrue(output.length < 12_000)
        assertTrue(output.contains("Liczba grup: 80"))
        assertTrue(output.contains("Suma wszystkich liczb z niepustym kluczem: 80"))
        assertTrue(output.contains("Widok został skrócony"))
        assertFalse(output.lines().any { it.startsWith("> Wynik częściowy:") })
    }

    @Test fun guidedColumnsKeepsExactHeadersAndQuotedSeparators() {
        assertEquals(listOf(" numer ", "Kwota, netto", "Żółć"),
            DataAgentTool.columns(" numer ;\"Kwota, netto\";Żółć\r\n1;2;x"))
        assertTrue(runCatching { DataAgentTool.columns("x;x\nA;B") }.isFailure)
    }
}
