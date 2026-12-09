package dev.nanochat

import android.util.AtomicFile
import java.io.File

data class MissionHistoryEntry(val sessionId: String, val mission: Mission, val updatedAt: Long, val archived: Boolean)

internal class MissionStore(private val root: File) {
    companion object {
        const val HISTORY_LIMIT = 40
        private const val MAX_BYTES = 1_000_000L
    }

    private fun activeFile(id: String): File {
        require(ProjectStore.isUuid(id))
        return File(root, "missions-v1/$id.json")
    }

    private fun archiveRoot(project: String): File {
        require(project == ProjectStore.DEFAULT || ProjectStore.isUuid(project))
        return File(root, "mission-archive-v1/$project")
    }

    private fun archiveFile(project: String, session: String, id: String): File {
        require(ProjectStore.isUuid(session) && ProjectStore.isUuid(id))
        return File(archiveRoot(project), "$session/$id.json")
    }

    @Synchronized fun get(id: String): Mission? = read(activeFile(id))

    @Synchronized fun damaged(id: String): Boolean {
        val file = activeFile(id)
        return exists(file) && read(file) == null
    }

    @Synchronized fun getArchived(project: String, session: String, missionId: String): Mission? =
        read(archiveFile(project, session, missionId))?.takeIf { it.id == missionId }

    @Synchronized fun put(id: String, m: Mission) {
        val f = activeFile(id)
        val old = readableOrFail(f)
        require(old == null || old.id == m.id) { "Bieżące zadanie zostało już zmienione." }
        write(f, m)
    }

    @Synchronized fun replace(project: String, session: String, next: Mission) {
        val f = activeFile(session)
        val previous = readableOrFail(f)
        if (previous != null && previous.id != next.id) {
            require(previous.replaceable) { "Najpierw oceń wynik celu albo odłóż otwarte zadanie do historii." }
            write(archiveFile(project, session, previous.id), previous)
        }
        // If interrupted between writes, the current result wins in the list. Never delete its copy first.
        write(f, next)
    }

    @Synchronized fun close(project: String, session: String, expected: Mission) {
        val f = activeFile(session)
        val previous = read(f) ?: error("Nie odnaleziono zapisanego zadania. Nie usunięto żadnej historii.")
        check(previous.id == expected.id) { "Zadanie zostało już zmienione." }
        write(archiveFile(project, session, previous.id), previous.copy(active = false))
        AtomicFile(f).delete()
        check(!f.exists()) { "Nie udało się odłożyć zadania. Kopia pozostaje w historii." }
    }

    @Synchronized fun remove(id: String) = AtomicFile(activeFile(id)).delete()

    @Synchronized fun deleteArchived(project: String, session: String, missionId: String) {
        val f = archiveFile(project, session, missionId)
        require(read(f)?.id == missionId) { "Zadania nie ma w archiwum." }
        AtomicFile(f).delete()
        check(!f.exists()) { "Nie udało się usunąć zadania z historii." }
    }

    /** Active sessions supplied by the owning project; archives cannot traverse the project boundary. */
    @Synchronized fun history(project: String, projectSessions: List<String>): List<MissionHistoryEntry> {
        data class Candidate(val session: String, val file: File, val archived: Boolean)
        val active = projectSessions.asSequence().filter { ProjectStore.isUuid(it) }
            .map { Candidate(it, activeFile(it), false) }.filter { exists(it.file) }
        val archived = archiveRoot(project).listFiles().orEmpty().asSequence()
            .filter { it.isDirectory && ProjectStore.isUuid(it.name) }
            .flatMap { session ->
                session.listFiles().orEmpty().asSequence()
                    .map { if (it.name.endsWith(".json.bak")) File(it.parentFile, it.name.removeSuffix(".bak")) else it }
                    .filter { it.extension == "json" && ProjectStore.isUuid(it.nameWithoutExtension) }
                    .distinctBy(File::getName).map { Candidate(session.name, it, true) }
            }
        // An archived task recovered into a new conversation still has the same task ID and receipts.
        val activeIds = active.mapNotNull { read(it.file)?.id }.toSet()
        val seen = hashSetOf<Pair<String, String>>()
        return (active + archived).sortedByDescending { modified(it.file) }.mapNotNull { item ->
            val m = read(item.file) ?: return@mapNotNull null
            if (item.archived) {
                if (m.id != item.file.nameWithoutExtension) return@mapNotNull null
                // Handles interruption before deleting the live pointer and restore without losing the archived copy.
                if (m.id in activeIds)
                    return@mapNotNull null
            }
            if (!seen.add(item.session to m.id)) return@mapNotNull null
            MissionHistoryEntry(item.session, m, modified(item.file), item.archived)
        }.take(HISTORY_LIMIT).toList()
    }

    private fun backup(f: File) = File(f.path + ".bak")
    private fun exists(f: File) = f.isFile || backup(f).isFile
    private fun modified(f: File) = maxOf(f.lastModified(), backup(f).lastModified())

    private fun readableOrFail(f: File): Mission? {
        val hasOriginal = exists(f)
        return read(f) ?: if (hasOriginal || exists(f)) error(
            "Zapis zadania jest nieczytelny. Zachowano oryginał. Otwórz nową rozmowę, aby zacząć inne zadanie."
        ) else null
    }

    private fun read(f: File): Mission? {
        if (!exists(f)) return null
        return runCatching { AtomicFile(f).openRead().use {
            require(it.channel.size() in 2..MAX_BYTES)
            MissionPlan.decode(it.readBytes().toString(Charsets.UTF_8))
        } }.getOrNull()
    }

    private fun write(f: File, m: Mission) {
        val data = MissionPlan.encode(m).encodeToByteArray()
        require(data.size.toLong() <= MAX_BYTES) { "Zadanie przekracza limit zapisu." }
        val handle = AtomicFile(f)
        val stream = handle.startWrite()
        try {
            stream.write(data)
            stream.fd.sync()
            handle.finishWrite(stream)
        } catch (e: Exception) {
            handle.failWrite(stream)
            throw e
        }
        check(f.isFile && f.length() == data.size.toLong() && f.readBytes().contentEquals(data)) { "Nie udało się zachować zapisu zadania." }
    }
}
