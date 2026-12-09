package dev.nanochat

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Exports only explicitly authorized Aurora private data. No app preferences, model weights, grants, or credentials. */
internal class ProVault(private val files: File, private val noBackup: File) {
    private val journal get() = VaultRestoreJournal(noBackup, MAX_ENTRIES, resolve = { name -> path(name).target })

    /** Safe to call at startup before session/project files are read. */
    fun recoverInterruptedRestore(): Int = synchronized(TRANSACTIONS) {
        journal.recover()
    }
    constructor(app: Context) : this(app.filesDir, app.noBackupFilesDir)

    private data class Path(val target: File, val max: Long)

    private fun factoryPath(tail: List<String>): Boolean =
        ((tail.size == 3 && tail[0] == "workspace" && tail[1] == ".factory-v1") ||
            (tail.size == 5 && tail[0] == "local_projects" && ProjectStore.isUuid(tail[1]) &&
                tail[2] == "workspace" && tail[3] == ".factory-v1")) &&
            tail.last().matches(Regex("[a-f0-9]{32}\\.json"))

    private fun path(name: String): Path {
        val parts = name.split('/')
        require(name.length <= 230 && parts.none { it.isBlank() || it == "." || it == ".." ||
            it.any { c -> c == '\\' || c.isISOControl() } }) { "Nieprawidłowa ścieżka w kopii." }
        val root = when (parts.firstOrNull()) {
            "files" -> files
            "private" -> noBackup
            else -> error("Nieobsługiwane pliki w kopii.")
        }
        val target = File(root, parts.drop(1).joinToString("/"))
        val tail = parts.drop(1)
        val max = when {
            root == noBackup && (tail == listOf("aurora-memory", "entries.json") ||
                tail.size == 3 && tail[0] == "aurora-memory" && ProjectStore.isUuid(tail[1]) && tail[2] == "entries.json") -> 2L * MIB
            root == files && tail.size == 2 && tail[0] == "sessions" && tail[1].endsWith(".json") &&
                ProjectStore.isUuid(tail[1].removeSuffix(".json")) -> 16L * MIB
            root == files && tail.size == 2 && tail[0] == "skills" &&
                tail[1].matches(Regex("[a-z0-9]+(?:-[a-z0-9]+)*\\.md")) && tail[1].length <= 67 -> MAX_SKILL_BYTES.toLong()
            root == files && tail.size == 2 && tail[0] == "pro_features" &&
                tail[1] == "reminders.json" -> 1_000_000L
            root == files && tail.size == 2 && tail[0] == "pro_features" &&
                tail[1] == "workflows.json" -> 150_000L
            root == files && tail == listOf("forms", "studio.json") -> 1L * MIB
            root == files && tail.size == 4 && tail[0] == "local_projects" &&
                ProjectStore.isUuid(tail[1]) && tail[2] == "forms" && tail[3] == "studio.json" -> 1L * MIB
            root == files && factoryPath(tail) -> 384_000L
            root == files && tail.size == 2 && tail[0] == "workspace" && workspaceName(tail[1]) -> 55L * MIB
            root == files && tail.size == 2 && tail[0] == "image-projects" && imageProjectName(tail[1]) -> 128L * 1024
            root == files && tail.size == 3 && tail[0] == "local_projects" &&
                ProjectStore.isUuid(tail[1]) && tail[2] == "project.json" -> 4096L
            root == files && tail.size == 4 && tail[0] == "local_projects" && ProjectStore.isUuid(tail[1]) &&
                tail[2] == "workspace" && workspaceName(tail[3]) -> 55L * MIB
            root == files && tail.size == 4 && tail[0] == "local_projects" && ProjectStore.isUuid(tail[1]) &&
                tail[2] == "image-projects" && imageProjectName(tail[3]) -> 128L * 1024
            else -> VaultMissionData.limit(name) ?: error("Nieobsługiwany składnik kopii: ${target.name.take(40)}")
        }
        val canonicalRoot = root.canonicalFile
        val expected = File(canonicalRoot, parts.drop(1).joinToString("/"))
        var ancestor = canonicalRoot
        for (part in tail) {
            ancestor = File(ancestor, part)
            require(!Files.isSymbolicLink(ancestor.toPath())) { "Kopia nie obsługuje dowiązań symbolicznych." }
        }
        require(target.canonicalFile == expected && target.canonicalPath.startsWith(canonicalRoot.path + File.separator)) {
            "Kopia wskazuje plik poza danymi Aurory."
        }
        return Path(expected, max)
    }

