package dev.nanochat

import org.junit.Assert.*
import org.junit.Test

class DocumentRequestTest {
    @Test fun exactPixelReportRoutesToPdfWithoutLosingTopic() {
        assertEquals(DocumentRequest(ExportFormat.PDF, "potencjalne nisze do zarobku w internecie"),
            DocumentRequest.parse("Zbuduj w pdf potencjalne nisze do zarobku w internecie"))
    }

    @Test fun polishVariationsAndExistingSlashCommands() {
        listOf("Zrób mi PDF: Plan na weekend", "Przygotuj Plan na weekend w PDF.",
            "Stwórz plik PDF Plan na weekend", "Proszę, sporządź w formacie PDF Plan na weekend",
            "/PDF   Plan na weekend").forEach {
            assertEquals(it, DocumentRequest(ExportFormat.PDF, "Plan na weekend"), DocumentRequest.parse(it))
        }
        assertEquals(DocumentRequest(ExportFormat.DOCX, ""), DocumentRequest.parse("/docx"))
        assertEquals(DocumentRequest(ExportFormat.HTML, "opis"), DocumentRequest.parse("/artefakt opis"))
        assertEquals(DocumentRequest(ExportFormat.HTML, "opis"), DocumentRequest.parse("/html opis"))
        assertEquals(DocumentRequest(ExportFormat.XLSX, "Lista"), DocumentRequest.parse("Utwórz XLSX: Lista"))
    }

    @Test fun noAccidentalNetworkOrReadRouting() {
        listOf("co to pdf?", "przeczytaj plik pdf", "Zbuduj PDF czytnik z zakładkami", "/pdf-tekst Treść",
            "/moj.pdf tekst", "Czy stworzysz pdf?", "/zadanie przygotuj raport w PDF",
            "Napisz program w HTML", "Utwórz CSV z tabelą, ale nie zapisuj pliku",
            "Napisz poradnik o CSS w HTML").forEach {
            assertNull(it, DocumentRequest.parse(it))
        }
        assertNull(DocumentRequest.parse("Zbuduj w PDF raport", allowNatural = false))
    }

    @Test fun naturalFileRequestsReachTheSameRouterAsSlashCommands() {
        assertEquals(DocumentRequest(ExportFormat.HTML, "zestawienie kosztów"),
            DocumentRequest.parse("Utwórz w Aurorze prawdziwy artefakt HTML: zestawienie kosztów"))
        assertEquals(DocumentRequest(ExportFormat.CSV, "„QA Aurora Zapas”, nie wklejaj samego kodu ani tabeli w czacie."),
            DocumentRequest.parse("Utwórz nowy artefakt CSV „QA Aurora Zapas”, nie wklejaj samego kodu ani tabeli w czacie."))
        assertEquals(DocumentRequest(ExportFormat.PDF, "podsumowanie: 80 zł za bilety."),
            DocumentRequest.parse("Przygotuj podsumowanie w PDF: 80 zł za bilety."))
        assertEquals(DocumentRequest(ExportFormat.HTML, "zestawienie kosztów"),
            DocumentRequest.parse("Utwórz artefakt: zestawienie kosztów"))
        assertEquals(DocumentRequest(ExportFormat.PDF, "Plan"),
            DocumentRequest.parse("Zrób mi nowy plik PDF Plan"))
    }

    @Test fun naturalEmptyCsvPreservesTheQuotedIntentAndProducesOnlyTheHeader() {
        val request = DocumentRequest.parse(
            "Utwórz pusty plik CSV. Nagłówki: ID, Miasto, Kwota. Nie dodawaj danych. Bez internetu."
        )!!
        assertEquals(ExportFormat.CSV, request.format)
        val table = DocumentTableRequest.plan(request.brief) as DocumentTableRequest.Literal
        assertEquals(',', table.delimiter)
        assertEquals(listOf(listOf("ID", "Miasto", "Kwota")), OfficeFiles.rows(table.csv, input = OfficeTableInput.CSV))
        assertNull(DocumentRequest.parse("Podaj tekst nagłówka CSV dla kolumn ID, Miasto, Kwota. Nie twórz pliku. Bez internetu."))
    }

    @Test fun unsupportedInteractivePreviewDoesNotBecomeAStaticSuccess() {
        val request = DocumentRequest.parse("Utwórz w Aurorze prawdziwy artefakt HTML „Licznik prób Aurora QA” z podglądem w aplikacji, nie wklejaj tylko kodu. Ma działać bez internetu i bibliotek. Pokaż stan początkowy 0 oraz przyciski Dodaj i Resetuj. Dodaj za każdym razem zwiększa licznik o 1, Resetuj wraca do 0. Nie modyfikuj istniejących plików.")
        assertEquals(ExportFormat.HTML, request?.format)
        assertTrue(DocumentRequest.needsInteractivePreview(request!!.brief))
        assertFalse(DocumentRequest.needsInteractivePreview("Statyczny raport o projektowaniu interaktywnych aplikacji bez JavaScriptu."))
        assertEquals(DraftProblem.META, DraftQuality.problem("Oto podgląd licznika w aplikacji.", ExportFormat.HTML))
        assertEquals(DraftProblem.ARTIFACT, DraftQuality.problem("# Raport", ExportFormat.HTML))
        assertNull(DraftQuality.problem("# Raport\n## Wnioski\nZażółć gęślą jaźń.", ExportFormat.HTML))
    }

    @Test fun exactRecoveryAndBoundedContext() {
        assertTrue(LocalInferenceRecovery.isComputeFailure("error code 5-COMPUTE_ERROR: inference failed"))
        assertFalse(LocalInferenceRecovery.isComputeFailure("RESOURCE_EXHAUSTED/quota"))
        assertFalse(LocalInferenceRecovery.isComputeFailure("other unspecified error 5"))
        assertEquals(872, LocalInferenceRecovery.maxOutput(4000, 3000, 1024))
        assertEquals(768, LocalInferenceRecovery.maxOutput(4000, 1000, 768))
        assertThrows(IllegalArgumentException::class.java) { LocalInferenceRecovery.maxOutput(4000, 3900, 768) }
    }

    @Test fun englishDocumentRequestsPreserveBriefAndExplicitFormat() {
        assertEquals(DocumentRequest(ExportFormat.PDF, "a training plan"),
            DocumentRequest.parse("Please create a PDF: a training plan"))
        assertEquals(DocumentRequest(ExportFormat.PDF, "a training plan"),
            DocumentRequest.parse("Create a training plan as a PDF."))
        assertEquals(DocumentRequest(ExportFormat.CSV, "Expenses"),
            DocumentRequest.parse("Generate a CSV file: Expenses"))
    }

    @Test fun englishTechnicalQuestionsAndNegationsDoNotCreateFiles() {
        listOf("How do I write a PDF?", "Create a PDF viewer", "Write an HTML editor",
            "Create a PDF: plan, but don't save a file.",
            "Create a PDF for the plan without generating a file.").forEach {
            assertNull(it, DocumentRequest.parse(it))
        }
        assertTrue(DocumentRequest.needsInteractivePreview("Build an interactive dashboard"))
        assertFalse(DocumentRequest.needsInteractivePreview("Training plan for the team"))
    }
}
