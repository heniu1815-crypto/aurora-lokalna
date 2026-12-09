package dev.nanochat

import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardOpenOption
import java.security.MessageDigest

/** The only task-state paths eligible for an authenticated vault. Never exports locks or stages. */
internal object VaultMissionData {
    const val MISSION_LIMIT = 1_000_000L
    const val SNAPSHOT_LIMIT = 120_000L
    private enum class Kind { ACTIVE, ARCHIVE, TEMPLATE, RUNBOOK, SNAPSHOT, RECEIPT }
    private val hash = Regex("[a-f0-9]{64}")
    private val snapshot = Regex("Aurora-zadanie-[a-f0-9]{8}-[a-f0-9]{3}-1\\.md")
    private val formats = setOf("pdf", "docx", "xlsx", "csv", "html", "md", "txt")
    private val inputDirectory = "mission-offer-inputs-v1-" + MissionCoverage.digest("workspace").take(16)

    private fun project(id: String) = id == ProjectStore.DEFAULT || ProjectStore.isUuid(id)
    private fun jsonId(name: String) = name.endsWith(".json") && ProjectStore.isUuid(name.removeSuffix(".json"))
    private fun scopePrefix(project: String) = if (project == ProjectStore.DEFAULT) "files" else "files/local_projects/$project"

    private fun kind(name: String): Kind? {
        val p = name.split('/')
        if (p[0] == "private") return when {
            p.size == 3 && p[1] == "missions-v1" && jsonId(p[2]) -> Kind.ACTIVE
            p.size == 5 && p[1] == "mission-archive-v1" && project(p[2]) && ProjectStore.isUuid(p[3]) && jsonId(p[4]) -> Kind.ARCHIVE
            p.size == 4 && p[1] == "mission-templates-v1" && project(p[2]) && jsonId(p[3]) -> Kind.TEMPLATE
            p.size == 4 && p[1] == "mobile-runbooks-v1" && project(p[2]) && jsonId(p[3]) -> Kind.RUNBOOK
            else -> null
        }
        if (p[0] != "files") return null
        val t = if (p.getOrNull(1) == "local_projects") {
            if (p.getOrNull(2)?.let(ProjectStore::isUuid) != true) return null
            p.drop(3)
        } else p.drop(1)
        return when {
            t.size == 2 && t[0] == inputDirectory && snapshot.matches(t[1]) -> Kind.SNAPSHOT
            t.size == 4 && t[0] == "mission-exports-v1" && ProjectStore.isUuid(t[1]) &&
                t[2] in (1..MissionPlan.LIMIT).map(Int::toString) && t[3] == "prepared" -> Kind.RECEIPT
            else -> null
        }
    }

    fun limit(name: String): Long? = when (kind(name)) {
        Kind.ACTIVE, Kind.ARCHIVE -> MISSION_LIMIT
        Kind.TEMPLATE -> 40_000L
        Kind.RUNBOOK -> 16_384L
        Kind.SNAPSHOT -> SNAPSHOT_LIMIT
        Kind.RECEIPT -> 220L
        else -> null
    }

    private fun ordinary(f: File): Boolean = Files.isRegularFile(f.toPath(), NOFOLLOW_LINKS)
    private fun directory(f: File): Boolean = Files.isDirectory(f.toPath(), NOFOLLOW_LINKS)
    private fun nodes(f: File): List<File> = if (directory(f)) f.listFiles()?.sortedBy(File::getName).orEmpty() else emptyList()

    /** All metadata candidates, including corrupt files that will be counted and omitted. */
    fun candidates(noBackup: File): List<String> = buildList {
        val privateRoot = noBackup.canonicalFile
        for (f in nodes(File(privateRoot, "missions-v1"))) if (jsonId(f.name)) add("private/missions-v1/${f.name}")
        for (d in listOf("mission-archive-v1", "mission-templates-v1", "mobile-runbooks-v1")) {
            for (p in nodes(File(privateRoot, d)).filter { project(it.name) && directory(it) }) {
                if (d == "mission-archive-v1") {
                    for (sid in nodes(p).filter { ProjectStore.isUuid(it.name) && directory(it) })
                        nodes(sid).filter { jsonId(it.name) }.forEach { add("private/$d/${p.name}/${sid.name}/${it.name}") }
                } else nodes(p).filter { jsonId(it.name) }.forEach { add("private/$d/${p.name}/${it.name}") }
            }
        }
    }

