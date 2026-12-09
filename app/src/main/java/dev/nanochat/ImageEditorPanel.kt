package dev.nanochat

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ImageEditorPanel(ui: ChatUi, name: String, source: Bitmap, close: () -> Unit) {
    var project by remember(name) { mutableStateOf<ImageProject?>(null) }
    var original by remember(name) { mutableStateOf<Bitmap?>(null) }
    var loadFailure by remember(name) { mutableStateOf<String?>(null) }
    val spec = project?.spec ?: ImageEdit()
    var mergeBase by remember(name) { mutableStateOf<ImageProject?>(null) }
    var mergeKey by remember(name) { mutableStateOf<String?>(null) }
    var lastChange by remember(name) { mutableLongStateOf(0L) }
    val ready = project != null && original != null && loadFailure == null
    var selected by remember(name) { mutableIntStateOf(0) }
    var textTab by remember(name) { mutableStateOf(true) }
    var pending by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    var rendered by remember(name) { mutableStateOf(source) }
    var previewFailure by remember(name) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val cap = spec.captions.getOrNull(selected)
    fun checkpoint() { mergeKey = null; mergeBase = null }
    fun updateSpec(next: ImageEdit, key: String? = null) {
        val current = project ?: return
        val now = android.os.SystemClock.elapsedRealtime()
        val base = if (key != null && key == mergeKey && now - lastChange < 850) mergeBase ?: current else current
        mergeBase = if (key == null) null else base
        mergeKey = key
        lastChange = now
        project = base.edit(next)
    }
    fun updateCaption(key: String? = null, transform: (ImageCaption) -> ImageCaption) {
        val current = project?.spec ?: return
        updateSpec(current.copy(captions = current.captions.mapIndexed { i, c -> if (i == selected) transform(c) else c }),
            key?.let { "$it:$selected" })
    }
    fun moveLayer(direction: Int) {
        val other = selected + direction
        if (other !in spec.captions.indices) return
        val reordered = spec.captions.toMutableList()
        java.util.Collections.swap(reordered, selected, other)
        updateSpec(spec.copy(captions = reordered))
        selected = other
    }
    fun step(redo: Boolean) {
        checkpoint()
        val current = project ?: return
        val revised = if (redo) current.redo() else current.undo()
        project = revised
        selected = selected.coerceAtMost((revised.spec.captions.size - 1).coerceAtLeast(0))
    }

    LaunchedEffect(name) {
        try {
            val state = ui.imageProject(name) ?: ImageProject.start(name)
            val bitmap = if (state.source == name) source else ui.imagePreview(state.source)
                ?: error("Nie można otworzyć oryginału tego projektu.")
            project = state
            original = bitmap
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { loadFailure = e.message ?: "Nie można otworzyć projektu." }
    }
    LaunchedEffect(original, spec) {
        val image = original ?: return@LaunchedEffect
        previewFailure = null
        try {
            // Coalesce rapid slider/type changes instead of queueing renders.
            kotlinx.coroutines.delay(60)
            rendered = withContext(Dispatchers.Default) { ImageEditRenderer.render(image, spec, previewMaxEdge = 520) }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { previewFailure = e.message ?: "Nie udało się odświeżyć podglądu." }
    }

    AlertDialog(
        onDismissRequest = { if (!pending) close() },
        title = { Text("Projekt obrazu") },
        text = {
            Column(
                Modifier.heightIn(max = 590.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Zachowuje oryginał, warstwy i historię. Otwórz ponownie zapisaną kopię, by edytować projekt.",
                    style = MaterialTheme.typography.bodySmall)
                loadFailure?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (!ready && loadFailure == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                Image(rendered.asImageBitmap(), "Podgląd edytowanego obrazu",
                    Modifier.fillMaxWidth().aspectRatio(rendered.width.toFloat() / rendered.height)
                        .pointerInput(selected, textTab, pending, cap != null, ready) {
                            if (textTab && cap != null && !pending && ready) detectTapGestures { point ->
                                updateCaption { it.copy(x = point.x / size.width, y = point.y / size.height) }
                            }
                        },
                    contentScale = ContentScale.FillBounds)
                if (ready) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { step(false) }, enabled = !pending && project?.canUndo == true) { Text("Cofnij") }
                    TextButton(onClick = { step(true) }, enabled = !pending && project?.canRedo == true) { Text("Ponów") }
                    val current = project
                    if (current != null) Text("Wersja ${current.cursor + 1}/${current.history.size}", modifier = Modifier.padding(vertical = 14.dp),
                        style = MaterialTheme.typography.bodySmall)
                }
                previewFailure?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = textTab, onClick = { textTab = true }, label = { Text("Napisy") })
                    FilterChip(selected = !textTab, onClick = { textTab = false }, label = { Text("Obraz") })
                }
                if (textTab) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        spec.captions.forEachIndexed { index, _ ->
                            FilterChip(selected = selected == index, onClick = { checkpoint(); selected = index },
                                label = { Text("Napis " + (index + 1)) })
                        }
                        if (spec.captions.size < 5) TextButton(onClick = {
                            selected = spec.captions.size
                            updateSpec(spec.copy(captions = spec.captions + ImageCaption(y = if (selected == 0) .86f else .14f + ((selected - 1) * .17f))))
                        }, enabled = !pending) { Text("Dodaj napis") }
                    }
                    if (cap != null) {
                        OutlinedTextField(cap.text, { value -> updateCaption("text") { it.copy(text = value.take(240)) } },
                            label = { Text("Dokładna treść napisu") }, minLines = 2, maxLines = 5,
                            modifier = Modifier.fillMaxWidth(), enabled = !pending)
                        Text("Dotknij podglądu, żeby przesunąć zaznaczony napis.", style = MaterialTheme.typography.bodySmall)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            listOf("Góra" to .14f, "Środek" to .5f, "Dół" to .86f).forEach { (label, y) ->
                                TextButton(onClick = { updateCaption { it.copy(x = .5f, y = y) } }, enabled = !pending) { Text(label) }
                            }
                        }
                        EditSlider("Rozmiar napisu", cap.size, .035f.. .20f, !pending, ::checkpoint) { size -> updateCaption("size") { it.copy(size = size) } }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            CaptionColor.entries.forEach { color -> FilterChip(
                                selected = color == cap.color, onClick = { updateCaption { it.copy(color = color) } },
                                label = { Text(color.label) }, enabled = !pending
                            ) }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            CaptionFont.entries.forEach { font -> FilterChip(
                                selected = cap.font == font, onClick = { updateCaption { it.copy(font = font) } },
                                label = { Text(font.label) }, enabled = !pending
                            ) }
                        }
                        FlowRow {
                            TextButton(onClick = { moveLayer(1) }, enabled = !pending && selected < spec.captions.lastIndex) { Text("Wyżej ↑") }
                            TextButton(onClick = { moveLayer(-1) }, enabled = !pending && selected > 0) { Text("Niżej ↓") }
                        }
                        FlowRow {
                            TextButton(onClick = { updateCaption { it.copy(background = !it.background) } }, enabled = !pending) {
                                Text(if (cap.background) "Wyłącz tło napisu" else "Włącz tło napisu")
                            }
                            TextButton(onClick = {
                                updateSpec(spec.copy(captions = spec.captions.filterIndexed { index, _ -> index != selected }))
                                selected = selected.coerceAtMost((spec.captions.size - 1).coerceAtLeast(0))
                            }, enabled = !pending) { Text("Usuń napis") }
                        }
                    }
                } else {
                    Text("Format eksportu", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        ImageFormat.entries.forEach { format ->
                            FilterChip(selected = spec.format == format, onClick = { updateSpec(spec.copy(format = format)) },
                                label = { Text(format.label) }, enabled = !pending)
                        }
                    }
                    val image = original
                    if (image != null) {
                        val output = ImageGeometry.calculate(image.width, image.height, spec)
                        Text("${output.width} × ${output.height} px · napisy są rysowane po zmianie rozmiaru",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    FlowRow {
                        TextButton(onClick = { updateSpec(spec.copy(turns = (spec.turns + 1) % 4)) }, enabled = !pending) { Text("Obróć 90°") }
                        TextButton(onClick = { updateSpec(spec.copy(mirror = !spec.mirror)) }, enabled = !pending) { Text("Odbij w poziomie") }
                    }
                    EditSlider("Kadrowanie", spec.zoom, 1f..3f, !pending, ::checkpoint) { updateSpec(project!!.spec.copy(zoom = it), "zoom") }
                    if (spec.zoom > 1f || spec.format != ImageFormat.ORIGINAL) {
                        EditSlider("Kadr: lewo / prawo", spec.panX, 0f..1f, !pending, ::checkpoint) { updateSpec(project!!.spec.copy(panX = it), "panX") }
                        EditSlider("Kadr: góra / dół", spec.panY, 0f..1f, !pending, ::checkpoint) { updateSpec(project!!.spec.copy(panY = it), "panY") }
                    }
                    EditSlider("Jasność", spec.brightness, -.4f.. .4f, !pending, ::checkpoint) { updateSpec(project!!.spec.copy(brightness = it), "brightness") }
                    EditSlider("Kontrast", spec.contrast, .50f..1.65f, !pending, ::checkpoint) { updateSpec(project!!.spec.copy(contrast = it), "contrast") }
                    EditSlider("Nasycenie", spec.saturation, 0f..2f, !pending, ::checkpoint) { updateSpec(project!!.spec.copy(saturation = it), "saturation") }
                    TextButton(onClick = {
                        updateSpec(ImageEdit(captions = spec.captions, format = spec.format))
                    }, enabled = !pending) { Text("Przywróć ustawienia obrazu") }
                }
                }
                failure?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (pending) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(onClick = {
                pending = true
                failure = null
                scope.launch {
                    try { ui.saveImageProject(name, checkNotNull(project)); close() }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { failure = e.message ?: "Nie udało się zapisać obrazu." }
                    finally { pending = false }
                }
            }, enabled = ready && !pending && previewFailure == null) { Text("Zapisz jako PNG") }
        },
        dismissButton = { TextButton(onClick = close, enabled = !pending) { Text("Anuluj") } }
    )
}

@Composable
private fun EditSlider(title: String, value: Float, range: ClosedFloatingPointRange<Float>, enabled: Boolean, finished: () -> Unit, change: (Float) -> Unit) {
    Column {
        Text(title, style = MaterialTheme.typography.labelMedium)
        Slider(value = value, onValueChange = change, onValueChangeFinished = finished, valueRange = range, enabled = enabled)
    }
}
