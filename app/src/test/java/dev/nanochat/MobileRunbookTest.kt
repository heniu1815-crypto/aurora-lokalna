package dev.nanochat

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MobileRunbookTest {
    @get:Rule val folder = TemporaryFolder()

    private fun mission(vararg steps: MissionStep) = MissionPlan.new("Stary cel i prywatne materiały", steps.toList(), true)

    @Test fun reusableVersionUsesNewSelectedFilesAndNoPriorResultsOrPath() {
        val old = mission(
            MissionStep(MissionAction.READ, "Odczytaj tajne.md", "tajne.md", MissionStatus.DONE,
                result = "PRYWATNY WYNIK", file = "wynik.txt", detail = "Poprzednia zgoda"),
            MissionStep(MissionAction.DIFF, "Porównaj tajne.md", "tajne.md\noferta.md", MissionStatus.DONE),
            MissionStep(MissionAction.DRAFT, "Raport", "Skopiuj poprzedni plik tajne.md"),
            MissionStep(MissionAction.EXPORT, "Zapisz PDF", "pdf"),
        )
        val book = MobileRunbooks.capture("Porównania tygodniowe", old)
        assertEquals(2, book.fields.count { it.kind.file })
        val encoded = MobileRunbooks.encode(book)
        for (text in listOf("tajne.md", "oferta.md", "PRYWATNY WYNIK", "Poprzednia zgoda", "wynik.txt", "Stary cel")) {
            assertFalse(text, encoded.contains(text))
        }
        val reopened = MobileRunbooks.decode(encoded)
        assertEquals(book, reopened)
        val ready = MobileRunbooks.instantiate(reopened, mapOf("p1" to "nowe.md", "p2" to "draft.txt"), setOf("nowe.md", "draft.txt"))
        assertNotEquals(old.id, ready.id)
        assertFalse(ready.active)
        assertTrue(ready.steps.all { it.status == MissionStatus.WAIT && it.result.isEmpty() && it.file == null && it.evidence.isEmpty() })
        assertEquals("nowe.md\ndraft.txt", ready.steps[1].input)
        assertEquals("pdf", ready.steps.last().input)
        assertTrue(ready.steps[2].input.contains("po polsku"))
    }

    @Test fun typedDataAndChecklistRebindThroughRealValidators() {
        val old = mission(
            MissionStep(MissionAction.READ, "Odczytaj źródło", "stare.csv"),
            MissionStep(MissionAction.DATA, "Zgrupuj", """{"op":"group","source":"stare.csv","key":"Miasto","value":"Stawka"}"""),
            MissionStep(MissionAction.CHECKLIST, "Sprawdź wymagania", """{"requirements":"stare.txt","documents":["stare.csv"]}"""),
        )
        val book = MobileRunbooks.capture("Kontrola danych", old)
        assertEquals(RunbookFieldKind.CSV, book.fields.first().kind)
        val values = mapOf("p1" to "nowe.csv", "p2" to "Region", "p3" to "Kwota", "p4" to "zasady.txt")
        val fresh = MobileRunbooks.instantiate(book, values, setOf("nowe.csv", "zasady.txt"))
        val data = JSONObject(fresh.steps[1].input)
        assertEquals("nowe.csv", data.getString("source"))
        assertEquals("Region", data.getString("key"))
        assertEquals("Kwota", data.getString("value"))
        val checklist = JSONObject(fresh.steps[2].input)
        assertEquals("zasady.txt", checklist.getString("requirements"))
        assertEquals("nowe.csv", checklist.getJSONArray("documents").getString(0))
    }

    @Test fun networkNeverRetainsOldInputsAndRequiresNewOnes() {
        val old = mission(
            MissionStep(MissionAction.SEARCH, "Szukaj", "moja stara fraza", MissionStatus.DONE),
            MissionStep(MissionAction.PAGE, "Odczytaj stronę", "https://example.com/stary", MissionStatus.DONE),
        )
        val book = MobileRunbooks.capture("Przegląd publiczny", old)
        val encoded = MobileRunbooks.encode(book)
        assertFalse(encoded.contains("moja stara fraza"))
        assertFalse(encoded.contains("https"))
        assertThrows(IllegalArgumentException::class.java) {
            MobileRunbooks.instantiate(book, mapOf("p1" to "nowe pytanie"), emptySet())
        }
        val run = MobileRunbooks.instantiate(book, mapOf("p1" to "nowe pytanie", "p2" to "https://example.org/nowy"), emptySet())
        assertFalse(run.active)
        assertTrue(run.steps.all { it.action.network && it.status == MissionStatus.WAIT })
    }

    @Test fun rejectsProjectFileMismatchDuplicateAndUnexpectedFields() {
        val book = MobileRunbooks.capture("Porównania plików", mission(
            MissionStep(MissionAction.DIFF, "Porównaj oba pliki", "a.txt\nb.md"),
        ))
        for (binding in listOf(
            mapOf("p1" to "a.txt", "p2" to "spoza.md"),
            mapOf("p1" to "a.txt", "p2" to "a.txt"),
            mapOf("p1" to "../a.txt", "p2" to "b.md"),
            mapOf("p1" to "a.txt", "p2" to "b.md", "p3" to "dodatkowy"),
        )) {
            assertThrows(IllegalArgumentException::class.java) {
                MobileRunbooks.instantiate(book, binding, setOf("a.txt", "b.md", "../a.txt"))
            }
        }
        val altered = book.copy(steps = listOf(RunbookStep(MissionAction.EXPORT, emptyList(), "exe")))
        assertThrows(IllegalArgumentException::class.java) { MobileRunbooks.encode(altered) }
    }

    @Test fun offlineRecipesUseExistingStoreAndDoNotWriteDataOrPermissions() {
        val tasks = mission(MissionStep(MissionAction.READ, "Odczytaj tajne.md", "tajne.md",
            MissionStatus.DONE, result = "PRYWATNY WYNIK", detail = "Poprzednia zgoda"),
            MissionStep(MissionAction.EXPORT, "Prywatny raport", "pdf", MissionStatus.DONE,
                result = "plik zapisany", file = "wynik.pdf"))
        val store = MobileRunbookStore(folder.root)
        val book = store.saveOffline("general", "Raport cykliczny", tasks)
        val other = java.util.UUID.randomUUID().toString()
        assertNull(store.get(other, book.id))
        val fresh = MobileRunbookStore(folder.root).get("general", book.id)!!
        assertEquals(book, fresh)
        assertEquals("aurora-recipe:1\nread\nexport.pdf", fresh.offlineWire)
        val encoded = MobileRunbooks.encode(fresh)
        assertEquals(2, JSONObject(encoded).getInt("v"))
        listOf("tajne.md", "PRYWATNY WYNIK", "Poprzednia zgoda", "wynik.pdf", "Stary cel").forEach {
            assertFalse("Stored " + it, encoded.contains(it))
        }
        val replay = MobileRunbooks.instantiate(fresh, mapOf("p1" to "nowe.md"), setOf("nowe.md", "inny.md"))
        assertFalse(replay.active)
        assertTrue(replay.steps.all { it.status == MissionStatus.WAIT && it.file == null })
        assertEquals(listOf("nowe.md", "pdf"), replay.steps.map(MissionStep::input))
        assertThrows(IllegalArgumentException::class.java) {
            MobileRunbooks.instantiate(fresh, mapOf("p1" to "nowe.md"), setOf("inny.md"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            MobileRunbooks.instantiate(fresh, mapOf("p1" to "nowe.md", "inne" to "inny.md"), setOf("nowe.md", "inny.md"))
        }
    }

    @Test fun offlineRecipeCannotBePromotedByChangingThePersistenceFormatOrSteps() {
        val book = MobileRunbooks.captureOffline("Raport cykliczny", mission(
            MissionStep(MissionAction.CALC, "Policz", "1 + 1", MissionStatus.DONE, result = "2"),
        ))
        val json = JSONObject(MobileRunbooks.encode(book))
        val register = json.getJSONArray("steps").getJSONObject(0)
        register.put("action", "SEARCH")
        assertThrows(IllegalArgumentException::class.java) { MobileRunbooks.decode(json.toString()) }
        val downgrade = JSONObject(MobileRunbooks.encode(book)).put("v", 1)
        assertThrows(IllegalArgumentException::class.java) { MobileRunbooks.decode(downgrade.toString()) }
        val incomplete = mission(MissionStep(MissionAction.CALC, "Policz", "1 + 1"))
        assertThrows(IllegalArgumentException::class.java) { MobileRunbooks.captureOffline("Raport cykliczny", incomplete) }
    }

    @Test fun privateStoreIsScopedToProjectAndSurvivesReopen() {
        val store = MobileRunbookStore(folder.root)
        val alt = java.util.UUID.randomUUID().toString()
        val recipe = store.save("general", "Raport tygodniowy", mission(MissionStep(MissionAction.READ, "Czytaj", "a.md")))
        assertNull(store.get(alt, recipe.id))
        assertTrue(store.list(alt).isEmpty())
        val reopened = MobileRunbookStore(folder.root)
        assertEquals(recipe, reopened.get("general", recipe.id))
        reopened.delete("general", recipe.id)
        assertTrue(store.list("general").isEmpty())
        assertThrows(IllegalArgumentException::class.java) { reopened.list("../outside") }
    }
}
