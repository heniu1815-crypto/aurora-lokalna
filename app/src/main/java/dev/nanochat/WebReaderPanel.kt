package dev.nanochat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class ReadFailure(val address: String, val reason: String)
private const val HTML_MAX_BYTES = 2 * 1024 * 1024

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WebReaderPanel(
    workspace: Workspace?,
    onFileSaved: (String) -> Unit,
    onDismiss: () -> Unit,
    initialUrl: String = "",
) {
    var urls by rememberSaveable(initialUrl) { mutableStateOf(WebReaderRules.seeds(initialUrl)) }
    var phrase by rememberSaveable(initialUrl) { mutableStateOf("") }
    var loadedUrls by remember(initialUrl) { mutableStateOf<List<String>>(emptyList()) }
    var articles by remember(initialUrl) { mutableStateOf<List<ReaderArticle>>(emptyList()) }
    var failures by remember(initialUrl) { mutableStateOf<List<ReadFailure>>(emptyList()) }
    var status by remember(initialUrl) { mutableStateOf<String?>(null) }
    var problem by remember(initialUrl) { mutableStateOf<String?>(null) }
    var request by remember(initialUrl) { mutableStateOf<Job?>(null) }
    var exporting by remember(initialUrl) { mutableStateOf(false) }
    var expanded by remember(initialUrl) { mutableStateOf<String?>(null) }
    var invoked by remember(initialUrl) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val current = urls.map(String::trim).filter(String::isNotBlank).distinct()
    val resultsCurrent = loadedUrls == current
    val compared = remember(articles, phrase) { WebReaderRules.compare(articles, phrase) }

    fun fetch() {
        val raw = current
        if (raw.isEmpty() || request != null || exporting) return
        val valid = try { raw.map(WebReaderRules::url).distinct() } catch (e: IllegalArgumentException) {
            problem = e.message ?: "Sprawdź adresy HTTPS."
            return
        }
        expanded = null
        articles = emptyList()
        failures = emptyList()
        problem = null
        loadedUrls = raw
        invoked = true
        request = scope.launch {
            val partial = mutableListOf<ReaderArticle>()
            val errors = mutableListOf<ReadFailure>()
            try {
                for ((i, address) in valid.withIndex()) {
                    status = "Pobieranie źródła ${i + 1}/${valid.size}…"
                    try {
                        val response = PublicWeb.get(address, "text/html, application/xhtml+xml;q=0.9, text/plain;q=0.8",
                            maxBytes = HTML_MAX_BYTES)
                        val article = withContext(Dispatchers.Default) {
                            WebReaderRules.extract(response.url, response.contentType, response.text())
                        }
                        if (partial.none { it.url == article.url }) partial += article
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) {
                        errors += ReadFailure(address, e.message?.lineSequence()?.firstOrNull()?.take(200)
                            ?: "Nie udało się otworzyć publicznej treści.")
                    }
                    articles = partial.toList()
                    failures = errors.toList()
                }
                status = if (partial.isEmpty()) "Nie odczytano żadnego źródła." else
                    "Odczytane źródła: ${partial.size}. Porównanie odbywa się na telefonie."
            } catch (_: CancellationException) {
                status = "Pobieranie przerwano. Już odczytane źródła pozostają dostępne."
            } finally { request = null }
        }
    }

    fun save(format: ExportFormat) {
        val target = workspace ?: return
        val comparison = compared
        if (!resultsCurrent || exporting || request != null || comparison.matches.isEmpty()) return
        exporting = true
        problem = null
        scope.launch {
            try {
                val name = "Aurora-zrodla-" + java.util.UUID.randomUUID().toString().take(12) + "." + format.ext
                val notes = buildString {
                    append(comparison.notes(format == ExportFormat.MD))
                    if (failures.isNotEmpty()) {
                        appendLine()
                        appendLine("Nie odczytano:")
                        for (failure in failures) {
                            appendLine(if (format == ExportFormat.MD) "<${failure.address}>" else failure.address)
                        }
                    }
                }
                withContext(Dispatchers.IO) { target.render(name, format, notes) }
                onFileSaved(name)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { problem = e.message ?: "Nie udało się zapisać porównania." }
            finally { exporting = false }
        }
    }

    AlertDialog(
        onDismissRequest = {
            if (request != null) request?.cancel()
            else if (!exporting) onDismiss()
        },
        title = { Text("Czytnik stron · Porównaj źródła") },
        text = {
            Column(
                Modifier.heightIn(max = 510.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Wklej maksymalnie trzy publiczne adresy HTTPS. Czytnik pobiera wyłącznie tekst i HTML, bez uruchamiania skryptów.",
                    style = MaterialTheme.typography.bodySmall)
                for ((i, url) in urls.withIndex()) OutlinedTextField(
                    value = url,
                    onValueChange = { value -> urls = ArrayList(urls).apply { this[i] = value.take(2048) }; problem = null },
                    label = { Text("Adres HTTPS ${i + 1}") },
                    enabled = request == null && !exporting,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = phrase,
                    onValueChange = { phrase = it.take(200) },
                    label = { Text("Fraza do porównania (na telefonie)") },
                    placeholder = { Text("np. średnie spalanie") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(onClick = ::fetch, enabled = current.isNotEmpty() && request == null && !exporting) { Text("Pobierz artykuły") }
                if (request != null || exporting) LinearProgressIndicator(Modifier.fillMaxWidth())
                problem?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                if (invoked && !resultsCurrent) Text("Adresy się zmieniły. Pobierz artykuły ponownie, żeby porównać aktualną listę.",
                    color = MaterialTheme.colorScheme.secondary, style = MaterialTheme.typography.bodySmall)
                for (failure in failures) {
                    Text("Nie odczytano: ${failure.address}", style = MaterialTheme.typography.labelMedium)
                    Text(failure.reason, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                for (item in compared.matches) {
                    HorizontalDivider()
                    Text(item.article.title, style = MaterialTheme.typography.titleSmall)
                    SelectionContainer { Text(item.article.url, style = MaterialTheme.typography.bodySmall) }
                    if (item.snippets.isEmpty()) Text("Brak fragmentu pasującego do frazy.", style = MaterialTheme.typography.bodySmall)
                    for (snippet in item.snippets) SelectionContainer { Text("„$snippet”", style = MaterialTheme.typography.bodyMedium) }
                    if (item.article.clipped) Text("Pokazano początek dostępnego tekstu.", style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { expanded = if (expanded == item.article.url) null else item.article.url }) {
                        Text(if (expanded == item.article.url) "Zwiń tekst" else "Pokaż tekst źródła")
                    }
                    if (expanded == item.article.url) SelectionContainer {
                        Text(item.article.text.take(8500) + if (item.article.text.length > 8500) "\n\n[Dalszy tekst pominięto w podglądzie.]" else "",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (compared.differences.isNotEmpty()) {
                    HorizontalDivider()
                    Text("Różne liczby w podobnych fragmentach", style = MaterialTheme.typography.titleSmall)
                    compared.differences.forEach { Text("${it.first} / ${it.second}", style = MaterialTheme.typography.bodyMedium) }
                    Text("To sygnał do sprawdzenia daty, jednostki i kontekstu, nie dowód sprzeczności.", style = MaterialTheme.typography.bodySmall)
                }
                if (articles.isNotEmpty() && workspace != null) FlowRow {
                    TextButton(onClick = { save(ExportFormat.MD) }, enabled = resultsCurrent && request == null && !exporting) { Text("Zapisz MD") }
                    TextButton(onClick = { save(ExportFormat.PDF) }, enabled = resultsCurrent && request == null && !exporting) { Text("Zapisz PDF") }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { if (request == null) onDismiss() else request?.cancel() }, enabled = !exporting) {
                Text(if (request == null) "Zamknij" else "Przerwij")
            }
        },
    )
}
