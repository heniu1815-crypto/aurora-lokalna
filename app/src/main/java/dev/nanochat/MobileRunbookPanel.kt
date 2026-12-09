package dev.nanochat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun RunbookSaveDialog(ui: ChatUi, entry: MissionHistoryEntry, close: () -> Unit) {
    var name by rememberSaveable(entry.mission.id) { mutableStateOf("") }
    var failure by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Zapisz schemat zadania") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Zachowasz kolejność działań, nie wyniki, stare pliki ani zgody. Za każdym razem wybierzesz nowe dane.")
                OutlinedTextField(name, { name = it.take(72); failure = false }, label = { Text("Nazwa schematu") },
                    singleLine = true, modifier = Modifier.fillMaxWidth(), isError = failure)
                if (failure) Text("Nie zapisano. Sprawdź nazwę, stan zadania lub limit schematów.",
                    style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(
                enabled = !ui.busy && name.trim().length >= 3,
                onClick = { if (ui.saveMobileRunbook(entry, name)) close() else failure = true },
            ) { Text("Zapisz") }
        },
        dismissButton = { TextButton(onClick = close) { Text("Anuluj") } },
    )
}

@Composable
internal fun OfflineRunbookSaveDialog(missionId: String, busy: Boolean, save: (String) -> Boolean, close: () -> Unit) {
    var name by rememberSaveable(missionId) { mutableStateOf("") }
    var failed by remember(missionId) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Zapisz przepis offline") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Przepis zapamięta tylko kolejność narzędzi i format pliku. Dane, nazwy plików, wyniki i zgody nie zostaną skopiowane.")
                OutlinedTextField(name, { name = it.take(72); failed = false },
                    modifier = Modifier.fillMaxWidth(), label = { Text("Neutralna nazwa przepisu") },
                    singleLine = true, isError = failed)
                if (failed) Text("Nie zapisano przepisu. Sprawdź nazwę i stan zadania.",
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(enabled = !busy && name.trim().length >= 3, onClick = {
            if (save(name)) close() else failed = true
        }) { Text("Zapisz w projekcie") } },
        dismissButton = { TextButton(onClick = close) { Text("Anuluj") } },
    )
}

@Composable
internal fun ColumnScope.MobileRunbookPanel(ui: ChatUi, onOpenChat: () -> Unit) {
    var selected by rememberSaveable(ui.projectId) { mutableStateOf<String?>(null) }
    var delete by rememberSaveable(ui.projectId) { mutableStateOf<String?>(null) }
    var feedback by rememberSaveable(ui.projectId) { mutableStateOf("") }
    val books = ui.mobileRunbooks
    val current = books.firstOrNull { it.id == selected }

    if (current != null) {
        TextButton(onClick = { selected = null }) { Text("Wróć do listy schematów") }
        key(current.id) { RunbookInputs(ui, current, onOpenChat) }
    } else {
        Text("Schematy są dostępne tylko w tym projekcie. Zapiszesz je w szczegółach zadania.",
            Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodySmall)
        if (feedback.isNotBlank()) Text(feedback, style = MaterialTheme.typography.bodySmall)
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (books.isEmpty()) item {
                Text("Brak zapisanych schematów. Otwórz szczegóły zadania i wybierz „Zapisz jako schemat”.")
            }
            items(books, key = { it.id }) { book ->
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text(book.title, style = MaterialTheme.typography.titleMedium)
                        if (book.offlineWire != null) Text("Przepis offline", style = MaterialTheme.typography.labelSmall)
                        Text(MobileRunbooks.summarize(book), style = MaterialTheme.typography.bodySmall)
                        Row {
                            TextButton(onClick = { selected = book.id; feedback = "" }, enabled = !ui.busy) { Text("Uzupełnij dane") }
                            TextButton(onClick = { delete = book.id }, enabled = !ui.busy) { Text("Usuń schemat") }
                        }
                    }
                }
            }
        }
    }

    val target = books.firstOrNull { it.id == delete }
    if (target != null) AlertDialog(
        onDismissRequest = { delete = null },
        title = { Text("Usunąć schemat?") },
        text = { Text("Usuniesz jedynie schemat „" + target.title + "”. Pliki i historia zadań pozostaną.") },
        confirmButton = { TextButton(onClick = {
            feedback = if (ui.deleteMobileRunbook(target.id)) "Usunięto schemat." else "Nie udało się usunąć schematu."
            delete = null
        }, enabled = !ui.busy) { Text("Usuń") } },
        dismissButton = { TextButton(onClick = { delete = null }) { Text("Anuluj") } },
    )
}

