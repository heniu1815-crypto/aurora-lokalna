package dev.nanochat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

@Composable
internal fun RevisionStudioPanel(ui: ChatUi, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val project = ui.projectId
    var source by remember(project) { mutableStateOf("") }
    var candidate by remember(project) { mutableStateOf("") }
    var review by remember(project) { mutableStateOf<RevisionReview?>(null) }
    var proposals by remember(project) { mutableStateOf(emptyList<RevisionReceipt>()) }
    var backups by remember(project) { mutableStateOf(emptyList<RevisionBackup>()) }
    var page by remember(project) { mutableIntStateOf(0) }
    var working by remember(project) { mutableStateOf(false) }
    var prepared by remember(project) { mutableStateOf(false) }
    var message by remember(project) { mutableStateOf("") }
    var approve by remember(project) { mutableStateOf<RevisionReview?>(null) }
    var restore by remember(project) { mutableStateOf<RevisionBackup?>(null) }
    val supported = ui.files.map { it.name }.filter { it.substringAfterLast('.').lowercase() in setOf("txt", "md", "csv") }

    suspend fun reload() {
        proposals = ui.versionProposals()
        backups = ui.versionBackups()
        prepared = true
    }

    LaunchedEffect(project) {
        try { reload() }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { message = e.message ?: "Nie można odczytać lokalnych wersji." }
    }

    fun runStudio(task: suspend () -> Unit) {
        if (working) return
        working = true
        message = ""
        scope.launch {
            try { task() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = e.message ?: "Nie udało się wykonać tej operacji." }
            finally { working = false }
        }
    }

    fun compare(left: String, right: String) {
        source = left
        candidate = right
        review = null
        page = 0
        runStudio { review = ui.compareVersions(left, right) }
    }

    Dialog(
        onDismissRequest = { if (!working) onClose() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(modifier = Modifier.fillMaxSize()) {
            Column(
                Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Studio wersji", style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = onClose, enabled = !working) { Text("Zamknij") }
                }
                Text("Porównaj pliki tekstowe. Przyjęcie propozycji wymaga Twojej zgody i zachowuje kopię oryginału.",
                    style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("Porównaj", "Propozycje", "Kopie").forEachIndexed { index, label ->
                        FilterChip(selected = page == index, onClick = { page = index }, label = { Text(label) }, enabled = !working)
                    }
                }
                if (working) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (message.isNotBlank()) Text(message, style = MaterialTheme.typography.bodySmall)
                when (page) {
                    0 -> {
                        RevisionFileChoice("Źródło", source, supported, !working) { source = it; review = null }
                        RevisionFileChoice("Drugi plik", candidate, supported, !working) { candidate = it; review = null }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Button(
                                onClick = { compare(source, candidate) },
                                enabled = !working && source.isNotEmpty() && candidate.isNotEmpty() && source != candidate,
                            ) { Text("Porównaj") }
                            val r = review
                            if (r?.mayApply == true) {
                                OutlinedButton(onClick = { approve = r }, enabled = !working && !ui.busy) { Text("Przyjmij propozycję") }
                            }
                        }
                        val r = review
                        if (r != null) {
                            if (r.sourceSha256 == r.candidateSha256) {
                                Text("Pliki mają identyczną zawartość.", style = MaterialTheme.typography.bodyMedium)
                            } else {
                                val limited = if (r.previewLimited) " · podgląd ograniczony" else ""
                                Text("−" + r.removed + " / +" + r.added + " wierszy" + limited,
                                    style = MaterialTheme.typography.labelLarge)
                                if (!r.mayApply) Text(
                                    if (r.previewLimited) "Przyjęcie wyłączone: zmiany wykraczają poza pełny podgląd."
                                    else "Tylko porównanie. Para nie odpowiada niezmienionej propozycji Aurory.",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                SelectionContainer(Modifier.weight(1f, fill = false)) {
                                    LazyColumn(Modifier.fillMaxWidth()) {
                                        items(r.lines) { line ->
                                            val prefix = when (line.kind) {
                                                RevisionLineKind.ADDED -> "+ "
                                                RevisionLineKind.REMOVED -> "− "
                                                RevisionLineKind.HIDDEN -> "… "
                                                else -> "  "
                                            }
                                            val color = when (line.kind) {
                                                RevisionLineKind.ADDED -> MaterialTheme.colorScheme.primary
                                                RevisionLineKind.REMOVED -> MaterialTheme.colorScheme.error
                                                RevisionLineKind.HIDDEN -> MaterialTheme.colorScheme.onSurfaceVariant
                                                else -> MaterialTheme.colorScheme.onSurface
                                            }
                                            Text(prefix + line.text, modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                                color = color, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                                        }
                                    }
                                }
                            }
                        } else if (supported.size < 2) {
                            Text("Potrzebne są co najmniej dwa pliki Markdown, TXT albo CSV w tym projekcie.",
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    1 -> LazyColumn(Modifier.weight(1f)) {
                        if (prepared && proposals.isEmpty()) item {
                            Text("Nie ma zarejestrowanych propozycji. Poproś Aurorę o zmianę istniejącego pliku tekstowego albo porównaj dwa pliki ręcznie.")
                        }
                        items(proposals, key = { it.candidate }) { entry ->
                            ListItem(
                                headlineContent = { Text(entry.source) },
                                supportingContent = { Text(entry.candidate) },
                                trailingContent = {
                                    TextButton(onClick = { compare(entry.source, entry.candidate) }, enabled = !working) { Text("Przejrzyj") }
                                },
                            )
                            HorizontalDivider()
                        }
                    }
                    else -> LazyColumn(Modifier.weight(1f)) {
                        item {
                            Text("Cofnięcie działa tylko wtedy, gdy treść bieżącego pliku nadal odpowiada przyjętej wersji. Nowsze zmiany nie zostaną nadpisane.",
                                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 7.dp))
                        }
                        if (prepared && backups.isEmpty()) item { Text("Nie ma jeszcze chronionych kopii.") }
                        items(backups, key = { it.id }) { backup ->
                            ListItem(
                                headlineContent = { Text(backup.source) },
                                supportingContent = { Text(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(backup.createdAt))) },
                                trailingContent = {
                                    TextButton(onClick = { restore = backup }, enabled = !working && !ui.busy) { Text("Cofnij") }
                                },
                            )
                            HorizontalDivider()
                        }
                    }
                }
            }
        }
    }
    approve?.let { selected ->
        AlertDialog(
            onDismissRequest = { approve = null }, title = { Text("Przyjąć propozycję?") },
            text = { Text("Zastąpisz zawartość pliku „" + selected.source + "” treścią wersji „" + selected.candidate +
                "”. Aurora sprawdzi oba pliki ponownie i wcześniej zapisze chronioną kopię oryginału.") },
            confirmButton = {
                TextButton(onClick = {
                    approve = null
                    runStudio {
                        ui.applyVersion(selected)
                        review = null
                        message = "Przyjęto propozycję. Kopia oryginału jest w zakładce Kopie."
                        reload()
                    }
                }, enabled = !working && !ui.busy) { Text("Zastąp oryginał") }
            },
            dismissButton = { TextButton(onClick = { approve = null }) { Text("Anuluj") } },
        )
    }
    restore?.let { selected ->
        AlertDialog(
            onDismissRequest = { restore = null }, title = { Text("Przywrócić oryginał?") },
            text = { Text("Plik „" + selected.source + "” wróci do stanu sprzed zaakceptowania propozycji. Operacja zostanie przerwana, jeśli bieżący plik został zmieniony.") },
            confirmButton = {
                TextButton(onClick = {
                    restore = null
                    runStudio {
                        ui.undoVersion(selected)
                        review = null
                        message = "Przywrócono oryginał."
                        reload()
                    }
                }, enabled = !working && !ui.busy) { Text("Przywróć oryginał") }
            },
            dismissButton = { TextButton(onClick = { restore = null }) { Text("Anuluj") } },
        )
    }
}

@Composable
private fun RevisionFileChoice(label: String, selected: String, names: List<String>, enabled: Boolean, pick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }, enabled = enabled && names.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
            Text(label + ": " + selected.ifEmpty { "wybierz plik" }, maxLines = 1)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.heightIn(max = 360.dp)) {
            names.forEach { name ->
                DropdownMenuItem(text = { Text(name) }, onClick = { open = false; pick(name) })
            }
        }
    }
}
