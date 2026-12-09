package dev.nanochat

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.security.MessageDigest

internal data class MissionInputStamp(val size: Long, val modified: FileTime, val key: Any?, val digest: List<Byte>?)

internal object MissionInputFingerprint {
    /** All readable inputs are hashed both before and after the batch extraction. Oversized files
     * are rejected by the source reader rather than copied or hashed through their full length. */
    fun stamp(root: File, name: String): MissionInputStamp? {
        require(OfferMission.accepts(name))
        val path = File(root, name).toPath()
        val attr = try { Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS) }
        catch (_: NoSuchFileException) { return null }
        require(attr.isRegularFile) { "Źródło nie jest zwykłym plikiem projektu: $name" }
        val cap = if (name.endsWith(".pdf", ignoreCase = true)) 8L * 1024 * 1024 else 128L * 1024
        if (attr.size() > cap) return MissionInputStamp(attr.size(), attr.lastModifiedTime(), attr.fileKey(), null)
        val digest = MessageDigest.getInstance("SHA-256")
        var count = 0L
        Files.newInputStream(path, StandardOpenOption.READ, NOFOLLOW_LINKS).use { stream ->
            val bytes = ByteArray(16 * 1024)
            while (true) {
                val n = stream.read(bytes)
                if (n < 0) break
                count += n
                check(count <= cap) { "Zmienił się rozmiar źródła podczas odczytu: $name." }
                digest.update(bytes, 0, n)
            }
        }
        val after = Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        check(after.isRegularFile && count == attr.size() && after.size() == attr.size() &&
            after.lastModifiedTime() == attr.lastModifiedTime() && after.fileKey() == attr.fileKey()) {
            "Źródło zmieniło się podczas sprawdzania: $name."
        }
        return MissionInputStamp(attr.size(), attr.lastModifiedTime(), attr.fileKey(), digest.digest().toList())
    }
}
