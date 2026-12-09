package dev.nanochat

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class MissionRestartTest {
    @Test fun restartedNetworkAlwaysStopsBeforeTransportWithoutFreshGrant() = runBlocking {
        val s = MissionStep(MissionAction.SEARCH, "Szukaj źródeł", "nawadnianie", MissionStatus.RUN)
        val run = MissionPlan.new("Badanie źródeł", listOf(s), true)
        val reloaded = MissionPlan.decode(MissionPlan.encode(run))
        assertEquals(MissionStatus.WAIT, reloaded.steps[0].status)
        var checkpointed = reloaded
        val stop = MissionLoop.run(reloaded, false, null, { checkpointed = it }) { _, _ ->
            error("Same zapisane akta nie udzielają zgody na sieć.")
        }
        assertEquals(MissionStop.CONSENT, stop)
        assertEquals(MissionStatus.BLOCKED, checkpointed.steps[0].status)
    }

    @Test fun completedInternetStepNeverResendsOnRestartBeforeExport() = runBlocking {
        val s = MissionStep(MissionAction.SEARCH, "Szukaj źródeł", "nawadnianie", MissionStatus.PARTIAL_DONE, "Cytaty")
        val export = MissionStep(MissionAction.EXPORT, "Zapisz wynik", "pdf", MissionStatus.RUN)
        val run = MissionPlan.new("Zapisz cytaty", listOf(s, export), true)
        val reloaded = MissionPlan.decode(MissionPlan.encode(run))
        var final = reloaded
        val stop = MissionLoop.run(reloaded, false, null, { final = it }) { observed, index ->
            assertEquals(1, index)
            assertFalse(observed.steps[index].action.network)
            MissionObservation("Plik z cytatami", "wynik.pdf", true)
        }
        assertEquals(MissionStop.FINISHED, stop)
        assertEquals("wynik.pdf", final.steps.last().file)
        assertEquals(MissionStatus.PARTIAL_DONE, final.steps.last().status)
    }
}
