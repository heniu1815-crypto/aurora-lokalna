package dev.nanochat

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class GoalWorkflowTest {
    private val request = GoalRequest.parse("Porównaj pliki a.txt i b.txt | Raport PDF zawiera obie nazwy")
    private fun mission(vararg steps: MissionStep, spec: GoalSpec = request.spec) =
        MissionPlan.new(request.objective,steps.toList(),true,spec)

    @Test fun requiresExplicitCriterionAndDefaultsToLocal() {
        assertEquals(GoalScope.LOCAL,request.spec.scope)
        assertTrue(runCatching { GoalRequest.parse("Sam opis") }.isFailure)
        assertTrue(runCatching { GoalRequest.parse("Sam opis | nie") }.isFailure)
        assertTrue(runCatching { GoalRequest.parse("Sam opis | konkretna kontrola | zawsze i wszędzie") }.isFailure)
        val public = GoalRequest.parse("Zbierz cytaty | Trzy podane cytaty | internet")
        assertEquals(GoalScope.PUBLIC_WEB,public.spec.scope)
        val escaped = GoalRequest("Zapisz a.txt",GoalSpec("Sprawdź znak | w treści"))
        assertEquals(escaped,GoalRequest.parse(escaped.command().removePrefix("/cel ")))
    }

    @Test fun completedStepsStillNeedHumanDecisionAndSurviveCodec() {
        val step = MissionStep(MissionAction.CALC,"Policz wynik","2+2",MissionStatus.DONE,"2+2 = 4")
        val pending = mission(step)
        assertTrue(pending.complete)
        assertFalse(pending.replaceable)
        assertTrue(GoalWorkflow.canAccept(pending))
        assertEquals(pending,MissionPlan.decode(MissionPlan.encode(pending)))
        val decided = GoalWorkflow.review(pending,true,1_000)
        assertTrue(decided.replaceable)
        assertFalse(decided.active)
        assertEquals(GoalDecision.ACCEPTED,decided.goalSpec?.decision)
        assertEquals(decided,MissionPlan.decode(MissionPlan.encode(decided)))
        assertTrue(runCatching { GoalWorkflow.review(decided,false,2_000) }.isFailure)
        val legacy = MissionPlan.new("Stary zapis",listOf(step),true)
        assertEquals(legacy,MissionPlan.decode(MissionPlan.encode(legacy)))
        assertTrue(legacy.replaceable)
    }

    @Test fun noAcceptanceOnPartialSkippedOrManuallyBypassedAutomaticStep() {
        for (status in listOf(MissionStatus.PARTIAL_DONE,MissionStatus.SKIP,MissionStatus.MANUAL_DONE)) {
            val incomplete = mission(MissionStep(MissionAction.CALC,"Policz wynik","2+2",status,"Próba"))
            assertTrue(incomplete.complete)
            assertFalse(GoalWorkflow.canAccept(incomplete))
            assertTrue(runCatching { GoalWorkflow.review(incomplete,true,1_000) }.isFailure)
            assertEquals(GoalDecision.NOT_MET,GoalWorkflow.review(incomplete,false,1_000).goalSpec?.decision)
        }
        assertFalse(GoalWorkflow.canAccept(mission(MissionStep(MissionAction.EXPORT,"Zapisz PDF","pdf",MissionStatus.DONE))))
        val manual = mission(MissionStep(MissionAction.MANUAL,"Sprawdź papier","Porównaj podpisy",MissionStatus.MANUAL_DONE))
        assertTrue(GoalWorkflow.canAccept(manual))
    }

    @Test fun localScopeBlocksWebEvenWithAnExactGrant() = runBlocking {
        val step = MissionStep(MissionAction.SEARCH,"Znajdź źródło","publiczna fraza")
        val m = mission(step)
        var executed = false
        var state = m
        val stop = MissionLoop.run(m,false,MissionGrant(m.id,0,step.action,step.input),{ state = it }) { _,_ ->
            executed = true
            MissionObservation("nie powinno nastąpić")
        }
        assertFalse(executed)
        assertEquals(MissionStop.ERROR,stop)
        assertEquals(MissionStatus.BLOCKED,state.steps.single().status)
        assertTrue(state.steps.single().detail.contains("tylko dane lokalne"))
    }

    @Test fun webScopeStillDoesNotGrantNetworkConsent() = runBlocking {
        val step = MissionStep(MissionAction.SEARCH,"Znajdź źródło","publiczna fraza")
        val m = mission(step,spec = request.spec.copy(scope = GoalScope.PUBLIC_WEB))
        var executed = false
        val stop = MissionLoop.run(m,false,null,{}) { _,_ ->
            executed = true
            MissionObservation("nie powinno nastąpić")
        }
        assertFalse(executed)
        assertEquals(MissionStop.CONSENT,stop)
    }

    @Test fun unfinishedGoalCannotAcceptOrOpenUnmentionedWorkspaceFile() {
        val m = mission(MissionStep(MissionAction.READ,"Odczytaj plik","prywatny.txt"))
        assertTrue(GoalWorkflow.scopeError(m,m.steps.single())!!.contains("nie został wskazany"))
        assertNull(GoalWorkflow.scopeError(m,MissionStep(MissionAction.READ,"Odczytaj plik","a.txt")))
        assertTrue(runCatching { GoalWorkflow.review(m,false,1_000) }.isFailure)
        val suffixed = m.copy(goal = "Odczytaj inne-a.txt")
        assertNotNull(GoalWorkflow.scopeError(suffixed,MissionStep(MissionAction.READ,"Odczytaj plik","a.txt")))
    }
}
