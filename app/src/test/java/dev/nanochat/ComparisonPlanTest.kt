package dev.nanochat

import org.junit.Assert.*
import org.junit.Test

class ComparisonPlanTest {
    @Test fun offlineNeedsNoModelOrNetwork() {
        val plan = MissionPlan.comparison("przed.txt", "po.md", withSummary = false, active = true)
        assertEquals(listOf(MissionAction.DIFF, MissionAction.EXPORT), plan.steps.map { it.action })
        assertEquals("przed.txt\npo.md", plan.steps.first().input)
        assertTrue(plan.steps.none { it.action.network })
        assertEquals("pdf", plan.steps.last().input)
        assertTrue(plan.active)
        assertEquals(plan, MissionPlan.decode(MissionPlan.encode(plan)))
    }

    @Test fun optionalLocalSummaryDoesNotAutostartPlan() {
        val plan = MissionPlan.comparison("stary.txt", "nowy.txt", withSummary = true, active = false)
        assertEquals(listOf(MissionAction.DIFF, MissionAction.DRAFT, MissionAction.EXPORT), plan.steps.map { it.action })
        assertFalse(plan.active)
    }

    @Test fun rejectedDuplicateEscapingOrUnsupportedFile() {
        assertThrows(IllegalArgumentException::class.java) { MissionPlan.comparison("a.md", "a.md", true, true) }
        assertThrows(IllegalArgumentException::class.java) { MissionPlan.comparison("../a.md", "b.md", true, true) }
        assertThrows(IllegalArgumentException::class.java) { MissionPlan.comparison("a.pdf", "b.md", true, true) }
    }
}
