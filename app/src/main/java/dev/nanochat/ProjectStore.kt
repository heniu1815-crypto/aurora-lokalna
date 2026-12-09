package dev.nanochat

import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class LocalProject(val id: String, val name: String, val createdAt: Long)

internal class ProjectStore(private val files: File) {
    private val projects = File(files, "local_projects")
    private val home = LocalProject(DEFAULT, "Ogólny", 0L)

    @Synchronized fun list(): List<LocalProject> = listOf(home) + projects.listFiles().orEmpty().filter {
        it.isDirectory && isUuid(it.name)
    }.mapNotNull { dir ->
        runCatching { readProject(dir.name, AtomicFile(File(dir, "project.json")).readFully().decodeToString()) }.getOrNull()
    }.sortedBy { it.createdAt }

    @Synchronized fun contains(id: String) = list().any { it.id == id }

    @Synchronized fun create(title: String): LocalProject {
        val name = title.trim()
        require(name.length in 1..60 && name.none { it.isISOControl() }) { "Podaj nazwę projektu (1–60 znaków)." }
        val all = list()
        require(all.size < 60 && all.none { it.name.equals(name, ignoreCase = true) }) { "Nazwa jest już zajęta albo osiągnięto limit projektów." }
        val project = LocalProject(UUID.randomUUID().toString(), name, System.currentTimeMillis())
        val dir = File(projects, project.id)
        check(dir.mkdirs()) { "Nie udało się utworzyć folderu projektu." }
        val file = AtomicFile(File(dir, "project.json"))
        val out = file.startWrite()
        try {
            out.write(JSONObject().put("schema", 1).put("id", project.id).put("name", name)
                .put("createdAt", project.createdAt).toString().encodeToByteArray()); file.finishWrite(out)
        } catch (e: Exception) { file.failWrite(out); dir.delete(); throw e }
        return project
    }

    fun workspace(projectId: String): Workspace = Workspace(
        if (projectId == DEFAULT) File(files, "workspace") else File(projectDir(projectId), "workspace")
    )

    fun projectDir(projectId: String): File {
        require(isUuid(projectId)) { "Nieprawidłowy identyfikator projektu." }
        return File(projects, projectId)
    }

    fun memoryFile(noBackup: File, projectId: String): File =
        if (projectId == DEFAULT) File(noBackup, "aurora-memory/entries.json")
        else File(noBackup, "aurora-memory/${safeId(projectId)}/entries.json")

    companion object {
        const val DEFAULT = "general"
        fun isUuid(id: String) = id.length == 36 && runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false)
        fun safeId(id: String) = if (isUuid(id)) id else DEFAULT
        fun readProject(id: String, raw: String): LocalProject {
            val o = JSONObject(raw)
            val name = o.getString("name")
            val created = o.getLong("createdAt")
            require(o.getInt("schema") == 1 && o.getString("id") == id && isUuid(id) &&
                name.length in 1..60 && name.none { it.isISOControl() } && created > 0)
            return LocalProject(id, name, created)
        }
    }
}
