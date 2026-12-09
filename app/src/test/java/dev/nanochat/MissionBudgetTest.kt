package dev.nanochat

import org.junit.Assert.*
import org.junit.Test

class MissionBudgetTest {
    private val ticketGoal = """Wykonaj lokalnie test Aurora QA bez internetu: (1) policz dla trzech biletów po 24 zł i jednej opłaty 8 zł łączny koszt i resztę ze 100 zł; (2) napisz krótki wniosek z tymi dwiema liczbami; (3) zapisz podsumowanie jako nowy PDF „QA bilety” i pokaż kartę pliku; (4) podaj tylko faktycznie ukończone kroki. Nic nie wysyłaj i nie zmieniaj istniejących plików."""
    private val olderGoal = """Na potrzeby testu Aurora QA bez internetu: policz 3 × 17 zł + 12 zł; napisz dwa krótkie wnioski o tym wyniku, zakładając budżet 70 zł; z tych danych przygotuj nowy PDF „Aurora QA Pętla”. W podsumowaniu wskaż, które kroki naprawdę wykonano i czy jest gotowy PDF. Nie zmieniaj istniejących plików."""

    @Test fun physicalPixelTicketTaskHasAnExecutableOfflinePlan() {
        val steps = MissionPlan.native(ticketGoal)!!
        assertEquals(listOf(MissionAction.CALC, MissionAction.CALC, MissionAction.DRAFT, MissionAction.EXPORT), steps.map { it.action })
        assertEquals("3 * 24 + 8", steps[0].input)
        assertEquals("100 - (3 * 24 + 8)", steps[1].input)
        assertEquals(2, MissionPlan.exportSource(steps, 3))
        assertEquals("pdf", steps.last().input)
        assertEquals("# QA bilety\n\nŁączny koszt to 80 zł. Z budżetu 100 zł zostaje 20 zł.", compute(ticketGoal))
    }

    @Test fun originalMissionBudgetAndTwoConclusionsArePreserved() {
        assertEquals("# Aurora QA Pętla\n\n- Łączny koszt to 63 zł.\n- Z budżetu 70 zł zostaje 7 zł.", compute(olderGoal))
    }

    @Test fun decimalExpensesAndInsufficientBudgetAreHandledWithoutGuessing() {
        val changed = ticketGoal.replace("trzech", "dwóch").replace("24 zł", "49,95 zł").replace("8 zł", "0,20 zł")
        val actual = compute(changed)
        assertTrue(actual.contains("100,1 zł"))
        assertTrue(actual.contains("Brakuje 0,1 zł"))
    }

    @Test fun unrecognizedActionsAndMissingFactsDoNotGetSilentlyDropped() {
        assertNull(MissionBudget.parse(ticketGoal.replace("Nic nie wysyłaj", "Wyślij e-mail")))
        assertNull(MissionBudget.parse(ticketGoal.replace("24 zł", "kilka złotych")))
        assertNull(MissionBudget.parse(ticketGoal.replace("(2)", "(3)")))
        assertNull(MissionBudget.parse(ticketGoal.replace("napisz krótki wniosek", "rozpisz plan wycieczki")))
    }

    @Test fun calculationsMustHaveVerifiedReceiptsBeforeADraftCanClaimThem() {
        val recipe = MissionBudget.parse(ticketGoal)!!
        val original = completedCalculations(ticketGoal)
        val bad = original.set(1, original.steps[1].copy(result = original.steps[1].input + " = 22"))
        assertThrows(IllegalStateException::class.java) { recipe.summary(bad, 2) }
        assertThrows(IllegalStateException::class.java) {
            recipe.summary(original.set(0, original.steps[0].copy(status = MissionStatus.WAIT)), 2)
        }
        assertNull(recipe.summary(original.set(2, original.steps[2].copy(input = "Inne zlecenie")), 2))
    }

    private fun compute(goal: String): String = MissionBudget.parse(goal)!!.summary(completedCalculations(goal), 2)!!

    private fun completedCalculations(goal: String): Mission {
        val steps = MissionPlan.native(goal)!!.map {
            if (it.action != MissionAction.CALC) it else
                it.copy(status = MissionStatus.DONE, result = it.input + " = " + GeneralTools.execute("kalkulator", it.input))
        }
        return MissionPlan.new(goal, steps, active = true)
    }
}