@Composable
private fun ColumnScope.RunbookInputs(ui: ChatUi, recipe: MobileRunbook, opened: () -> Unit) {
    val values = remember(recipe.id) { mutableStateMapOf<String, String>() }
    val names = ui.files.map(WorkspaceFile::name).toSet()
    var failure by remember { mutableStateOf("") }
    var preview by remember { mutableStateOf<Mission?>(null) }
    var confirmedValues by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp)) {
        item("header") {
            Text(recipe.title, style = MaterialTheme.typography.titleLarge)
            Text(MobileRunbooks.summarize(recipe), style = MaterialTheme.typography.bodySmall)
            Text("Nie wznawiasz starego zadania. Aurora przygotuje nowy plan bez wykonanych kroków.",
                style = MaterialTheme.typography.bodySmall)
        }
        items(recipe.fields, key = { it.id }) { field ->
            if (field.kind.file) RunbookFilePicker(field, values[field.id].orEmpty(),
                names.filter { MobileRunbooks.acceptsFile(field, it) &&
                    (recipe.offlineWire == null || MissionRecipes.acceptsFile(it)) }.sorted()) {
                values[field.id] = it; failure = ""
            } else OutlinedTextField(
                value = values[field.id].orEmpty(),
                onValueChange = { values[field.id] = it.take(field.kind.max); failure = "" },
                modifier = Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(field.label) },
                supportingText = if (field.kind == RunbookFieldKind.DRAFT)
                    { { Text("Opcjonalne. Domyślnie: czytelny wynik po polsku.") } } else null,
            )
        }
        item("preview") {
            if (failure.isNotBlank()) Text(failure, color = MaterialTheme.colorScheme.error)
            Button(onClick = {
                try {
                    confirmedValues = values.toMap()
                    preview = MobileRunbooks.instantiate(recipe, confirmedValues, names)
                    failure = ""
                } catch (e: Exception) { failure = e.message ?: "Sprawdź dane schematu." }
            }, enabled = !ui.busy) { Text("Sprawdź nowy plan") }
        }
    }
    preview?.let { plan ->
        AlertDialog(
            onDismissRequest = { preview = null },
            title = { Text("Podgląd nowego planu") },
            text = {
                Column(Modifier.heightIn(max = 410.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    plan.steps.forEachIndexed { index, step ->
                        Text((index + 1).toString() + ". " + step.title, style = MaterialTheme.typography.titleSmall)
                        Text(when (step.action) {
                            MissionAction.EXPORT -> "Powstanie nowy plik " + step.input.uppercase(java.util.Locale.ROOT) + ". Bez nadpisywania."
                            MissionAction.SEARCH, MissionAction.PAGE -> step.input + "\nZgoda na internet będzie wymagana od nowa."
                            MissionAction.DATA, MissionAction.CHECKLIST -> runbookLocalSummary(step)
                            else -> step.input
                        }, style = MaterialTheme.typography.bodySmall)
                    }
                    Text("Otworzenie planu niczego nie wykona ani nie zapisze pliku.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(onClick = {
                if (ui.openMobileRunbook(recipe.id, confirmedValues)) { preview = null; opened() }
                else { preview = null; failure = "Nie udało się otworzyć planu. Sprawdź projekt i wybrane pliki." }
            }, enabled = !ui.busy) { Text("Otwórz nowy plan") } },
            dismissButton = { TextButton(onClick = { preview = null }) { Text("Zmień dane") } },
        )
    }
}

@Composable
private fun RunbookFilePicker(field: RunbookField, value: String, candidates: List<String>, pick: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Column {
        Text(field.label, style = MaterialTheme.typography.labelLarge)
        Box {
            OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth(),
                enabled = candidates.isNotEmpty()) { Text(value.ifBlank { "Wybierz plik z projektu" }) }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }, modifier = Modifier.heightIn(max = 360.dp)) {
                candidates.forEach { file -> DropdownMenuItem(text = { Text(file) }, onClick = {
                    expanded = false; pick(file)
                }) }
            }
        }
        if (candidates.isEmpty()) Text("Najpierw zaimportuj odpowiedni plik do projektu.", style = MaterialTheme.typography.bodySmall)
    }
}

private fun runbookLocalSummary(step: MissionStep): String = runCatching {
    val args = org.json.JSONObject(step.input)
    if (step.action == MissionAction.CHECKLIST) {
        val files = args.getJSONArray("documents")
        "Wymagania: " + args.getString("requirements") + "\nDokumenty: " +
            List(files.length(), files::getString).joinToString(", ")
    } else buildList {
        add(when (args.getString("op")) {
            "group" -> "Grupowanie danych"
            "reconcile" -> "Uzgodnienie dwóch tabel"
            else -> "Profil i jakość danych"
        })
        add("Źródło: " + args.getString("source"))
        args.optString("other").takeIf(String::isNotBlank)?.let { add("Drugi plik: " + it) }
        args.optString("key").takeIf(String::isNotBlank)?.let { add("Kolumna klucza: " + it) }
        args.optString("value").takeIf(String::isNotBlank)?.let { add("Kolumna wartości: " + it) }
    }.joinToString("\n")
}.getOrDefault(step.input)
