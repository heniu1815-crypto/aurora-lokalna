package dev.nanochat

import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AuditMissionTest {
    private val data = MissionStep(MissionAction.CALC, "Dane liczbowe", "2+2", MissionStatus.DONE, result = "4")
    private val draft = MissionStep(MissionAction.DRAFT, "Prawdziwy raport", "Wnioski")
    private val export = MissionStep(MissionAction.EXPORT, "Zapisz raport", "pdf")

    @Test fun skippedDraftCannotSilentlyExportEarlierCalculation() = runBlocking {
        var m = MissionPlan.new("Raport PDF", listOf(data,draft.copy(status = MissionStatus.SKIP),export),true)
        val stop = MissionLoop.run(m, false, null, { m = it }) { _,_ -> error("Nie wolno uruchomić eksportu.") }
        assertEquals(MissionStop.ERROR, stop)
        assertEquals(MissionStatus.BLOCKED, m.steps[2].status)
        assertTrue(m.steps[2].detail.contains("kroku 2"))
        assertNull(m.steps[2].file)
    }

    @Test fun pinnedDraftSurvivesPersistenceAndUsesItsPartialStatus() = runBlocking {
        var m = MissionPlan.decode(MissionPlan.encode(MissionPlan.new("Raport PDF",
            listOf(data,draft.copy(status = MissionStatus.PARTIAL_DONE, result = "Szkic modelu"),export),true)))
        val stop = MissionLoop.run(m, false, null, { m = it }) { snapshot,index ->
            val source = MissionPlan.exportSource(snapshot.steps,index)
            assertEquals(1, source)
            assertEquals("Szkic modelu", snapshot.steps[checkNotNull(source)].result)
            MissionObservation("Wyeksportowano szkic", file = "raport.pdf", partial = true)
        }
        assertEquals(MissionStop.FINISHED, stop)
        assertEquals(MissionStatus.PARTIAL_DONE, m.steps.last().status)
    }

    @Test fun modelPlanMustContainRequestedArtifactAndCannotExportManualStep() {
        val noOutput = """{"steps":[{"action":"DRAFT","title":"Raport","input":"Przygotuj opis."}]}"""
        val wrongOutput = """{"steps":[{"action":"DRAFT","title":"Raport","input":"Opis"},{"action":"EXPORT","title":"Zapisz","input":"txt"}]}"""
        val manualOutput = """{"steps":[{"action":"MANUAL","title":"Zrób sam","input":"Zapisz ręcznie"},{"action":"EXPORT","title":"Zapisz","input":"pdf"}]}"""
        assertThrows(IllegalArgumentException::class.java) { MissionPlan.parse("Przygotuj raport w PDF", noOutput) }
        assertThrows(IllegalArgumentException::class.java) { MissionPlan.parse("Zapisz wynik jako PDF", wrongOutput) }
        assertThrows(IllegalArgumentException::class.java) { MissionPlan.parse("Zapisz w PDF", manualOutput) }
        assertEquals(MissionAction.DRAFT, MissionPlan.parse("Zrób analizę pliku zrodlo.csv", noOutput).single().action)
    }

    @Test fun fingerprintCatchesSameSizeSameTimestampChanges() {
        val root = Files.createTempDirectory("aurora-source-stamp").toFile()
        try {
            val file = root.resolve("Oferta.txt")
            file.writeText("125 PLN")
            val timestamp = Files.getLastModifiedTime(file.toPath())
            val before = MissionInputFingerprint.stamp(root,file.name)
            file.writeText("235 PLN")
            Files.setLastModifiedTime(file.toPath(),timestamp)
            val after = MissionInputFingerprint.stamp(root,file.name)
            assertEquals(before?.size, after?.size)
            assertEquals(before?.modified, after?.modified)
            assertNotEquals(before,after)
            file.delete()
            assertNull(MissionInputFingerprint.stamp(root,file.name))
        } finally { root.deleteRecursively() }
    }
}
