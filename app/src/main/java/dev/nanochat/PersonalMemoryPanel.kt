package dev.nanochat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun PersonalMemoryPanel(ui: ChatUi, close: () -> Unit) {
    var search by rememberSaveable(ui.projectId) { mutableStateOf("") }
    var draft by rememberSaveable(ui.projectId) { mutableStateOf("") }
    var revision by remember { mutableIntStateOf(0) }
    var savedCount by remember { mutableIntStateOf(0) }
    var showProposals by rememberSaveable(ui.projectId) { mutableStateOf(false) }
    var proposals by remember(ui.projectId) { mutableStateOf(emptyList<MemoryProposal>()) }
    var reviewing by remember(ui.projectId) { mutableStateOf<MemoryProposal?>(null) }
    var rejecting by remember(ui.projectId) { mutableStateOf<MemoryProposal?>(null) }
    var reviewText by remember(ui.projectId) { mutableStateOf("") }
    val mostRecentUserMessage = ui.messages.lastOrNull { it.role == Role.USER && it.text.trim().length >= 3 }
    var matches by remember { mutableStateOf(emptyList<MemoryMatch>()) }
    var operation by remember { mutableStateOf(false) }
    var fetching by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var semanticReady by remember { mutableStateOf<Boolean?>(null) }
    var removing by remember { mutableStateOf<MemoryEntry?>(null) }
    var editing by remember { mutableStateOf<MemoryEntry?>(null) }
    var editedText by remember { mutableStateOf("") }
    var wiping by remember { mutableStateOf(false) }
    var summary by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) { semanticReady = ui.hasSemanticMemory() }
    LaunchedEffect(ui.projectId, search, revision, showProposals) {
        try {
            fetching = true
            proposals = ui.memoryProposals()
            if (search.isNotBlank() && !showProposals) delay(260)
            val all = ui.memoryEntries()
            savedCount = all.size
            matches = if (search.isBlank() || showProposals) all.map { MemoryMatch(it, false) } else ui.findMemory(search)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { status = e.message ?: "Nie udało się odczytać pamięci." }
        finally { fetching = false }
    }

    fun edit(block: suspend () -> String) {
        operation = true
        scope.launch {
            try { status = block(); revision++ }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { status = e.message ?: "Nie udało się zmienić pamięci." }
            finally { operation = false }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!operation) close() },
        title = { Text("Pamięć lokalna") },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 510.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                val project = ui.projects.firstOrNull { it.id == ui.projectId }?.name ?: "Ogólny"
                Text("Projekt: " + project, style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = !showProposals, onClick = { showProposals = false; status = "" },
                        label = { Text("Zapisane") }, enabled = !operation)
                    FilterChip(selected = showProposals, onClick = { showProposals = true; status = "" },
                        label = { Text("Propozycje (" + proposals.size + ")") }, enabled = !operation)
                }
                if (showProposals) {
                    Text("Propozycje nie są używane w czacie. Sprawdź treść i źródło, zanim zatwierdzisz.",
                        style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(
                        value = draft, onValueChange = { draft = it.take(AuroraMemory.MAX_TEXT) },
                        label = { Text("Treść propozycji") }, maxLines = 2,
                        modifier = Modifier.fillMaxWidth(), enabled = !operation,
                    )
                    Button(onClick = {
                        edit { ui.proposeMemory(draft); draft = ""; "Dodano propozycję do oceny." }
                    }, enabled = !operation && draft.trim().length >= 3) { Text("Dodaj propozycję") }
                    mostRecentUserMessage?.let { last ->
                        TextButton(onClick = {
                            edit { ui.proposeMemoryFromMessage(last.id); "Dodano Twoją wiadomość jako propozycję." }
                        }, enabled = !operation && !ui.busy) { Text("Użyj mojej ostatniej wiadomości") }
                    }
                    if (operation || fetching) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.bodySmall)
                    LazyColumn(Modifier.weight(1f)) {
                        if (proposals.isEmpty() && !fetching) item { Text("Brak propozycji do oceny.") }
                        items(proposals, key = { it.id }) { proposal ->
                            ListItem(
                                headlineContent = { Text(proposal.text) },
                                supportingContent = {
                                    Text(listOfNotNull(proposal.source.label, proposal.source.reference, memoryDate(proposal.createdAt))
                                        .joinToString(" · "))
                                },
                                trailingContent = {
                                    Column {
                                        TextButton(onClick = { reviewing = proposal; reviewText = proposal.text },
                                            enabled = !operation) { Text("Sprawdź") }
                                        TextButton(onClick = { rejecting = proposal }, enabled = !operation) { Text("Odrzuć") }
                                    }
                                },
                            )
                            HorizontalDivider()
                        }
                    }
                } else {
                    Text("Tylko zatwierdzone lub samodzielnie zapisane wpisy mogą zostać użyte w rozmowie tego projektu.", style = MaterialTheme.typography.bodySmall)
                    Text(
                        when (semanticReady) {
                            true -> "Wyszukiwanie po znaczeniu: język polski, bez internetu."
                            false -> "Wyszukiwanie po słowach. Model znaczeń jest niedostępny."
                            null -> "Sprawdzam polski model wyszukiwania…"
                        },
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (semanticReady == true) {
                        Text("Wektory: fastText (Facebook AI Research), CC BY-SA 3.0 • fasttext.cc/docs/en/crawl-vectors.html",
                            style = MaterialTheme.typography.labelSmall)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Podpowiadaj pasujące wpisy w czacie", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        Switch(checked = ui.recallEnabled, onCheckedChange = ui::updateMemoryRecall)
                    }
                    if (ui.recalledMemory.isNotEmpty()) {
                        Text("Przywołane w ostatniej odpowiedzi:", style = MaterialTheme.typography.labelMedium)
                        ui.recalledMemory.take(3).forEach { entry ->
                            Text("• ${entry.text.take(120)} · ${entry.source} · ${memoryDate(entry.createdAt)}",
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    TextButton(onClick = { status = ""; showProposals = true }, enabled = !operation) { Text("Przygotuj wpis do zatwierdzenia") }
                    OutlinedTextField(
                        value = search, onValueChange = { search = it.take(420) }, label = { Text("Szukaj w pamięci") },
                        singleLine = true, modifier = Modifier.fillMaxWidth()
                    )
                    Text("$savedCount / " + AuroraMemory.MAX_ENTRIES + " wpisów", style = MaterialTheme.typography.labelSmall)
                    if (operation || fetching) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.bodySmall)
                    LazyColumn(Modifier.weight(1f)) {
                        if (matches.isEmpty() && !fetching) item {
                            Text(if (search.isBlank()) "Nie ma jeszcze wpisów." else "Brak pasujących wpisów.")
                        }
                        items(matches, key = { it.entry.id }) { match ->
                            val entry = match.entry
                            ListItem(
                                headlineContent = { Text(entry.text) },
                                supportingContent = {
                                    Text("${entry.source} · ${memoryDate(entry.createdAt)}" +
                                        (entry.approvedSource?.reference?.let { "\n" + it } ?: "") +
                                        (if (entry.updatedAt > entry.createdAt) "\nZmieniono: ${memoryDate(entry.updatedAt)}" else "") +
                                        "\nID: " + entry.id + if (search.isNotBlank() && match.semantic) " · podobne znaczenie" else "")
                                },
                                trailingContent = {
                                    Column {
                                        TextButton(onClick = { editing = entry; editedText = entry.text }, enabled = !operation) { Text("Zmień") }
                                        TextButton(onClick = { removing = entry }, enabled = !operation) { Text("Usuń") }
                                    }
                                }
                            )
                            HorizontalDivider()
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = close, enabled = !operation) { Text("Zamknij") } },
        dismissButton = {
            Row {
                TextButton(onClick = { summary = true }) { Text("Skrót rozmowy") }
                if (savedCount > 0 || proposals.isNotEmpty()) TextButton(onClick = { wiping = true }, enabled = !operation) { Text("Wyczyść pamięć") }
            }
        }
    )
    reviewing?.let { proposal ->
        AlertDialog(
            onDismissRequest = { reviewing = null; reviewText = "" },
            title = { Text("Sprawdź propozycję pamięci") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(listOfNotNull(proposal.source.label, proposal.source.reference, memoryDate(proposal.createdAt))
                        .joinToString(" · "), style = MaterialTheme.typography.labelMedium)
                    Text("Możesz zmienić tekst przed zapisaniem. Dopiero zatwierdzona treść może być podpowiadana w czacie.")
                    OutlinedTextField(reviewText, { reviewText = it.take(AuroraMemory.MAX_TEXT) },
                        label = { Text("Treść do zapamiętania") }, minLines = 2, maxLines = 5)
                }
            },
            confirmButton = { TextButton(onClick = {
                val text = reviewText
                reviewing = null; reviewText = ""
                edit { ui.approveMemoryProposal(proposal.id, text); "Wpis jest dostępny w pamięci tego projektu." }
            }, enabled = !operation && reviewText.trim().length >= 3) { Text("Zatwierdź i zapamiętaj") } },
            dismissButton = { TextButton(onClick = { reviewing = null; reviewText = "" }) { Text("Anuluj") } },
        )
    }
    rejecting?.let { proposal ->
        AlertDialog(
            onDismissRequest = { rejecting = null },
            title = { Text("Odrzucić propozycję?") },
            text = { Text("Propozycja zostanie usunięta bez zapisywania do pamięci. Rozmowa pozostanie bez zmian.") },
            confirmButton = { TextButton(onClick = {
                rejecting = null
                edit { if (ui.rejectMemoryProposal(proposal.id)) "Odrzucono propozycję." else "Nie znaleziono propozycji." }
            }, enabled = !operation) { Text("Odrzuć") } },
            dismissButton = { TextButton(onClick = { rejecting = null }) { Text("Anuluj") } },
        )
    }
    editing?.let { entry ->
        AlertDialog(
            onDismissRequest = { editing = null; editedText = "" },
            title = { Text("Zmień wpis pamięci") },
            text = { OutlinedTextField(editedText, { editedText = it.take(AuroraMemory.MAX_TEXT) },
                label = { Text("Treść wpisu") }, minLines = 2) },
            confirmButton = {
                TextButton(onClick = {
                    val text = editedText
                    editing = null; editedText = ""
                    edit { ui.editMemoryEntry(entry.id, text); "Zmieniono wpis pamięci." }
                }, enabled = !operation && editedText.trim().length >= 3) { Text("Zapisz zmianę") }
            },
            dismissButton = { TextButton(onClick = { editing = null; editedText = "" }) { Text("Anuluj") } }
        )
    }
    if (removing != null || wiping) AlertDialog(
        onDismissRequest = { removing = null; wiping = false },
        title = { Text(if (wiping) "Wyczyścić pamięć lokalną?" else "Usunąć wpis?") },
        text = {
            Text((if (wiping) "Usuniesz zapisane wpisy i oczekujące propozycje tego projektu. " else "") +
                "Nie wpłynie to na zapis rozmów. Jeśli wpis był już cytowany w rozmowie, cytat pozostanie w jej historii.")
        },
        confirmButton = {
            TextButton(onClick = {
                val id = removing?.id
                val clear = wiping
                removing = null; wiping = false
                edit {
                    if (clear) { ui.clearMemoryEntries(); "Wyczyszczono pamięć lokalną." }
                    else if (id != null && ui.forgetEntry(id)) "Usunięto wpis z pamięci."
                    else "Nie znaleziono wpisu."
                }
            }) { Text("Usuń") }
        },
        dismissButton = { TextButton(onClick = { removing = null; wiping = false }) { Text("Anuluj") } }
    )
    if (summary) AlertDialog(
        onDismissRequest = { summary = false },
        title = { Text("Skrót bieżącej rozmowy") },
        text = {
            Column(Modifier.heightIn(max = 365.dp).verticalScroll(rememberScrollState())) {
                Text(ui.memory.ifBlank {
                    "Nie ma skrótu. Starsze wiadomości zostaną podsumowane, kiedy kontekst się zapełni. Pełny zapis pozostaje w historii."
                })
            }
        },
        confirmButton = { TextButton(onClick = { summary = false }) { Text("Zamknij") } }
    )
}


private fun memoryDate(epoch: Long): String = runCatching {
    DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(epoch))
}.getOrDefault("Nieznana data")
