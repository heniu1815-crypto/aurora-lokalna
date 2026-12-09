package dev.nanochat

import org.junit.Assert.*
import org.junit.Test

class CodeRegressionTest {
    private val cases = """{"cases":[
        {"id":"puste","args":["",0],"expected":[]},
        {"id":"remis","args":["kot pies pies kot",2],"expected":["kot","pies"]},
        {"id":"liczba","args":[3],"expected":{"suma":3,"reszta":null}},
        {"id":"brak","args":[],"expected":null}
    ]}"""

    @Test fun comparesJsonIgnoringObjectKeyOrderAndNumericNotationOnly() {
        val result = CodeRegression.compare(cases, """{"outputs":{
            "puste":[],"remis":["pies","kot"],"liczba":{"reszta":null,"suma":3.0e0}
        }}""")
        assertEquals(listOf(CodeRegression.Status.MATCH, CodeRegression.Status.MISMATCH,
            CodeRegression.Status.MATCH, CodeRegression.Status.MISSING), result.rows.map { it.status })
        assertEquals(2, result.matched)
        assertFalse(result.executionConfirmed)
        assertTrue(result.label().contains("Nie uruchomiono kodu"))
    }

    @Test fun explicitNullIsNotAMissingValueAndNumericStringIsNotANumber() {
        val result = CodeRegression.compare(cases, """{"outputs":{"brak":null,"liczba":{"suma":"3","reszta":null}}}""")
        assertEquals(CodeRegression.Status.MATCH, result.rows.last().status)
        assertEquals(CodeRegression.Status.MISMATCH, result.rows[2].status)
    }

    @Test fun rejectsDuplicateCaseIdsUnknownResultsAndForgedExecutionMetadata() {
        assertRejected { CodeRegression.fixtures(cases.replace("remis", "puste")) }
        assertRejected { CodeRegression.compare(cases, """{"outputs":{"x":1}}""") }
        assertRejected { CodeRegression.compare(cases, """{"outputs":{},"executionConfirmed":true}""") }
        assertRejected { CodeRegression.compare(cases, """{"outputs":{"brak":null,"brak":null}}""") }
    }

    @Test fun handlesPolishUnicodeExactlyAndNeverExecutesCodeLookingStrings() {
        val fixture = """{"cases":[{"id":"test","args":["żółć"],"expected":"function exit() { return 7 }"}]}"""
        val result = CodeRegression.compare(fixture, """{"outputs":{"test":"function exit() { return 7 }"}}""")
        assertEquals(1, result.matched)
        assertFalse(result.executionConfirmed)
        assertEquals(JsonValue.Str("żółć"), CodeRegression.fixtures(fixture).single().args.single())
    }

    @Test fun rejectsOversizedInputsAndExtremeNumbers() {
        assertRejected { CodeRegression.compare(" ".repeat(32769), """{"outputs":{}}""") }
        assertRejected { CodeRegression.compare(cases, """{"outputs":{"brak":1e3000}}""") }
        assertRejected { CodeRegression.fixtures("""{"cases":[{"id":"x","args":[0,1,2,3,4,5,6,7,8],"expected":[] }]}""") }
    }

    private fun assertRejected(block: () -> Any) {
        assertNotNull(runCatching(block).exceptionOrNull())
    }
}