    private fun sources(): List<String> = buildList {
        fun addEntry(name: String) {
            val p = runCatching { path(name) }.getOrNull() ?: return
            if (regular(p.target)) add(name)
        }
        fun flat(folder: File, prefix: String) {
            if (!Files.isDirectory(folder.toPath(), NOFOLLOW_LINKS)) return
            folder.listFiles().orEmpty().filter(::regular).sortedBy(File::getName).forEach { addEntry("$prefix/${it.name}") }
        }
        listOf("sessions", "skills", "workspace", "image-projects", "pro_features").forEach { flat(File(files.canonicalFile, it), "files/$it") }
        addEntry("files/forms/studio.json")
        flat(File(files.canonicalFile, "workspace/.factory-v1"), "files/workspace/.factory-v1")
        val prj = File(files.canonicalFile, "local_projects")
        (if (Files.isDirectory(prj.toPath(), NOFOLLOW_LINKS)) prj.listFiles() else null).orEmpty().filter { Files.isDirectory(it.toPath(), NOFOLLOW_LINKS) && ProjectStore.isUuid(it.name) }.sortedBy(File::getName).forEach { d ->
            val base = "files/local_projects/${d.name}"
            if (File(d, "project.json").isFile) {
                addEntry("$base/project.json")
                flat(File(d, "workspace"), "$base/workspace")
                flat(File(d, "workspace/.factory-v1"), "$base/workspace/.factory-v1")
                flat(File(d, "image-projects"), "$base/image-projects")
                addEntry("$base/forms/studio.json")
                addEntry("private/aurora-memory/${d.name}/entries.json")
            }
        }
        addEntry("private/aurora-memory/entries.json")
    }

    data class ExportResult(val files: Int, val omittedTaskRecords: Int)

    fun export(output: OutputStream, password: CharArray): Int = exportDetailed(output, password).files

    /** Caller runs on IO, while application has no active editor or inference job. */
    fun exportDetailed(output: OutputStream, password: CharArray): ExportResult = synchronized(TRANSACTIONS) {
        journal.recover()
        val base = sources().associateWith { path(it).target }
        val projectSet = base.keys.filter { it.startsWith("files/local_projects/") && it.endsWith("/project.json") }
            .map { it.split('/')[2] }.toSet() + ProjectStore.DEFAULT
        val all = LinkedHashMap(base)
        val owners = mutableMapOf<String, Pair<String, String?>>()
        var omitted = 0
        fun eligible(name: String): File? {
            base[name]?.let { return it }
            if (VaultMissionData.limit(name) == null) return null
            val target = path(name).target
            return if (regular(target)) target else null
        }
        for (name in VaultMissionData.candidates(noBackup)) {
            val bundle = runCatching { VaultMissionData.bundle(name, projectSet, ::eligible) }.getOrNull()
            if (bundle == null) { omitted++; continue }
            val id = bundle.mission
            val owner = bundle.project to bundle.session
            if (id != null && owners[id]?.let { it != owner } == true) { omitted++; continue }
            // Re-resolve every path before it becomes part of the backup.
            val dep = runCatching { bundle.entries.associateWith { requireNotNull(eligible(it)) } }.getOrNull()
            if (dep == null) { omitted++; continue }
            if (id != null) owners[id] = owner
            all.putAll(dep)
            require(all.size <= MAX_ENTRIES) { "Za dużo plików do jednej kopii (limit $MAX_ENTRIES)." }
        }
        val names = all.keys.toList()
        require(names.size <= MAX_ENTRIES) { "Za dużo plików do jednej kopii (limit $MAX_ENTRIES)." }
        val stamps = all.mapValues { (_, target) -> stamp(target) }
        VaultMissionData.validateArchive(all, projectSet)
        val paths = names.map(::path)
        paths.forEach { require(it.target.length() <= it.max) { "Plik ${it.target.name} jest za duży do kopii." } }
        require(paths.sumOf { it.target.length() } <= MAX_TOTAL) { "Kopia może objąć maksymalnie 256 MiB plików." }
        val factoryNames = names.filter { factoryPath(it.split('/').drop(1)) }
        factoryNames.forEach { name -> validate(name, path(name).target) }
        val schema = if (factoryNames.isEmpty()) 2 else 3

        var total = 0L
        ZipOutputStream(VaultCipher.encrypt(output, password)).use { zip ->
            names.zip(paths).forEach { (name, data) ->
                zip.putNextEntry(ZipEntry(name))
                require(stamp(data.target) == stamps.getValue(name)) { "Pliki zmieniły się podczas tworzenia kopii. Spróbuj ponownie." }
                readOrdinary(data.target).buffered().use { input ->
                    val copied = limitedCopy(input, zip, minOf(data.max, MAX_TOTAL - total))
                    require(copied == stamps.getValue(name).size)
                    total += copied
                }
                zip.closeEntry()
            }
            require(paths.zip(names).all { (data, name) -> stamp(path(name).target) == stamps.getValue(name) && data.target == path(name).target }) {
                "Pliki zmieniły się podczas tworzenia kopii. Spróbuj ponownie."
            }
            zip.putNextEntry(ZipEntry(END))
            zip.write(JSONObject().put("schema", schema).put("files", names.size).toString().encodeToByteArray())
            zip.closeEntry()
        }
        ExportResult(names.size, omitted)
    }

