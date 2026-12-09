package dev.nanochat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

private fun MissionStatus.mark() = when(this) {
    MissionStatus.WAIT -> "☐"
    MissionStatus.RUN -> "◌"
    MissionStatus.DONE -> "✓"
    MissionStatus.BLOCKED -> "!"
    MissionStatus.SKIP -> "–"
    MissionStatus.MANUAL_DONE -> "✓"
    MissionStatus.PARTIAL_DONE -> "≈"
}
private fun MissionStatus.label() = when(this) {
    MissionStatus.WAIT -> "do zrobienia"
    MissionStatus.RUN -> "w trakcie"
    MissionStatus.DONE -> "wykonano"
    MissionStatus.BLOCKED -> "wymaga uwagi"
    MissionStatus.SKIP -> "pominięto"
    MissionStatus.MANUAL_DONE -> "odhaczone ręcznie"
    MissionStatus.PARTIAL_DONE -> "wynik niepełny"
}

@Composable
internal fun MissionChatHeading(m: Mission) {
    Text(when {
        OfferMission.isPilot(m) -> if (m.active || m.complete) "Porównanie ofert · bez internetu" else "Podgląd porównania ofert"
        m.active -> "Plan wykonania · " + m.steps.size + " kroków"
        else -> "Plan do edycji · bez uruchamiania"
    },
        style=MaterialTheme.typography.titleSmall, color=MaterialTheme.colorScheme.primary)
}