    private fun text(file: File, max: Long): String {
        require(ordinary(file) && file.length() in 1..max) { "Nieczytelne dane zadania." }
        val bytes = Files.newInputStream(file.toPath(), StandardOpenOption.READ, NOFOLLOW_LINKS).use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                require(out.size().toLong() + n <= max)
                out.write(buffer, 0, n)
            }
            out.toByteArray()
        }
        return Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString()
    }

    private fun digest(file: File, expectedSize: Long): String {
        require(ordinary(file) && file.length() == expectedSize && expectedSize in 1..10_000_000L)
        val digest = MessageDigest.getInstance("SHA-256")
        Files.newInputStream(file.toPath(), StandardOpenOption.READ, NOFOLLOW_LINKS).use { stream ->
            val buf = ByteArray(16 * 1024)
            var seen = 0L
            while (true) {
                val n = stream.read(buf)
                if (n < 0) break
                seen += n
                require(seen <= expectedSize)
                digest.update(buf, 0, n)
            }
            require(seen == expectedSize)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    data class Bundle(val entries: Set<String>, val project: String, val mission: String? = null, val session: String? = null)

    /** Verify a self-contained metadata record plus exact published dependencies in its project. */
    fun bundle(name: String, projects: Set<String>, lookup: (String) -> File?): Bundle {
        val kind = kind(name) ?: error("Nieznany składnik zadania.")
        val record = requireNotNull(lookup(name)) { "Brak pliku zadania." }
        val parts = name.split('/')
        val raw = text(record, checkNotNull(limit(name)))
        if (kind == Kind.RUNBOOK || kind == Kind.TEMPLATE) {
            require(parts[2] in projects)
            val id = parts.last().removeSuffix(".json")
            if (kind == Kind.RUNBOOK) require(MobileRunbooks.decode(raw).id == id)
            else {
                val m = MissionPlan.decode(raw)
                require(m.id == id && !m.active && m.goalSpec == null && m.steps.all {
                    it.status == MissionStatus.WAIT && it.file == null && it.result.isEmpty() && it.evidence.isEmpty() && it.contentSha256 == null
                })
            }
            return Bundle(setOf(name), parts[2])
        }
        require(kind == Kind.ACTIVE || kind == Kind.ARCHIVE)
        val session = if (kind == Kind.ACTIVE) parts[2].removeSuffix(".json") else parts[3]
        val sessionFile = requireNotNull(lookup("files/sessions/$session.json")) { "W kopii brakuje rozmowy powiązanej z zadaniem." }
        val sessionJson = JSONObject(text(sessionFile, 16L * 1024 * 1024))
        val project = sessionJson.optString("projectId", ProjectStore.DEFAULT)
        require(sessionJson.getString("id") == session && project in projects)
        val json = JSONObject(raw)
        val rawSteps = json.getJSONArray("steps")
        require(rawSteps.length() in 1..MissionPlan.LIMIT && (0 until rawSteps.length()).none {
            rawSteps.getJSONObject(it).getString("status") == MissionStatus.RUN.name
        }) { "Trwa wykonywanie kroku; zapis zadania pominięto." }
        val m = MissionPlan.decode(raw)
        if (kind == Kind.ARCHIVE) require(project == parts[2] && m.id == parts.last().removeSuffix(".json"))
        if (kind == Kind.ACTIVE && OfferMission.isPilot(m) && m.active) {
            // Do not export a pending checkpoint that could resume automatically at app start.
            val next = m.steps.getOrNull(m.next)
            require(next?.status != MissionStatus.WAIT || next.detail == MissionPlan.PAUSE_NOTICE) {
                "Wstrzymaj zadanie, zanim przeniesiesz jego aktywny zapis."
            }
        }
        val prefix = scopePrefix(project)
        val entries = linkedSetOf(name)
        m.steps.forEachIndexed { index, step ->
            val ordinal = index + 1
            val base = "Aurora-zadanie-${m.id.take(12)}-$ordinal"
            val receiptName = "$prefix/mission-exports-v1/${m.id}/$ordinal/prepared"
            val receipt = lookup(receiptName)
            val private = "$prefix/$inputDirectory/$base.md"
            val candidates = if (step.action == MissionAction.OFFER_SCAN) listOf(private)
                else formats.map { "$prefix/workspace/$base.$it" }
            val artifactName = step.file?.let {
                require(it.substringBeforeLast('.') == base && it.substringAfterLast('.') in formats)
                "$prefix/workspace/$it"
            } ?: private.takeIf { step.action == MissionAction.OFFER_SCAN && step.contentSha256 != null }
            if (artifactName != null) {
                val file = requireNotNull(lookup(artifactName)) { "Brak opublikowanego wyniku zadania." }
                require(ordinary(file))
                step.contentSha256?.let { sha ->
                    val body = text(file, SNAPSHOT_LIMIT)
                    require(MissionCoverage.digest(body) == sha) { "Zmieniony plik dowodowy zadania." }
                    if (step.action == MissionAction.OFFER_SCAN) OfferMission.decode(body, OfferMission.files(step.input))
                }
                entries += artifactName
            }
            if (receipt != null) {
                val lines = text(receipt, 220).split('\n')
                require(lines.size == 4 && lines[0] == "AURORA-MISSION-EXPORT/1" && hash.matches(lines[1]) && hash.matches(lines[2]))
                val size = lines[3].toLongOrNull() ?: error("Nieczytelny rozmiar wyniku zadania.")
                val eligible = artifactName?.let(::listOf) ?: candidates
                val matching = eligible.mapNotNull { path -> lookup(path)?.let { path to it } }.filter { (_, f) ->
                    f.length() == size && digest(f, size) == lines[2]
                }
                require(matching.size == 1) { "Eksport nie został jeszcze opublikowany lub jego wynik się zmienił." }
                val (publishedName, published) = matching.single()
                val filename = publishedName.substringAfterLast('/')
                check(filename.substringBeforeLast('.') == base)
                val format = filename.substringAfterLast('.')
                if (step.action != MissionAction.EXPORT) {
                    val body = text(published, SNAPSHOT_LIMIT)
                    val input = MissionCoverage.digest("Aurora Mission EXPORT v1\n${m.id}\n$ordinal\n$format\n$filename\n$body")
                    require(input == lines[1]) { "Zachowany odczyt nie odpowiada rejestrowi." }
                    if (step.action == MissionAction.OFFER_SCAN) OfferMission.decode(body, OfferMission.files(step.input))
                }
                entries += publishedName
                entries += receiptName
            } else if (artifactName == private) {
                // A frozen scan only has meaning together with its own publication receipt.
                error("Brak rejestru zachowanego odczytu.")
            }
        }
        return Bundle(entries, project, m.id, session)
    }

    fun validateArchive(staged: Map<String, File>, projects: Set<String>) {
        val actual = staged.keys.filter { kind(it) != null }.toSet()
        val expected = linkedSetOf<String>()
        val owners = mutableMapOf<String, Pair<String, String?>>()
        actual.filter { kind(it) !in setOf(Kind.SNAPSHOT, Kind.RECEIPT) }.forEach { path ->
            val bundle = bundle(path, projects, staged::get)
            expected += bundle.entries.filter { kind(it) != null }
            bundle.mission?.let { id ->
                val owner = bundle.project to bundle.session
                require(owners.putIfAbsent(id, owner).let { it == null || it == owner }) { "Zadanie powiązano z różnymi rozmowami." }
            }
        }
        require(actual == expected) { "Kopia zawiera niepowiązany odczyt lub rejestr zadania." }
    }
}
