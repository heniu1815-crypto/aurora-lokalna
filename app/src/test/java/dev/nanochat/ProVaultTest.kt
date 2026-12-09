package dev.nanochat

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProVaultTest {
    @get:Rule val folder = TemporaryFolder()

    private val password = "własne silne hasło 2026".toCharArray()

    @Test fun cipherRoundTripAndTruncationRejectEvenAfterPlaintextWasRead() {
        val raw = ByteArray(150_309).apply { java.util.Random(46).nextBytes(this) }
        val destination = ByteArrayOutputStream()
        VaultCipher.encrypt(destination, password).use { it.write(raw) }
        val ciphertext = destination.toByteArray()
        VaultCipher.decrypt(ciphertext.inputStream(), password).use {
            assertArrayEquals(raw, it.readBytes())
            (it as VaultCipher.Verifiable).verifyEnd()
        }
        assertThrows(Exception::class.java) {
            VaultCipher.decrypt(ciphertext.copyOf(ciphertext.size - 1).inputStream(), password).use { it.readBytes() }
        }
        assertThrows(SecurityException::class.java) {
            val tampered = ciphertext.copyOf().apply { this[1000] = (this[1000].toInt() xor 1).toByte() }
            VaultCipher.decrypt(tampered.inputStream(), password).use { it.readBytes() }
        }
    }

    @Test fun additiveBackupSkipsModelAndDoesNotOverwriteConflicts() {
        val src = folder.newFolder("src")
        val srcPrivate = folder.newFolder("src-private")
        val dst = folder.newFolder("dst")
        val dstPrivate = folder.newFolder("dst-private")
        val source = ProVault(src, srcPrivate)
        val target = ProVault(dst, dstPrivate)

        File(src, "workspace").mkdirs()
        File(src, "workspace/a.txt").writeText("Żółć")
        File(src, "workspace/b.txt").writeText("Mój plik")
        File(src, "model.bin").writeText("nie kopiować")
        AuroraMemory(File(srcPrivate, "aurora-memory/entries.json")) { null }.add("Pamiętaj o spotkaniu", "Wpis ręczny")

        val out = ByteArrayOutputStream()
        assertEquals(3, source.export(out, password))
        fun read() = ByteArrayInputStream(out.toByteArray())
        File(dst, "workspace").mkdirs()
        File(dst, "workspace/b.txt").writeText("Nie nadpisuj")
        assertThrows(IllegalArgumentException::class.java) { target.restore(read(), password) }
        assertFalse(File(dst, "workspace/a.txt").exists())
        assertFalse(File(dstPrivate, "aurora-memory/entries.json").exists())
        assertEquals("Nie nadpisuj", File(dst, "workspace/b.txt").readText())

        File(dst, "workspace/b.txt").delete()
        assertThrows(SecurityException::class.java) { target.restore(read(), "niedobre hasło".toCharArray()) }
        assertFalse(File(dst, "workspace/a.txt").exists())
        assertEquals(3, target.restore(read(), password))
        assertEquals("Żółć", File(dst, "workspace/a.txt").readText())
        assertFalse(File(dst, "model.bin").exists())
        assertEquals("Wpis ręczny", AuroraMemory(File(dstPrivate, "aurora-memory/entries.json")) { null }.list().single().source)
        assertEquals(0, target.restore(read(), password))
    }

    @Test fun projectScopedFilesAndAutomationMetadataTransferTogether() {
        val src = folder.newFolder("src")
        val srcPrivate = folder.newFolder("src-private")
        val dst = folder.newFolder("dst")
        val dstPrivate = folder.newFolder("dst-private")
        val source = ProVault(src, srcPrivate)
        val target = ProVault(dst, dstPrivate)
        val project = "47a36972-0c99-4468-a43d-ff6d07656ad6"
        val task = "06f4dbd9-c7f6-4fdb-ab94-116b950ca0c8"
        fun add(base: File, path: String, data: String) {
            val f = File(base, path)
            f.parentFile!!.mkdirs()
            f.writeText(data)
        }
        add(src, "workspace/notatka.txt", "Ogólne")
        add(src, "local_projects/$project/project.json", """{"schema":1,"id":"$project","name":"Muzyka","createdAt":12345}""")
        add(src, "local_projects/$project/workspace/notatka.txt", "Inne, mimo tej samej nazwy")
        add(src, "pro_features/reminders.json", """[{"id":"$task","title":"Test","at":null,"done":false}]""")
        add(src, "pro_features/workflows.json", """[{"id":"sample","name":"Eksport","input":"DOCUMENT","filter":"BULLETS","output":"PDF"}]""")
        AuroraMemory(File(srcPrivate, "aurora-memory/$project/entries.json")) { null }.add("Pamięć muzyki")
        val archive = ByteArrayOutputStream()
        assertEquals(6, source.export(archive, password))
        assertEquals(6, target.restore(archive.toByteArray().inputStream(), password))
        assertEquals("Ogólne", File(dst, "workspace/notatka.txt").readText())
        assertEquals("Inne, mimo tej samej nazwy", File(dst, "local_projects/$project/workspace/notatka.txt").readText())
        assertEquals("Pamięć muzyki", AuroraMemory(File(dstPrivate,
            "aurora-memory/$project/entries.json")) { null }.list().single().text)
        assertTrue(File(dst, "pro_features/reminders.json").isFile)
        assertTrue(File(dst, "pro_features/workflows.json").isFile)
    }

    @Test fun formsTransferWithoutLeakingBetweenProjects() {
        val src = folder.newFolder("forms-src")
        val dst = folder.newFolder("forms-dst")
        val privateSrc = folder.newFolder("forms-src-private")
        val privateDst = folder.newFolder("forms-dst-private")
        val project = "47a36972-0c99-4468-a43d-ff6d07656ad6"
        val named = File(src, "local_projects/$project").apply { mkdirs() }
        File(named, "project.json").writeText("""{"schema":1,"id":"$project","name":"Beta","createdAt":12345}""")
        fun fill(dir: File, title: String): ByteArray {
            val template = FormStudioLogic.builtIns().first()
            val draft = FormDraft("fixture", title, template, emptyMap(), 1234)
            val state = FormStudioState(listOf(template), listOf(draft))
            return FormStudioCodec.encode(state).also { bytes ->
                File(dir, "forms").mkdirs()
                File(dir, "forms/studio.json").writeBytes(bytes)
            }
        }
        val general = fill(src, "Prywatny formularz")
        val namedForm = fill(named, "Osobny formularz")
        val archive = ByteArrayOutputStream()
        assertEquals(3, ProVault(src, privateSrc).export(archive, password))
        assertEquals(3, ProVault(dst, privateDst).restore(archive.toByteArray().inputStream(), password))
        assertArrayEquals(general, File(dst, "forms/studio.json").readBytes())
        assertArrayEquals(namedForm, File(dst, "local_projects/$project/forms/studio.json").readBytes())
    }

    @Test fun craftedInvalidPathDoesNotEscapeVault() {
        val files = folder.newFolder("files")
        val noBackup = folder.newFolder("private")
        val out = ByteArrayOutputStream()
        ZipOutputStream(VaultCipher.encrypt(out, password)).use {
            it.putNextEntry(ZipEntry("files/workspace/../../escape.txt"))
            it.write("niepoprawna ścieżka".encodeToByteArray()); it.closeEntry()
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProVault(files, noBackup).restore(out.toByteArray().inputStream(), password)
        }
        assertFalse(File(folder.root, "escape.txt").exists())
        assertTrue(noBackup.listFiles().isNullOrEmpty())
    }

    private fun entry(root: File, path: String, data: String): File =
        File(root, path).also { it.parentFile!!.mkdirs(); it.writeText(data) }

    private fun session(root: File, id: String, project: String = ProjectStore.DEFAULT) = entry(root,
        "sessions/$id.json", """{"version":1,"id":"$id","projectId":"$project","title":"Test","updated":1,"messages":[]}""")

    private fun archive(revision: Int, entries: Map<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(VaultCipher.encrypt(out, password)).use { zip ->
            (entries + ("archive.json" to """{"schema":$revision,"files":${entries.size}}""")).forEach { (name, body) ->
                zip.putNextEntry(ZipEntry(name)); zip.write(body.encodeToByteArray()); zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private val chatId = "8ff9ca21-dedd-4fe8-8163-34db510d1573"

    @Test fun vaultV2RestoresCompletedOfferWithPrivateSnapshotReceiptAndRunbook() {
        val src = folder.newFolder("offers-src")
        val privateSrc = folder.newFolder("offers-src-private")
        val dst = folder.newFolder("offers-dst")
        val privateDst = folder.newFolder("offers-dst-private")
        val project = "47a36972-0c99-4468-a43d-ff6d07656ad6"
        val prefix = "local_projects/$project"
        session(src, chatId, project)
        entry(src, "$prefix/project.json", """{"schema":1,"id":"$project","name":"Oferty","createdAt":12345}""")
        val workspace = File(src, "$prefix/workspace").apply { mkdirs() }
        val internalInputs = File(src, "$prefix/mission-offer-inputs-v1-" + MissionCoverage.digest("workspace").take(16)).apply { mkdirs() }
        val plan = OfferMission.plan(listOf("A.txt", "B.txt"), active = true)
        val scan = OfferMission.encode(listOf(
            OfferSource("A.txt", listOf(OfferExcerpt("wiersz 1", "Cena brutto: 100 PLN")), emptyList()),
            OfferSource("B.txt", listOf(OfferExcerpt("wiersz 1", "Cena brutto: 120 PLN")), emptyList())
        ))
        val report = "Zestawienie oraz źródła"
        fun publish(dir: File, n: Int, content: String, format: String) {
            MissionExportJournal(dir).publish(plan.id, n, format, content, { it.writeText(content) }, {
                assertEquals(content, it.readText())
            })
        }
        publish(internalInputs, 1, scan, "md")
        publish(workspace, 2, report, "md")
        publish(workspace, 3, report, "pdf")
        val base = "Aurora-zadanie-" + plan.id.take(12)
        val done = plan
            .set(0, plan.steps[0].copy(status = MissionStatus.DONE, result = "Odczyt", contentSha256 = MissionCoverage.digest(scan)))
            .set(1, plan.steps[1].copy(status = MissionStatus.DONE, result = "Raport", file = "$base-2.md", contentSha256 = MissionCoverage.digest(report)))
            .set(2, plan.steps[2].copy(status = MissionStatus.DONE, result = "Gotowe", file = "$base-3.pdf"))
        entry(privateSrc, "missions-v1/$chatId.json", MissionPlan.encode(done))
        entry(privateSrc, "mission-archive-v1/$project/$chatId/${done.id}.json", MissionPlan.encode(done.copy(active = false)))
        val runbook = MobileRunbooks.capture("Test ofert", done, 1L)
        entry(privateSrc, "mobile-runbooks-v1/$project/${runbook.id}.json", MobileRunbooks.encode(runbook))
        val encoded = ByteArrayOutputStream()
        assertEquals(ProVault.ExportResult(11, 0), ProVault(src, privateSrc).exportDetailed(encoded, password))
        val target = ProVault(dst, privateDst)
        assertEquals(11, target.restore(encoded.toByteArray().inputStream(), password))
        assertEquals(done, MissionPlan.decode(File(privateDst, "missions-v1/$chatId.json").readText()))
        assertEquals(listOf(runbook), MobileRunbookStore(privateDst).list(project))
        val copies = File(dst, "$prefix/workspace")
        val recovered = MissionExportJournal(copies).publish(done.id, 3, "pdf", report,
            { error("Nie wolno ponownie renderować opublikowanego raportu") }, { error("Bez nowego renderu") })
        assertTrue(recovered.recovered)
        assertEquals(setOf("$base-2.md", "$base-3.pdf"), copies.listFiles()!!.map(File::getName).toSet())
        assertFalse(File(dst, "$prefix/mission-exports-v1/${done.id}/3/stage.pdf").exists())
        assertEquals(0, target.restore(encoded.toByteArray().inputStream(), password))
    }

    @Test fun vaultKeepsVisibleProjectFilesButReportsUnfinishedOrInconsistentMission() {
        val src = folder.newFolder("running-src")
        val privateSrc = folder.newFolder("running-src-private")
        val dst = folder.newFolder("running-dst")
        val privateDst = folder.newFolder("running-dst-private")
        session(src, chatId)
        entry(src, "workspace/a.txt", "Przenieś widoczny plik")
        val plan = OfferMission.plan(listOf("A.txt", "B.txt"), active = true)
        entry(privateSrc, "missions-v1/$chatId.json", MissionPlan.encode(plan.set(0,
            plan.steps[0].copy(status = MissionStatus.RUN))))
        val out = ByteArrayOutputStream()
        assertEquals(ProVault.ExportResult(2, 1), ProVault(src, privateSrc).exportDetailed(out, password))
        assertEquals(2, ProVault(dst, privateDst).restore(out.toByteArray().inputStream(), password))
        assertFalse(File(privateDst, "missions-v1/$chatId.json").exists())
        assertEquals("Przenieś widoczny plik", File(dst, "workspace/a.txt").readText())
    }

    @Test fun manuallyPausedMissionRemainsPausedInBackup() {
        val src = folder.newFolder("manual-pause-src")
        val srcPrivate = folder.newFolder("manual-pause-src-private")
        val dst = folder.newFolder("manual-pause-dst")
        val dstPrivate = folder.newFolder("manual-pause-dst-private")
        val rawPath = "missions-v1/$chatId.json"
        session(src, chatId)
        val m = OfferMission.plan(listOf("A.txt", "B.txt"), active = true).let { plan ->
            plan.set(0, plan.steps[0].copy(detail = MissionPlan.PAUSE_NOTICE))
        }
        entry(srcPrivate, rawPath, MissionPlan.encode(m))
        val out = ByteArrayOutputStream()
        assertEquals(ProVault.ExportResult(2, 0), ProVault(src, srcPrivate).exportDetailed(out, password))
        assertEquals(2, ProVault(dst, dstPrivate).restore(out.toByteArray().inputStream(), password))
        val restored = MissionPlan.decode(File(dstPrivate, rawPath).readText())
        assertEquals(MissionPlan.PAUSE_NOTICE, restored.steps[restored.next].detail)
    }

    @Test fun restoreRejectsWrongTaskOwnerOrOrphanReceiptsBeforePublishingAnyFile() {
        val dst = folder.newFolder("bad-task-dst")
        val privateDst = folder.newFolder("bad-task-private")
        val m = MissionPlan.new("Utwórz zestawienie", listOf(MissionStep(MissionAction.CALC, "Policz wynik", "1 + 1")), false)
        val paths = listOf(
            "private/missions-v1/$chatId.json" to MissionPlan.encode(m),
            "files/mission-exports-v1/${m.id}/1/prepared" to "niepowiązany rejestr",
        )
        for (pair in paths) {
            val encoded = archive(2, mapOf("files/workspace/a.txt" to "Nie przywracaj", pair))
            assertThrows(IllegalArgumentException::class.java) {
                ProVault(dst, privateDst).restore(encoded.inputStream(), password)
            }
            assertFalse(File(dst, "workspace/a.txt").exists())
            assertTrue(privateDst.listFiles().isNullOrEmpty())
        }
    }

    @Test fun legacyV1IsStillAcceptedButCannotClaimNewPrivateTaskPaths() {
        val dst = folder.newFolder("legacy")
        val private = folder.newFolder("legacy-private")
        val vault = ProVault(dst, private)
        val clean = archive(1, mapOf("files/workspace/z.txt" to "Zażółć"))
        assertEquals(1, vault.restore(clean.inputStream(), password))
        assertEquals("Zażółć", File(dst, "workspace/z.txt").readText())
        val oldWithMission = archive(1, mapOf("files/workspace/blocked.txt" to "Nie kopiuj", "private/missions-v1/$chatId.json" to "{}"))
        assertThrows(IllegalArgumentException::class.java) { vault.restore(oldWithMission.inputStream(), password) }
        assertFalse(File(dst, "workspace/blocked.txt").exists())
    }

    @Test fun exportDoesNotReadSymlinkSourcesEvenWhenExtensionIsAllowed() {
        val dst = folder.newFolder("link-dst")
        val privateDst = folder.newFolder("link-private")
        val dir = folder.newFolder("link-src")
        val privateSrc = folder.newFolder("link-src-private")
        val inside = entry(dir, "workspace/a.txt", "Zwykły plik")
        val outside = entry(folder.root, "out-of-vault.txt", "Nie eksportuj")
        java.nio.file.Files.createSymbolicLink(File(inside.parentFile, "link.txt").toPath(), outside.toPath())
        val out = ByteArrayOutputStream()
        assertEquals(1, ProVault(dir, privateSrc).export(out, password))
        assertEquals(1, ProVault(dst, privateDst).restore(out.toByteArray().inputStream(), password))
        assertFalse(File(dst, "workspace/link.txt").exists())
    }

    @Test fun editingPreservesProvenanceAndUpdatesEmbedding() {
        val file = File(folder.newFolder("memory"), "entries.json")
        val memory = AuroraMemory(file, "test-model") { text ->
            if (text.startsWith("Regularnie")) floatArrayOf(1f, 0f) else floatArrayOf(0f, 1f)
        }
        val initial = memory.add("Korzystam z samochodu.", "Rozmowa: Podróże")
        val revised = memory.edit(initial.id, "Regularnie podróżuję pociągiem.")
        assertEquals(initial.id, revised.id)
        assertEquals(initial.createdAt, revised.createdAt)
        assertEquals(initial.source, revised.source)
        assertTrue(revised.updatedAt >= initial.updatedAt)
        assertEquals(listOf(revised), memory.list())
        assertEquals(revised, memory.search("Regularnie jeżdżę koleją").single().entry)
        memory.invalidate()
        assertEquals(listOf(revised), memory.list())
    }
}
