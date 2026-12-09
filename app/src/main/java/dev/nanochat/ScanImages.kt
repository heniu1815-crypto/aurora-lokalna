package dev.nanochat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

internal class ScanImages(private val context: Context, private val session: String) {
    init { require(ScanPage.ID.matches(session)) }
    private val cache = File(context.cacheDir, "scan")
    private val directory = File(cache, session)

    fun newPage(): ScanPage = ScanPage(scanId())

    private fun file(id: String): File {
        require(ScanPage.ID.matches(id))
        return File(directory, "$id.jpg")
    }

    private fun ensureDirectory() {
        check(directory.isDirectory || directory.mkdirs()) { "Nie udało się utworzyć schowka skanu." }
    }

    fun cameraTarget(page: ScanPage): Uri {
        ensureDirectory()
        val target = file(page.id)
        check(target.createNewFile()) { "Nie można przygotować pliku dla aparatu." }
        return try {
            FileProvider.getUriForFile(context, "${context.packageName}.files", target)
        } catch (e: Exception) {
            target.delete()
            throw e
        }
    }

    fun validate(page: ScanPage) {
        val file = file(page.id)
        require(file.length() in 1..MAX_PAGE_BYTES) { "Limit zdjęcia: 24 MB. Zdjęcie może też być puste." }
        val sum = directory.listFiles().orEmpty().filter { it.isFile }.sumOf { it.length() }
        require(sum <= MAX_TOTAL_BYTES) { "Szkic jest za duży. Dopuszczalne łącznie 128 MB zdjęć." }
        val meta = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, meta)
        require(meta.outWidth in 1..32768 && meta.outHeight in 1..32768) {
            "Nie można otworzyć tego zdjęcia lub jego rozmiar jest nieobsługiwany."
        }
    }

    suspend fun importImage(uri: Uri): ScanPage {
        require(uri.scheme == "content") { "Wybierz zdjęcie w systemowej galerii." }
        ensureDirectory()
        val page = newPage()
        val target = file(page.id)
        val contextState = currentCoroutineContext()
        try {
            context.contentResolver.openInputStream(uri)?.use { source ->
                target.outputStream().use { out ->
                    var count = 0L
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        contextState.ensureActive()
                        val size = source.read(buffer)
                        if (size < 0) break
                        count += size
                        require(count <= MAX_PAGE_BYTES) { "Limit zdjęcia: 24 MB." }
                        out.write(buffer, 0, size)
                    }
                }
            } ?: error("Nie można odczytać zdjęcia z galerii.")
            validate(page)
            val image = bitmap(page, 96) // Reject truncated or unsupported images on import, not export.
            image.recycle()
            return page
        } catch (e: Exception) {
            target.delete()
            throw e
        }
    }

    fun bitmap(page: ScanPage, maxEdge: Int): Bitmap {
        require(maxEdge in 32..2200)
        val file = file(page.id)
        check(file.length() in 1..MAX_PAGE_BYTES) { "Brak zdjęcia tej strony." }
        val source = if (Build.VERSION.SDK_INT >= 28) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE)
                val width = info.size.width
                val height = info.size.height
                require(width in 1..32768 && height in 1..32768) { "Zdjęcie jest za duże." }
                val edge = max(width, height)
                if (edge > maxEdge) decoder.setTargetSize((width * maxEdge.toFloat() / edge).roundToInt().coerceAtLeast(1),
                    (height * maxEdge.toFloat() / edge).roundToInt().coerceAtLeast(1))
            }
        } else decodeLegacy(file, maxEdge)
        try {
            val rotated = page.turns % 2 != 0
            val w = if (rotated) source.height else source.width
            val h = if (rotated) source.width else source.height
            val factor = minOf(1f, maxEdge / max(w, h).toFloat())
            val result = Bitmap.createBitmap((w * factor).roundToInt().coerceAtLeast(1),
                (h * factor).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            try {
                result.setHasAlpha(false)
                val canvas = Canvas(result)
                canvas.drawColor(Color.WHITE)
                canvas.translate(result.width / 2f, result.height / 2f)
                canvas.scale(factor, factor)
                canvas.rotate(page.turns * 90f)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                if (page.finish != ScanFinish.ORIGINAL) {
                    val matrix = ColorMatrix().apply { setSaturation(0f) }
                    if (page.finish == ScanFinish.DOCUMENT) {
                        val c = 1.45f
                        val shift = 127.5f * (1f - c) + 10f
                        matrix.postConcat(ColorMatrix(floatArrayOf(
                            c,0f,0f,0f,shift, 0f,c,0f,0f,shift, 0f,0f,c,0f,shift, 0f,0f,0f,1f,0f
                        )))
                    }
                    paint.colorFilter = ColorMatrixColorFilter(matrix)
                }
                canvas.drawBitmap(source, -source.width / 2f, -source.height / 2f, paint)
                return result
            } catch (e: Exception) { result.recycle(); throw e }
        } finally { source.recycle() }
    }

    private fun decodeLegacy(file: File, maxEdge: Int): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val side = max(bounds.outWidth, bounds.outHeight)
        require(side in 1..32768) { "Zdjęcie jest za duże albo uszkodzone." }
        var factor = 1
        while (side / factor > maxEdge * 1.4f) factor *= 2
        val decoded = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = factor })
            ?: error("Nie można odczytać zdjęcia.")
        val orientation = runCatching { ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) }.getOrDefault(1)
        val matrix = Matrix().apply {
            when (orientation) {
                2 -> setScale(-1f, 1f)
                3 -> setRotate(180f)
                4 -> setScale(1f, -1f)
                5 -> { setRotate(90f); postScale(-1f, 1f) }
                6 -> setRotate(90f)
                7 -> { setRotate(270f); postScale(-1f, 1f) }
                8 -> setRotate(270f)
            }
        }
        if (matrix.isIdentity) return decoded
        return try {
            Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
                .also { if (it !== decoded) decoded.recycle() }
        } catch (e: Exception) { decoded.recycle(); throw e }
    }

    fun delete(page: ScanPage) { file(page.id).delete() }

    fun clear() { directory.deleteRecursively() }

    fun cleanAbandoned() {
        val threshold = System.currentTimeMillis() - 3L * 24L * 60L * 60L * 1000L
        cache.listFiles().orEmpty().forEach {
            if (it.name != session && ScanPage.ID.matches(it.name) && it.isDirectory && it.lastModified() in 1L..<threshold) {
                it.deleteRecursively()
            }
        }
    }

    companion object {
        private const val MAX_PAGE_BYTES = 24L * 1024 * 1024
        private const val MAX_TOTAL_BYTES = 128L * 1024 * 1024
    }
}

internal fun scanId(): String = UUID.randomUUID().toString().replace("-", "")
