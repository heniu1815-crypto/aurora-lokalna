package dev.nanochat

import org.junit.Assert.*
import org.junit.Test

class AgentWorkspaceOperationsTest {
    @Test fun profileDetectsExplicitPolishRequestButNotGenericChat() {
        val raw = AgentWorkspaceOperation.nativeProfile("Sprawdź jakość danych w „raport sprzedaży.csv”")!!
        assertEquals(listOf("raport sprzedaży.csv"), AgentWorkspaceOperation.DATA.files(raw))
        assertNull(AgentWorkspaceOperation.nativeProfile("Wyjaśnij czym jest plik dane.csv"))
    }

    @Test fun routineNamesCannotBeInferredFromPrefixesOrOtherFilenames() {
        val op = AgentWorkspaceOperation.DATA
        val input = op.canonical("""{"op":"reconcile","source":"a.csv","other":"b.csv","key":"ID"}""")
        op.authorize(input, "Porównaj „a.csv” oraz b.csv po ID")
        assertThrows(IllegalArgumentException::class.java) { op.authorize(input, "Porównaj tylko stary-a.csv i b.csv") }
        assertThrows(IllegalArgumentException::class.java) { op.authorize(input, "Porównaj a.csv i b.csv.bak") }
        assertThrows(IllegalArgumentException::class.java) { op.authorize(input, "Porównaj a.csv") }
    }

    @Test fun taskUsesScopedProofOperationAndSavedInputSurvivesCodec() {
        val req = """{"requirements":"wymogi.md","documents":["oferta.txt"]}"""
        val step = MissionPlan.checked(MissionStep(MissionAction.CHECKLIST,"Sprawdź zapisy",req),
            "Sprawdź ofertę oferta.txt według wymogi.md")
        assertEquals(listOf("wymogi.md","oferta.txt"), AgentWorkspaceOperation.CHECKLIST.files(step.input))
        assertEquals(step, MissionPlan.decode(MissionPlan.encode(MissionPlan.new("Kontrola dokumentów",listOf(step),true))).steps.single())
        assertThrows(IllegalArgumentException::class.java) {
            MissionPlan.checked(MissionStep(MissionAction.CHECKLIST,"Sprawdź zapisy",req), "Sprawdź ofertę oferta.txt")
        }
    }

    @Test fun guidedRecipePlansReportWithoutRequiringModelOrNetwork() {
        val goal = """/analiza-danych {"op":"group","source":"dane.csv","key":"Grupa","value":"Kwota"}"""
        val plan = MissionPlan.native(goal)!!
        assertEquals(listOf(MissionAction.DATA, MissionAction.EXPORT), plan.map { it.action })
        assertEquals("pdf", plan[1].input)
        assertTrue(plan.none { it.action.network })
    }

    @Test fun partialMeansExplicitCoverageWarning() {
        assertTrue(AgentWorkspaceOperation.hasPartial("# Raport\n> Wynik częściowy: nie wczytano jednego pliku\n"))
        assertFalse(AgentWorkspaceOperation.hasPartial("# Raport\nW jednym źródle nie znaleziono wzmianki."))
    }
}
