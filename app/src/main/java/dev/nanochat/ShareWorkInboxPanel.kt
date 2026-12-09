package dev.nanochat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun ShareWorkInboxPanel(
    inbox: ShareWorkInbox,
    projectId: String,
    projectName: String,
    workspace: Workspace?,
    onClose: () -> Unit,
    onFilesSaved: (List<String>) -> Unit = {},
    onDraftText: (String) -> Unit = {},
) {
    var drafts by remember { mutableStateOf<List<ShareInboxDraft>>(emptyList()) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var chosen by remember(projectId, selected) { mutableStateOf(setOf<String>()) }
    var savedKeys by remember(projectId, selected) { mutableStateOf(setOf<String>()) }
    var saveApproval by remember(projectId, selected) { mutableStateOf(false) }
    var discardApproval by remember(selected) { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(inbox) { drafts = inbox.list() }
    val current = drafts.firstOrNull { it.id == selected }

    Dialog(onDismissRequest = { if (!working) onClose() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().safeDrawingPadding().semantics { paneTitle = "Skrzynka udostępnień" }) {
            Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Skrzynka udostępnień", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = onClose, enabled = !working) { Text("Zamknij") }
                }
                HorizontalDivider()
                Spacer(Modifier.height(9.dp))
                Text("Przechowuję kopie na telefonie. Niczego nie uruchamiam ani nie wysyłam automatycznie.",
                    style = MaterialTheme.typography.bodyMedium)
                Text("Projekt docelowy: $projectName", style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(vertical = 7.dp))
                if (notice.isNotBlank()) Text(notice, style = MaterialTheme.typography.bodySmall)
                if (current == null) {
                    if (drafts.isEmpty()) Text("Brak oczekujących udostępnień. W innej aplikacji wybierz Udostępnij → Aurora Lokalna.",
                        modifier = Modifier.padding(vertical = 14.dp), style = MaterialTheme.typography.bodyMedium)
                    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 16.dp)) {
                        items(drafts, key = { it.id }) { draft ->
                            val line = draft.text.lineSequence().firstOrNull().orEmpty().ifBlank {
                                draft.files.firstOrNull()?.name ?: "Udostępnienie"
                            }
                            ListItem(
                                headlineContent = { Text(line, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                supportingContent = { Text("Załączniki: ${draft.files.size}") },
                                trailingContent = { TextButton(onClick = { selected = draft.id; notice = "" }) { Text("Przejrzyj") } },
                            )
                            HorizontalDivider()
                        }
                    }
                } else {
                    TextButton(onClick = { selected = null; notice = "" }, enabled = !working) { Text("Wróć do skrzynki") }
                    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 16.dp)) {
                        if (current.text.isNotBlank()) item {
                            Text("Udostępniony tekst", style = MaterialTheme.typography.titleSmall)
                            Text(current.text, modifier = Modifier.padding(top = 5.dp), style = MaterialTheme.typography.bodyMedium)
                            TextButton(onClick = {
                                onDraftText(ShareInboxRules.quote(current.text)); onClose()
                            }, enabled = !working) { Text("Wstaw jako cytat do szkicu rozmowy") }
                            HorizontalDivider()
                        }
                        if (current.skipped > 0) item {
                            Text("Pominięto: ${current.skipped} (format, rozmiar, limit lub brak dostępu).",
                                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 7.dp))
                        }
                        items(current.files, key = { it.key }) { file ->
                            ListItem(
                                headlineContent = { Text(file.name) },
                                supportingContent = { Text(if (file.key in savedKeys) "Zapisano do projektu"
                                    else "${file.bytes / 1024} KiB · ${file.extension.uppercase()}") },
                                leadingContent = {
                                    Checkbox(checked = file.key in chosen || file.key in savedKeys, enabled = !working && file.key !in savedKeys,
                                        onCheckedChange = { on -> chosen = if (on) chosen + file.key else chosen - file.key },
                                        modifier = Modifier.semantics {
                                            contentDescription = "Załącznik: " + file.name
                                        })
                                },
                            )
                            HorizontalDivider()
                        }
                        if (current.files.any { it.extension == "png" }) item {
                            Text("Obrazy zapisuję jako PNG do 2048 px. Oryginał w aplikacji źródłowej pozostaje bez zmian.",
                                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 7.dp))
                        }
                    }
                    Column(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                        if (current.files.isNotEmpty()) Button(onClick = { saveApproval = true },
                            enabled = workspace != null && chosen.isNotEmpty() && !working, modifier = Modifier.fillMaxWidth()) {
                            Text("Zapisz wybrane w projekcie")
                        }
                        TextButton(onClick = { discardApproval = true }, enabled = !working) { Text("Usuń ze skrzynki") }
                    }
                }
            }
        }
    }

    if (saveApproval && current != null && workspace != null) AlertDialog(
        onDismissRequest = { saveApproval = false },
        title = { Text("Zapisz w projekcie $projectName?") },
        text = { Text("Liczba wybranych kopii: ${chosen.size}. Bez nadpisywania plików i bez wysyłania danych poza telefon.") },
        dismissButton = { TextButton(onClick = { saveApproval = false }) { Text("Anuluj") } },
        confirmButton = {
            TextButton(onClick = {
                saveApproval = false
                val approved = chosen.toSet()
                working = true
                scope.launch {
                    try {
                        val names = inbox.saveFiles(current.id, approved, workspace)
                        chosen = emptySet(); savedKeys = savedKeys + approved
                        onFilesSaved(names)
                        notice = "Zapisano: " + names.joinToString(", ")
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { notice = "Nie udało się zapisać wybranych plików." }
                    finally { working = false }
                }
            }) { Text("Potwierdź zapis") }
        },
    )
    if (discardApproval && current != null) AlertDialog(
        onDismissRequest = { discardApproval = false },
        title = { Text("Usuń prywatną kopię ze skrzynki?") },
        text = { Text("Pliki już zapisane w projekcie i oryginały w innych aplikacjach pozostaną bez zmian.") },
        dismissButton = { TextButton(onClick = { discardApproval = false }) { Text("Anuluj") } },
        confirmButton = { TextButton(onClick = {
            discardApproval = false; working = true
            scope.launch {
                try { inbox.discard(current.id); drafts = inbox.list(); selected = null; notice = "Usunięto ze skrzynki." }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { notice = "Nie udało się opróżnić tego udostępnienia." }
                finally { working = false }
            }
        }) { Text("Usuń kopię") } },
    )
}