    /** Additive, authenticated, validated restore. Existing data are never overwritten. */
    fun restore(input: InputStream, password: CharArray): Int = synchronized(TRANSACTIONS) {
        val journal = journal
        journal.recover()
        val stage = journal.begin()
        val staged = linkedMapOf<String, File>()
        try {
            var total = 0L
            var scheme: Int? = null
            VaultCipher.decrypt(input, password).use { clear ->
                ZipInputStream(clear).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        require(scheme == null && !entry.isDirectory && staged.size <= MAX_ENTRIES && entry.name !in staged) {
                            "Niepoprawna lista plików w kopii."
                        }
                        if (entry.name == END) {
                            val footer = java.io.ByteArrayOutputStream()
                            limitedCopy(zip, footer, 1024)
                            val end = JSONObject(footer.toString(Charsets.UTF_8.name()))
                            val revision = end.getInt("schema")
                            require(revision in 1..3 && end.getInt("files") == staged.size) {
                                "Kopia jest niepełna lub w nieobsługiwanej wersji."
                            }
                            scheme = revision
                        } else {
                            require(staged.size < MAX_ENTRIES)
                            val p = path(entry.name)
                            val tmp = File(stage, staged.size.toString())
                            tmp.outputStream().buffered().use { total += limitedCopy(zip, it, minOf(p.max, MAX_TOTAL - total)) }
                            validate(entry.name, tmp)
                            staged[entry.name] = tmp
                        }
                        zip.closeEntry()
                    }
                    (clear as VaultCipher.Verifiable).verifyEnd()
                }
            }
            val archiveSchema = requireNotNull(scheme) { "Kopia jest niepełna." }
            require(archiveSchema != 1 || staged.keys.none { VaultMissionData.limit(it) != null }) {
                "Starsza kopia nie może zawierać metadanych zadań."
            }
            require(archiveSchema == 3 || staged.keys.none { factoryPath(it.split('/').drop(1)) }) {
                "Ta wersja kopii nie obsługuje danych Fabryki."
            }
            val declared = ProjectStore(files).list().map(LocalProject::id).toMutableSet()
            staged.keys.filter { it.startsWith("files/local_projects/") && it.endsWith("/project.json") }
                .mapTo(declared) { it.split('/')[2] }
            staged.forEach { (name, data) ->
                val part = name.split('/')
                val projectId = when {
                    part[1] == "local_projects" || part[1] == "aurora-memory" && part.size == 4 -> part[2]
                    part[1] == "sessions" -> JSONObject(data.readText()).optString("projectId", ProjectStore.DEFAULT)
                    else -> ProjectStore.DEFAULT
                }
                require(projectId in declared) { "W kopii brakuje metadanych projektu." }
            }
            // v2 mission exports are self-contained; no unrelated old workspace artifact can
            // accidentally satisfy a reference encoded in the incoming vault.
            if (archiveSchema >= 2) {
                val contained = staged.keys.filter { it.startsWith("files/local_projects/") && it.endsWith("/project.json") }
                    .map { it.split('/')[2] }.toSet() + ProjectStore.DEFAULT
                VaultMissionData.validateArchive(staged, contained)
            }
            val factoryDirs = staged.keys.filter { factoryPath(it.split('/').drop(1)) }
                .groupBy { path(it).target.parentFile }
            for ((folder, incoming) in factoryDirs) {
                val existing = folder?.listFiles().orEmpty().filter {
                    regular(it) && factoryPath(incoming.first().substringBeforeLast('/').split('/').drop(1) + it.name)
                }.map { it.name }
                require((existing + incoming.map { it.substringAfterLast('/') }).toSet().size <= 24) {
                    "Ta kopia przekroczyłaby limit 24 narzędzi Fabryki w projekcie. Przywracanie nie zmieniło danych."
                }
            }
            val additions = staged.mapNotNull { (name, src) ->
                val dest = path(name).target
                if (Files.exists(dest.toPath(), NOFOLLOW_LINKS)) {
                    require(regular(dest) && dest.length() == src.length() &&
                        MessageDigest.isEqual(digest(dest), digest(src))) {
                        "Na telefonie jest już inna wersja pliku ${dest.name}. Przywracanie nie zmieniło danych."
                    }
                    null
                } else name to src
            }
            journal.publish(additions)
        } catch (e: Exception) {
            runCatching { journal.recover() }.onFailure { e.addSuppressed(it) }
            throw e
        }
    }

    private fun validate(name: String, data: File) {
        val part = name.split('/')
        val base = part.last()
        when {
            factoryPath(part.drop(1)) -> decodeFactoryDoc(base.removeSuffix(".json"), data.readBytes())
            part[1] == "sessions" -> {
                val json = JSONObject(data.readText())
                require(json.getInt("version") == 1 && json.getString("id") == base.removeSuffix(".json"))
                json.getString("title"); json.getLong("updated")
                val m = json.getJSONArray("messages")
                for (i in 0 until m.length()) {
                    val row = m.getJSONObject(i)
                    row.getLong("id"); row.getString("text"); Role.valueOf(row.getString("role"))
                    ActionState.valueOf(row.optString("actionState", "Pending"))
                    if (row.has("artifact")) require(workspaceName(row.getString("artifact")))
                }
                val id = json.optString("projectId", ProjectStore.DEFAULT)
                require(id == ProjectStore.DEFAULT || ProjectStore.isUuid(id))
            }
            part[1] == "skills" -> require(parseLocalSkill(data.readBytes()).name + ".md" == base)
            base == "project.json" -> ProjectStore.readProject(part[2], data.readText())
            base == "studio.json" && part.dropLast(1).last() == "forms" -> validateFormStudioBackup(data.readBytes())
            base == "entries.json" -> AuroraMemory(data) { null }.list()
            part[1] == "pro_features" && base == "reminders.json" -> {
                val rows = JSONArray(data.readText())
                require(rows.length() <= 250)
                val ids = mutableSetOf<String>()
                repeat(rows.length()) { i ->
                    val row = rows.getJSONObject(i)
                    val id = row.getString("id")
                    require(ProjectStore.isUuid(id) && ids.add(id) && row.getString("title").length in 1..300)
                    if (!row.isNull("at")) require(row.getLong("at") >= 0)
                    row.getBoolean("done")
                }
            }
            part[1] == "pro_features" && base == "workflows.json" -> {
                val rows = JSONArray(data.readText())
                require(rows.length() <= 60)
                val ids = mutableSetOf<String>()
                repeat(rows.length()) { i ->
                    val row = rows.getJSONObject(i)
                    val id = row.getString("id")
                    require((ProjectStore.isUuid(id) || id == "sample") && ids.add(id) && row.getString("name").length in 1..100)
                    WorkflowInput.valueOf(row.getString("input")); WorkflowFilter.valueOf(row.getString("filter"))
                    WorkflowOutput.valueOf(row.getString("output"))
                }
            }
            part.dropLast(1).last() == "image-projects" -> {
                val project = ImageProjectJson.decode(data.readText())
                require(project.source.endsWith(".png", true) && workspaceName(project.source))
            }
        }
    }

    private data class Stamp(val size: Long, val modified: java.nio.file.attribute.FileTime, val key: Any?)
    private fun stamp(file: File): Stamp {
        val attributes = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        require(attributes.isRegularFile) { "Źródło kopii nie jest zwykłym plikiem." }
        return Stamp(attributes.size(), attributes.lastModifiedTime(), attributes.fileKey())
    }

    private fun digest(file: File): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        readOrdinary(file).buffered().use { input ->
            val b = ByteArray(32 * 1024)
            while (true) { val n = input.read(b); if (n < 0) break; md.update(b, 0, n) }
        }
        return md.digest()
    }

    companion object {
        private val TRANSACTIONS = Any()
        private const val MIB = 1024 * 1024
        private const val MAX_ENTRIES = 2000
        private const val MAX_TOTAL = 256L * MIB
        private const val END = "archive.json"
        private fun regular(file: File) = Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS)
        private fun readOrdinary(file: File) = Files.newInputStream(file.toPath(), StandardOpenOption.READ, NOFOLLOW_LINKS)
        private val WORK_EXTS = setOf("md", "txt", "pdf", "docx", "xlsx", "csv", "png", "html")
        private fun workspaceName(n: String) = n.length in 1..100 && n != "." && n != ".." &&
            n.none { it == '/' || it == '\\' || it.isISOControl() } && n.substringAfterLast('.', "").lowercase() in WORK_EXTS
        private fun imageProjectName(n: String) = n.endsWith(".json") &&
            n.removeSuffix(".json").let { workspaceName(it) && it.endsWith(".png", true) }
        private fun limitedCopy(input: InputStream, output: OutputStream, max: Long): Long {
            val buffer = ByteArray(32 * 1024)
            var seen = 0L
            while (true) {
                val n = input.read(buffer)
                if (n < 0) return seen
                seen += n
                require(seen <= max) { "Kopia zawiera zbyt duże dane." }
                output.write(buffer, 0, n)
            }
        }
    }
}
