package dev.nanochat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

private data class DossierChoice(val key: String, val mission: Mission, val updatedAt: Long? = null, val archived: Boolean = false)

@Composable
internal fun EvidenceDossierPanel(
    ui: ChatUi,
    onFileSaved: (String) -> Unit = ui::recordProFile,
    onClose: () -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val projectId = ui.projectId
    val projectName = ui.projects.firstOrNull { it.id == projectId }?.name ?: "Ogólny"
    val workspace = ui.currentWorkspace
    val documents = remember(context, projectId) { ProDocuments(context, projectId) }
    val scope = rememberCoroutineScope()
    val currentProject by rememberUpdatedState(projectId)
    val currentMission = ui.mission
    val sessionId = ui.sessionId
    val history = ui.missionHistory
    val choices = remember(currentMission, history, sessionId) {
        buildList {
            val currentEntry = currentMission?.let { mission ->
                history.firstOrNull { it.mission.id == mission.id && it.sessionId == sessionId && !it.archived }
            }
            currentMission?.let { add(DossierChoice("$sessionId:${it.id}:false", it, currentEntry?.updatedAt)) }
            history.take(80).forEach {
                add(DossierChoice("${it.sessionId}:${it.mission.id}:${it.archived}", it.mission, it.updatedAt, it.archived))
            }
        }.distinctBy { it.key }
    }
    var selected by rememberSaveable(projectId) { mutableStateOf("") }
    var menu by remember(projectId) { mutableStateOf(false) }
    var query by rememberSaveable(projectId) { mutableStateOf("") }
    var cited by remember(projectId) { mutableStateOf<List<ProCitation>>(emptyList()) }
    var lastQuery by remember(projectId) { mutableStateOf<String?>(null) }
    var status by remember(projectId) { mutableStateOf<String?>(null) }
    var error by remember(projectId) { mutableStateOf<String?>(null) }
    var pending by remember(projectId) { mutableStateOf<Job?>(null) }
    val busy = pending != null
    val choice = if (selected == "none") null else choices.firstOrNull { it.key == selected } ?: choices.firstOrNull()
    val snapshot = remember(choice, cited, lastQuery) { EvidenceDossier.build(choice?.mission, cited, lastQuery) }

    fun search() {
        val phrase = query.trim()
        if (busy || phrase.length < 2) return
        cited = emptyList()
        lastQuery = null
        error = null
        status = "Przeszukuję lokalny indeks…"
        pending = scope.launch {
            try {
                val found = documents.searchEvidence(phrase)
                if (currentProject == projectId) {
                    cited = found
                    lastQuery = phrase
                    status = if (found.isEmpty()) "Indeks nie zwrócił pasujących fragmentów." else "Dodano cytaty z bieżącego indeksu."
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                status = null
                error = e.message?.take(240) ?: "Nie udało się odczytać lokalnego indeksu."
            } finally { pending = null }
        }
    }

    fun export() {
        val target = workspace ?: return
        if (busy || ui.busy || snapshot.entries.isEmpty()) return
        error = null
        status = "Zapisuję raport w projekcie…"
        val payload = EvidenceDossier.report(snapshot, projectName, choice?.updatedAt)
        pending = scope.launch {
            try {
                val name = withContext(Dispatchers.IO) {
                    val file = "Aurora-teczka-" + UUID.randomUUID().toString().take(12) + ".txt"
                    target.write(file, payload)
                    file
                }
                if (currentProject == projectId) {
                    onFileSaved(name)
                    status = "Zapisano w Plikach projektu: $name."
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { status = null; error = "Nie udało się utworzyć pliku raportu." }
            finally { pending = null }
        }
    }

    Dialog(onDismissRequest = { if (!busy) onClose() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().safeDrawingPadding(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Teczka źródeł", style = MaterialTheme.typography.headlineSmall)
                    TextButton(onClick = onClose, enabled = !busy) { Text("Zamknij") }
                }
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item("scope") {
                        Text("Projekt: " + EvidenceDossier.literal(projectName), style = MaterialTheme.typography.titleSmall)
                        Text("Cytaty zapisane w zadaniu i cytaty z lokalnego indeksu. Bez otwierania stron i bez modelu.",
                            style = MaterialTheme.typography.bodyMedium)
                    }
                    item("selector") {
                        Box {
                            OutlinedButton(onClick = { menu = true }, enabled = !busy && choices.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
                                Text(choice?.mission?.goal?.let { EvidenceDossier.literal(it) }
                                    ?: if (choices.isEmpty()) "Brak zadań w tym projekcie" else "Tylko indeks dokumentów",
                                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, modifier = Modifier.heightIn(max = 320.dp)) {
                                DropdownMenuItem(text = { Text("Tylko indeks dokumentów") }, onClick = { selected = "none"; menu = false })
                                choices.forEach { option ->
                                    DropdownMenuItem(text = {
                                        Text((if (option.archived) "Archiwum · " else "") + EvidenceDossier.literal(option.mission.goal),
                                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }, onClick = { selected = option.key; menu = false })
                                }
                            }
                        }
                        choice?.updatedAt?.takeIf { it > 0 }?.let {
                            Text("Ostatni zapis zadania: " + EvidenceDossier.date(it), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    item("index") {
                        Text("Dodaj cytaty z dokumentów", style = MaterialTheme.typography.titleSmall)
                        Text("To osobne wyszukiwanie w ostatnim indeksie tego projektu. Nie potwierdza, że zadanie użyło tych źródeł.",
                            style = MaterialTheme.typography.bodySmall)
                        OutlinedTextField(query, { query = it.take(EvidenceAnswer.MAX_QUESTION) }, label = { Text("Fraza lub pytanie") },
                            modifier = Modifier.fillMaxWidth(), enabled = !busy, singleLine = true)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Button(onClick = ::search, enabled = !busy && query.trim().length >= 2) { Text("Szukaj w indeksie") }
                            if (lastQuery != null) TextButton(onClick = {
                                cited = emptyList(); lastQuery = null; status = null; error = null
                            }, enabled = !busy) { Text("Wyczyść cytaty") }
                        }
                        if (busy) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            TextButton(onClick = { pending?.cancel(); status = "Przerwano." }) { Text("Przerwij") }
                        }
                        status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        lastQuery?.let {
                            Text("Cytaty z indeksu dla: " + EvidenceDossier.literal(it), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    item("limit") {
                        HorizontalDivider()
                        if (snapshot.unrecordedWebSteps > 0)
                            Text("Kroki sieciowe bez rejestru cytatów: ${snapshot.unrecordedWebSteps}. Nie użyto ich opisów jako źródeł.",
                                style = MaterialTheme.typography.bodySmall)
                        if (snapshot.omitted > 0)
                            Text("Pominięte cytaty (limit podglądu): ${snapshot.omitted}.", style = MaterialTheme.typography.bodySmall)
                        if (snapshot.entries.isEmpty()) Text("Brak zapisanych cytatów. Wybierz inne zadanie lub poszukaj w indeksie dokumentów.")
                    }
                    itemsIndexed(snapshot.entries, key = { index, entry -> entry.reference + "-" + index }) { index, source ->
                        if (index == 0 || snapshot.entries[index - 1].kind != source.kind) {
                            Text(source.kind.plural, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(vertical = 5.dp))
                        }
                        OutlinedCard(Modifier.fillMaxWidth()) {
                            Column(Modifier.fillMaxWidth().padding(11.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("[${source.reference}] " + EvidenceDossier.literal(source.source), style = MaterialTheme.typography.titleSmall)
                                Text(source.location, style = MaterialTheme.typography.labelSmall)
                                SelectionContainer {
                                    Column {
                                        source.url?.let { Text(EvidenceDossier.literal(it), style = MaterialTheme.typography.bodySmall) }
                                        Text("„" + EvidenceDossier.literal(source.excerpt) + "”", style = MaterialTheme.typography.bodyMedium)
                                    }
                                }
                                source.cautions.forEach { Text(it, style = MaterialTheme.typography.labelSmall) }
                            }
                        }
                    }
                }
                Text("Cytat pokazuje treść źródła, nie potwierdza jej aktualności ani prawdziwości.", style = MaterialTheme.typography.labelSmall)
                Button(onClick = ::export, enabled = !busy && !ui.busy && workspace != null && snapshot.entries.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth()) { Text("Zapisz teczkę TXT") }
            }
        }
    }
}
