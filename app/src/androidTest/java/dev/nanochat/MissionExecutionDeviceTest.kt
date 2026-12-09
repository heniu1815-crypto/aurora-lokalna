package dev.nanochat

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.zip.ZipFile

@RunWith(AndroidJUnit4::class)
class MissionExecutionDeviceTest {
    @Test fun offlineCsvToXlsxWithReadableCheckpoint() = runBlocking {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(ctx.cacheDir,"test-mission-" + UUID.randomUUID())
        val workspace = Workspace(File(root,"workspace"))
        try {
            workspace.write("sample.csv","Nazwa;Liczba\nTest;7")
            val goal = "Przekonwertuj sample.csv na XLSX"
            val m = MissionPlan.new(goal,MissionPlan.native(goal)!!,true)
            val runner = MissionTools(ctx,workspace)
            val result = runner.local(m,0) { _,_,_ -> error("Offline conversion must not call the model") }
            val pending = m.set(0,m.steps[0].copy(status=MissionStatus.DONE,result=result.text))
            val store = MissionStore(root)
            store.put(m.id,pending)
            val resumed = store.get(m.id)!!
            assertEquals(1,resumed.next)
            assertEquals(1,resumed.checked)
            val output = runner.local(resumed,1) { _,_,_ -> error("Offline conversion must not call the model") }
            ZipFile(workspace.file(output.file!!)).use { zip ->
                val sheet = zip.getInputStream(zip.getEntry("xl/worksheets/sheet1.xml")).bufferedReader().use { it.readText() }
                assertTrue("Nazwa" in sheet && "Test" in sheet && "<v>7</v>" in sheet)
            }
        } finally { root.deleteRecursively() }
    }

    @Test fun nativeBudgetMissionCreatesReadablePdfAndResumesWithoutDuplicates() = runBlocking {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(ctx.cacheDir, "test-budget-" + UUID.randomUUID())
        val workspace = Workspace(File(root, "workspace"))
        try {
            val goal = """Wykonaj lokalnie test Aurora QA bez internetu: (1) policz dla trzech biletów po 24 zł i jednej opłaty 8 zł łączny koszt i resztę ze 100 zł; (2) napisz krótki wniosek z tymi dwiema liczbami; (3) zapisz podsumowanie jako nowy PDF „QA bilety” i pokaż kartę pliku; (4) podaj tylko faktycznie ukończone kroki."""
            val mission = MissionPlan.new(goal, MissionPlan.native(goal)!!, true)
            val runner = MissionTools(ctx, workspace)
            var checkpoint = mission
            val stop = MissionLoop.run(mission, false, null, { checkpoint = it }) { snapshot, index ->
                runner.local(snapshot, index) { _, _, _ -> error("Budget recipe must not call a model") }
            }
            assertEquals(MissionStop.FINISHED, stop)
            assertEquals(4, checkpoint.checked)
            assertTrue(checkpoint.steps[2].result.contains("zostaje 20 zł"))
            val output = workspace.file(checkpoint.steps[3].file!!)
            val descriptor = android.os.ParcelFileDescriptor.open(output, android.os.ParcelFileDescriptor.MODE_READ_ONLY)
            android.graphics.pdf.PdfRenderer(descriptor).use { assertTrue(it.pageCount > 0) }
            val recovery = runner.local(checkpoint, 3) { _, _, _ -> error("Recovery must not call a model") }
            assertEquals(output.name, recovery.file)
            assertTrue(recovery.text.startsWith("Odzyskano sprawdzony eksport"))
            assertEquals(listOf(output.name), workspace.list().map { it.name })
        } finally { root.deleteRecursively() }
    }

    @Test fun templateCopiesStructureWithoutAnyRuntimeResult() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(ctx.cacheDir,"test-templates-" + UUID.randomUUID())
        try {
            val t = MissionTemplates(root)
            val step = MissionStep(MissionAction.CALC,"Oblicz działanie","2+3",MissionStatus.DONE,"An old answer")
            t.save(ProjectStore.DEFAULT,MissionPlan.new("Stary cel",listOf(step),true),"Nowy wzór")
            val copy = t.list(ProjectStore.DEFAULT).single()
            assertFalse(copy.active)
            assertEquals(MissionStatus.WAIT,copy.steps.single().status)
            assertEquals("",copy.steps.single().result)
            assertTrue(t.list(UUID.randomUUID().toString()).isEmpty())
        } finally { root.deleteRecursively() }
    }
}
