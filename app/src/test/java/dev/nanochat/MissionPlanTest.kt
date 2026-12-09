package dev.nanochat

import org.junit.Assert.*
import org.junit.Test

class MissionPlanTest {
    @Test fun calculatorAndExportWorkWithoutModel() {
        val steps = MissionPlan.native("Oblicz (24 + 6) / 3 i zapisz wynik w TXT")!!
        assertEquals(listOf(MissionAction.CALC,MissionAction.EXPORT),steps.map { it.action })
        assertEquals("(24 + 6) / 3",steps[0].input)
        assertEquals("txt",steps[1].input)
    }

    @Test fun diffAndPdfDoNotNeedTheModel() {
        val steps = MissionPlan.native("Porównaj a.txt i b.txt i zapisz w PDF")!!
        assertEquals(listOf(MissionAction.DIFF,MissionAction.EXPORT),steps.map { it.action })
        assertEquals("a.txt\nb.txt",steps[0].input)
        assertEquals("pdf",steps[1].input)
    }

    @Test fun protectExplicitFilenamesAndAddresses() {
        reject { MissionPlan.parse("Przeczytaj a.txt",json("READ","passwords.txt")) }
        reject { MissionPlan.parse("Przeczytaj README",json("READ","../README.txt")) }
        reject { MissionPlan.parse("Otwórz https://example.com",json("PAGE","https://example.net")) }
        assertEquals("https://example.com",MissionPlan.parse("Otwórz https://example.com",json("PAGE","https://example.com")).single().input)
    }

    @Test fun rejectUnexpectedAndUnsafeActions() {
        reject { MissionPlan.parse("Usuń plik",json("DELETE","a.txt")) }
        reject { MissionPlan.parse("Oblicz sumę",json("CALC","rm a.txt")) }
        reject { MissionPlan.parse("Zapisz w pdf",json("EXPORT","pdf")) }
        reject { MissionPlan.parse("Oblicz sumę",json("CALC","1+1").replace("\"title\"", "\"status\":\"DONE\",\"title\"")) }
    }

    @Test fun resumeNeverMarksInterruptedStepsAsDone() {
        val steps = listOf(
            MissionStep(MissionAction.CALC,"Oblicz pierwszą liczbę","2+3",MissionStatus.DONE,"5"),
            MissionStep(MissionAction.SEARCH,"Znajdź źródło","Publiczna fraza",MissionStatus.RUN),
            MissionStep(MissionAction.EXPORT,"Zapisz plik","pdf"),
        )
        val original = MissionPlan.new("Porównanie testowe",steps,true)
        val restored = MissionPlan.decode(MissionPlan.encode(original))
        assertEquals(original.id,restored.id)
        assertEquals(1,restored.next)
        assertEquals(1,restored.checked)
        assertEquals("5",restored.steps[0].result)
        assertEquals(MissionStatus.WAIT,restored.steps[1].status)
        assertTrue(restored.active)
    }

    @Test fun checkedCountDistinguishesPartialAndSkipped() {
        val test = MissionPlan.native("Policz 10 / 5")!!.single()
        val m = MissionPlan.new("Próba statusów",listOf(MissionStatus.SKIP,MissionStatus.DONE,
            MissionStatus.PARTIAL_DONE,MissionStatus.MANUAL_DONE).map { test.copy(status = it) },true)
        assertTrue(m.complete)
        assertEquals(2,m.checked)
    }

    @Test fun sourceApprovalStepCannotBeRedefinedAsSimulatedWork() {
        val s = MissionPlan.native("Wyszukaj w sieci specyfikację Pixel")!!.single()
        assertTrue(s.action.network)
        assertEquals("specyfikację Pixel",s.input)
        reject { MissionPlan.parse("Wyszukaj w sieci",json("SEARCH","linia\\ninna linia")) }
    }

    @Test fun supportsCrLfFencesAndUnambiguousValuesButRejectsUntrustedOrOfflineNetworkSteps() {
        val raw = "```JSON\r\n" + json("calc", "2+7") + "\r\n```"
        assertEquals(MissionAction.CALC, MissionPlan.parse("Oblicz 2+7", raw).single().action)
        assertThrows(IllegalArgumentException::class.java) {
            MissionPlan.parse("Bez internetu, policz 2+7", json("search", "publiczna fraza"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            MissionPlan.parse("Tajny plan", json("DELETE", "test.txt"))
        }
    }

    private fun json(action: String,input: String) =
        """{"steps":[{"action":"$action","title":"Test narzędzia","input":"$input"}]}"""
    private fun reject(f: () -> Unit) {
        try { f(); fail("Expected validation failure") } catch (_: Exception) { /* validation */ }
    }
}
