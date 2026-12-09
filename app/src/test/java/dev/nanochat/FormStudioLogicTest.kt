package dev.nanochat

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class FormStudioLogicTest {
    @Test fun requiredTypedValuesAreStrict() {
        val date = FormField("date", "Data", FormFieldType.DATE, true)
        val amount = FormField("amount", "Kwota", FormFieldType.NUMBER, true)
        val flag = FormField("flag", "Zgoda", FormFieldType.BOOLEAN, true)
        assertNotNull(FormStudioLogic.fieldError(date, ""))
        assertNotNull(FormStudioLogic.fieldError(date, "29.02.2027"))
        assertNull(FormStudioLogic.fieldError(date, "29.02.2028"))
        assertNotNull(FormStudioLogic.fieldError(date, "01.01.0000"))
        assertNotNull(FormStudioLogic.fieldError(amount, "1 234,50 PLN"))
        assertNotNull(FormStudioLogic.fieldError(amount, "1e9"))
        assertNull(FormStudioLogic.fieldError(amount, "+001234.50"))
        assertEquals("1234,50", FormStudioLogic.normalized(amount, "+001234.50"))
        assertNotNull(FormStudioLogic.fieldError(flag, ""))
        assertNull(FormStudioLogic.fieldError(flag, "Nie"))
    }

    @Test fun optionalGapsOmittedAndDraftMayBeInvalidTemporarily() {
        val template = FormStudioLogic.builtIns().first { it.title == "Protokół" }
        val empty = FormDraft("draft", "Szkic A", template, emptyMap(), 1234)
        assertNull(FormStudioLogic.draftShapeError(empty))
        assertEquals(listOf("Data", "Temat", "Ustalenia"), FormStudioLogic.incomplete(empty).map { it.first })
        val filled = empty.copy(values = mapOf("data" to "06.12.2026", "temat" to "Spotkanie", "ustalenia" to "Zażółć\nZłość"))
        assertTrue(FormStudioLogic.incomplete(filled).isEmpty())
        assertEquals(listOf("Data", "Temat", "Ustalenia"), FormStudioLogic.displayFields(filled).map { it.first })
    }

    @Test fun roundTripPreservesHistoricTemplateSnapshot() {
        val form = FormStudioLogic.builtIns()[1]
        val working = FormDraft("draft", "Notatka Jacka", form, mapOf("data" to "niedokończ", "tresc" to "Żółć\nB"), 1234)
        val state = FormStudioState(listOf(form.copy(title = "Zmieniony szablon", fields = form.fields.drop(1))), listOf(working))
        assertEquals(state, FormStudioCodec.decode(FormStudioCodec.encode(state)))
        assertEquals("Notatka", state.drafts.single().form.title)
    }

    @Test fun ignoresNoErrorsOnMalformedRestore() {
        val form = FormStudioLogic.builtIns()[1]
        val broken = FormDraft("draft", "Notatka", form, mapOf("ghost" to "nieistniejące pole"), 1234)
        assertTrue(runCatching { validateFormStudioBackup(FormStudioCodec.encode(FormStudioState(listOf(form), listOf(broken)))) }.isFailure)
        val duplicate = FormStudioState(listOf(form, form), emptyList())
        assertTrue(runCatching { validateFormStudioBackup(FormStudioCodec.encode(duplicate)) }.isFailure)
        val renamed = form.copy(fields = form.fields.map { it.copy(label = "TO SAMO") })
        assertNotNull(FormStudioLogic.templateError(renamed))
        assertTrue(runCatching { validateFormStudioBackup(JSONObject().put("v", 2).toString().encodeToByteArray()) }.isFailure)
    }
}
