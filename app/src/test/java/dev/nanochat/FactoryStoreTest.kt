package dev.nanochat

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FactoryStoreTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun editRevisionAndUndoDoNotRegenerateOrOverwriteDataAndLayout() {
        val dir = folder.newFolder()
        val store = FactoryStore(dir)
        val first = checkNotNull(FactoryRequests.readyRecipe("porównywarka ofert"))
        val added = store.approve(first, null)
        val source = "Oferta;Sklep;Cena;Dostawa\nA;X;5;12\nB;Z;10;12"
        val layout = FactoryLayout("Moja pracownia", false, "Łącznie")
        val edited = store.edit(added, source, "25", layout)
        val revised = FactoryProgram.parse(first.encoded.replace("\"asc\"", "\"desc\""))
        val changed = store.approve(revised, edited)
        assertEquals("B", FactoryProgram.run(changed.recipe, changed.input, changed.budget).rows.first().first())
        assertEquals(source, changed.input)
        assertEquals("25", changed.budget)
        assertEquals(layout, changed.layout)
        val reopened = FactoryStore(dir).load(added.id)
        assertEquals(changed, reopened)
        val undone = store.undo(reopened)
        assertEquals(first, undone.recipe)
        assertEquals(source, undone.input)
        assertEquals(layout, undone.layout)
        assertEquals("A", FactoryProgram.run(undone.recipe, undone.input, undone.budget).rows.first().first())
        assertEquals(listOf(undone.id to "Moja pracownia"), store.list())
        assertTrue(runCatching { store.edit(edited, source, "25", layout) }.isFailure)
        assertEquals(undone, store.load(added.id))
        assertTrue(Workspace(dir).list().isEmpty())
    }

    @Test fun toolDataCannotCrossProjectsOrSaveMalformedInput() {
        val a = FactoryStore(folder.newFolder())
        val b = FactoryStore(folder.newFolder())
        val recipe = checkNotNull(FactoryRequests.readyRecipe("porównywarka ofert"))
        val doc = a.approve(recipe, null)
        assertTrue(runCatching { b.load(doc.id) }.isFailure)
        assertTrue(runCatching { a.load("../foreign-file") }.isFailure)
        assertTrue(runCatching { a.edit(doc, "zły CSV", doc.budget, doc.layout) }.isFailure)
        assertEquals(doc, a.load(doc.id))
    }
}
