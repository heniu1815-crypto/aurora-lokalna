package dev.nanochat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.text.DateFormat
import java.util.Date

private enum class CenterFilter(val title: String) {
    ALL("Wszystkie"), OPEN("Otwarte"), DONE("Zakończone"), ARCHIVE("Archiwum"),
}

private fun MissionHistoryEntry.displayGoal(): String =
    runCatching { AgentWorkspaceOperation.recipe(mission.goal)?.let { (op, input) -> op.caption(input) } }
        .getOrNull() ?: mission.goal

private fun MissionHistoryEntry.rowKey(): String = "$sessionId:${mission.id}:$archived"

private fun MissionHistoryEntry.statusTitle(): String = GoalWorkflow.status(mission) ?: when {
    mission.complete && mission.steps.any { it.status == MissionStatus.SKIP || it.status == MissionStatus.PARTIAL_DONE } ->
        "Zakończono z brakami"
    mission.complete -> "Zakończono"
    mission.steps.getOrNull(mission.next)?.status == MissionStatus.BLOCKED -> "Wymaga uwagi"
    mission.steps.getOrNull(mission.next)?.status == MissionStatus.RUN && !archived -> "W trakcie"
    !mission.active -> "Plan do uruchomienia"
    else -> "Wstrzymano"
}

private fun MissionHistoryEntry.scopeTitle(): String =
    if (archived) "Archiwum · ${statusTitle()}" else statusTitle()

private fun MissionStatus.centerTitle(): String = when (this) {
    MissionStatus.WAIT -> "Do zrobienia"
    MissionStatus.RUN -> "W trakcie"
    MissionStatus.DONE -> "Wykonano"
    MissionStatus.BLOCKED -> "Wymaga uwagi"
    MissionStatus.SKIP -> "Pominięto"
    MissionStatus.MANUAL_DONE -> "Odhaczono ręcznie"
    MissionStatus.PARTIAL_DONE -> "Wynik niepełny"
}

