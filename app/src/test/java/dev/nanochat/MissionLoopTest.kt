package dev.nanochat

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class MissionLoopTest {
    private val calc = MissionStep(MissionAction.CALC,"Policz","1+1")
    private val search = MissionStep(MissionAction.SEARCH,"Znajdź źródła","Porównanie sprzętu")
    private val draft = MissionStep(MissionAction.DRAFT,"Opracuj wynik","Policz i opisz")
    private val export = MissionStep(MissionAction.EXPORT,"Zapisz TXT","txt")

    @Test fun activePlanContinuesWithoutAnyUiCallbacks() = runBlocking {
        var m = MissionPlan.new("Obliczenie i eksport",listOf(calc,export),true)
        val seen = mutableListOf<MissionStatus>()
        val ran = mutableListOf<Int>()
        val stop = MissionLoop.run(m,false,null,{
            m=it
            seen += it.steps[ran.size.coerceAtMost(1)].status
        }) { current,i ->
            assertEquals(MissionStatus.RUN,m.steps[i].status)
            ran += i
            if (i == 0) MissionObservation("2")
            else {
                assertEquals("2",current.steps.first().result)
                MissionObservation("Zapisano","wynik.txt")
            }
        }
        assertEquals(MissionStop.FINISHED,stop)
        assertEquals(listOf(0,1),ran)
        assertEquals(2,m.checked)
        assertEquals("wynik.txt",m.steps[1].file)
        assertTrue(MissionStatus.RUN in seen)
    }

    @Test fun planOnlyCannotExecute() = runBlocking {
        val m = MissionPlan.new("Plan bez wykonania",listOf(calc),false)
        try {
            MissionLoop.run(m,false,null,{ fail("No checkpoint") }) { _,_ -> error("Tool executed") }
            fail("Plan-only should be rejected")
        } catch (_: IllegalArgumentException) { }
    }

    @Test fun networkGrantContinuesToDraftWithoutExtraUi() = runBlocking {
        var m = MissionPlan.new("Odczytaj i podsumuj",listOf(search,draft),true)
        assertEquals(MissionStop.CONSENT, MissionLoop.run(m,false,null,{ m=it }) { _,_ ->
            error("Network tool started before approval")
        })
        assertEquals(MissionStatus.BLOCKED,m.steps.first().status)
        val grant = MissionGrant(m.id,0,MissionAction.SEARCH,search.input)
        val executed = mutableListOf<Int>()
        assertEquals(MissionStop.FINISHED,MissionLoop.run(m,false,grant,{ m=it }) { snapshot,index ->
            executed += index
            if (index == 0) MissionObservation("https://example.com/public", partial = true,note="Odczytano część")
            else {
                assertEquals(MissionStatus.PARTIAL_DONE,snapshot.steps[0].status)
                assertEquals("https://example.com/public",snapshot.steps[0].result)
                MissionObservation("Gotowy opis")
            }
        })
        assertEquals(listOf(0,1),executed)
        assertEquals(MissionStatus.PARTIAL_DONE,m.steps.first().status)
        assertEquals(1,m.checked)
    }

    @Test fun networkGrantIsBoundToCurrentQueryAndCannotAuthorizeNextSearch() = runBlocking {
        val nextSearch = search.copy(input="Inna fraza")
        var m = MissionPlan.new("Dwie frazy",listOf(search,nextSearch),true)
        val first = MissionGrant(m.id,0,MissionAction.SEARCH,search.input)
        assertEquals(MissionStop.CONSENT,MissionLoop.run(m,false,first.copy(input="stara fraza"),{ m=it }) { _,_ ->
            error("Executed mismatched grant")
        })
        val calls = mutableListOf<Int>()
        assertEquals(MissionStop.CONSENT,MissionLoop.run(m,false,first,{ m=it }) { _,i ->
            calls+=i
            MissionObservation("Odczytano")
        })
        assertEquals(listOf(0),calls)
        assertEquals(1,m.next)
    }

    @Test fun processRestartSkipsCompletedStep() = runBlocking {
        var m = MissionPlan.new("Obliczenie i eksport",listOf(calc,export),true)
        assertEquals(MissionStop.SINGLE,MissionLoop.run(m,true,null,{ m=it }) { _,_ -> MissionObservation("2") })
        m=MissionPlan.decode(MissionPlan.encode(m))
        assertEquals(MissionStop.FINISHED,MissionLoop.run(m,false,null,{ m=it }) { _,i ->
            assertEquals(1,i)
            MissionObservation("Zapisano","wynik.txt")
        })
        assertEquals(2,m.checked)
    }

    @Test fun aFailureOrManualStepIsNotACompletedTool() = runBlocking {
        var m = MissionPlan.new("Dane testowe",listOf(calc,draft),true)
        assertEquals(MissionStop.ERROR,MissionLoop.run(m,false,null,{ m=it }) { _,i ->
            assertEquals(0,i)
            error("Brakuje danych")
        })
        assertEquals("Brakuje danych",m.steps[0].detail)
        assertEquals(0,m.checked)
        m = MissionPlan.new("Dane testowe",listOf(MissionStep(MissionAction.MANUAL,"Podaj kwotę","Brakuje kwoty.")),true)
        assertEquals(MissionStop.USER_STEP,MissionLoop.run(m,false,null,{ m=it }) { _,_ -> error("manual dispatched") })
        assertEquals(0,m.checked)
    }

    @Test fun cancelCannotTurnRunningStepIntoDone() = runBlocking {
        var m = MissionPlan.new("Dane testowe",listOf(calc),true)
        try {
            MissionLoop.run(m,false,null,{ m=it }) { _,_ -> throw CancellationException("Test") }
            fail("Expected interruption")
        } catch (_: CancellationException) {}
        val restored=MissionPlan.decode(MissionPlan.encode(m))
        assertEquals(MissionStatus.WAIT,restored.steps.single().status)
        assertEquals(0,restored.checked)
    }
}
