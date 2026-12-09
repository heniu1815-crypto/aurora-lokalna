package dev.nanochat

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.util.UUID

internal data class WorkflowRecipe(val id: String, val name: String, val input: WorkflowInput, val filter: WorkflowFilter, val output: WorkflowOutput)

internal class ProWorkflowStore(context: Context) {
    private val context = context.applicationContext
    private val store = AtomicFile(File(File(this.context.filesDir, "pro_features").apply { mkdirs() }, "workflows.json"))
    fun list(): List<WorkflowRecipe> = synchronized(lock) {
        val bytes = try { store.readFully() } catch (_: FileNotFoundException) {
            return@synchronized listOf(WorkflowRecipe("sample", "Skan → najważniejsze punkty → PDF", WorkflowInput.DOCUMENT, WorkflowFilter.BULLETS, WorkflowOutput.PDF))
        }
        require(bytes.size <= 150_000) { "Plik przepływów jest zbyt duży." }
        val array = JSONArray(bytes.decodeToString())
        require(array.length() <= 60)
        (0 until array.length()).map {
            val item = array.getJSONObject(it)
            WorkflowRecipe(item.getString("id"), item.getString("name").take(100), WorkflowInput.valueOf(item.getString("input")),
                WorkflowFilter.valueOf(item.getString("filter")), WorkflowOutput.valueOf(item.getString("output")))
        }
    }

    private fun save(all: List<WorkflowRecipe>) {
        require(all.size <= 60) { "Możesz zapisać maksymalnie 60 przepływów." }
        val array = JSONArray()
        all.forEach { recipe -> array.put(JSONObject().put("id", recipe.id).put("name", recipe.name)
            .put("input", recipe.input.name).put("filter", recipe.filter.name).put("output", recipe.output.name)) }
        val stream = store.startWrite()
        try {
            stream.write(array.toString().encodeToByteArray()); store.finishWrite(stream)
        } catch (e: Exception) { store.failWrite(stream); throw e }
    }

    fun upsert(existing: String?, name: String, input: WorkflowInput, filter: WorkflowFilter, output: WorkflowOutput): WorkflowRecipe = synchronized(lock) {
        val label = name.trim()
        require(label.length in 1..100) { "Podaj nazwę przepływu (maks. 100 znaków)." }
        val all = list()
        val next = WorkflowRecipe(existing ?: UUID.randomUUID().toString(), label, input, filter, output)
        save(all.filterNot { it.id == next.id } + next)
        next
    }

    fun remove(id: String) = synchronized(lock) { save(list().filterNot { it.id == id }) }
    companion object { private val lock = Any() }
}

