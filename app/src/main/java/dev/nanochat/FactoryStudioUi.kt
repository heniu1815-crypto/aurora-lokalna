package dev.nanochat

import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun FactoryChatAction(ui: ChatUi, tool: String?) {
    if (tool?.startsWith("factory:") == true) {
        FilledTonalButton(enabled = !ui.busy, onClick = { ui.openFactory(tool.substringAfter(':')) }) {
            Text(stringResource(R.string.studio_open))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FactoryOverlay(ui: ChatUi) {
    val panel = ui.factoryPanel ?: return
    if (panel.project != ui.projectId) return
    key(panel) {
        var loading by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf<String?>(null) }
        var closeQuestion by rememberSaveable { mutableStateOf(false) }
        var dirty by rememberSaveable { mutableStateOf(false) }
        val coroutine = rememberCoroutineScope()
        val doWork: (suspend () -> Unit) -> Unit = { block ->
            if (!loading) coroutine.launch {
                loading = true; error = null
                try { block() }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { error = e.message ?: "Nie udało się dokończyć operacji." }
                finally { loading = false }
            }
        }
        fun close() { if (!loading) { if (dirty) closeQuestion = true else ui.closeFactory() } }
        Dialog(onDismissRequest = ::close, properties = DialogProperties(
            dismissOnClickOutside = false, usePlatformDefaultWidth = false, decorFitsSystemWindows = true,
        )) {
            Box(Modifier.fillMaxSize().padding(10.dp), contentAlignment = Alignment.Center) {
                Surface(
                    modifier = Modifier.widthIn(max = 680.dp).fillMaxWidth().fillMaxHeight(.96f),
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surface,
                ) {
                    Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(if (panel is FactoryPanel.Studio) "Studio Artefaktów" else "Fabryka Narzędzi",
                                    style = MaterialTheme.typography.titleLarge)
                                Text("Lokalnie · ${if (panel is FactoryPanel.Studio) "projekt roboczy" else "reguły bez wykonywania kodu"}",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            TextButton(onClick = ::close, enabled = !loading) { Text(stringResource(R.string.release_close)) }
                        }
                        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            when (panel) {
                                is FactoryPanel.Library -> {
                                    if (panel.entries.isEmpty()) Text(stringResource(R.string.studio_no_tools))
                                    panel.entries.forEach { (id, name) ->
                                        OutlinedButton(onClick = { ui.openFactory(id) }, modifier = Modifier.fillMaxWidth()) { Text(name) }
                                    }
                                    HorizontalDivider()
                                    Text("Sprawdź gotowy przykład lub wpisz /fabryka i opisz własne zasady.")
                                    FilledTonalButton(onClick = {
                                        ui.closeFactory()
                                        ui.submit("/fabryka porównywarka ofert")
                                    }) { Text("Wypróbuj porównywarkę ofert") }
                                }
                                is FactoryPanel.Candidate -> {
                                    Text(panel.recipe.title, style = MaterialTheme.typography.headlineSmall)
                                    if (panel.fromTemplate) Text("Szablon zastępczy. Sprawdź, czy pokrywa Twoje polecenie.",
                                        color = MaterialTheme.colorScheme.error)
                                    panel.replaces?.let {
                                        Text("Zmiana zasad · zachowam dane oraz wygląd projektu", style = MaterialTheme.typography.titleMedium)
                                        Text("Dotąd: " + it.recipe.stepsText().joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                                        if (panel.comparison == null) Text(
                                            "Nowe zasady nie pasują do zapisanych danych. Jeśli je zapiszesz, poprzednie dane pozostaną i będzie można je poprawić.",
                                            color = MaterialTheme.colorScheme.error,
                                        ) else {
                                            Text("Na zapisanych danych: ${panel.comparison.first.rows.size} → ${panel.comparison.second.rows.size} wierszy.")
                                            Text(stringResource(R.string.studio_before), style = MaterialTheme.typography.labelLarge)
                                            FactoryTable(panel.comparison.first)
                                            Text(stringResource(R.string.studio_after), style = MaterialTheme.typography.labelLarge)
                                            FactoryTable(panel.comparison.second)
                                        }
                                    }
                                    Text("Wejście: " + panel.recipe.fields.joinToString(", ") {
                                        it.name + if (it.numeric) " (liczba)" else " (tekst)"
                                    })
                                    panel.recipe.stepsText().forEachIndexed { index, text -> Text("${index + 1}. $text") }
                                    panel.recipe.budget?.let { Text("Domyślny budżet: $it") }
                                    HorizontalDivider()
                                    Text("Próby techniczne: ${panel.checks.passed}/3", style = MaterialTheme.typography.titleMedium)
                                    Text("Sprawdzono powtarzalność, puste wejście i odrzucenie uszkodzonej tabeli. To nie jest ocena zgodności z Twoim zamiarem.",
                                        style = MaterialTheme.typography.bodySmall)
                                    Text(stringResource(R.string.studio_sample_result), style = MaterialTheme.typography.labelLarge)
                                    FactoryTable(panel.checks.table)
                                    FactoryCandidateAcceptance(panel, locked = loading || ui.busy,
                                        operation = doWork, approve = { ui.approveFactory(panel) })
                                }
                                is FactoryPanel.Studio -> FactoryEditor(ui, panel, loading || ui.busy,
                                    onDirty = { dirty = it }, operation = doWork)
                            }
                        }
                    }
                }
            }
        }
        if (closeQuestion) AlertDialog(
            onDismissRequest = { closeQuestion = false },
            title = { Text(stringResource(R.string.studio_discard_confirm)) },
            text = { Text(stringResource(R.string.studio_preserve)) },
            confirmButton = { TextButton(onClick = { closeQuestion = false; ui.closeFactory() }) { Text(stringResource(R.string.studio_discard)) } },
            dismissButton = { TextButton(onClick = { closeQuestion = false }) { Text(stringResource(R.string.studio_back_to_edit)) } },
        )
    }
}

@Composable
private fun FactoryCandidateAcceptance(
    panel: FactoryPanel.Candidate,
    locked: Boolean,
    operation: (suspend () -> Unit) -> Unit,
    approve: suspend () -> Unit,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    var sample by rememberSaveable { mutableStateOf("") }
    var expected by rememberSaveable { mutableStateOf("") }
    var verified by remember { mutableStateOf<Pair<String, String>?>(null) }
    val wantsTest = sample.isNotBlank() || expected.isNotBlank()
    val passed = verified == (sample to expected)
    TextButton(onClick = { open = !open }, enabled = !locked) {
        Text(if (open) "Zwiń własną próbę" else "Dodaj własną próbę")
    }
    if (open) {
        Text("Opcjonalnie wklej próbkę wejścia i oczekiwany wynik CSV z nagłówkiem. Dane testowe nie są częścią przepisu.",
            style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(value = sample, onValueChange = { sample = it.take(FactoryProgram.MAX_INPUT) }, enabled = !locked,
            label = { Text(stringResource(R.string.studio_test_input)) }, minLines = 2, maxLines = 6, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = expected, onValueChange = { expected = it.take(FactoryProgram.MAX_INPUT) }, enabled = !locked,
            label = { Text(stringResource(R.string.studio_expected)) }, minLines = 2, maxLines = 6, modifier = Modifier.fillMaxWidth())
        OutlinedButton(enabled = !locked && sample.isNotBlank() && expected.isNotBlank(), onClick = {
            val a = sample
            val b = expected
            operation {
                withContext(Dispatchers.Default) { FactoryProgram.checkExpected(panel.recipe, a, b) }
                verified = a to b
            }
        }) { Text(stringResource(R.string.studio_compare)) }
    }
    if (passed) Text(stringResource(R.string.studio_test_passed), color = MaterialTheme.colorScheme.primary)
    if (wantsTest && !passed) Text("Sprawdź własną próbę albo wyczyść oba pola.", style = MaterialTheme.typography.bodySmall)
    Button(enabled = !locked && (!wantsTest || passed), onClick = { operation(approve) }) {
        Text(if (panel.replaces == null) "Zatwierdź i otwórz" else "Zapisz nową wersję zasad")
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FactoryEditor(ui: ChatUi, panel: FactoryPanel.Studio, locked: Boolean,
    onDirty: (Boolean) -> Unit, operation: (suspend () -> Unit) -> Unit) {
    val doc = panel.doc
    var input by rememberSaveable { mutableStateOf(doc.input) }
    var budget by rememberSaveable { mutableStateOf(doc.budget) }
    var title by rememberSaveable { mutableStateOf(doc.layout.title) }
    var chart by rememberSaveable { mutableStateOf(doc.layout.chart) }
    var metric by rememberSaveable { mutableStateOf(doc.layout.numberColumn) }
    var tab by rememberSaveable { mutableStateOf("Wynik") }
    var sourcePicker by remember { mutableStateOf(false) }
    var revision by rememberSaveable { mutableStateOf("") }
    var askUndo by remember { mutableStateOf(false) }
    var askDelete by remember { mutableStateOf(false) }
    val layout = FactoryLayout(title.trim(), chart, metric)
    val dirty = input != doc.input || budget != doc.budget || layout != doc.layout
    LaunchedEffect(dirty) { onDirty(dirty) }
    var solved by remember { mutableStateOf<Triple<String, String, Result<FactoryProgram.Table>>?>(null) }
    LaunchedEffect(input, budget) {
        val content = input
        val parameter = budget
        delay(150)
        val evaluated = withContext(Dispatchers.Default) { runCatching { FactoryProgram.run(doc.recipe, content, parameter) } }
        solved = Triple(content, parameter, evaluated)
    }
    val result = solved?.takeIf { it.first == input && it.second == budget }?.third
    val current = result?.getOrNull()
    Text(title.ifBlank { doc.recipe.title }, style = MaterialTheme.typography.headlineSmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("Wynik", "Dane", "Wygląd i zasady").forEach { label ->
            FilterChip(selected = tab == label, onClick = { tab = label }, label = { Text(label) })
        }
    }
    if (doc.recipe.budget != null) OutlinedTextField(
        value = budget, enabled = !locked, onValueChange = { budget = it.take(24) },
        label = { Text(stringResource(R.string.studio_budget)) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
    )
    result?.exceptionOrNull()?.let { Text(it.message ?: "Nie można przeliczyć danych.", color = MaterialTheme.colorScheme.error) }
    when (tab) {
        "Wynik" -> {
            if (result == null) Text(stringResource(R.string.studio_calculating))
            current?.let { table ->
                Text("${table.rows.size} wierszy · wynik przeliczony lokalnie", style = MaterialTheme.typography.labelLarge)
                if (table.rows.isEmpty()) Text("Nie ma wyników. Dodaj CSV w zakładce Dane lub zmień budżet.")
                if (chart && table.rows.isNotEmpty()) FactoryChart(doc.recipe, table, metric)
                FactoryTable(table)
            }
        }
        "Dane" -> {
            Text("Wklej CSV albo wczytaj plik z tego projektu. Źródłowy plik pozostanie bez zmian.")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (panel.files.isNotEmpty()) OutlinedButton(enabled = !locked, onClick = { sourcePicker = true }) { Text(stringResource(R.string.studio_load_csv)) }
                OutlinedButton(enabled = !locked && input == doc.recipe.header(), onClick = { input = doc.recipe.example() }) {
                    Text(stringResource(R.string.studio_insert_sample))
                }
            }
            OutlinedTextField(value = input, onValueChange = { if (it.length <= FactoryProgram.MAX_INPUT) input = it },
                enabled = !locked, modifier = Modifier.fillMaxWidth(), minLines = 5, maxLines = 12,
                label = { Text(stringResource(R.string.studio_csv)) })
            Text("Kolumny: " + doc.recipe.fields.joinToString(", ") { it.name }, style = MaterialTheme.typography.bodySmall)
            if (sourcePicker) AlertDialog(onDismissRequest = { sourcePicker = false },
                title = { Text("Wczytaj CSV do artefaktu") },
                text = { Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                    if (input != doc.recipe.header()) Text("Zastąpi dane w edytorze, nie plik źródłowy.")
                    panel.files.forEach { name ->
                        TextButton(onClick = {
                            sourcePicker = false
                            operation { input = ui.factoryCsv(name, panel.project) }
                        }) { Text(name) }
                    }
                } }, confirmButton = { TextButton(onClick = { sourcePicker = false }) { Text(stringResource(R.string.release_cancel)) } })
        }
        else -> {
            OutlinedTextField(value = title, onValueChange = { title = it.take(65) }, enabled = !locked,
                singleLine = true, label = { Text(stringResource(R.string.studio_project_title)) }, modifier = Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Switch(checked = chart, onCheckedChange = { chart = it }, enabled = !locked)
                Text(stringResource(R.string.studio_show_chart))
            }
            val metrics = doc.recipe.output.filter(FactoryProgram.Field::numeric).map(FactoryProgram.Field::name)
            if (chart && metrics.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                metrics.forEach { name ->
                    FilterChip(selected = (metric ?: metrics.first()) == name, onClick = { metric = name },
                        label = { Text(name) }, enabled = !locked)
                }
            }
            HorizontalDivider()
            Text("Zasady narzędzia · zachowano wersji: ${doc.history.size}", style = MaterialTheme.typography.titleMedium)
            doc.recipe.stepsText().forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
            OutlinedTextField(value = revision, onValueChange = { revision = it.take(1200) }, enabled = !locked,
                label = { Text(stringResource(R.string.studio_describe_change)) }, modifier = Modifier.fillMaxWidth(), minLines = 2)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(enabled = !locked && !dirty && revision.trim().length >= 3, onClick = {
                    operation { check(ui.reviseFactory(panel, revision)) { "Nie udało się rozpocząć poprawki. Sprawdź gotowość modelu." } }
                }) { Text(stringResource(R.string.studio_propose_change)) }
                if (doc.history.size > 1) TextButton(enabled = !locked && !dirty, onClick = { askUndo = true }) {
                    Text(stringResource(R.string.studio_undo_rules))
                }
                if (doc.redo.isNotEmpty()) TextButton(enabled = !locked && !dirty,
                    onClick = { operation { ui.redoFactory(panel) } }) { Text(stringResource(R.string.studio_redo_rules)) }
            }
            TextButton(enabled = !locked && !dirty, onClick = { askDelete = true }) { Text("Usuń projekt Fabryki") }
            if (askDelete) AlertDialog(onDismissRequest = { askDelete = false },
                title = { Text("Usunąć narzędzie i zapisane dane?") },
                text = { Text("Wyeksportowane pliki nie zostaną usunięte.") },
                confirmButton = { TextButton(onClick = { askDelete = false; operation { ui.deleteFactory(panel) } }) { Text("Usuń") } },
                dismissButton = { TextButton(onClick = { askDelete = false }) { Text(stringResource(R.string.release_cancel)) } })
            if (askUndo) AlertDialog(onDismissRequest = { askUndo = false },
                title = { Text("Przywrócić poprzednie zasady?") },
                text = { Text("Dane i wygląd pozostaną bez zmian.") },
                confirmButton = { TextButton(onClick = { askUndo = false; operation { ui.undoFactory(panel) } }) { Text("Przywróć") } },
                dismissButton = { TextButton(onClick = { askUndo = false }) { Text(stringResource(R.string.release_cancel)) } })
        }
    }
    HorizontalDivider()
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Button(enabled = !locked && dirty && current != null && layout.title.isNotBlank(),
            onClick = { operation { ui.saveFactory(panel, input, budget, layout) } }) { Text("Zapisz zmiany") }
        listOf(ExportFormat.CSV, ExportFormat.PDF, ExportFormat.HTML).forEach { format ->
            OutlinedButton(enabled = !locked && !dirty && current != null, onClick = { ui.exportFactory(panel, format) }) {
                Text(format.ext.uppercase())
            }
        }
    }
    if (dirty) Text("Eksport korzysta z zapisanej wersji. Najpierw zapisz zmiany.", style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun FactoryTable(table: FactoryProgram.Table) {
    Column(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            table.header.forEach { Text(it, Modifier.width(110.dp), fontWeight = FontWeight.SemiBold) }
        }
        table.rows.take(24).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { cell -> Text(cell.take(160), Modifier.width(110.dp), style = MaterialTheme.typography.bodySmall) }
            }
        }
        if (table.rows.size > 24) Text("Podgląd 24 wierszy. Eksport obejmuje całą tabelę.", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun FactoryChart(recipe: FactoryProgram.Recipe, table: FactoryProgram.Table, preferred: String?) {
    val columns = recipe.output.filter(FactoryProgram.Field::numeric).map(FactoryProgram.Field::name)
    val col = (preferred?.takeIf { it in columns } ?: columns.firstOrNull()) ?: return
    val index = table.header.indexOf(col)
    val label = recipe.output.indexOfFirst { !it.numeric }
    val rows = table.rows.take(12)
    val values = rows.map { it[index].toDoubleOrNull() ?: return }
    val scale = values.maxOfOrNull { kotlin.math.abs(it) }?.takeIf { it > 0 } ?: 1.0
    Text("Wykres · $col", style = MaterialTheme.typography.titleSmall)
    rows.forEachIndexed { i, row ->
        val v = values[i]
        val bar = if (v < 0) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary
        Text("${row.getOrNull(label)?.take(45) ?: "Wiersz ${i + 1}"}: ${row[index]}", style = MaterialTheme.typography.bodySmall)
        Box(Modifier.fillMaxWidth().height(5.dp).background(MaterialTheme.colorScheme.surfaceVariant)) {
            Box(Modifier.fillMaxWidth((kotlin.math.abs(v) / scale).toFloat().coerceIn(0f, 1f)).fillMaxHeight().background(bar))
        }
    }
    if (table.rows.size > 12) Text("Pierwsze 12 wierszy", style = MaterialTheme.typography.labelSmall)
}
