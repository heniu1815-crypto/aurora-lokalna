package dev.nanochat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.AtomicFile
import java.io.File

internal class ImageProjectStore(private val workspace: Workspace, private val directory: File) {
    private fun png(name: String): File {
        require(name.endsWith(".png", true)) { "Wybierz obraz PNG z rozmowy." }
        return workspace.file(name)
    }

    private fun metadata(name: String): AtomicFile {
        val basename = png(name).name
        return AtomicFile(File(directory, "$basename.json"))
    }

    fun load(name: String): ImageProject {
        check(png(name).isFile) { "Nie znaleziono obrazu do edycji." }
        val file = metadata(name)
        val project = try {
            file.openRead().use {
                val data = ByteArray(MAX_SIDECAR + 1)
                var total = 0
                while (total < data.size) {
                    val n = it.read(data, total, data.size - total)
                    if (n <= 0) break
                    total += n
                }
                check(total in 1..MAX_SIDECAR) { "Projekt obrazu jest za duży." }
                ImageProjectJson.decode(String(data, 0, total, Charsets.UTF_8))
            }
        } catch (_: java.io.FileNotFoundException) {
            return ImageProject.start(name)
        }
        check(png(project.source).isFile) { "Nie znaleziono oryginału tego projektu." }
        return project
    }

    @Synchronized
    fun export(outputName: String, project: ImageProject) {
        require(project.history.size in 1..ImageProject.MAX_HISTORY && project.cursor in project.history.indices)
        val sourceFile = png(project.source)
        val outputFile = png(outputName)
        require(outputFile != sourceFile && !outputFile.exists()) { "Plik wyjściowy już istnieje." }
        check(sourceFile.length() in 1..32_000_000L) { "Nie znaleziono obrazu do edycji lub jest zbyt duży." }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(sourceFile.path, bounds)
        check(bounds.outWidth in 16..2048 && bounds.outHeight in 16..2048) { "Obraz ma nieobsługiwany rozmiar." }
        val source: Bitmap = BitmapFactory.decodeFile(sourceFile.path) ?: error("Nie da się odczytać obrazu.")
        val sidecar = metadata(outputName)
        try {
            val edited = ImageEditRenderer.render(source, project.spec)
            try {
                check(directory.isDirectory || directory.mkdirs()) { "Nie udało się utworzyć folderu projektów." }
                val bytes = ImageProjectJson.encode(project).toByteArray()
                check(bytes.size <= MAX_SIDECAR) { "Projekt obrazu jest za duży." }
                val stream = sidecar.startWrite()
                try {
                    stream.write(bytes)
                    sidecar.finishWrite(stream)
                } catch (e: Exception) {
                    sidecar.failWrite(stream)
                    throw e
                }
                try {
                    workspace.storeImagePng(outputName, edited)
                } catch (e: Exception) {
                    sidecar.delete()
                    throw e
                }
            } finally { edited.recycle() }
        } finally { source.recycle() }
    }

    companion object { private const val MAX_SIDECAR = 128 * 1024 }
}

