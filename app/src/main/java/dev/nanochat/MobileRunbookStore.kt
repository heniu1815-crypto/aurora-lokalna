package dev.nanochat

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal class MobileRunbookStore(private val root: File) {
    private companion object {
        const val MAX_ENTRIES = 24
        const val MAX_BYTES = 16_384L
    }

    @Synchronized fun list(project: String): List<MobileRunbook> {
        val dir = directory(project)
        if (!dir.exists()) return emptyList()
        return dir.listFiles().orEmpty().asSequence().filter {
            it.extension == "json" && ProjectStore.isUuid(it.nameWithoutExtension) &&
                it.isFile && !Files.isSymbolicLink(it.toPath())
        }.sortedByDescending { it.lastModified() }.take(MAX_ENTRIES).mapNotNull(::read).toList()
    }

    @Synchronized fun get(project: String, id: String): MobileRunbook? = read(path(project, id))

    @Synchronized fun save(project: String, title: String, mission: Mission): MobileRunbook =
        publish(project, MobileRunbooks.capture(title, mission))

    @Synchronized fun saveOffline(project: String, title: String, mission: Mission): MobileRunbook =
        publish(project, MobileRunbooks.captureOffline(title, mission))

    private fun publish(project: String, book: MobileRunbook): MobileRunbook {
        require(list(project).size < MAX_ENTRIES) { "Projekt mieści 24 schematy. Usuń niepotrzebny schemat." }
        val dest = path(project, book.id)
        val dir = requireNotNull(dest.parentFile)
        require(dir.isDirectory || dir.mkdirs()) { "Nie udało się utworzyć folderu schematów." }
        require(!Files.isSymbolicLink(dir.toPath()) && !dest.exists())
        val data = MobileRunbooks.encode(book).encodeToByteArray()
        require(data.size <= MAX_BYTES)
        val tmp = File.createTempFile(".mobile-runbook-", ".part", dir)
        try {
            tmp.outputStream().use { it.write(data); it.fd.sync() }
            Files.move(tmp.toPath(), dest.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } finally { tmp.delete() }
        return book
    }

    @Synchronized fun delete(project: String, id: String) {
        val file = path(project, id)
        check(read(file) != null && file.delete()) { "Nie znaleziono schematu lub nie da się go usunąć." }
    }

    private fun read(file: File): MobileRunbook? {
        if (!file.isFile || Files.isSymbolicLink(file.toPath()) || file.length() !in 2..MAX_BYTES) return null
        return runCatching { MobileRunbooks.decode(file.readText()) }
            .getOrNull()?.takeIf { it.id == file.nameWithoutExtension }
    }

    private fun path(project: String, id: String): File {
        require(ProjectStore.isUuid(id))
        return File(directory(project), "$id.json")
    }

    private fun directory(project: String): File {
        require(project == ProjectStore.DEFAULT || ProjectStore.isUuid(project)) { "Nieznany projekt." }
        val base = File(root, "mobile-runbooks-v1")
        val dir = File(base, project)
        require(!Files.isSymbolicLink(base.toPath()) && !Files.isSymbolicLink(dir.toPath()) &&
            dir.canonicalFile.parentFile == base.canonicalFile)
        return dir
    }
}
