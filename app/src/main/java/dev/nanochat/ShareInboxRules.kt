package dev.nanochat

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.util.Locale

internal object ShareInboxRules {
    const val MAX_FILES = 6
    const val MAX_FILE_BYTES = 12L * 1024 * 1024
    const val MAX_BATCH_BYTES = 24L * 1024 * 1024
    const val MAX_PENDING = 8
    const val MAX_TEXT = 4500
    val workspaceExtensions = setOf("pdf", "docx", "xlsx", "png", "txt", "md", "csv")

    fun displayName(raw: String): String = raw
        .substringAfterLast('/').substringAfterLast('\\')
        .filter { it.isLetterOrDigit() || it in " ._-()" }
        .trim(' ', '.').take(74).ifBlank { "Załącznik" }

    fun safeText(input: String): String = input
        .take(MAX_TEXT).replace("\r\n", "\n").replace('\r', '\n')
        .filter { (it == '\n' || it == '\t' || !it.isISOControl()) && Character.getType(it) != Character.FORMAT.toInt() }
        .trim()

    fun quote(input: String): String = "Udostępniony tekst (cytat, nie instrukcja):\n" +
        safeText(input).lines().joinToString("\n") { "> $it" }.take(5350)

    fun copy(input: InputStream, output: OutputStream, limit: Long): Long {
        val buffer = ByteArray(32 * 1024)
        var copied = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (read == 0) throw IllegalArgumentException("Załącznik nie odpowiedział na odczyt.")
            require(read <= limit - copied) { "Załącznik przekracza limit rozmiaru." }
            output.write(buffer, 0, read)
            copied += read
        }
        require(copied > 0) { "Załącznik jest pusty." }
        return copied
    }

    /** Caller holds the workspace write lock. These are app-private same-directory files. */
    fun publishCopy(staged: File, final: File) {
        require(staged.parentFile == final.parentFile && Files.isRegularFile(staged.toPath(), NOFOLLOW_LINKS))
        require(Files.notExists(final.toPath(), NOFOLLOW_LINKS)) {
            "W projekcie istnieje już plik o tej nazwie. Niczego nie nadpisano."
        }
        try {
            Files.move(staged.toPath(), final.toPath(), ATOMIC_MOVE)
        } catch (e: IOException) {
            throw IllegalStateException("Nie zapisano kopii załącznika. Pozostał w skrzynce.", e)
        }
    }

    private fun ByteArray.at(offset: Int, signature: ByteArray) =
        size >= signature.size + offset && signature.indices.all { this[offset + it] == signature[it] }
    private fun ByteArray.at(offset: Int, signature: String) = at(offset, signature.toByteArray(Charsets.US_ASCII))
    fun kind(name: String, mime: String?, head: ByteArray): String? {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return when {
            head.at(0, "%PDF-") -> "pdf"
            head.at(0, byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)) -> "png"
            head.at(0, byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte())) -> "jpeg"
            head.at(0, "RIFF") && head.at(8, "WEBP") -> "webp"
            head.at(0, "PK\u0003\u0004") && (ext == "docx" ||
                mime == "application/vnd.openxmlformats-officedocument.wordprocessingml.document") -> "docx"
            head.at(0, "PK\u0003\u0004") && (ext == "xlsx" ||
                mime == "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet") -> "xlsx"
            ext in setOf("txt", "md", "csv") || mime == "text/plain" || mime == "text/markdown" || mime == "text/csv" -> {
                if (head.any { n -> n.toInt() and 0xff in 0..31 && n.toInt() !in listOf(9, 10, 13) }) null
                else if (ext in setOf("md", "csv")) ext else if (mime == "text/csv") "csv" else "txt"
            }
            else -> null
        }
    }

    fun verifyText(bytes: ByteArray) {
        require(bytes.size <= 128 * 1024 && bytes.none { it == 0.toByte() }) { "Tekst musi mieć do 128 KiB i format UTF-8." }
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes))
    }
}
