package dev.nanochat

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ScanStudioPanel(
    workspace: Workspace?,
    onFileSaved: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val key = workspace?.root?.absolutePath
    val session = rememberSaveable(key) { scanId() }
    val images = remember(session, context) { ScanImages(context, session) }
    var rawPages by rememberSaveable(session) { mutableStateOf(arrayListOf<String>()) }
    val pages = remember(rawPages) { rawPages.mapNotNull(ScanPage::parse).distinctBy { it.id } }
    var cameraId by rememberSaveable(session) { mutableStateOf<String?>(null) }
    var withOcr by rememberSaveable(session) { mutableStateOf(true) }
    var isClosing by remember(session) { mutableStateOf(false) }
    var busy by remember(session) { mutableStateOf(false) }
    var status by remember(session) { mutableStateOf<String?>(null) }
    var error by remember(session) { mutableStateOf<String?>(null) }
    var fraction by remember(session) { mutableFloatStateOf(0f) }
    var task by remember(session) { mutableStateOf<Job?>(null) }

    fun savePages(value: List<ScanPage>) { rawPages = ArrayList(value.map { it.serialize() }) }
    fun closeNow() {
        busy = true
        scope.launch {
            withContext(Dispatchers.IO) { images.clear() }
            onDismiss()
        }
    }

    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { made ->
        val id = cameraId
        cameraId = null
        if (id != null && ScanPage.ID.matches(id)) {
            val page = ScanPage(id)
            if (made) {
                val previous = pages
                busy = true
                task = scope.launch {
                    var saved = false
                    try {
                        withContext(Dispatchers.IO) {
                            images.validate(page)
                            images.bitmap(page, 96).recycle()
                        }
                        savePages(previous + page)
                        saved = true
                        error = null
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { error = e.message ?: "Nie udało się dodać zdjęcia z aparatu." }
                    finally {
                        if (!saved) images.delete(page)
                        busy = false
                        task = null
                    }
                }
            } else images.delete(page)
        }
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { chosen ->
        if (chosen.isNotEmpty()) {
            val prior = pages
            val space = (ScanPage.MAX_PAGES - prior.size).coerceAtLeast(0)
            val requested = chosen.distinct()
            val picked = requested.take(space)
            busy = true
            error = null
            fraction = 0f
            task = scope.launch {
                val accepted = mutableListOf<ScanPage>()
                val problems = mutableListOf<String>()
                try {
                    for ((i, uri) in picked.withIndex()) {
                        status = "Dodawanie zdjęcia ${i + 1}/${picked.size}"
                        fraction = i.toFloat() / picked.size
                        try {
                            accepted += withContext(Dispatchers.IO) { images.importImage(uri) }
                            savePages(prior + accepted)
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { problems += e.message ?: "Nie udało się dodać zdjęcia." }
                    }
                    val skipped = requested.size - picked.size
                    error = listOfNotNull(
                        if (problems.isNotEmpty()) "Pominięto ${problems.size} zdjęć. ${problems.first()}" else null,
                        if (skipped > 0) "Limit 12 stron. Nie dodano ${skipped} zdjęć." else null,
                    ).joinToString(" ").ifBlank { null }
                    status = null
                } finally {
                    busy = false
                    task = null
                }
            }
        }
    }

    LaunchedEffect(session) { withContext(Dispatchers.IO) { images.cleanAbandoned() } }

    fun requestClose() {
        if (busy) return
        if (pages.isNotEmpty()) isClosing = true else closeNow()
    }

    val canAdd = !busy && cameraId == null && pages.size < ScanPage.MAX_PAGES
    AlertDialog(
        onDismissRequest = ::requestClose,
        title = { Text("Studio skanów") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Maks. 12 stron z aparatu lub galerii. Zdjęcia zostają na telefonie.", style = MaterialTheme.typography.bodySmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Button(
                        onClick = {
                            val page = images.newPage()
                            try {
                                val uri = images.cameraTarget(page)
                                cameraId = page.id
                                camera.launch(uri)
                            } catch (_: Exception) {
                                cameraId = null
                                images.delete(page)
                                error = "Nie można uruchomić aparatu. Możesz użyć galerii."
                            }
                        },
                        enabled = canAdd,
                    ) { Text("Zrób zdjęcie") }
                    AssistChip(onClick = { gallery.launch("image/*") }, label = { Text("Dodaj z galerii") }, enabled = canAdd)
                }
                if (pages.isEmpty()) Text("Dodaj pierwszą stronę.", style = MaterialTheme.typography.bodySmall)
                else {
                    Text("Strony: ${pages.size}/${ScanPage.MAX_PAGES}", style = MaterialTheme.typography.labelLarge)
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 270.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        itemsIndexed(pages, key = { _, item -> item.id }) { index, page ->
                            ScanPageRow(
                                images, page, index, pages.size, !busy,
                                onMove = { savePages(pages.moveScanPage(index, it)) },
                                onChange = { changed -> savePages(pages.map { if (it.id == page.id) changed else it }) },
                                onDelete = {
                                    savePages(pages.filterNot { it.id == page.id })
                                    scope.launch { withContext(Dispatchers.IO) { images.delete(page) } }
                                },
                            )
                            HorizontalDivider()
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = withOcr, onCheckedChange = { withOcr = it }, enabled = !busy)
                    Text("Dodaj tekst OCR do wyszukiwania", style = MaterialTheme.typography.bodyMedium)
                }
                Text(if (withOcr) "Zdjęcia będą na początku PDF-u, a tekst do zaznaczania, kopiowania i wyszukiwania w załączniku na końcu."
                    else "PDF zawiera tylko strony ze zdjęciami.", style = MaterialTheme.typography.bodySmall)
                if (workspace == null) Text("Otwórz projekt, aby zapisać PDF.", color = MaterialTheme.colorScheme.error)
                status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                if (busy) {
                    if (fraction > 0f) LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                    else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && workspace != null && pages.isNotEmpty(),
                onClick = {
                    val target = workspace ?: return@TextButton
                    val snapshot = pages
                    val ocr = withOcr
                    busy = true
                    error = null
                    fraction = 0f
                    task = scope.launch {
                        try {
                            val result = ScanPdf.export(target, images, snapshot, ocr) { phase, done, total ->
                                withContext(Dispatchers.Main.immediate) {
                                    status = "$phase · $done/$total"
                                    fraction = (done - 1).toFloat() / total
                                }
                            }
                            status = if (ocr) "Zapisano ${result.name}. Tekst rozpoznano na ${result.recognised}/${snapshot.size} stronach."
                            else "Zapisano ${result.name}."
                            if (result.partial > 0) status += " Ograniczenia OCR opisano w PDF-ie."
                            fraction = 1f
                            withContext(Dispatchers.IO) { images.clear() }
                            savePages(emptyList())
                            onFileSaved(result.name)
                        } catch (_: CancellationException) { status = "Przerwano. Zdjęcia zostały w szkicu." }
                        catch (e: Exception) {
                            status = null
                            error = e.message ?: "Nie udało się zapisać PDF-u."
                        } finally {
                            busy = false
                            task = null
                        }
                    }
                }
            ) { Text("Zapisz PDF") }
        },
        dismissButton = {
            TextButton(onClick = { if (busy) task?.cancel() else requestClose() }, enabled = !busy || task != null) {
                Text(if (busy) "Przerwij" else "Zamknij")
            }
        },
    )
    if (isClosing) AlertDialog(
        onDismissRequest = { isClosing = false },
        title = { Text("Odrzucić szkic skanu?") },
        text = { Text("Usuniesz tylko kopie robocze z Aurory. Zdjęcia z galerii pozostaną bez zmian.") },
        confirmButton = { TextButton(onClick = { isClosing = false; closeNow() }) { Text("Odrzuć szkic") } },
        dismissButton = { TextButton(onClick = { isClosing = false }) { Text("Wróć") } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScanPageRow(
    images: ScanImages,
    page: ScanPage,
    index: Int,
    count: Int,
    enabled: Boolean,
    onMove: (Int) -> Unit,
    onChange: (ScanPage) -> Unit,
    onDelete: () -> Unit,
) {
    var bitmap by remember(page) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(images, page) {
        try {
            bitmap = withContext(Dispatchers.IO) { images.bitmap(page, 220) }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { bitmap = null }
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val thumb = bitmap
        if (thumb != null) Image(thumb.asImageBitmap(), "Podgląd strony ${index + 1}", Modifier.size(width = 60.dp, height = 74.dp), contentScale = ContentScale.Fit)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Strona ${index + 1}", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                TextButton(onClick = { onMove(-1) }, enabled = enabled && index > 0) { Text("↑ Góra") }
                TextButton(onClick = { onMove(1) }, enabled = enabled && index + 1 < count) { Text("↓ Dół") }
                TextButton(onClick = { onChange(page.copy(turns = (page.turns + 1) % 4)) }, enabled = enabled) { Text("Obróć") }
                TextButton(onClick = onDelete, enabled = enabled) { Text("Usuń") }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (finish in ScanFinish.entries) FilterChip(
                    selected = finish == page.finish,
                    onClick = { onChange(page.copy(finish = finish)) },
                    label = { Text(finish.label) },
                    enabled = enabled,
                )
            }
        }
    }
}