private fun dateLabel(timestamp: Long): String =
    if (timestamp <= 0L) "" else DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(timestamp))

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MissionCenterPanel(ui: ChatUi, close: () -> Unit, openChat: () -> Unit, inline: Boolean = false) {
    var selectedKey by rememberSaveable(ui.projectId) { mutableStateOf<String?>(null) }
    var comparison by rememberSaveable(ui.projectId) { mutableStateOf(false) }
    var offerComparison by rememberSaveable(ui.projectId) { mutableStateOf(false) }
    var newGoal by rememberSaveable(ui.projectId) { mutableStateOf(false) }
    var runbooks by rememberSaveable(ui.projectId) { mutableStateOf(false) }
    var saveRunbook by rememberSaveable(ui.projectId) { mutableStateOf(false) }
    var query by rememberSaveable(ui.projectId) { mutableStateOf("") }
    var filterName by rememberSaveable(ui.projectId) { mutableStateOf(CenterFilter.ALL.name) }
    var confirmRestore by rememberSaveable(ui.projectId) { mutableStateOf(false) }
    var confirmDelete by rememberSaveable(ui.projectId) { mutableStateOf(false) }
    val projectName = ui.projects.firstOrNull { it.id == ui.projectId }?.name ?: "Ogólny"
    val entries = ui.missionHistory
    val current = entries.firstOrNull { it.rowKey() == selectedKey }
    LaunchedEffect(ui.projectId) { ui.refreshMissionHistory(); ui.refreshMobileRunbooks() }

    fun goBack() {
        when {
            newGoal -> newGoal = false
            offerComparison -> offerComparison = false
            comparison -> comparison = false
            runbooks -> runbooks = false
            selectedKey != null -> { selectedKey = null; confirmRestore = false; confirmDelete = false; saveRunbook = false }
            else -> close()
        }
    }

    val title = when {
        newGoal -> "Nowy cel"
        offerComparison -> "Porównaj oferty"
        comparison -> "Porównaj dwa pliki"
        runbooks -> "Schematy zadań"
        selectedKey != null -> "Wyniki zadania"
        else -> "Centrum zadań"
    }
    val nested = newGoal || comparison || offerComparison || runbooks || selectedKey != null
    if (inline) androidx.activity.compose.BackHandler(enabled = nested) { goBack() }
    PanelHost(inline, ::goBack) {
        val chrome = if (inline) Modifier else Modifier.safeDrawingPadding().imePadding()
        Surface(
            Modifier.fillMaxSize().then(chrome).semantics { paneTitle = title },
            color = MaterialTheme.colorScheme.background,
        ) {
            Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
                        Text("Projekt: $projectName", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (!inline || nested) TextButton(onClick = ::goBack, modifier = Modifier.heightIn(min = 48.dp)) { Text("Wstecz") }
                }
                HorizontalDivider()
                when {
                    newGoal -> LazyColumn(Modifier.weight(1f)) { item("newGoal") { GoalSetupPanel(ui, openChat) } }
                    offerComparison -> OfferMissionPanel(ui, openChat)
                    comparison -> CompareProjectFiles(ui, openChat)
                    runbooks -> MobileRunbookPanel(ui, openChat)
                    selectedKey != null && current == null -> Text("Nie znaleziono tego wpisu w bieżącym projekcie.",
                        Modifier.padding(vertical = 16.dp))
                    current != null -> MissionCenterDetails(ui, current, onOpen = {
                        if (current.archived && !current.mission.replaceable) confirmRestore = true
                        else if (ui.reopenMission(current)) openChat()
                    }, onDelete = { confirmDelete = true }, onSaveRunbook = { saveRunbook = true })
                    else -> {
                        val filter = CenterFilter.entries.firstOrNull { it.name == filterName } ?: CenterFilter.ALL
                        val visible = entries.filter { entry ->
                            val scopeMatches = when (filter) {
                                CenterFilter.ALL -> true
                                CenterFilter.OPEN -> !entry.archived && !entry.mission.replaceable
                                CenterFilter.DONE -> entry.mission.replaceable
                                CenterFilter.ARCHIVE -> entry.archived
                            }
                            scopeMatches && NavigationCatalog.matches(query,
                                entry.mission.goal + " " + entry.mission.steps.joinToString(" ") { it.title + " " + it.file.orEmpty() })
                        }.sortedWith(compareByDescending<MissionHistoryEntry> { it.updatedAt }.thenBy { it.rowKey() })
                        LazyColumn(
                            Modifier.weight(1f),
                            contentPadding = PaddingValues(top = 12.dp, bottom = 22.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            item("search") {
                                OutlinedTextField(query, { query = it.take(100) }, Modifier.fillMaxWidth(),
                                    label = { Text("Szukaj zadania lub pliku") }, singleLine = true)
                            }
                            item("filters") {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    CenterFilter.entries.forEach { option ->
                                        FilterChip(filter == option, { filterName = option.name }, label = { Text(option.title) })
                                    }
                                }
                            }
                            if (visible.isEmpty()) item("empty") {
                                Text(if (entries.isEmpty()) "Brak zadań w tym projekcie. Porównaj oferty, zestaw wersje pliku albo włącz na czacie Tryb zadania."
                                else "Nie ma zadań pasujących do tego widoku.", style = MaterialTheme.typography.bodyMedium)
                            }
                            items(visible, key = { it.rowKey() }) { entry ->
                                val mission = entry.mission
                                val details = listOf(dateLabel(entry.updatedAt), "Odhaczone: ${mission.checked}/${mission.steps.size}")
                                    .filter(String::isNotBlank).joinToString(" · ")
                                HubItem(entry.displayGoal().take(140), details, { selectedKey = entry.rowKey() },
                                    badge = entry.scopeTitle(), first = true, last = true)
                            }
                            item("advanced-heading") { HubSection("Praca ręczna") }
                            item("newGoal") {
                                HubItem("Nowy cel", "Zapisz zakres i warunek odbioru. Oceń wynik po wykonaniu kroków.",
                                    { newGoal = true }, badge = "Kryterium odbioru", first = true, last = true)
                            }
                            item("offer-comparison") {
                                HubItem("Porównaj oferty",
                                    "Wybierz od 2 do 5 plików. Zestaw oznaczone ceny i warunki ze wskazaniem źródeł w raporcie PDF.",
                                    { offerComparison = true }, badge = "Bez internetu", first = true, last = true)
                            }
                            item("comparison") {
                                HubItem("Porównaj dwa pliki",
                                    "Wybierz dwie wersje. Aurora zestawi różnice i przygotuje raport PDF.",
                                    { comparison = true }, badge = "Bez internetu", first = true, last = true)
                            }
                            item("runbooks") {
                                HubItem("Schematy zadań",
                                    "Powtórz sprawdzony plan na innych plikach. Każde uruchomienie zaczyna od podglądu.",
                                    { runbooks = true }, badge = ui.mobileRunbooks.size.toString(), first = true, last = true)
                            }
                        }
                    }
                }
            }
        }
    }
    if (saveRunbook && current != null) RunbookSaveDialog(ui, current) { saveRunbook = false }
    if (confirmRestore && current != null && current.archived && !current.mission.replaceable) {
        AlertDialog(
            onDismissRequest = { confirmRestore = false },
            title = { Text("Przywrócić zadanie do rozmowy?") },
            text = { Text("Aurora zachowa wykonane kroki i pliki. Zadanie nie ruszy automatycznie.") },
            confirmButton = { TextButton(
                enabled = !ui.busy && canRestoreArchive(ui, current),
                onClick = {
                    confirmRestore = false
                    if (ui.reopenMission(current)) openChat()
                }) { Text("Przywróć") } },
            dismissButton = { TextButton(onClick = { confirmRestore = false }) { Text("Anuluj") } },
        )
    }
    if (confirmDelete && current != null && current.archived) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Usunąć zapis z archiwum?") },
        text = { Text("Lista kroków i wyniki zapisane w tym wpisie zostaną usunięte. Pliki projektu i rozmowa pozostaną.") },
        confirmButton = { TextButton(enabled = !ui.busy, onClick = {
            confirmDelete = false
            if (ui.deleteArchivedMission(current)) selectedKey = null
        }) { Text("Usuń zapis") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Anuluj") } },
    )
}

