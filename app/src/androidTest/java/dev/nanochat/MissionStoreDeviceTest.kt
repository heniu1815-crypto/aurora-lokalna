package dev.nanochat

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class MissionStoreDeviceTest {
    @Test fun archivedRunCanBeRestoredPausedAndIsScopedToProject() {
        val root = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "tasks-" + UUID.randomUUID())
        val scope = UUID.randomUUID().toString()
        val otherScope = UUID.randomUUID().toString()
        val session = UUID.randomUUID().toString()
        val run = MissionPlan.new("Badanie źródeł",
            listOf(MissionStep(MissionAction.SEARCH, "Czytaj wyniki", "fraza", MissionStatus.RUN)), true)
        try {
            val store = MissionStore(root)
            store.put(session, run)
            assertFalse(store.history(scope, listOf(session)).single().archived)
            assertEquals(MissionStatus.WAIT, store.get(session)!!.steps.single().status)
            store.close(scope, session, run)
            assertNull(store.get(session))
            assertTrue(store.history(otherScope, emptyList()).isEmpty())
            val archive = store.history(scope, emptyList()).single()
            assertTrue(archive.archived)
            assertFalse(archive.mission.active)
            assertEquals(run.id, archive.mission.id)
            store.replace(scope, session, archive.mission)
            assertEquals(1, store.history(scope, listOf(session)).size)
            assertFalse(store.history(scope, listOf(session)).single().archived)
            assertFalse(store.get(session)!!.active)
        } finally { root.deleteRecursively() }
    }

    @Test fun replacementArchivesCompletedRunAndNeverLosesUnfinishedOne() {
        val root = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "tasks-" + UUID.randomUUID())
        val scope = ProjectStore.DEFAULT
        val conversation = UUID.randomUUID().toString()
        val job = MissionPlan.new("Policz sumę", listOf(MissionStep(MissionAction.CALC, "Policz sumę", "1+2")), true)
        val next = MissionPlan.new("Policz iloczyn", listOf(MissionStep(MissionAction.CALC, "Policz iloczyn", "2*3")), false)
        try {
            val store = MissionStore(root)
            store.put(conversation, job)
            assertThrows(IllegalArgumentException::class.java) { store.replace(scope, conversation, next) }
            assertEquals(job.id, store.get(conversation)!!.id)
            store.put(conversation, job.set(0, job.steps[0].copy(status = MissionStatus.DONE, result = "3")))
            store.replace(scope, conversation, next)
            assertEquals(next.id, store.get(conversation)!!.id)
            assertEquals("3", store.getArchived(scope, conversation, job.id)!!.steps.single().result)
            store.deleteArchived(scope, conversation, job.id)
            assertNull(store.getArchived(scope, conversation, job.id))
            assertEquals(next.id, store.get(conversation)!!.id)
        } finally { root.deleteRecursively() }
    }
}
