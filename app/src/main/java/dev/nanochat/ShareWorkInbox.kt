package dev.nanochat

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.zip.ZipFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class ShareInboxAttachment(val key: String, val name: String, val extension: String, val bytes: Long)
internal data class ShareInboxDraft(
    val id: String,
    val text: String,
    val files: List<ShareInboxAttachment>,
    val skipped: Int,
)

internal class ShareWorkInbox(context: Context) {
    private val app = context.applicationContext
    private val root = File(app.noBackupFilesDir, "share-review")

    suspend fun stage(intent: Intent): ShareInboxDraft = withContext(Dispatchers.IO) {
        synchronized(lock) {
            require(isShareIntent(intent)) { "Nieobsługiwane udostępnienie." }
            val text = ShareInboxRules.safeText(readText(intent))
            val uris = readUris(intent)
            require(text.isNotBlank() || uris.isNotEmpty()) { "Nie przekazano tekstu ani plików." }
            require(entries().size < ShareInboxRules.MAX_PENDING) { "Skrzynka jest pełna. Przejrzyj oczekujące udostępnienia." }
            check(root.isDirectory || root.mkdirs()) { "Nie można otworzyć prywatnej skrzynki." }
            val id = UUID.randomUUID().toString()
            val staging = File(root, ".$id.tmp")
            check(staging.mkdir())
            try {
                var left = ShareInboxRules.MAX_BATCH_BYTES
                val files = mutableListOf<ShareInboxAttachment>()
                // Do not ask for persistable grants or use an unrelated historical SAF grant.
                // Content attachments must arrive with the Android share grant.
                val readGranted = intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0
                for (uri in uris.take(ShareInboxRules.MAX_FILES).takeIf { readGranted }.orEmpty()) {
                    if (left <= 0L) break
                    try {
                        val attachment = stageFile(uri, staging, minOf(ShareInboxRules.MAX_FILE_BYTES, left))
                        left -= attachment.bytes
                        files += attachment
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { /* Refused URI, unsupported data or size limit; counted for review. */ }
                }
                check(files.isNotEmpty() || text.isNotBlank()) { "Nie można skopiować plików. Sprawdź format, rozmiar i dostęp." }
                val accepted = ShareInboxDraft(id, text, files, uris.size - files.size)
                File(staging, "meta.json").writeText(encode(accepted))
                Files.move(staging.toPath(), folder(id).toPath(), StandardCopyOption.ATOMIC_MOVE)
                accepted
            } finally { staging.deleteRecursively() }
        }
    }

    suspend fun list(): List<ShareInboxDraft> = withContext(Dispatchers.IO) { synchronized(lock) { entries() } }

    suspend fun discard(id: String) = withContext(Dispatchers.IO) {
        synchronized(lock) { check(folder(id).deleteRecursively()) { "Nie udało się usunąć udostępnienia." }; Unit }
    }

    suspend fun saveFiles(id: String, chosen: Set<String>, workspace: Workspace): List<String> = withContext(Dispatchers.IO) {
        synchronized(lock) {
            synchronized(Workspace.projectWriteLock(workspace.root)) {
                val dir = folder(id)
                val draft = decode(dir)
                val picked = draft.files.filter { it.key in chosen }
                require(picked.isNotEmpty() && picked.size == chosen.size) { "Wybierz dostępne załączniki." }
                val reserved = mutableListOf<Pair<File, File>>()
                val committed = mutableListOf<File>()
                val names = mutableListOf<String>()
                try {
                    for (attachment in picked) {
                        val source = File(dir, attachment.key)
                        check(source.isFile && source.length() == attachment.bytes) { "Prywatna kopia jest już niedostępna." }
                        // Stable attachment suffix prevents duplicates on retries after process death.
                        val base = attachment.name.substringBeforeLast('.').take(62)
                        val targetName = "$base-${attachment.key.take(12)}.${attachment.extension}"
                        val target = workspace.file(targetName)
                        names += target.name
                        if (!Files.notExists(target.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                            require(Files.isRegularFile(target.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS) && equivalent(target, source)) {
                                "W projekcie istnieje zmieniony plik o tej nazwie. Niczego nie nadpisano."
                            }
                            continue
                        }
                        val temporary = File.createTempFile(".share-", ".pending", workspace.root)
                        reserved += temporary to target
                        source.inputStream().buffered().use { input ->
                            FileOutputStream(temporary).use { output ->
                                check(ShareInboxRules.copy(input, output, attachment.bytes) == attachment.bytes)
                                output.fd.sync()
                            }
                        }
                    }
                    for ((temporary, target) in reserved) {
                        ShareInboxRules.publishCopy(temporary, target)
                        committed += target
                    }
                } catch (e: Exception) {
                    committed.forEach(File::delete)
                    throw e
                } finally { reserved.forEach { it.first.delete() } }
                // Don't consume the pending item here: the user may still want its text or
                // other attachments. The review UI has a separate explicit 'finish' action.
                names
            }
        }
    }

    private fun equivalent(first: File, second: File): Boolean {
        if (first.length() != second.length()) return false
        fun digest(file: File): ByteArray {
            val hash = java.security.MessageDigest.getInstance("SHA-256")
            file.inputStream().buffered().use { input ->
                val buffer = ByteArray(32768)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    hash.update(buffer, 0, count)
                }
            }
            return hash.digest()
        }
        return java.security.MessageDigest.isEqual(digest(first), digest(second))
    }

    private fun stageFile(uri: Uri, dir: File, max: Long): ShareInboxAttachment {
        require(uri.scheme == "content" && uri.authority != null && uri.userInfo == null &&
            uri.authority != "${app.packageName}.files")
        val resolver = app.contentResolver
        val suppliedName = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0)?.take(256) else null
            }
        }.getOrNull()
        val name = ShareInboxRules.displayName(suppliedName.orEmpty())
        val mime = runCatching { resolver.getType(uri) }.getOrNull()
        val key = UUID.randomUUID().toString()
        val payload = File(dir, key)
        var bitmap: Bitmap? = null
        try {
            payload.outputStream().buffered().use { out ->
                resolver.openInputStream(uri)?.buffered()?.use { inp -> ShareInboxRules.copy(inp, out, max) }
                    ?: error("Załącznik nie jest dostępny.")
            }
            val signature = payload.inputStream().buffered().use { input ->
                val head = ByteArray(32)
                var end = 0
                while (end < head.size) {
                    val read = input.read(head, end, head.size - end)
                    if (read <= 0) break
                    end += read
                }
                head.copyOf(end)
            }
            val kind = ShareInboxRules.kind(name, mime, signature) ?: error("Nieobsługiwany format.")
            when (kind) {
                "txt", "md", "csv" -> {
                    require(payload.length() <= 128L * 1024)
                    ShareInboxRules.verifyText(payload.readBytes())
                }
                "docx", "xlsx" -> ZipFile(payload).use { zip ->
                    // Plain Office only, no executable formats, no extraction or manifest processing.
                    val mainPart = if (kind == "docx") "word/document.xml" else "xl/workbook.xml"
                    require(zip.size() <= 256 && zip.getEntry("[Content_Types].xml") != null && zip.getEntry(mainPart) != null)
                    var expanded = 0L
                    for (entry in zip.entries()) {
                        require(entry.size in 0..32L * 1024 * 1024 && !entry.name.endsWith("vbaProject.bin", true))
                        expanded += entry.size
                        require(expanded <= 64L * 1024 * 1024)
                    }
                }
                "png", "jpeg", "webp" -> {
                    val limits = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(payload.path, limits)
                    require(limits.outWidth in 1..8192 && limits.outHeight in 1..8192 &&
                        limits.outWidth.toLong() * limits.outHeight <= 45_000_000L)
                    val options = BitmapFactory.Options().apply {
                        var sample = 1
                        while ((maxOf(limits.outWidth, limits.outHeight) + sample - 1) / sample > 2048) sample *= 2
                        inSampleSize = sample
                    }
                    val rendered = BitmapFactory.decodeFile(payload.path, options) ?: error("Nie można odczytać obrazu.")
                    bitmap = rendered
                    val converted = File(dir, "$key.png")
                    try {
                        converted.outputStream().buffered().use {
                            check(rendered.compress(Bitmap.CompressFormat.PNG, 100, it))
                        }
                        require(converted.length() in 1..max)
                        Files.move(converted.toPath(), payload.toPath(), StandardCopyOption.REPLACE_EXISTING)
                    } finally { converted.delete() }
                }
            }
            val ext = if (kind in setOf("jpeg", "webp")) "png" else kind
            val base = name.substringBeforeLast('.')
            return ShareInboxAttachment(key, "$base.$ext", ext, payload.length())
        } catch (e: Throwable) {
            payload.delete()
            throw e
        } finally { bitmap?.recycle() }
    }

    private fun folder(id: String): File {
        require(validId(id)) { "Nieprawidłowe udostępnienie." }
        return File(root, id)
    }

    private fun entries(): List<ShareInboxDraft> {
        val dirs = root.listFiles().orEmpty()
        // The global inbox lock ensures no live staging directory can be removed here.
        dirs.filter { it.name.startsWith('.') && it.name.endsWith(".tmp") }.forEach(File::deleteRecursively)
        return dirs.filter { it.isDirectory && validId(it.name) }
            .sortedByDescending(File::lastModified).take(ShareInboxRules.MAX_PENDING)
            .mapNotNull { runCatching { decode(it) }.getOrNull() }
    }

    private fun encode(draft: ShareInboxDraft): String = JSONObject()
        .put("text", draft.text).put("skipped", draft.skipped)
        .put("files", JSONArray(draft.files.map { file ->
            JSONObject().put("key", file.key).put("name", file.name)
                .put("extension", file.extension).put("bytes", file.bytes)
        })).toString()

    private fun decode(dir: File): ShareInboxDraft {
        val metadata = File(dir, "meta.json")
        require(metadata.length() in 1..32_000L)
        val data = JSONObject(metadata.readText())
        val files = data.getJSONArray("files")
        require(files.length() <= ShareInboxRules.MAX_FILES)
        val attachments = (0 until files.length()).map {
            val entry = files.getJSONObject(it)
            val key = entry.getString("key")
            val ext = entry.getString("extension")
            val bytes = entry.getLong("bytes")
            require(validId(key) && ext in ShareInboxRules.workspaceExtensions && bytes in 1..ShareInboxRules.MAX_FILE_BYTES)
            ShareInboxAttachment(key, ShareInboxRules.displayName(entry.getString("name")), ext, bytes)
        }
        return ShareInboxDraft(dir.name, ShareInboxRules.safeText(data.getString("text")), attachments, data.optInt("skipped"))
    }

    private fun readText(intent: Intent): String = runCatching {
        intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.take(ShareInboxRules.MAX_TEXT)?.toString()
            ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.take(ShareInboxRules.MAX_TEXT)?.toString()
    }.getOrNull().orEmpty()

    @Suppress("DEPRECATION")
    private fun readUris(intent: Intent): List<Uri> {
        val streamed = runCatching {
            if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
                if (Build.VERSION.SDK_INT >= 33) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
                else intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
            } else listOfNotNull(
                if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            )
        }.getOrDefault(emptyList())
        val clip = intent.clipData
        val clipped = (0 until minOf(clip?.itemCount ?: 0, 24)).mapNotNull { clip?.getItemAt(it)?.uri }
        return (streamed.take(24) + clipped).distinct().take(24)
    }

    companion object {
        const val ROUTE = "share-inbox"
        private val lock = Any()
        fun isShareIntent(intent: Intent?) = intent?.action in setOf(Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE)
        private fun validId(id: String) = id.length == 36 && runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false)
    }
}
