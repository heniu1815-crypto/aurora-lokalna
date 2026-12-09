package dev.nanochat

import org.junit.Assert.*
import org.junit.Test

class DocumentTableRequestTest {
    @Test fun pixelNaturalCsvPreservesTheExactSuppliedRowsAndDelimiter() {
        val request = checkNotNull(DocumentRequest.parse(
            "Utwórz nowy artefakt CSV „QA Aurora Zapas”, nie wklejaj samego kodu ani tabeli w czacie. Kolumny nazwa,ilosc,wartosc. Dwa rekordy: Żółty papier,3,12 i Taśma,0,9. Użyj UTF-8 i przecinków; jeżeli nie możesz zapisać, powiedz to wprost. Bez internetu, nie zmieniaj istniejących plików.",
        ))
        val plan = DocumentTableRequest.plan(request.brief) as DocumentTableRequest.Literal
        assertEquals(',', plan.delimiter)
        val csv = OfficeFiles.csv(plan.csv, OfficeTableInput.CSV, plan.delimiter)
        assertEquals("\uFEFF\"nazwa\",\"ilosc\",\"wartosc\"\r\n\"Żółty papier\",\"3\",\"12\"\r\n\"Taśma\",\"0\",\"9\"\r\n", csv)
    }

    @Test fun naturalInlineSeparatorSpacesAreNotCellData() {
        val plan = DocumentTableRequest.plan(
            "kolumny Nazwa, Ilosc i 3 rekordy: Gamma, 5 i Delta, 0 i Epsilon, 18."
        ) as DocumentTableRequest.Literal
        assertEquals(listOf(listOf("Nazwa", "Ilosc"), listOf("Gamma", "5"), listOf("Delta", "0"),
            listOf("Epsilon", "18")), OfficeFiles.rows(plan.csv, input = OfficeTableInput.CSV))
    }

    @Test fun explicitCsvStillKeepsSignificantSpacesInData() {
        val input = "Nazwa,Ilosc\n\"  Gamma  \",\" 009 \""
        val plan = DocumentTableRequest.plan(input) as DocumentTableRequest.Literal
        assertEquals(listOf(listOf("Nazwa", "Ilosc"), listOf("  Gamma  ", " 009 ")),
            OfficeFiles.rows(plan.csv, input = OfficeTableInput.CSV))
    }

    @Test fun literalHeaderOnlyNeverAddsSampleRecord() {
        for (request in listOf("nazwa,ilosc,wartosc", "Utwórz tabelę. Kolumny: nazwa,ilosc,wartosc.")) {
            val plan = DocumentTableRequest.plan(request) as DocumentTableRequest.Literal
            assertEquals(listOf(listOf("nazwa", "ilosc", "wartosc")), OfficeFiles.rows(plan.csv, input = OfficeTableInput.CSV))
        }
    }

    @Test fun multilineAndQuotedDataRemainLiteralAndFormulaProtectionRemainsOn() {
        val brief = "nazwa,ilosc\n\"Bajka, i zamek\",3\n=SUM(A1),0"
        val plan = DocumentTableRequest.plan(brief) as DocumentTableRequest.Literal
        val actual = OfficeFiles.rows(OfficeFiles.csv(plan.csv, OfficeTableInput.CSV, ','), input = OfficeTableInput.CSV)
        assertEquals(listOf(listOf("nazwa", "ilosc"), listOf("Bajka, i zamek", "3"), listOf("'=SUM(A1)", "0")), actual)
    }

    @Test fun ambiguousAndUnavailableDataDoNotBecomeInventedFacts() {
        listOf("Wypisz moje faktury.", "Kolumny nazwa,ilosc. Dwa rekordy: Karton,2.",
            "Kolumny: nazwa,ilosc. Dane z pliku raport.pdf.",
            "Kolumny nazwa,ilosc. Użyj średników i przecinków.",
            "Pokaż koszty, nie dodawaj przykładowych rekordów."
        ).forEach { assertTrue(it, DocumentTableRequest.plan(it) is DocumentTableRequest.Missing) }
        assertTrue(DocumentTableRequest.plan("Wygeneruj 3 przykładowe rekordy produktów.") is DocumentTableRequest.Draft)
    }
}