@Composable
internal fun MissionChatStep(m: Mission, i: Int, ui: ChatUi) {
    val step = m.steps[i]
    var expanded by rememberSaveable(m.id,i) { mutableStateOf(false) }
    Surface(color = if (step.status == MissionStatus.RUN) MaterialTheme.colorScheme.secondaryContainer
        else MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxWidth().padding(11.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
            Text("Krok " + (i+1) + " · " + step.status.mark() + "  " + step.title,
                style=MaterialTheme.typography.titleSmall)
            Text(step.status.label(),
                style=MaterialTheme.typography.labelSmall,
                color=MaterialTheme.colorScheme.onSurfaceVariant)
            if (step.status == MissionStatus.RUN) {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(top=6.dp))
            }
            if (step.detail.isNotBlank() && step.status == MissionStatus.PARTIAL_DONE) {
                Text(step.detail,style=MaterialTheme.typography.bodySmall)
            }
            if (step.result.isNotBlank() && step.status in setOf(MissionStatus.DONE,MissionStatus.PARTIAL_DONE)) {
                val origin = if (step.action == MissionAction.CALC) ChatEvidence.Origin.CALCULATION
                    else if (step.action == MissionAction.DRAFT) ChatEvidence.Origin.MODEL_DRAFT else ChatEvidence.Origin.OTHER
                val completion = if (step.status == MissionStatus.PARTIAL_DONE) ChatEvidence.Completion.PARTIAL
                    else ChatEvidence.Completion.COMPLETE
                ChatEvidenceLabels(completion, origin, recordedArtifact(ui, step.file))
                val limit = if (step.action in setOf(MissionAction.DRAFT, MissionAction.OFFER_REPORT)) 900 else 260
                SelectionContainer { Text(if (expanded || step.result.length <= limit) step.result else step.result.take(limit) + "…",
                    style=MaterialTheme.typography.bodySmall) }
                if (step.result.length > limit) TextButton(onClick={ expanded=!expanded }) {
                    Text(if (expanded) "Zwiń wynik" else "Pokaż cały wynik")
                }
                step.file?.let { name -> DocumentArtifactCard(ui, name) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MissionChatControls(ui: ChatUi,m: Mission) {
    var show by rememberSaveable(ui.sessionId,m.id) { mutableStateOf(false) }
    val i = m.next
    val current = m.steps.getOrNull(i)
    val blockedScope = current?.let { GoalWorkflow.scopeError(m, it) }
    val incomplete = m.steps.any { it.status in setOf(MissionStatus.SKIP,MissionStatus.PARTIAL_DONE) }
    val fixed = OfferMission.isPilot(m)
    val recordedPdf = fixed && m.steps.lastOrNull()?.let { it.action == MissionAction.EXPORT && it.file != null } == true
    Surface(color=MaterialTheme.colorScheme.surfaceVariant,shape=MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Text(GoalWorkflow.status(m) ?: when {
                recordedPdf && m.complete && incomplete -> "Raport zapisany z ograniczeniami"
                fixed && m.complete && !recordedPdf -> "Brak gotowego PDF-u"
                fixed && m.complete -> "Porównanie zakończone"
                m.complete && incomplete -> "Zakończono z brakującymi wynikami"
                m.complete -> "Zadanie zakończone"
                !m.active -> "Plan gotowy"
                ui.busy -> ui.runStatus.ifBlank { "Wykonuję zadanie…" }
                fixed && current?.status == MissionStatus.BLOCKED -> "Wymaga uwagi · krok " + (i+1)
                fixed -> "Wstrzymano · krok " + (i+1)
                else -> "Zadanie zatrzymane na kroku " + (i+1)
            },Modifier.semantics { liveRegion = LiveRegionMode.Polite },style=MaterialTheme.typography.titleSmall)
            Text(if (fixed) "Kroki bez braków: ${m.checked} z ${m.steps.size}" else m.checked.toString() + " z " + m.steps.size + " odhaczonych",
                style=MaterialTheme.typography.labelSmall)
            if (recordedPdf && m.complete && incomplete) {
                Text("PDF zawiera odczytane ustalenia i opis braków. Sprawdź wskazane źródła przed podjęciem decyzji.",
                    style = MaterialTheme.typography.bodySmall)
            }
            if (current != null && !ui.busy && m.active) {
                if (current.detail.isNotBlank()) Text(current.detail)
                if (fixed) Text("Wykonane kroki pozostają zapisane. Wznów albo ponów bieżący krok w czacie.",
                    style = MaterialTheme.typography.bodySmall)
                if (current.status == MissionStatus.BLOCKED && current.action.network && blockedScope == null) {
                    SelectionContainer { Text(current.input,style=MaterialTheme.typography.bodyMedium) }
                    Text(if (current.action == MissionAction.SEARCH)
                        "Wyszukiwarka: " + (ui.missionSearchLabel ?: "sprawdzam ustawienia…") +
                            ". Wyślę pokazaną frazę. Spróbuję otworzyć do 6 publicznych adresów i wykorzystam maksymalnie 3 strony. Nie wysyłam plików."
                    else "Odczytam wskazaną publiczną stronę bez wysyłania plików.",
                        style=MaterialTheme.typography.bodySmall)
                }
            }
            FlowRow(horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                if (ui.busy && !m.complete && m.active) TextButton(onClick=ui::stop) { Text("Wstrzymaj") }
                if (current != null && !ui.busy) {
                    when {
                        !m.active -> Button(onClick={ ui.continueMission(false) }) { Text("Wykonaj w czacie") }
                        current.status == MissionStatus.BLOCKED && blockedScope != null -> Text(blockedScope)
                        current.status == MissionStatus.BLOCKED && current.action.network ->
                            Button(onClick={ ui.approveMissionNetwork(m.id,i,current.action,current.input,ui.missionOneAtATime) },
                                enabled=current.action!=MissionAction.SEARCH || ui.missionSearchLabel!=null) {
                                Text(if(current.action == MissionAction.SEARCH) "Szukaj i czytaj" else "Odczytaj stronę")
                            }
                        !fixed && current.status == MissionStatus.BLOCKED && current.action == MissionAction.MANUAL ->
                            OutlinedButton(onClick={ ui.markMissionStep(i,false) }) { Text("Zrobione ręcznie") }
                        else -> Button(onClick={ ui.continueMission(!fixed && ui.missionOneAtATime) }) {
                            Text(if (current.status == MissionStatus.BLOCKED) "Ponów krok" else "Wznów")
                        }
                    }
                    if (!fixed && m.active && current.status == MissionStatus.BLOCKED) TextButton(onClick={ ui.markMissionStep(i,true) }) {
                        Text("Pomiń krok")
                    }
                }
                TextButton(onClick={ show=true }) { Text(if (fixed || ui.busy) "Podgląd planu" else "Kroki i ustawienia") }
            }
        }
    }
    GoalReviewCard(m, allowReview = !ui.busy, onReview = ui::reviewMissionGoal)
    if (show) MissionDetails(ui,m) { show=false }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MissionModePicker(ui: ChatUi) {
    var show by rememberSaveable(ui.sessionId) { mutableStateOf(false) }
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        MissionMode.entries.forEach { mode ->
            FilterChip(selected = ui.missionMode == mode, enabled = !ui.busy,
                onClick = { ui.chooseMissionMode(mode) }, label = { Text(mode.label) })
        }
        if (ui.missionTemplates.isNotEmpty()) {
            AssistChip(onClick = { show = true }, enabled = !ui.busy, label = { Text("Wzory") })
        }
    }
    if (show) MissionTemplatesPanel(ui) { show = false }
}

@Composable
internal fun MissionTemplatesPanel(ui: ChatUi, close: () -> Unit) {
    var chosen by remember { mutableStateOf<String?>(null) }
    var name by remember { mutableStateOf("") }
    var remove by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Wzory w tym projekcie") },
        text = {
            Column(Modifier.heightIn(max = 430.dp).verticalScroll(rememberScrollState())) {
                if (ui.mission?.complete == false) Text("Najpierw zakończ otwarty plan albo przejdź do nowej rozmowy.")
                ui.missionTemplates.forEach { item ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { chosen = item.id; name = "" }, enabled = ui.mission?.complete != false,
                            modifier = Modifier.weight(1f)) { Text(item.goal) }
                        TextButton(onClick = { remove = item.id }) { Text("Usuń") }
                    }
                }
                if (chosen != null) {
                    OutlinedTextField(name, { name = it.take(MissionPlan.GOAL) }, label = { Text("Nowe zadanie") }, maxLines = 4)
                    Text("Wzór otworzy się do edycji. Zmień stare nazwy plików lub adresy przed uruchomieniem.",
                        style = MaterialTheme.typography.bodySmall)
                    Button(onClick = { chosen?.let { ui.useMissionTemplate(it,name) }; close() },
                        enabled = name.trim().length >= 3 && ui.mission?.complete != false) { Text("Otwórz plan") }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("Gotowe") } }
    )
    val id = remove
    if (id != null) AlertDialog(onDismissRequest = { remove = null }, title = { Text("Usunąć wzór?") },
        text = { Text("Usunięcie wzoru nie zmieni wcześniej utworzonych zadań.") },
        confirmButton = { TextButton(onClick = { ui.removeMissionTemplate(id); remove = null }) { Text("Usuń wzór") } },
        dismissButton = { TextButton(onClick = { remove = null }) { Text("Anuluj") } })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MissionDetails(ui: ChatUi, m: Mission, close: () -> Unit) {
    var edit by remember(m.id) { mutableStateOf<Int?>(null) }
    var unfolded by remember(m.id) { mutableStateOf<Int?>(null) }
    var clear by remember(m.id) { mutableStateOf(false) }
    var showSave by remember(m.id) { mutableStateOf(false) }
    var showRecipeSave by remember(m.id) { mutableStateOf(false) }
    val supportsRecipe = remember(m) { m.complete && runCatching { MissionRecipes.capture(m) }.isSuccess }
    val recipeProject = ui.projectId
    val recipeConversation = ui.sessionId
    var templateName by remember(m.id) { mutableStateOf("") }
    val idx = m.next
    val current = m.steps.getOrNull(idx)
    val fixed = OfferMission.isPilot(m)
    val internet = current?.action?.network == true && current.status == MissionStatus.BLOCKED
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    AlertDialog(
        onDismissRequest = close,
        title = { Text(if (m.complete) "Lista zakończona" else "Plan zadania") },
        text = {
            Column(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(m.goal)
                if (fixed) Text("Porównanie ma stałe kroki. Aby porównać inny zestaw, rozpocznij nowe zadanie.",
                    style = MaterialTheme.typography.bodySmall)
                if (ui.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                m.steps.forEachIndexed { i, step ->
                    HorizontalDivider()
                    Text((i+1).toString() + ". " + step.status.mark() + " " + step.title,
                        style = MaterialTheme.typography.titleSmall)
                    Text(step.action.label + " · " + step.status.label(), color = muted, style = MaterialTheme.typography.labelMedium)
                    if (step.detail.isNotBlank()) Text(step.detail, color = MaterialTheme.colorScheme.primary)
                    if (step.status == MissionStatus.MANUAL_DONE || step.action == MissionAction.MANUAL) Text(step.input)
                    if (step.result.isNotBlank() && step.status in setOf(MissionStatus.DONE,MissionStatus.PARTIAL_DONE,MissionStatus.BLOCKED)) {
                        if (step.file != null) Text(step.file)
                        TextButton(onClick = { unfolded = if (unfolded == i) null else i }) {
                            Text(if (unfolded == i) "Zwiń wynik" else "Pokaż wynik")
                        }
                        if (unfolded == i) {
                            if (step.action == MissionAction.DRAFT) Text("Treść opracowana przez model. Sprawdź fakty.",
                                color = muted, style = MaterialTheme.typography.labelSmall)
                            SelectionContainer { Text(step.result, style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                    if (!fixed && !ui.busy && step.status in setOf(MissionStatus.WAIT,MissionStatus.BLOCKED)) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            TextButton(onClick = { edit = i }) { Text("Edytuj") }
                            if (!m.active || step.action == MissionAction.MANUAL) {
                                TextButton(onClick = { ui.markMissionStep(i,false) }) { Text("Odhacz ręcznie") }
                            }
                            TextButton(onClick = { ui.markMissionStep(i,true) }) { Text("Pomiń") }
                            if (i > 0) TextButton(onClick = { ui.moveMissionStep(i,-1) },
                                enabled = m.steps[i-1].status in setOf(MissionStatus.WAIT,MissionStatus.BLOCKED)) { Text("↑") }
                            if (i+1 < m.steps.size) TextButton(onClick = { ui.moveMissionStep(i,1) },
                                enabled = m.steps[i+1].status in setOf(MissionStatus.WAIT,MissionStatus.BLOCKED)) { Text("↓") }
                        }
                    }
                }
                if (!fixed && !ui.busy && m.steps.size < MissionPlan.LIMIT && !m.complete)
                    TextButton(onClick = { edit = m.steps.size }) { Text("Dodaj krok") }
                ui.missionError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (!m.complete && !ui.busy) {
                    if (!fixed) Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(ui.missionOneAtATime, { ui.toggleMissionStepwise(it) })
                        Text("Po wznowieniu wykonaj tylko jeden krok")
                    }
                    if (!m.active) Button(onClick = { ui.continueMission(!fixed && ui.missionOneAtATime); close() }) {
                        Text("Wykonaj w czacie")
                    }
                    if (m.active && (internet || current?.status == MissionStatus.BLOCKED)) {
                        Text("Decyzję o następnym kroku znajdziesz bezpośrednio w czacie.",
                            style=MaterialTheme.typography.bodySmall)
                    }
                }
                if (!ui.busy) FlowRow {
                    if (supportsRecipe) TextButton(onClick = { showRecipeSave = true }) { Text("Zapisz jako przepis offline") }
                    else if (!fixed && m.steps.any { it.status != MissionStatus.SKIP })
                        TextButton(onClick = { showSave = true }) { Text("Zapisz jako wzór") }
                    TextButton(onClick = { clear = true }) { Text("Odłóż do historii") }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("Wróć do czatu") } },
        dismissButton = { if (ui.busy) TextButton(onClick = ui::stop) { Text("Wstrzymaj") } }
    )
    if (showRecipeSave && supportsRecipe) OfflineRunbookSaveDialog(
        missionId = m.id, busy = ui.busy,
        save = { name -> ui.saveCompletedRunbook(recipeProject, recipeConversation, m.id, name) },
        close = { showRecipeSave = false },
    )
    val e = edit
    if (!fixed && e != null) {
        val step = m.steps.getOrNull(e)
        var action by remember(e) { mutableStateOf(step?.action ?: MissionAction.MANUAL) }
        var title by remember(e) { mutableStateOf(step?.title.orEmpty()) }
        var input by remember(e) { mutableStateOf(step?.input.orEmpty()) }
        var menu by remember(e) { mutableStateOf(false) }
        var error by remember(e) { mutableStateOf<String?>(null) }
        AlertDialog(onDismissRequest = { edit = null }, title = { Text("Edytuj krok") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Box {
                    TextButton(onClick = { menu = true }) { Text(action.label + " ▾") }
                    DropdownMenu(menu, { menu = false }) {
                        MissionAction.entries.filterNot { it in setOf(MissionAction.OFFER_SCAN, MissionAction.OFFER_REPORT) }
                            .forEach { item -> DropdownMenuItem(text = { Text(item.label) },
                            onClick = { action = item; menu = false }) }
                    }
                }
                OutlinedTextField(title, { title = it.take(100) }, label = { Text("Tytuł") }, singleLine = true)
                OutlinedTextField(input, { input = it.take(if (action in setOf(MissionAction.DATA, MissionAction.CHECKLIST)) AgentWorkspaceOperation.INPUT_LIMIT else 500) }, label = { Text("Dane kroku") }, maxLines = 4)
                Text(when(action) {
                    MissionAction.READ -> "Dokładna nazwa pliku MD, TXT albo CSV"
                    MissionAction.DIFF -> "Dwie nazwy MD, TXT lub CSV, każda w osobnym wierszu"
                    MissionAction.EXPORT -> "txt, md, pdf, docx, xlsx, csv albo html"
                    MissionAction.SEARCH -> "Fraza, którą zatwierdzisz przed wysłaniem"
                    MissionAction.PAGE -> "Jeden publiczny adres https://"
                    MissionAction.CALC -> "Np. (120 + 65) / 3"
                    MissionAction.DATA -> """Obiekt JSON, np. {"op":"profile","source":"dane.csv"}. Kreator jest w Narzędziach."""
                    MissionAction.CHECKLIST -> """Obiekt JSON, np. {"requirements":"wymagania.md","documents":["oferta.txt"]}."""
                    else -> "Krótko opisz, co ma powstać lub co trzeba zrobić"
                }, style = MaterialTheme.typography.bodySmall)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        }, confirmButton = { TextButton(onClick = {
            runCatching { MissionPlan.checked(MissionStep(action,title,input)) }.onSuccess {
                ui.editMissionStep(e,action,title,input); edit = null
            }.onFailure { error = it.message ?: "Dane są niepoprawne." }
        }) { Text("Zapisz") } }, dismissButton = { TextButton(onClick = { edit = null }) { Text("Anuluj") } })
    }
    if (!fixed && showSave) AlertDialog(onDismissRequest = { showSave = false }, title = { Text("Zapisz wzór zadania") },
        text = { Column {
            OutlinedTextField(templateName, { templateName = it.take(100) }, label = { Text("Nazwa wzoru") })
            Text("Zachowuje kroki i ich parametry bez wyników. Nie uruchamia żadnych narzędzi.",
                style = MaterialTheme.typography.bodySmall)
        } },
        confirmButton = { TextButton(onClick = { ui.saveMissionTemplate(templateName); showSave = false },
            enabled = templateName.trim().length >= 3) { Text("Zapisz wzór") } },
        dismissButton = { TextButton(onClick = { showSave = false }) { Text("Anuluj") } })
    if (clear) AlertDialog(onDismissRequest = { clear = false }, title = { Text("Odłożyć zadanie do historii?") },
        text = { Text("Zachowam kroki, wyniki i pliki. Otworzysz je w Bibliotece → Centrum zadań. Odłożone zadanie samo się nie wznowi.") },
        confirmButton = { TextButton(onClick = { clear = false; ui.closeMission(); close() }) { Text("Odłóż do historii") } },
        dismissButton = { TextButton(onClick = { clear = false }) { Text("Anuluj") } })
}
