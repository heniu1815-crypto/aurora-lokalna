package dev.nanochat

import android.content.ClipData
import android.content.ClipboardManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

private enum class ProDocumentMode(val title: String, val hint: String) {
    Scan("OCR", "Odczytaj tekst z polskiego skanu, PDF, zdjęcia lub dokumentu. Możesz poprawić wynik i zapisać go jako plik."),
    Folder("Folder", "Wybierz folder Androida i zbuduj lokalny indeks. Wyniki zawierają nazwę źródła, stronę lub wiersz oraz cytat."),
    Compare("Porównaj", "Wskaż starszy plik A i nowszy plik B, żeby sprawdzić, które wiersze zniknęły i które doszły."),
    Table("Skan → Excel", "Odtwórz układ kolumn ze zdjęcia lub PDF. Sprawdź rozpoznane liczby i separatory przed zapisaniem Excela."),
    Batch("Zestawienie", "Wskaż do 20 plików. Powstanie jeden dokument z cytatami, nazwami, numerami stron i informacją o pominięciach."),
}

@Composable
internal fun ProDocumentsPanel(
    onClose: () -> Unit,
    initialUri: Uri? = null,
    onUseText: ((String) -> Unit)? = null,
    onFileSaved: ((String) -> Unit)? = null,
    workspace: Workspace? = null,
    initialUris: List<Uri> = emptyList(),
    projectId: String = ProjectStore.DEFAULT,
    startInFolder: Boolean = false,
) {
    val context = LocalContext.current
    val service = remember(context, projectId) { ProDocuments(context, projectId) }
    val output = remember(context, workspace) { workspace ?: Workspace(File(context.filesDir, "workspace")) }
    val startUris = remember(initialUri, initialUris) { (listOfNotNull(initialUri) + initialUris).distinct().take(20) }
    var mode by remember(startUris,startInFolder) { mutableStateOf(
        if (startInFolder) ProDocumentMode.Folder else if (startUris.size > 1) ProDocumentMode.Batch else ProDocumentMode.Scan
    ) }
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    var progress by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf("") }
    var review by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var first by remember(startUris) { mutableStateOf(startUris.firstOrNull()) }
    var second by remember(startUris) { mutableStateOf(startUris.getOrNull(1)) }
    var picked by remember(startUris) { mutableStateOf(startUris) }
    var folder by remember(service) { mutableStateOf(service.folder()) }
    var forget by remember { mutableStateOf(false) }
    var showReview by remember { mutableStateOf(false) }
    var firstName by remember { mutableStateOf("") }
    var secondName by remember { mutableStateOf("") }
    val busy = progress != null
    val types = remember { arrayOf("image/*", "application/pdf", "text/*",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "application/octet-stream") }

    fun clearResult() {
        notice = null; failure = null; result = ""; review = ""; showReview = false
    }

    fun perform(label: String, task: suspend () -> Unit) {
        if (progress != null) return
        failure = null; notice = null; progress = label
        job = scope.launch {
            try { task() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { failure = e.message?.take(280) ?: "Nie udało się wykonać operacji." }
            finally { progress = null; job = null }
        }
    }

    LaunchedEffect(first) {
        firstName = first?.let { withContext(Dispatchers.IO) { service.displayName(it) } }.orEmpty()
    }
    LaunchedEffect(second) {
        secondName = second?.let { withContext(Dispatchers.IO) { service.displayName(it) } }.orEmpty()
    }

    val chooseA = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { first = uri; clearResult() }
    }
    val chooseB = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { second = uri; clearResult() }
    }
    val chooseMany = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) { picked = uris.distinct(); clearResult() }
    }
    val chooseFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) perform("Zapisuję dostęp do folderu…") {
            result = ""
            folder = withContext(Dispatchers.IO) { service.selectFolder(uri); service.folder() }
            notice = "Folder gotowy. Użyj przycisku „Indeksuj”."
        }
    }

    fun process() {
        val capturedMode = mode
        val a = first
        val b = second
        val selected = picked.toList()
        val terms = query.trim()
        clearResult()
        perform(when (capturedMode) {
            ProDocumentMode.Scan, ProDocumentMode.Table -> "Odczytuję lokalnie…"
            ProDocumentMode.Folder -> "Szukam w indeksie…"
            ProDocumentMode.Compare -> "Odczytuję i porównuję…"
            ProDocumentMode.Batch -> "Przygotowuję zestawienie…"
        }) {
            when (capturedMode) {
                ProDocumentMode.Scan, ProDocumentMode.Table -> {
                    val uri = requireNotNull(a)
                    val doc = if (capturedMode == ProDocumentMode.Table) service.extractTable(uri) else service.extract(uri)
                    result = if (capturedMode == ProDocumentMode.Table) doc.tableCsv() else doc.copy(limitation = null).plainText()
                    val low = doc.pages.flatMap { page -> page.lines.mapIndexedNotNull { i, line ->
                        if (line.uncertain.isEmpty()) null else
                            "${page.number?.let { "S. $it, " }.orEmpty()}wiersz ${i+1}: ${line.uncertain.joinToString(", ")}"
                    } }
                    review = low.take(90).joinToString("\n") + if (low.size > 90) "\nLista skrócona." else ""
                    notice = listOfNotNull("Źródło: ${doc.name}.", doc.limitation,
                        if (doc.pages.any { it.words.isNotEmpty() } && low.isEmpty()) "OCR nie wskazał słów o niskiej pewności. Sprawdź tekst z oryginałem." else null)
                        .joinToString(" ")
                }
                ProDocumentMode.Folder -> result = service.searchSaved(terms)
                ProDocumentMode.Compare -> result = service.compare(requireNotNull(a), requireNotNull(b))
                ProDocumentMode.Batch -> result = service.batch(selected) { i, size ->
                    withContext(Dispatchers.Main) { progress = "Odczytuję plik $i/$size…" }
                }
            }
        }
    }
    fun save(format: ExportFormat) {
        val content = result
        val source = when (mode) {
            ProDocumentMode.Scan -> "ocr"
            ProDocumentMode.Table -> "tabela"
            ProDocumentMode.Batch -> "zestawienie"
            ProDocumentMode.Compare -> "porownanie"
            ProDocumentMode.Folder -> "cytaty"
        }
        perform("Tworzę plik…") {
            val file = withContext(Dispatchers.IO) {
                val timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS"))
                val name = "$source-$timestamp.${format.ext}"
                output.render(name, format, content)
                name
            }
            notice = "Zapisano w Plikach: $file."
            onFileSaved?.invoke(file)
        }
    }

    Dialog(onDismissRequest = { if (!busy) onClose() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().safeDrawingPadding(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().padding(16.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Dokumenty", style = MaterialTheme.typography.headlineSmall)
                    TextButton(onClick = onClose, enabled = !busy) { Text("Zamknij") }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ProDocumentMode.entries.forEach { option ->
                        FilterChip(selected = mode == option, onClick = {
                            if (mode != option) { mode = option; clearResult() }
                        }, label = { Text(option.title) }, enabled = !busy)
                    }
                }
                val scroll = rememberScrollState()
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(mode.hint, style = MaterialTheme.typography.bodyMedium)
                    when (mode) {
                        ProDocumentMode.Scan, ProDocumentMode.Table -> {
                            if (first != null) Text(firstName.ifBlank { "Wybrany plik" }, style = MaterialTheme.typography.labelLarge)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { chooseA.launch(types) }, enabled = !busy) { Text("Wybierz plik") }
                                Button(onClick = { process() }, enabled = !busy && first != null) { Text("Odczytaj") }
                            }
                        }
                        ProDocumentMode.Folder -> {
                            Text(folder?.let { "Wybrany folder: ${it.name}" } ?: "Nie wybrano folderu.")
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                OutlinedButton(onClick = { chooseFolder.launch(folder?.uri) }, enabled = !busy) { Text("Wybierz folder") }
                                TextButton(onClick = {
                                    perform("Buduję indeks…") {
                                        notice = service.rebuildIndex { i, size ->
                                            withContext(Dispatchers.Main) { progress = "Indeksuję plik $i/$size…" }
                                        }
                                    }
                                }, enabled = !busy && folder != null) { Text("Indeksuj") }
                                TextButton(onClick = { forget = true }, enabled = !busy && folder != null) { Text("Odłącz") }
                            }
                            OutlinedTextField(query, { query = it.take(180) }, label = { Text("Czego szukasz?") },
                                singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
                            Button(onClick = { process() }, enabled = !busy && folder != null && query.trim().length >= 2) { Text("Szukaj") }
                            Text("Po zmianach w folderze zbuduj indeks ponownie. Aurora czyta tylko wybrany folder i maksymalnie 80 plików.",
                                style = MaterialTheme.typography.labelSmall)
                        }
                        ProDocumentMode.Compare -> {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { chooseA.launch(types) }, enabled = !busy) { Text("Wybierz A") }
                                OutlinedButton(onClick = { chooseB.launch(types) }, enabled = !busy) { Text("Wybierz B") }
                            }
                            Text("A: ${firstName.ifBlank { "—" }}\nB: ${secondName.ifBlank { "—" }}")
                            Button(onClick = { process() }, enabled = !busy && first != null && second != null && first != second) {
                                Text("Pokaż różnice")
                            }
                        }
                        ProDocumentMode.Batch -> {
                            Text("Wybrane pliki: ${picked.size.coerceAtMost(20)}.")
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { chooseMany.launch(types) }, enabled = !busy) { Text("Wybierz pliki") }
                                Button(onClick = { process() }, enabled = !busy && picked.isNotEmpty()) { Text("Opracuj") }
                            }
                        }
                    }
                    progress?.let { label ->
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                            Text(label)
                            TextButton(onClick = { job?.cancel() }) { Text("Przerwij") }
                        }
                    }
                    failure?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    notice?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    if (result.isNotBlank()) {
                        HorizontalDivider()
                        if (mode == ProDocumentMode.Table || mode == ProDocumentMode.Scan) {
                            if (mode == ProDocumentMode.Table) {
                                ProTablePreview(result)
                                Text("Komórki są oddzielone średnikami, a wiersze nową linią. Jeśli komórka zawiera średnik lub cudzysłów, zachowaj otaczające ją cudzysłowy.",
                                    style = MaterialTheme.typography.labelMedium)
                            }
                            OutlinedTextField(result, { result = it.take(PRO_DOC_MAX_TEXT) }, modifier = Modifier.fillMaxWidth(),
                                label = { Text(if (mode == ProDocumentMode.Table) "Sprawdź i popraw tabelę" else "Sprawdź i popraw tekst") },
                                minLines = 4, maxLines = 15, enabled = !busy)
                            if (review.isNotBlank()) {
                                TextButton(onClick = { showReview = !showReview }) {
                                    Text(if (showReview) "Ukryj miejsca do sprawdzenia" else "Sprawdź odczyt (${review.lineSequence().count()} wierszy)")
                                }
                                if (showReview) SelectionContainer { Text(review, color = MaterialTheme.colorScheme.error) }
                            }
                        } else SelectionContainer { Text(result) }
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            if (mode == ProDocumentMode.Table) {
                                Button(onClick = { save(ExportFormat.XLSX) }, enabled = !busy) { Text("Zapisz XLSX") }
                                TextButton(onClick = { save(ExportFormat.CSV) }, enabled = !busy) { Text("Zapisz CSV") }
                            } else {
                                TextButton(onClick = { save(ExportFormat.PDF) }, enabled = !busy) { Text("Zapisz PDF") }
                                TextButton(onClick = { save(ExportFormat.DOCX) }, enabled = !busy) { Text("Zapisz Word") }
                                TextButton(onClick = { save(ExportFormat.TXT) }, enabled = !busy) { Text("Zapisz TXT") }
                            }
                            TextButton(onClick = {
                                context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Aurora · Dokumenty", result))
                                notice = "Skopiowano."
                            }, enabled = !busy) { Text("Kopiuj") }
                            if (onUseText != null) TextButton(onClick = { onUseText(result) }, enabled = !busy) { Text("Wstaw do czatu") }
                        }
                    }
                }
            }
        }
    }
    if (forget) AlertDialog(
        onDismissRequest = { forget = false },
        title = { Text("Odłączyć wybrany folder?") },
        text = { Text("Aurora usunie swój indeks i dostęp tego projektu. Pliki w folderze pozostaną bez zmian.") },
        confirmButton = { TextButton(onClick = {
            forget = false
            perform("Odłączam folder…") {
                withContext(Dispatchers.IO) { service.forgetFolder() }
                folder = null; result = ""; notice = "Odłączono folder."
            }
        }) { Text("Odłącz") } },
        dismissButton = { TextButton(onClick = { forget = false }) { Text("Anuluj") } },
    )
}

@Composable
private fun ProTablePreview(csv: String) {
    var rows by remember { mutableStateOf<List<List<String>>>(emptyList()) }
    LaunchedEffect(csv) {
        kotlinx.coroutines.delay(240)
        rows = withContext(Dispatchers.Default) { runCatching { OfficeFiles.rows(csv) }.getOrDefault(emptyList()) }
    }
    if (rows.isEmpty()) return
    val capped = rows.size > 6 || (rows.firstOrNull()?.size ?: 0) > 8
    Text(if (capped) "Podgląd pierwszych komórek" else "Podgląd komórek",
        style = MaterialTheme.typography.labelMedium)
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.small) {
        Column(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 3.dp)) {
            rows.take(6).forEachIndexed { index, row ->
                Row {
                    row.take(8).forEach { cell ->
                        Text(cell.ifBlank { "·" }.take(90), modifier = Modifier.width(112.dp).padding(horizontal = 8.dp, vertical = 5.dp),
                            maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            style = if (index == 0) MaterialTheme.typography.labelLarge else MaterialTheme.typography.bodySmall)
                    }
                }
                if (index != minOf(rows.size, 6) - 1) HorizontalDivider()
            }
        }
    }
}
