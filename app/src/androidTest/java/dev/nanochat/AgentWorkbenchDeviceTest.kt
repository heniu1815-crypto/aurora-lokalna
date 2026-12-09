package dev.nanochat

import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class AgentWorkbenchDeviceTest {
    @Test fun groupedCsvTurnsIntoActualPdfWithoutModel() = runBlocking {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(ctx.cacheDir, "agent-workbench-" + UUID.randomUUID())
        val workspace = Workspace(File(root, "workspace"))
        try {
            workspace.write("dane.csv", "Region;Kwota\nPL;12,50\nPL;7,75\nDE;17,20")
            val goal = """/analiza-danych {"op":"group","source":"dane.csv","key":"Region","value":"Kwota"}"""
            val plan = MissionPlan.new(goal, MissionPlan.native(goal)!!, true)
            val tools = MissionTools(ctx, workspace)
            var latest = plan
            val stopped = MissionLoop.run(plan, false, null, { latest = it }) { snapshot, index ->
                tools.local(snapshot, index) { _, _, _ -> error("Bezmodelowy plan wywołał model.") }
            }
            assertEquals(MissionStop.FINISHED, stopped)
            assertTrue(latest.steps.first().result.contains("20,25") || latest.steps.first().result.contains("20.25"))
            val output = latest.steps.last().file!!
            val fd = ParcelFileDescriptor.open(workspace.file(output), ParcelFileDescriptor.MODE_READ_ONLY)
            PdfRenderer(fd).use { assertTrue(it.pageCount >= 1) }
            assertEquals(1, workspace.list().count { it.name.endsWith(".pdf") })
            assertEquals("Region;Kwota\nPL;12,50\nPL;7,75\nDE;17,20", workspace.read("dane.csv"))
        } finally { root.deleteRecursively() }
    }
}