@Composable
fun ProWorkflowPanel(onDismiss: () -> Unit, onFileSaved: ((String) -> Unit)? = null, workspace: Workspace? = null) {
    val context = LocalContext.current
    val store = remember(context) { ProWorkflowStore(context) }
    val space = remember(context, workspace) { workspace ?: Workspace(File(context.filesDir, "workspace")) }
    val scope = rememberCoroutineScope()
    var recipes by remember { mutableStateOf(emptyList<WorkflowRecipe>()) }
    var selected by remember { mutableStateOf<String?>(null) }
    var name by remember { mutableStateOf("") }
    var input by remember { mutableStateOf(WorkflowInput.DOCUMENT) }
    var filter by remember { mutableStateOf(WorkflowFilter.BULLETS) }
    var output by remember { mutableStateOf(WorkflowOutput.PDF) }
    var pasted by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var result by remember { mutableStateOf("") }
    var canRemove by remember { mutableStateOf(false) }
    fun refresh() { recipes = runCatching { store.list() }.getOrElse { status = "Nie można odczytać zapisanych przepływów."; emptyList() } }
    fun select(recipe: WorkflowRecipe?) {
        selected = recipe?.id; name = recipe?.name ?: ""; input = recipe?.input ?: WorkflowInput.DOCUMENT
        filter = recipe?.filter ?: WorkflowFilter.BULLETS; output = recipe?.output ?: WorkflowOutput.PDF
        result = ""; status = ""
    }
    fun run(uri: Uri?) {
        if (busy) return
        val label = name.trim()
        if (label.isBlank()) { status = "Najpierw nazwij przepływ."; return }
        val currentInput = input
        val currentFilter = filter
        val currentFormat = output.format
        val text = pasted
        scope.launch {
            busy = true; status = "Przetwarzanie lokalne…"; result = ""
            try {
                val (body, artifact) = withContext(Dispatchers.IO) {
                    val document = if (currentInput == WorkflowInput.DOCUMENT) ProDocuments(context).extract(checkNotNull(uri)) else null
                    val content = if (document == null) text else {
                        require(document.pages.any { page -> page.lines.any { it.text.isNotBlank() } }) { "Nie znaleziono tekstu w pliku." }
                        document.copy(limitation = null).plainText()
                    }
                    require(content.isNotBlank()) { "Nie znaleziono tekstu w materiale źródłowym." }
                    require(content.toByteArray().size <= MAX_DOCUMENT_BYTES) { "Wejście przekracza limit 128 KiB tekstu." }
                    val processed = WorkflowText.filter(content, currentFilter).ifBlank { "Brak tekstu po przetworzeniu." }
                    val body = buildString {
                        append("# ").append(label).append('\n')
                        document?.let { doc ->
                            append("\nŹródło: ").append(doc.name).append('\n')
                            doc.limitation?.let { append("Zakres: ").append(it).append('\n') }
                            if (doc.pages.any { page -> page.lines.any { it.uncertain.isNotEmpty() } })
                                append("OCR zgłosił niepewne słowa. Przed użyciem sprawdź tekst w panelu Dokumenty.\n")
                        }
                        append('\n').append(processed)
                    }
                    val artifact = currentFormat?.let { format ->
                        val file = "przeplyw-${System.currentTimeMillis()}-${UUID.randomUUID().toString().take(6)}.${format.ext}"
                        space.render(file, format, body)
                        file
                    }
                    body to artifact
                }
                result = body
                status = if (artifact == null) "Przepływ zakończony." else "Plik zapisany: $artifact"
                artifact?.let { onFileSaved?.invoke(it) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { status = "Nie udało się uruchomić przepływu: ${e.message ?: "błąd przetwarzania"}." }
            finally { busy = false }
        }
    }
    val choose = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { run(it) } }
    LaunchedEffect(store) { refresh(); select(recipes.firstOrNull()) }
    Dialog(onDismissRequest = { if (!busy) onDismiss() }) {
        Surface(shape = MaterialTheme.shapes.extraLarge) {
            LazyColumn(Modifier.fillMaxWidth().fillMaxHeight(.90f), contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                item {
                    Text("Przepływy pracy", style = MaterialTheme.typography.titleLarge)
                    Text("Ułóż lokalny przepis: źródło → przetworzenie → wynik. Nie trzeba pisać kodu.")
                    TextButton(onClick = { select(null) }, enabled = !busy) { Text("＋ Nowy przepływ") }
                }
                items(recipes, key = { it.id }) { recipe ->
                    TextButton(onClick = { select(recipe) }, enabled = !busy && selected != recipe.id) { Text(recipe.name) }
                }
                item {
                    HorizontalDivider()
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(name, { name = it.take(100) }, label = { Text("Nazwa") }, enabled = !busy, modifier = Modifier.fillMaxWidth())
                    WorkflowSelector("1. Źródło", input, WorkflowInput.entries, { it.label }, !busy) { input = it }
                    WorkflowSelector("2. Co zrobić", filter, WorkflowFilter.entries, { it.label }, !busy) { filter = it }
                    WorkflowSelector("3. Wynik", output, WorkflowOutput.entries, { it.label }, !busy) { output = it }
                    if (filter != WorkflowFilter.ALL) Text("Wyciąg zachowuje oryginalne zdania. Nie dopisuje nowych treści.", style = MaterialTheme.typography.bodySmall)
                    if (input == WorkflowInput.PASTE) OutlinedTextField(pasted, { pasted = it.take(MAX_DOCUMENT_BYTES) },
                        label = { Text("Tekst źródłowy") }, maxLines = 6, enabled = !busy, modifier = Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = {
                            runCatching { store.upsert(selected, name, input, filter, output) }.onSuccess { recipe ->
                                selected = recipe.id; refresh(); status = "Zapisano przepis."
                            }.onFailure { status = it.message ?: "Błąd zapisu przepisu." }
                        }, enabled = name.isNotBlank() && !busy) { Text("Zapisz przepis") }
                        TextButton(onClick = { canRemove = true }, enabled = selected != null && !busy) { Text("Usuń") }
                    }
                    Button(onClick = {
                        if (input == WorkflowInput.DOCUMENT) choose.launch(arrayOf("application/pdf", "image/*", "text/*", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
                        else run(null)
                    }, enabled = !busy && name.isNotBlank() && (input == WorkflowInput.DOCUMENT || pasted.isNotBlank())) {
                        Text(if (input == WorkflowInput.DOCUMENT) "Wybierz plik i uruchom" else "Uruchom")
                    }
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (status.isNotBlank()) Text(status)
                }
                if (result.isNotBlank()) item {
                    Text("Podgląd wyniku", style = MaterialTheme.typography.titleMedium)
                    SelectionContainer { Text(result.take(6000) + if (result.length > 6000) "\n[skrócony podgląd]" else "") }
                }
                item { TextButton(onClick = onDismiss, enabled = !busy) { Text("Zamknij") } }
            }
        }
    }
    if (canRemove) AlertDialog(onDismissRequest = { canRemove = false }, title = { Text("Usunąć przepis?") },
        text = { Text("Usunięcie nie kasuje plików utworzonych przez ten przepis.") },
        confirmButton = { TextButton(onClick = {
            selected?.let { id ->
                runCatching { store.remove(id) }.onSuccess { refresh(); select(null) }
                    .onFailure { status = "Nie udało się usunąć przepływu." }
            }
            canRemove = false
        }) { Text("Usuń") } }, dismissButton = { TextButton(onClick = { canRemove = false }) { Text("Anuluj") } })
}

@Composable
private fun <T> WorkflowSelector(title: String, selected: T, options: List<T>, label: (T) -> String, enabled: Boolean, change: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column {
        Text(title, style = MaterialTheme.typography.labelMedium)
        Box {
            OutlinedButton(onClick = { open = true }, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text(label(selected) + " ▾") }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                options.forEach { option ->
                    DropdownMenuItem(text = { Text(label(option)) }, onClick = { change(option); open = false })
                }
            }
        }
    }
}
