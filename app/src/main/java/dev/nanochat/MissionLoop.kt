package dev.nanochat

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal data class MissionGrant(val id: String, val step: Int, val action: MissionAction, val input: String) {
    fun permits(m: Mission, i: Int): Boolean =
        id == m.id && step == i && m.steps[i].action == action && m.steps[i].input == input && action.network
}

internal data class MissionObservation(
    val text: String, val file: String? = null, val partial: Boolean = false, val note: String = "",
    val evidence: List<MissionEvidence.Source> = emptyList(), val contentSha256: String? = null,
)

internal enum class MissionStop {
    FINISHED, SINGLE, CONSENT, USER_STEP, ERROR;
}

internal object MissionLoop {
    /**
     * The owner (ViewModel), never the plan UI, owns this execution. Commit before the next
     * tool so interruption cannot accidentally mark a running step as completed.
     */
    suspend fun run(
        initial: Mission,
        single: Boolean,
        grant: MissionGrant?,
        checkpoint: suspend (Mission) -> Unit,
        execute: suspend (Mission, Int) -> MissionObservation,
    ): MissionStop {
        require(initial.active)
        require(!OfferMission.isPilot(initial) || OfferMission.hasShape(initial))
        var m = initial
        var auth = grant
        repeat(m.steps.size + 1) {
            currentCoroutineContext().ensureActive()
            val i = m.next
            if (i < 0) return MissionStop.FINISHED
            val s = m.steps[i]
            val scopeError = if (s.action.network && MissionPlan.forbidsNetwork(m.goal))
                "Zadanie wyklucza korzystanie z internetu." else GoalWorkflow.scopeError(m,s)
            scopeError?.let { reason ->
                checkpoint(m.set(i,s.copy(status = MissionStatus.BLOCKED, detail = reason)))
                return MissionStop.ERROR
            }
            if (s.action == MissionAction.EXPORT) MissionPlan.exportDependencyError(m.steps, i)?.let { reason ->
                checkpoint(m.set(i,s.copy(status = MissionStatus.BLOCKED, detail = reason, result = "", file = null,
                    evidence = emptyList(), contentSha256 = null)))
                return MissionStop.ERROR
            }
            if (s.action == MissionAction.MANUAL) {
                checkpoint(m.set(i,s.copy(status = MissionStatus.BLOCKED, detail = s.input)))
                return MissionStop.USER_STEP
            }
            if (s.action.network && auth?.permits(m,i) != true) {
                val text = if (s.action == MissionAction.SEARCH) "Zgoda obejmuje frazę i automatyczny odczyt publicznych wyników."
                    else "Zgoda obejmuje odczyt tego publicznego adresu."
                checkpoint(m.set(i,s.copy(status=MissionStatus.BLOCKED,detail=text)))
                return MissionStop.CONSENT
            }
            // A grant belongs to one exact step and is consumed before work begins.
            auth = null
            m = m.set(i,s.copy(status=MissionStatus.RUN,result="",file=null,detail="",evidence=emptyList(),contentSha256=null))
            checkpoint(m)
            val observation = try {
                execute(m,i).also { require(it.text.isNotBlank()) { "Narzędzie nie zwróciło wyniku." } }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                checkpoint(m.set(i,s.copy(status=MissionStatus.BLOCKED,result="",file=null,evidence=emptyList(),contentSha256=null,
                    detail=e.message?.lineSequence()?.firstOrNull()?.take(240) ?: "Nie udało się wykonać kroku.")))
                return MissionStop.ERROR
            }
            val clipped = observation.text.length > MissionPlan.RESULT
            m = m.set(i,s.copy(status=if (observation.partial || clipped) MissionStatus.PARTIAL_DONE else MissionStatus.DONE,
                result=observation.text.take(MissionPlan.RESULT), file=observation.file,
                detail=(if (clipped) "Skrócono widok wyniku. " + observation.note else observation.note).take(240),
                evidence=if (s.action.network) observation.evidence else emptyList(), contentSha256=observation.contentSha256))
            checkpoint(m)
            if (single) return if (m.complete) MissionStop.FINISHED else MissionStop.SINGLE
        }
        error("Przekroczono limit kroków.")
    }
}
