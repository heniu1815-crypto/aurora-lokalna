package dev.nanochat

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class MissionRecipesTest {
    private val privateName = "prywatny klient.csv"
    private val completed = Mission(
        "oryginalny-identyfikator", "Wrażliwe, prywatne założenia", listOf(
            MissionStep(MissionAction.READ, "sekretny tytuł", privateName,
                MissionStatus.DONE, "surowy prywatny wynik"),
            MissionStep(MissionAction.EXPORT, "tajny raport", "pdf",
                MissionStatus.DONE, "potwierdzono", "raport klienta.pdf"),
        )
    )

    @Test fun serializationContainsOnlyFixedRecipeShape() {
        val recipe = MissionRecipes.capture(completed)
        assertEquals("aurora-recipe:1\nread\nexport.pdf", recipe)
        assertEquals(listOf("krok1"), MissionRecipes.slots(recipe).map { it.key })
    }

    @Test fun replayIsFreshInactiveAuthorizedAndContainsNoPreviousState() {
        val recipe = MissionRecipes.capture(completed)
        val newFile = "źródło 2026.csv"
        val a = MissionRecipes.preview(recipe, mapOf("krok1" to newFile), setOf(newFile))
        val b = MissionRecipes.preview(recipe, mapOf("krok1" to newFile), setOf(newFile))
        assertNotEquals(completed.id, a.id)
        assertNotEquals(a.id, b.id)
        assertFalse(a.active)
        assertFalse(a.complete)
        assertFalse(a.goal.contains(privateName))
        assertTrue(a.goal.contains("Bez internetu"))
        assertEquals(listOf(newFile, "pdf"), a.steps.map(MissionStep::input))
        assertTrue(a.steps.all { it.result.isEmpty() && it.file == null && it.detail.isEmpty() && it.evidence.isEmpty() })
        assertNull(a.goalSpec)
        assertTrue(MissionPlan.validExportLayout(a.steps))
    }

    @Test fun rejectPartialManualBlockedOrEmptyReceipts() {
        val step = completed.steps.first()
        listOf(MissionStatus.WAIT, MissionStatus.RUN, MissionStatus.PARTIAL_DONE, MissionStatus.SKIP,
            MissionStatus.MANUAL_DONE, MissionStatus.BLOCKED).forEach {
            assertThrows(IllegalArgumentException::class.java) {
                MissionRecipes.capture(completed.set(0, step.copy(status = it)))
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            MissionRecipes.capture(completed.set(1, completed.steps[1].copy(file = null)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            MissionRecipes.capture(completed.set(0, step.copy(result = "")))
        }
    }

    @Test fun rejectUnsupportedActionsAndTamperedReplays() {
        listOf(MissionAction.SEARCH, MissionAction.PAGE, MissionAction.DRAFT, MissionAction.MANUAL,
            MissionAction.OFFER_SCAN, MissionAction.OFFER_REPORT, MissionAction.DATA, MissionAction.CHECKLIST).forEach {
            assertThrows(IllegalArgumentException::class.java) {
                MissionRecipes.capture(completed.set(0, completed.steps[0].copy(action = it)))
            }
        }
        listOf("aurora-recipe:2\nread", "aurora-recipe:1\npage", "aurora-recipe:1\nexport.pdf",
            "aurora-recipe:1\ncalc\nexport.pdf\ncalc", "aurora-recipe:1\nread private.csv",
            "aurora-recipe:1\nread\n", "aurora-recipe:1\nread\nexport.csv").forEach {
            assertThrows(IllegalArgumentException::class.java) { MissionRecipes.slots(it) }
        }
    }

    @Test fun filenamesRequireExplicitPerRunSelectionAndRemainInScope() {
        val recipe = MissionRecipes.capture(completed)
        assertThrows(IllegalArgumentException::class.java) {
            MissionRecipes.preview(recipe, mapOf("krok1" to privateName), emptySet())
        }
        listOf("../a.csv", "C:\\a.csv", "a.pdf", "a.csv\nb.csv").forEach {
            assertThrows(IllegalArgumentException::class.java) {
                MissionRecipes.preview(recipe, mapOf("krok1" to it), setOf(it))
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            MissionRecipes.preview(recipe, mapOf("krok1" to "zapas.csv", "inne" to "tajne.csv"), setOf("zapas.csv"))
        }
    }

    @Test fun mixedOfflineReplayUsesIndependentSlotsAndRejectsDuplicateInputs() {
        val recipe = "aurora-recipe:1\ncalc\ndiff\nexport.md"
        val inputs = mapOf("krok1" to "12 * 8 + 4", "krok2.a" to "a.txt", "krok2.b" to "b.txt")
        val mission = MissionRecipes.preview(recipe, inputs, setOf("a.txt", "b.txt"))
        assertEquals(listOf("12 * 8 + 4", "a.txt\nb.txt", "md"), mission.steps.map(MissionStep::input))
        assertEquals(1, MissionPlan.exportSource(mission.steps, 2))
        assertThrows(IllegalArgumentException::class.java) {
            MissionRecipes.preview(recipe, inputs + ("krok2.b" to "a.txt"), setOf("a.txt", "b.txt"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            MissionRecipes.preview(recipe, inputs + ("krok1" to "USUŃ wszystko"), setOf("a.txt", "b.txt"))
        }
    }

    @Test fun replayDoesNotRunBeforeStartAndResumeDoesNotRepeatCompletedStep() = runBlocking {
        val recipe = "aurora-recipe:1\ncalc\nexport.txt"
        val plan = MissionRecipes.preview(recipe, mapOf("krok1" to "40 + 2"), emptySet())
        try {
            MissionLoop.run(plan, false, null, { fail("Unexpected checkpoint") }) { _, _ ->
                error("Inactive recipe executed")
            }
            fail("Expected the inactive preview to be rejected")
        } catch (_: IllegalArgumentException) { }
        var state = plan.copy(active = true)
        val count = mutableListOf<Int>()
        assertEquals(MissionStop.SINGLE, MissionLoop.run(state, true, null, { state = it }) { _, index ->
            count += index
            MissionObservation("40 + 2 = 42")
        })
        state = MissionPlan.decode(MissionPlan.encode(state))
        assertEquals(MissionStop.FINISHED, MissionLoop.run(state, false, null, { state = it }) { snapshot, index ->
            count += index
            assertEquals("40 + 2 = 42", snapshot.steps.first().result)
            MissionObservation("Zapisano nowy plik", file = "wynik.txt")
        })
        assertEquals(listOf(0, 1), count)
        assertEquals(2, state.checked)
    }

}