private fun canRestoreArchive(ui: ChatUi, entry: MissionHistoryEntry): Boolean =
    ui.sessions.any { it.id == entry.sessionId } &&
        ui.missionHistory.none { it.sessionId == entry.sessionId && !it.archived && !it.mission.replaceable }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.MissionCenterDetails(
    ui: ChatUi, entry: MissionHistoryEntry, onOpen: () -> Unit, onDelete: () -> Unit, onSaveRunbook: () -> Unit,
) {
    val mission = entry.mission
    val hasChat = ui.sessions.any { it.id == entry.sessionId }
    val restorable = entry.archived && !mission.replaceable && canRestoreArchive(ui, entry)
    val offerCanSaveRunbook = !OfferMission.isPilot(mission) ||
        mission.complete && mission.steps.all { it.status == MissionStatus.DONE }
    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item("summary") {
            Text(entry.scopeTitle(), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            SelectionContainer { Text(entry.displayGoal(), style = MaterialTheme.typography.titleLarge) }
            val date = dateLabel(entry.updatedAt)
            if (date.isNotEmpty()) Text("Zapis: $date", style = MaterialTheme.typography.bodySmall)
            if (entry.archived) Text(
                if (!hasChat) "Rozmowa nie jest już dostępna. Poniżej jest zachowany zapis zadania."
                else if (!mission.replaceable && !restorable) "Rozmowa ma już inne otwarte zadanie. Możesz przejrzeć archiwalne wyniki."
                else "Podgląd archiwum. Otwieranie wyników nie ponawia wykonanych kroków.",
                style = MaterialTheme.typography.bodySmall,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (restorable || hasChat && (!entry.archived || mission.replaceable)) {
                    TextButton(onClick = onOpen, enabled = !ui.busy, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(when {
                            restorable -> "Przywróć do rozmowy"
                            entry.archived -> "Otwórz powiązaną rozmowę"
                            else -> "Otwórz rozmowę"
                        })
                    }
                }
                if (offerCanSaveRunbook) {
                    TextButton(onClick = onSaveRunbook, enabled = !ui.busy && mission.steps.none { it.status == MissionStatus.RUN },
                        modifier = Modifier.heightIn(min = 48.dp)) { Text("Zapisz jako schemat") }
                }
                if (entry.archived) TextButton(onClick = onDelete, enabled = !ui.busy,
                    modifier = Modifier.heightIn(min = 48.dp)) { Text("Usuń z archiwum") }
            }
        }
        if (mission.goalSpec != null) item("goal-review") {
            GoalReviewCard(mission, allowReview = !entry.archived && !ui.busy && ui.sessionId == entry.sessionId,
                onReview = ui::reviewMissionGoal)
        }
        itemsIndexed(mission.steps, key = { index, _ -> "step:${mission.id}:$index" }) { index, step ->
            MissionHistoryStep(ui, index, step)
        }
    }
}

