package dev.nanochat

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val PDF_MAX_BYTES = 48L * 1024 * 1024
private const val PDF_MAX_BITMAP_EDGE = 1560
private val pdfRendererLock = Mutex()
private data class PreviewPage(val bitmap: Bitmap, val index: Int, val count: Int)

private suspend fun renderPdfPage(workspace: Workspace, name: String, requested: Int): PreviewPage =
    pdfRendererLock.withLock {
        withContext(Dispatchers.IO) {
            require(name.endsWith(".pdf", ignoreCase = true)) { "To nie jest plik PDF." }
            val file = workspace.file(name)
            require(file.isFile) { "Tego pliku nie ma już w projekcie." }
            require(file.length() in 1..PDF_MAX_BYTES) { "Podgląd obsługuje PDF-y do 48 MiB." }
            val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            val renderer = try { PdfRenderer(fd) } catch (e: Exception) { fd.close(); throw e }
            renderer.use { pdf ->
                val count = pdf.pageCount
                require(count > 0) { "PDF nie ma stron do wyświetlenia." }
                val index = requested.coerceIn(0, count - 1)
                pdf.openPage(index).use { page ->
                    require(page.width > 0 && page.height > 0) { "Nieprawidłowy rozmiar strony PDF." }
                    ensureActive()
                    val longest = maxOf(page.width, page.height)
                    val width = (page.width.toLong() * PDF_MAX_BITMAP_EDGE / longest).toInt().coerceAtLeast(1)
                    val height = (page.height.toLong() * PDF_MAX_BITMAP_EDGE / longest).toInt().coerceAtLeast(1)
                    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    try {
                        bitmap.eraseColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        ensureActive()
                        PreviewPage(bitmap, index, count)
                    } catch (e: Exception) {
                        bitmap.recycle()
                        throw e
                    }
                }
            }
        }
    }

/** Project-output preview: no internet, no external app, no cached set of rendered pages. */
@Composable
internal fun WorkspacePdfPreview(workspace: Workspace, name: String, onClose: () -> Unit) {
    var pageIndex by rememberSaveable(workspace.root.path, name) { mutableIntStateOf(0) }
    var pageCount by remember(workspace.root, name) { mutableIntStateOf(0) }
    val result by produceState<Result<PreviewPage>?>(null, workspace.root, name, pageIndex) {
        value = null
        value = try {
            val page = renderPdfPage(workspace, name, pageIndex)
            pageCount = page.count
            if (pageIndex >= page.count) pageIndex = page.index
            Result.success(page)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalArgumentException) {
            Result.failure(e)
        } catch (_: Exception) {
            Result.failure(IllegalStateException("Android nie mógł odczytać tego PDF-u. Nadal możesz zapisać kopię."))
        }
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            Modifier.fillMaxSize().safeDrawingPadding().semantics { paneTitle = "Podgląd PDF" },
            color = MaterialTheme.colorScheme.background,
        ) {
            Column {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                        Text("Podgląd PDF", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                        Text(name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = onClose, modifier = Modifier.heightIn(min = 48.dp)) { Text("Zamknij") }
                }
                HorizontalDivider()
                val page = result?.getOrNull()
                val failure = result?.exceptionOrNull()
                if (page != null && page.index == pageIndex) {
                    key(pageIndex) {
                        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(12.dp)) {
                            val image = remember(page.bitmap) { page.bitmap.asImageBitmap() }
                            BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                                val width = minOf(maxWidth, 860.dp)
                                Image(
                                    image, "Podgląd graficzny: strona ${page.index + 1} z ${page.count}",
                                    Modifier.width(width).heightIn(max = 2000.dp)
                                        .aspectRatio(image.width.toFloat() / image.height)
                                        .background(MaterialTheme.colorScheme.surfaceContainer),
                                )
                            }
                        }
                    }
                } else Box(Modifier.fillMaxWidth().weight(1f).padding(20.dp), contentAlignment = Alignment.Center) {
                    if (failure == null) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            CircularProgressIndicator()
                            Text("Wczytuję stronę…", Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                        }
                    } else Text(failure.message.orEmpty(),
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
                }
                HorizontalDivider()
                if (pageCount > 0) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { pageIndex-- }, enabled = pageIndex > 0,
                            modifier = Modifier.heightIn(min = 48.dp).weight(1f)) { Text("Poprzednia") }
                        Text("${pageIndex + 1} / $pageCount",
                            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            style = MaterialTheme.typography.labelLarge)
                        TextButton(onClick = { pageIndex++ }, enabled = pageIndex < pageCount - 1,
                            modifier = Modifier.heightIn(min = 48.dp).weight(1f)) { Text("Następna") }
                    }
                }
            }
        }
    }
}
