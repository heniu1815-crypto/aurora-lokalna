package dev.nanochat

import org.json.JSONObject
import java.util.Locale

enum class GoalScope(val key: String, val label: String) {
    LOCAL("lokalnie", "Tylko dane lokalne"),
    PUBLIC_WEB("internet", "Dane lokalne i publiczne strony"),
}

enum class GoalDecision(val label: String) {
    PENDING("Do oceny przez Ciebie"),
    ACCEPTED("Zaakceptowano przez użytkownika"),
    NOT_MET("Użytkownik oznaczył jako niespełniony"),
}

data class GoalSpec(
    val criterion: String, val scope: GoalScope = GoalScope.LOCAL, val decision: GoalDecision = GoalDecision.PENDING,
    val reviewedAt: Long? = null,
) {
    init {
        require(criterion.trim().length in 5..360 && criterion.none(GoalWorkflow::unsafeText)) {
            "Podaj konkretne kryterium odbioru od 5 do 360 znaków."
        }
        require((decision == GoalDecision.PENDING && reviewedAt == null) ||
            (decision != GoalDecision.PENDING && reviewedAt != null && reviewedAt > 0L))
    }
}

internal data class GoalRequest(val objective: String, val spec: GoalSpec) {
    init {
        require(objective.trim().length in 3..900 && objective.none(GoalWorkflow::unsafeText)) {
            "Wpisz cel od 3 do 900 znaków."
        }
    }

    /** Guided entry is lossless even when a criterion contains the compact syntax separator. */
    fun command(): String = "/cel " + JSONObject().put("cel",objective).put("kryterium",spec.criterion)
        .put("zakres",spec.scope.key).toString()

    companion object {
        const val HELP = "Wpisz /cel opis | kryterium [ | lokalnie / internet]. Bez zakresu działam lokalnie."
        fun parse(payload: String): GoalRequest {
            val value = payload.trim()
            require(value.length in 3..3_400) { HELP }
            val (objective, criterion, rawScope) = if (value.startsWith("{")) {
                val fields = (StrictJson.parse(value) as? JsonValue.Obj)?.fields ?: error(HELP)
                require(fields.keys == setOf("cel","kryterium","zakres") || fields.keys == setOf("cel","kryterium")) { HELP }
                fun str(key: String) = (fields[key] as? JsonValue.Str)?.value ?: error(HELP)
                Triple(str("cel"), str("kryterium"), if ("zakres" in fields) str("zakres") else GoalScope.LOCAL.key)
            } else {
                val parts = value.split('|',limit = 4).map(String::trim)
                require(parts.size in 2..3 && parts.all(String::isNotBlank)) { HELP }
                Triple(parts[0],parts[1],parts.getOrNull(2) ?: GoalScope.LOCAL.key)
            }
            val scope = GoalScope.entries.firstOrNull { it.key == rawScope.trim().lowercase(Locale.ROOT) }
                ?: error("Zakres celu: lokalnie albo internet. Internet nadal wymaga potwierdzania kroków.")
            return GoalRequest(objective.trim(), GoalSpec(criterion.trim(),scope))
        }
    }
}

internal object GoalWorkflow {
    fun unsafeText(c: Char) = c.isISOControl() && c !in "\r\n\t" ||
        c in '\u202A'..'\u202E' || c in '\u2066'..'\u2069'

    fun canAccept(mission: Mission): Boolean {
        if (mission.goalSpec?.decision != GoalDecision.PENDING || !mission.complete || mission.steps.isEmpty()) return false
        // Every automatic step must have a durable observation. Manual checks require the user's explicit mark.
        return mission.steps.all { step ->
            step.status == MissionStatus.MANUAL_DONE && step.action == MissionAction.MANUAL ||
                step.status == MissionStatus.DONE && step.result.isNotBlank()
        }
    }

    fun status(mission: Mission): String? {
        val spec = mission.goalSpec ?: return null
        return when {
            spec.decision != GoalDecision.PENDING -> spec.decision.label
            !mission.complete -> "Cel w realizacji"
            !canAccept(mission) -> "Wynik z brakami, cel nie został potwierdzony"
            else -> "Wynik gotowy do Twojej oceny"
        }
    }

    /** Call only from an explicit user control on the current verified mission identity. */
    fun review(mission: Mission, accepted: Boolean, reviewedAt: Long): Mission {
        val spec = checkNotNull(mission.goalSpec) { "To zadanie nie ma kryterium odbioru." }
        check(mission.complete && spec.decision == GoalDecision.PENDING) { "Cel nie jest gotowy do oceny lub został już oceniony." }
        check(!accepted || canAccept(mission)) { "Cel ma pominięte albo niepełne kroki. Nie można potwierdzić jego wykonania." }
        return mission.copy(active = false, goalSpec = spec.copy(
            decision = if (accepted) GoalDecision.ACCEPTED else GoalDecision.NOT_MET, reviewedAt = reviewedAt))
    }

    /** Defense in depth: neither model planning nor an existing network grant supersedes goal scope. */
    fun scopeError(mission: Mission, step: MissionStep): String? {
        val spec = mission.goalSpec ?: return null
        if (spec.scope == GoalScope.LOCAL && step.action.network)
            return "Ten cel dopuszcza tylko dane lokalne. Zamień lub pomiń krok internetowy."
        val files = try {
            when (step.action) {
                MissionAction.READ, MissionAction.DIFF, MissionAction.OFFER_SCAN -> step.input.lines()
                MissionAction.DATA, MissionAction.CHECKLIST -> {
                    val op = if (step.action == MissionAction.DATA) AgentWorkspaceOperation.DATA else AgentWorkspaceOperation.CHECKLIST
                    op.files(step.input)
                }
                else -> emptyList()
            }
        } catch (_: Exception) { return "Parametry lokalnego kroku nie są poprawne." }
        if (files.any { name ->
                !Regex("(?<![\\p{L}\\p{N}_.-])" + Regex.escape(name) + "(?![\\p{L}\\p{N}_.-])").containsMatchIn(mission.goal) &&
                    // Native JSON recipes selected by the user bind the decoded paths, not their serialized spelling.
                    !runCatching { AgentWorkspaceOperation.recipe(mission.goal)?.let { (op, input) -> name in op.files(input) } == true }.getOrDefault(false)
            }) return "Ten plik nie został wskazany w celu. Wybierz plik podany w jego treści."
        return null
    }

    fun encode(spec: GoalSpec) = JSONObject().put("criterion",spec.criterion).put("scope",spec.scope.name)
        .put("decision",spec.decision.name).apply { spec.reviewedAt?.let { put("reviewedAt",it) } }

    fun decode(encoded: JSONObject): GoalSpec {
        val keys = encoded.keys().asSequence().toSet()
        require(keys == setOf("criterion","scope","decision") || keys == setOf("criterion","scope","decision","reviewedAt"))
        return GoalSpec(encoded.getString("criterion"), GoalScope.valueOf(encoded.getString("scope")),
            GoalDecision.valueOf(encoded.getString("decision")), if (encoded.has("reviewedAt")) encoded.getLong("reviewedAt") else null)
    }
}