@Composable
private fun MissionHistoryStep(ui: ChatUi, index: Int, step: MissionStep) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("${index + 1}. ${step.title}", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
            Text("${step.action.label} · ${step.status.centerTitle()}",
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (step.detail.isNotBlank()) Text(step.detail, style = MaterialTheme.typography.bodySmall)
            if (step.result.isNotBlank()) SelectionContainer {
                Text(if (expanded) step.result else step.result.take(260) + if (step.result.length > 260) "…" else "",
                    style = MaterialTheme.typography.bodyMedium)
            }
            if (step.result.length > 260) TextButton(onClick = { expanded = !expanded }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(if (expanded) "Zwiń wynik" else "Pokaż cały wynik")
            }
            step.file?.let { DocumentArtifactCard(ui, it) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.CompareProjectFiles(ui: ChatUi, openChat: () -> Unit) {
    var before by rememberSaveable(ui.projectId) { mutableStateOf<String?>(null) }
    var after by rememberSaveable(ui.projectId) { mutableStateOf<String?>(null) }
    var picker by rememberSaveable(ui.projectId) { mutableIntStateOf(0) }
    var query by rememberSaveable(ui.projectId) { mutableStateOf("") }
    val files = ui.files.filter {
        it.bytes <= MAX_DOCUMENT_BYTES && it.name == it.name.trim() &&
            it.name.substringAfterLast('.').lowercase() in setOf("md", "txt", "csv")
    }
    val ready = before != null && after != null && before != after &&
        files.any { it.name == before } && files.any { it.name == after }
    val openMission = ui.mission?.complete == false

    fun start(mode: MissionMode) {
        val first = before ?: return
        val second = after ?: return
        if (ready && !ui.busy && !openMission && ui.startComparison(first, second, mode)) openChat()
    }

    LazyColumn(
        Modifier.weight(1f),
        contentPadding = PaddingValues(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item("intro") {
            Text("Wybierz wersję wcześniejszą i nowszą z Plików projektu. Oryginały nie zmienią się i nie zostaną wysłane.",
                style = MaterialTheme.typography.bodyMedium)
        }
        item("inputs") {
            HubItem("Wersja wcześniejsza", before ?: "Wybierz plik TXT, Markdown lub CSV", {
                query = ""; picker = 1
            }, first = true)
            HubItem("Wersja nowsza", after ?: "Wybierz inny plik z projektu", {
                query = ""; picker = 2
            }, last = true)
        }
        item("phases") {
            HubSection("Co zrobi Aurora")
            Text(if (ui.state == ModelState.Ready)
                "1. Porówna pliki wiersz po wierszu.\n2. Opracuje najważniejsze zmiany z lokalnym modelem.\n3. Zapisze raport PDF w tym projekcie."
                else "1. Porówna pliki wiersz po wierszu.\n2. Zapisze różnice w PDF-ie bez podsumowania modelu.",
                style = MaterialTheme.typography.bodyMedium)
            Text("Do 250 wierszy w każdym pliku i 59 tys. znaków łącznie. Długi wynik może być skrócony.",
                Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (files.size < 2) Text("Potrzebujesz dwóch plików. Dodaj je w Bibliotece → Pliki projektu.",
                Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.error)
            if (openMission) Text("Ta rozmowa ma otwarte zadanie. Wróć do niego lub rozpocznij nową rozmowę.",
                Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.error)
        }
        item("action") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(onClick = { start(MissionMode.TASK) }, enabled = ready && !ui.busy && !openMission,
                    modifier = Modifier.heightIn(min = 48.dp)) { Text("Porównaj i zapisz PDF") }
                OutlinedButton(onClick = { start(MissionMode.PLAN) }, enabled = ready && !ui.busy && !openMission,
                    modifier = Modifier.heightIn(min = 48.dp)) { Text("Tylko pokaż plan") }
            }
            if (ui.busy) Text("Aurora wykonuje inną operację.", style = MaterialTheme.typography.bodySmall)
        }
    }
    if (picker != 0) {
        val opposite = if (picker == 1) after else before
        val candidates = files.filter { it.name != opposite && NavigationCatalog.matches(query, it.name) }
        AlertDialog(
            onDismissRequest = { picker = 0 },
            title = { Text(if (picker == 1) "Wersja wcześniejsza" else "Wersja nowsza") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    OutlinedTextField(query, { query = it.take(100) }, Modifier.fillMaxWidth(),
                        singleLine = true, label = { Text("Szukaj pliku") })
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (candidates.isEmpty()) item { Text("Brak pasujących plików.") }
                        items(candidates, key = { it.name }) { item ->
                            HubItem(item.name, "", {
                                if (picker == 1) before = item.name else after = item.name
                                picker = 0
                            }, first = true, last = true)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { picker = 0 }) { Text("Wróć") } },
        )
    }
}
