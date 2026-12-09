package dev.nanochat

import androidx.compose.ui.res.stringResource
import android.app.Activity
import android.net.Uri
import android.content.ClipData
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun AssistantControls(ui: ChatUi, requested: String? = null, onConsumed: () -> Unit = {}) {
    var stack by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    val screen=stack.lastOrNull()
    val back:()->Unit = { stack=ArrayList(stack.dropLast(1)) }
    val push:(String)->Unit = { name -> if(stack.lastOrNull()!=name) stack=ArrayList(stack+name) }
    var sharedUris by rememberSaveable { mutableStateOf(arrayListOf<Uri>()) }
    var sharedText by rememberSaveable { mutableStateOf<String?>(null) }
    var webQuery by rememberSaveable { mutableStateOf("") }
    var webUrl by rememberSaveable { mutableStateOf("") }
    var feedUrl by rememberSaveable { mutableStateOf("") }
    var artifactName by rememberSaveable(ui.sessionId) { mutableStateOf("") }
    var imageName by rememberSaveable(ui.sessionId) { mutableStateOf<String?>(null) }
    var photo by remember { mutableStateOf<Uri?>(null) }
    var question by remember { mutableStateOf("Odczytaj tekst ze zdjęcia. Nieczytelne fragmenty oznacz jako NIECZYTELNE.") }
    var evidenceQuestion by rememberSaveable(ui.sessionId) { mutableStateOf("") }
    val panelStates = rememberSaveableStateHolder()
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { picked ->
        if (picked != null) { photo=picked; stack=arrayListOf() }
    }

    LaunchedEffect(requested) {
        if(requested!=null) {
            stack=when(requested) {
                "chat" -> arrayListOf()
                "files" -> arrayListOf("library")
                else -> arrayListOf(requested)
            }
            onConsumed()
        }
    }

    LaunchedEffect(ui.proEntry, ui.busy) {
        val entry = ui.proEntry ?: return@LaunchedEffect
        if (!ui.busy) {
            if (entry.feature == ProEntryActions.WEB_SEARCH) webQuery = entry.text.orEmpty()
            if (entry.feature == ProEntryActions.WEB_READER) webUrl = entry.text.orEmpty()
            if (entry.feature == ProEntryActions.WEB_FEED) feedUrl = entry.text.orEmpty()
            if (entry.feature == "artifact") artifactName = entry.text.orEmpty()
            sharedText = if (entry.feature == ProEntryActions.DOCS && entry.uris.isEmpty()) entry.text else null
            sharedUris = ArrayList(entry.uris)
            if (entry.feature == ProEntryActions.PROJECT) {
                stack=arrayListOf()
                ui.openLatestProject()
            } else if (entry.feature == "artifact" && stack.lastOrNull() in setOf("workspace","mission-center")) push("artifact")
            else stack=arrayListOf(entry.feature)
            ui.acceptProEntry(null)
        }
    }

    fun open(name:String) {
        when(name) {
            "artifact-create" -> { stack=arrayListOf(); ui.insertDraft("/artefakt ") }
            "factory" -> { stack=arrayListOf(); ui.showFactory() }
            "image-generate" -> { stack=arrayListOf(); ui.insertDraft("Wygeneruj obraz: ") }
            "image-analysis" -> photoPicker.launch("image/*")
            "compact" -> { stack=arrayListOf(); ui.compactNow() }
            "continue-chat" -> { stack=arrayListOf(); ui.continueRun() }
            ProEntryActions.WEB_SEARCH -> { webQuery=""; push(name) }
            ProEntryActions.WEB_READER -> { webUrl=""; push(name) }
            ProEntryActions.WEB_FEED -> { feedUrl=""; push(name) }
            ProEntryActions.DOCS -> { sharedUris=arrayListOf(); sharedText=null; push(name) }
            "evidence" -> { evidenceQuestion=""; push(name) }
            else -> push(name)
        }
    }

    // Keep an Internet result screen alive only while a reader is stacked above it.
    if(screen==ProEntryActions.WEB_SEARCH || screen==ProEntryActions.WEB_READER && stack.dropLast(1).lastOrNull()==ProEntryActions.WEB_SEARCH) {
        WebSearchPanel(
            initialQuery = webQuery, onSettingsChanged = ui::refreshMissionSearch,
            onReadUrl = { webUrl=it; push(ProEntryActions.WEB_READER) },
            onDismiss = { if(stack.lastOrNull()==ProEntryActions.WEB_SEARCH) back() },
        )
    }
    if(screen==ProEntryActions.WEB_FEED || screen==ProEntryActions.WEB_READER && stack.dropLast(1).lastOrNull()==ProEntryActions.WEB_FEED) {
        WebFeedPanel(workspace=ui.currentWorkspace,onReadUrl={ webUrl=it; push(ProEntryActions.WEB_READER) },
            onDismiss={ if(stack.lastOrNull()==ProEntryActions.WEB_FEED) { feedUrl=""; back() } }, initialUrl=feedUrl)
    }

    when (screen) {
        "directory" -> panelStates.SaveableStateProvider("directory") {
            Panel(stringResource(R.string.tools),back) { ToolDirectory(ui,::open) }
        }
        "data-workbench" -> Panel("Pracownia danych",back) {
            DataWorkbenchContent(ui,onSubmitted={ stack=arrayListOf() })
        }
        "requirements-workbench" -> Panel("Kontrola wymagań",back) {
            RequirementsWorkbenchContent(ui,onSubmitted={ stack=arrayListOf() })
        }
        "library" -> Panel(stringResource(R.string.library),back) { LibraryHub(ui,::open) }
        "mission-center" -> panelStates.SaveableStateProvider("mission-center") {
            MissionCenterPanel(ui,back,openChat={ stack=arrayListOf() })
        }
        "evidence-dossier" -> EvidenceDossierPanel(ui,onClose=back)
        "revision-studio" -> RevisionStudioPanel(ui,onClose=back)
        "settings" -> Panel(stringResource(R.string.settings),back) { SettingsHub(ui,::open) }
        "cloud-chat" -> CloudChatPanel(onClose=back)
        ShareWorkInbox.ROUTE -> {
            val context = LocalContext.current
            val inbox = remember(context) { ShareWorkInbox(context.applicationContext) }
            val shownProject = ui.projectId
            ShareWorkInboxPanel(inbox, shownProject,
                ui.projects.firstOrNull { it.id == shownProject }?.name ?: "Projekt domyślny",
                ui.currentWorkspace, onClose = back,
                onFilesSaved = { files -> if (ui.projectId == shownProject) files.forEach(ui::recordProFile) },
                onDraftText = { text -> if (ui.projectId == shownProject) { ui.insertDraft(text); stack = arrayListOf() } })
        }

        "text-engine" -> Panel(stringResource(R.string.text_engine),back) { GgufSettingsContent(ui) }
        "history" -> HistoryPanel(ui,back)
        "skills" -> SkillsPanel(ui,back)
        "memory" -> PersonalMemoryPanel(ui,back)
        "workspace" -> WorkspacePanel(ui,back,onArtifact={ name -> artifactName=name; push("artifact") })
        "providers" -> SearchProviderSettings(ui::refreshMissionSearch,back)
        "image-config" -> LocalImagePanel(onDismiss=back,settingsOnly=true)
        "image-lab" -> LocalImagePanel(onDismiss=back)
        "image-edit" -> Panel("Edytuj obraz",back) {
            val files=ui.files.filter { it.name.endsWith(".png",true) }
            if(files.isEmpty()) Text("W projekcie nie ma jeszcze obrazów PNG. Wygeneruj obraz w czacie.")
            LazyColumn(Modifier.weight(1f)) {
                items(files,key={it.name}) { file ->
                    HubItem(file.name,"Oryginał pozostanie bez zmian.",{
                        imageName=file.name;push("image-editor")
                    },first=true,last=true)
                }
            }
        }
        "image-editor" -> imageName?.let { name -> ProjectImageEditor(ui,name,back) }
        "export-reply" -> FormatPicker("Zapisz odpowiedź jako plik",back) { ui.saveLastReply(it) }
        "pdf-create" -> CreatePdfPanel(ui,back,onStart={ stack=arrayListOf() })
        "journal" -> JournalPanel(ui,back)
        ProEntryActions.WEB_READER -> WebReaderPanel(
            workspace=ui.currentWorkspace,initialUrl=webUrl,onFileSaved=ui::recordProFile,
            onDismiss={ back(); webUrl="" },
        )
        ProEntryActions.DOCS, "docs-folder" -> if (sharedText.isNullOrBlank() || sharedUris.isNotEmpty())
            ProDocumentsPanel(onClose={ back(); sharedUris=arrayListOf();sharedText=null },
                startInFolder = screen=="docs-folder",
                initialUris=sharedUris,onUseText={ ui.insertDraft(it);stack=arrayListOf() },
                onFileSaved=ui::recordProFile,workspace=ui.currentWorkspace,projectId=ui.projectId)
        ProEntryActions.VOICE -> ProVoicePanel(
            lastAnswer=ui.messages.lastOrNull { it.role==Role.ASSISTANT }?.let { assistantText(it.text) }.orEmpty(),
            onUseText={ ui.insertDraft(it);stack=arrayListOf() },onDismiss=back)
        ProEntryActions.REMINDERS -> ProRemindersPanel(onDismiss=back)
        ProEntryActions.SCAN -> ScanStudioPanel(workspace=ui.currentWorkspace,onFileSaved=ui::recordProFile,onDismiss=back)
        "artifact" -> WorkspaceArtifactPreview(ui,artifactName) { back();artifactName="" }
        "forms" -> FormStudioPanel(workspace=ui.currentWorkspace,onFileSaved=ui::recordProFile,onDismiss=back)
        "evidence" -> AskEvidencePanel(ui,evidenceQuestion,{ evidenceQuestion=it },onOpenFolder={
            sharedUris=arrayListOf();sharedText=null;push("docs-folder")
        },close={ back() },onAsk={ stack=arrayListOf() })
        "workflow" -> ProWorkflowPanel(onDismiss=back,onFileSaved=ui::recordProFile,workspace=ui.currentWorkspace)
        "vault" -> ProVaultPanel(ui.projects,ui.projectId,{ ui.switchProject(it);back() },{ ui.createProject(it);back() },
            ui::refreshAfterRestore,back)
    }

    if(screen?.startsWith("utility:")==true) ToolsPanel(ui,back,screen.substringAfter(':'))

    if (screen==ProEntryActions.DOCS && !sharedText.isNullOrBlank() && sharedUris.isEmpty()) {
        val incoming=sharedText.orEmpty()
        AlertDialog(onDismissRequest={ sharedText=null;back() },title={ Text("Tekst udostępniony Aurorze") },
            text={ Text(incoming.take(500)+if(incoming.length>500) "…" else "") },
            confirmButton={ TextButton(onClick={
                ui.insertDraft(incoming);sharedText=null;stack=arrayListOf()
            }) { Text("Wstaw do czatu") } },
            dismissButton={ TextButton(onClick={ sharedText=null;back() }) { Text(stringResource(R.string.release_cancel)) } })
    }
    photo?.let { uri ->
        AlertDialog(onDismissRequest={ photo=null },title={ Text("Analizuj zdjęcie") },
            text={ OutlinedTextField(question,{ question=it },label={ Text("Pytanie o zdjęcie") },maxLines=4) },
            confirmButton={ TextButton(onClick={ photo=null;ui.analyzeImage(uri,question) },
                enabled=question.isNotBlank()&&!ui.busy) { Text("Analizuj") } },
            dismissButton={ TextButton(onClick={ photo=null }) { Text(stringResource(R.string.release_cancel)) } })
    }
    ui.notice?.let { text ->
        AlertDialog(onDismissRequest=ui::dismissNotice,title={ Text("Aurora Lokalna") },text={ Text(text) },
            confirmButton={ TextButton(onClick=ui::dismissNotice) { Text("OK") } })
    }
}

@Composable
private fun JournalPanel(ui:ChatUi,close:()->Unit) {
    Panel("Dziennik działań",close) {
        Text("Operacje zapisane w tej rozmowie.",style=MaterialTheme.typography.bodySmall)
        val results=ui.messages.filter { it.role==Role.TOOL || it.role==Role.NOTICE }.asReversed()
        if(results.isEmpty()) Text("Nie wykonano tu jeszcze narzędzi.")
        LazyColumn(Modifier.weight(1f)) {
            items(results,key={it.id}) { msg ->
                ListItem(headlineContent={ Text(if(msg.role==Role.NOTICE) "Komunikat" else toolLabel(msg.tool)) },
                    supportingContent={
                        Column {
                            msg.artifact?.let { Text("Plik: "+it) }
                            androidx.compose.foundation.text.selection.SelectionContainer {
                                Text(msg.text.substringBefore(ImagePrompt.resultMarker).take(4500))
                            }
                        }
                    })
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun ProjectImageEditor(ui:ChatUi,name:String,close:()->Unit) {
    val result by produceState<Result<android.graphics.Bitmap?>?>(null,name,ui.projectId) {
        value=try { Result.success(ui.imagePreview(name)) }
            catch(e:CancellationException) { throw e }
            catch(e:Exception) { Result.failure(e) }
    }
    val image=result?.getOrNull()
    if(image!=null) ImageEditorPanel(ui,name,image,close)
    else AlertDialog(onDismissRequest=close,title={ Text("Edytuj obraz") },
        text={ Text(if(result==null) "Wczytuję obraz…" else "Nie można odczytać obrazu.") },
        confirmButton={ TextButton(onClick=close) { Text("Wstecz") } })
}

@Composable
private fun AskEvidencePanel(ui: ChatUi, question:String, onQuestion:(String)->Unit,
    onOpenFolder: () -> Unit, close: () -> Unit, onAsk:()->Unit) {
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Zapytaj dokumenty") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Aurora szuka w indeksie bieżącego projektu. Zobaczysz cytat, nazwę pliku i miejsce w dokumencie, nie odpowiedź z pamięci.")
                OutlinedTextField(question, { onQuestion(it.take(EvidenceAnswer.MAX_QUESTION)) }, minLines = 2,
                    label = { Text("Np. Jaki termin podano w umowie?") }, modifier = Modifier.fillMaxWidth())
                TextButton(onClick = onOpenFolder) { Text("Wybierz folder i utwórz indeks") }
            }
        },
        confirmButton = { TextButton(enabled = !ui.busy && question.isNotBlank(), onClick = {
            onAsk(); ui.send("/akta " + question.trim())
        }) { Text("Zapytaj") } },
        dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.release_cancel)) } }
    )
}

@Composable
internal fun FormatPicker(title: String, close: () -> Unit, pick: (ExportFormat) -> Unit) {
    AlertDialog(onDismissRequest = close, title = { Text(title) }, text = {
        Column { ExportFormat.entries.forEach { f ->
            TextButton(onClick = { close(); pick(f) }) { Text(f.ext.uppercase()) }
        } }
    }, confirmButton = {}, dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.release_cancel)) } })
}

@Composable
private fun ToolsPanel(ui: ChatUi, close: () -> Unit, initial:String? = null) {
    var query by rememberSaveable { mutableStateOf("") }
    var group by rememberSaveable { mutableStateOf("Wszystkie") }
    var selected by rememberSaveable(initial) { mutableStateOf(initial) }
    var input by rememberSaveable { mutableStateOf("") }
    var result by rememberSaveable { mutableStateOf("") }
    var running by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val current = selected?.let(GeneralTools::tool)
    Panel(current?.title ?: "Narzędzia ogólne", close) {
        if (current == null) {
            Text("${GeneralTools.catalog.size} narzędzi offline. Nie potrzebują modelu AI.", style=MaterialTheme.typography.bodySmall)
            OutlinedTextField(query, { query=it }, label={Text("Szukaj narzędzia")}, singleLine=true, modifier=Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                (listOf("Wszystkie")+GeneralTools.catalog.map { it.group }.distinct()).forEach { item ->
                    FilterChip(selected=group==item,onClick={group=item},label={Text(item)})
                }
            }
            val shown = GeneralTools.catalog.filter { (group == "Wszystkie" || it.group == group) &&
                (it.title.contains(query.trim(),true) || it.id.contains(query.trim(),true) || it.hint.contains(query.trim(),true)) }
            LazyColumn(Modifier.weight(1f)) {
                if(shown.isEmpty()) item { Text("Brak pasujących narzędzi.") }
                items(shown,key={it.id}) { tool ->
                    ListItem(headlineContent={Text(tool.title)}, supportingContent={Text(tool.hint,maxLines=2)},
                        modifier=Modifier.clickable { selected=tool.id; input=""; result=""; notice=""; failed=false })
                    HorizontalDivider()
                }
            }
        } else {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Text(current.hint)
                Text("/${current.id} · dostępne też w czacie", style=MaterialTheme.typography.labelSmall,
                    color=MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(input,{input=it.take(64000);notice=""},label={Text("Wejście")},
                    minLines=2,maxLines=7, modifier=Modifier.fillMaxWidth(),enabled=!running)
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    Button(onClick={
                        running=true; result=""; failed=false; notice=""
                        scope.launch {
                            try { result=ui.runUtility(current.id,input) }
                            catch(e:CancellationException) { throw e }
                            catch(e:Exception) { failed=true; result=e.message ?: "Nie udało się wykonać narzędzia." }
                            finally { running=false }
                        }
                    }, enabled=!running && (input.isNotEmpty() || current.id=="analizuj-tekst")) { Text(if(running) "Wykonuję…" else "Wykonaj") }
                    TextButton(onClick={input=current.example; result=""; notice=""; failed=false},enabled=!running){Text("Przykład")}
                }
                if(result.isNotEmpty()) {
                    Text(if(failed) "Sprawdź dane" else "Wynik", style=MaterialTheme.typography.titleSmall)
                    androidx.compose.foundation.text.selection.SelectionContainer {
                        Text(result, color=if(failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                    }
                    if(!failed) Row {
                        TextButton(onClick={
                            context.getSystemService(android.content.ClipboardManager::class.java)
                                ?.setPrimaryClip(ClipData.newPlainText("Aurora",result))
                            notice="Skopiowano wynik."
                        }) { Text("Kopiuj") }
                        TextButton(onClick={ui.saveUtility(result)}) { Text("Zapisz TXT") }
                    }
                    if(notice.isNotEmpty()) Text(notice,style=MaterialTheme.typography.labelSmall)
                }
            }
            if(initial==null) TextButton(onClick={selected=null},enabled=!running) { Text("Wróć do listy") }
        }
    }
}

@Composable
internal fun PanelHost(inline: Boolean, onClose: () -> Unit, content: @Composable () -> Unit) {
    if (inline) content() else Dialog(onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false), content = content)
}

@Composable
internal fun Panel(title: String, onClose: () -> Unit, inline: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    PanelHost(inline, onClose) {
        val chrome = if (inline) Modifier else Modifier.safeDrawingPadding().imePadding()
        Surface(Modifier.fillMaxSize().then(chrome), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                Row(Modifier.fillMaxWidth().padding(vertical=4.dp),
                    verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                    Text(title,Modifier.weight(1f).padding(end=8.dp),style=MaterialTheme.typography.headlineSmall)
                    if (!inline) TextButton(onClick=onClose,modifier=Modifier.heightIn(min=48.dp)) { Text("Wstecz") }
                }
                HorizontalDivider()
                Spacer(Modifier.height(9.dp))
                content()
            }
        }
    }
}

@Composable
private fun SkillsPanel(ui: ChatUi, close: () -> Unit) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(ui::importSkill) }
    var query by rememberSaveable { mutableStateOf("") }
    var favoritesOnly by rememberSaveable { mutableStateOf(false) }
    val catalog = remember { presets.associateBy { it.name } }
    val groups = ui.skills.filter { skill ->
        val p = catalog[skill.name]
        (!favoritesOnly || skill.name in ui.favorites) && query.trim().let { q ->
            q.isEmpty() || skill.name.contains(q, true) || p?.label?.contains(q, true)==true || p?.group?.contains(q,true)==true
        }
    }.groupBy { catalog[it.name]?.group ?: "Własne" }
    Panel("Biblioteka skilli", close) {
        Text("${presets.size} wbudowanych. Wybierz jeden, żeby go włączyć dla kolejnych zadań.")
        OutlinedTextField(query, { query = it }, label = { Text("Szukaj skilla") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Row {
            TextButton(onClick = { picker.launch(arrayOf("*/*")) }, enabled = !ui.busy) { Text("Importuj") }
            TextButton(onClick = { favoritesOnly = !favoritesOnly }) { Text(if (favoritesOnly) "Wszystkie" else "Ulubione") }
            TextButton(onClick = { ui.useSkill(null) }, enabled = !ui.busy && ui.activeSkill != null) { Text("Wyłącz") }
        }
        LazyColumn(Modifier.weight(1f)) {
            if (groups.isEmpty()) item { Text("Nie znaleziono skilli.") }
            groups.forEach { (group, skills) ->
                item(key = "group-$group") {
                    Text(group, Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                }
                items(skills, key = { it.name }) { skill ->
                    val p = catalog[skill.name]
                    Row(Modifier.fillMaxWidth().clickable(enabled = !ui.busy) { ui.useSkill(skill.name); close() }.padding(vertical = 6.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        RadioButton(selected = ui.activeSkill == skill.name, onClick = null)
                        Column(Modifier.weight(1f).padding(start = 10.dp)) {
                            Text(p?.label ?: skill.name, style = MaterialTheme.typography.bodyLarge)
                            Text(skill.body.take(115), maxLines = 2, style = MaterialTheme.typography.labelSmall)
                        }
                        val fav = skill.name in ui.favorites
                        TextButton(onClick = { ui.toggleFavorite(skill.name) }) { Text(if (fav) "★" else "☆") }
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
private fun HistoryPanel(ui: ChatUi, close: () -> Unit) {
    var rename by remember { mutableStateOf<SessionInfo?>(null) }
    var delete by remember { mutableStateOf<SessionInfo?>(null) }
    var title by remember { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    Panel("Rozmowy", close) {
        Button(onClick = { ui.newChat(); close() }, enabled = !ui.busy) { Text("Nowa rozmowa") }
        if (ui.busy) Text("Zatrzymaj bieżącą pracę, zanim zmienisz rozmowę.",style=MaterialTheme.typography.bodySmall)
        OutlinedTextField(query,{ query=it.take(100) },Modifier.fillMaxWidth().padding(vertical=6.dp),
            label={ Text("Szukaj rozmowy") },singleLine=true)
        val sessions=ui.sessions.filter { NavigationCatalog.matches(query,it.title) }
        LazyColumn(Modifier.weight(1f)) {
            if(sessions.isEmpty()) item { Text("Brak pasujących rozmów.",Modifier.padding(vertical=12.dp)) }
            items(sessions,key={it.id}) { session ->
                var menu by remember(session.id) { mutableStateOf(false) }
                Row(Modifier.fillMaxWidth(),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).heightIn(min=56.dp).clickable(enabled=!ui.busy) {
                        ui.openSession(session.id);close()
                    }.padding(vertical=8.dp)) {
                        Text(session.title,style=MaterialTheme.typography.titleSmall)
                        val stamp=DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT).format(Date(session.updated))
                        Text(if(session.id==ui.sessionId) "Bieżąca · "+stamp else stamp,style=MaterialTheme.typography.labelSmall)
                    }
                    OverflowMenu("Działania rozmowy: "+session.title,menu,{ menu=it }, !ui.busy) {
                        DropdownMenuItem(text={ Text("Zmień nazwę") },onClick={ menu=false;rename=session;title=session.title })
                        DropdownMenuItem(text={ Text("Usuń rozmowę") },onClick={ menu=false;delete=session })
                    }
                }
                HorizontalDivider()
            }
        }
    }
    rename?.let { s ->
        AlertDialog(onDismissRequest = { rename = null }, title = { Text("Zmień nazwę rozmowy") },
            text = { OutlinedTextField(title, { title = it }, label = { Text("Tytuł") }, singleLine = true) },
            confirmButton = { TextButton(onClick = { ui.renameSession(s.id, title); rename = null }, enabled = title.isNotBlank()) { Text("Zapisz") } },
            dismissButton = { TextButton(onClick = { rename = null }) { Text(stringResource(R.string.release_cancel)) } })
    }
    delete?.let { s ->
        AlertDialog(onDismissRequest = { delete = null }, title = { Text("Usunąć rozmowę?") },
            text = { Text("Usunąć rozmowę „${s.title}” i jej zapis? Zadania pozostaną w Centrum zadań, a pliki bez zmian.") },
            confirmButton = { TextButton(onClick = { ui.deleteSession(s.id); delete = null }) { Text("Usuń") } },
            dismissButton = { TextButton(onClick = { delete = null }) { Text(stringResource(R.string.release_cancel)) } })
    }
}

@Composable
internal fun WorkspacePanel(ui: ChatUi, close: () -> Unit, onArtifact:(String)->Unit, inline: Boolean = false, onLibrary: (() -> Unit)? = null) {
    val context = LocalContext.current
    var exporting by rememberSaveable { mutableStateOf<String?>(null) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var converting by rememberSaveable { mutableStateOf<String?>(null) }
    var risk by remember { mutableStateOf<Pair<String, WorkspaceFile>?>(null) }
    var overwrite by remember { mutableStateOf<Pair<String, String>?>(null) }

    var body by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    var failure by remember { mutableStateOf<String?>(null) }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(ui::importFile) }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val file = exporting
        val uri = result.data?.data
        if (result.resultCode == Activity.RESULT_OK && uri != null && file != null) ui.exportFile(file, uri)
        exporting = null
    }
    fun share(file: WorkspaceFile, view: Boolean = false) {
        val uri = ui.shareFile(file.name) ?: return
        val type = if (file.name.endsWith(".png", true)) "image/png" else ExportFormat.fromName(file.name)?.mime ?: "application/octet-stream"
        val intent = if (view) Intent(Intent.ACTION_VIEW).setDataAndType(uri, type)
            else Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri)
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        intent.clipData = ClipData.newRawUri(file.name, uri)
        runCatching { context.startActivity(if (view) intent else Intent.createChooser(intent, "Udostępnij ${file.name}")) }
            .onFailure { failure = "Nie ma aplikacji do otwarcia. Użyj opcji Zapisz kopię." }
    }
    var query by rememberSaveable(ui.projectId) { mutableStateOf("") }
    val project=ui.projects.firstOrNull { it.id==ui.projectId }?.name ?: "Ogólny"
    Panel(stringResource(R.string.navigation_files), close, inline) {
        Text(project,style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.primary)
        OutlinedTextField(query,{ query=it.take(100) },Modifier.fillMaxWidth().padding(top=5.dp),
            label={ Text("Szukaj pliku") },singleLine=true)
        Row(horizontalArrangement=Arrangement.spacedBy(4.dp)) {
            TextButton(onClick={ importer.launch(arrayOf("text/*","application/pdf","application/octet-stream")) },
                enabled=!ui.busy) { Text("Importuj") }
            TextButton(onClick={ editing="";name="";body="";failure=null },enabled=!ui.busy) { Text("Nowy dokument") }
        }
        onLibrary?.let { open -> TextButton(onClick=open) { Text("Projekty i pamięć") } }
        failure?.let { Text(it,color=MaterialTheme.colorScheme.error) }
        val visible=ui.files.filter { NavigationCatalog.matches(query,it.name) }
        if(visible.isEmpty()) Text(if(ui.files.isEmpty()) "Nie ma tu jeszcze plików. Zaimportuj notatkę lub zapisz wynik z czatu."
            else "Brak pasujących plików.",style=MaterialTheme.typography.bodySmall)
        LazyColumn(Modifier.weight(1f),contentPadding=PaddingValues(bottom=10.dp)) {
            items(visible,key={it.name}) { f ->
                val ext=f.name.substringAfterLast('.').lowercase()
                val isText=ext in setOf("md","txt","csv")
                var menu by remember(f.name) { mutableStateOf(false) }
                Row(Modifier.fillMaxWidth(),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).heightIn(min=58.dp).clickable(enabled=!ui.busy) {
                        if(ext=="html" || ext=="pdf") onArtifact(f.name)
                        else if(!isText) risk="open" to f
                        else runCatching { body=ui.readDocument(f.name);name=f.name;editing=f.name;failure=null }
                            .onFailure { failure=it.message }
                    }.padding(top=9.dp,bottom=9.dp,end=4.dp)) {
                        Text(f.name,style=MaterialTheme.typography.titleSmall)
                        val hint=if(ext=="html" || ext=="pdf") " · Podgląd" else if(isText) " · Edycja" else ""
                        Text(ext.uppercase()+" · "+fileSize(f.bytes)+hint,style=MaterialTheme.typography.labelSmall,
                            color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    OverflowMenu("Działania pliku: "+f.name,menu,{ menu=it },!ui.busy) {
                        DropdownMenuItem(text={ Text("Zapisz kopię") },onClick={
                            menu=false;exporting=f.name
                            exporter.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                                .setType(if(ext=="png") "image/png" else ExportFormat.fromName(f.name)?.mime ?: "application/octet-stream")
                                .putExtra(Intent.EXTRA_TITLE,f.name))
                        })
                        if(isText) DropdownMenuItem(text={ Text("Konwertuj bez AI") },onClick={ menu=false;converting=f.name })
                        DropdownMenuItem(text={ Text("Udostępnij") },onClick={ menu=false;risk="share" to f })
                        HorizontalDivider()
                        DropdownMenuItem(text={ Text("Usuń plik") },onClick={ menu=false;risk="delete" to f })
                    }
                }
                HorizontalDivider()
            }
        }
    }
    risk?.let { (action, file) ->
        val title = when (action) {
            "delete" -> "Usunąć plik?"
            "open" -> "Otworzyć w innej aplikacji?"
            else -> "Udostępnić plik?"
        }
        AlertDialog(onDismissRequest = { risk = null }, title = { Text(title) },
            text = { Text(when (action) {
                "delete" -> "${file.name} zostanie trwale usunięty z bieżącego projektu."
                "open" -> "Wybrana aplikacja dostanie dostęp do pliku ${file.name}."
                else -> "Przekażesz kopię ${file.name} do wybranej aplikacji lub odbiorcy."
            }) },
            dismissButton = { TextButton(onClick = { risk = null }) { Text(stringResource(R.string.release_cancel)) } },
            confirmButton = { TextButton(enabled = !ui.busy, onClick = {
                risk = null
                if (action == "delete") ui.deleteWorkspaceFile(file.name) else share(file, action == "open")
            }) { Text(when (action) { "delete" -> "Usuń plik"; "open" -> "Otwórz"; else -> "Wybierz odbiorcę" }) } })
    }
    converting?.let { file ->
        FormatPicker("Konwertuj $file", { converting = null }) { ui.convertFile(file, it) }
    }
    editing?.let { original ->
        Panel(if (original.isEmpty()) "Nowy dokument" else "Edycja dokumentu", { editing = null }) {
            OutlinedTextField(name, { name = it }, label = { Text("Nazwa pliku (.md, .txt lub .csv)") }, enabled = original.isEmpty(),
                singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(body, { body = it }, modifier = Modifier.fillMaxWidth().weight(1f).padding(vertical = 12.dp),
                label = { Text("Treść dokumentu") })
            failure?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Button(onClick = {
                if (original.isEmpty() && ui.files.any { it.name == name }) failure = "Taki plik już istnieje."
                else if (name.substringAfterLast('.').lowercase() !in setOf("md","txt","csv")) failure = "Użyj .md, .txt lub .csv."
                else if (original.isNotEmpty()) overwrite = name to body
                else if (ui.saveDocument(name, body)) editing = null
            }, enabled = !ui.busy && name.isNotBlank()) { Text("Zapisz dokument") }
        }
    }
    overwrite?.let { (path, contents) ->
        AlertDialog(onDismissRequest = { overwrite = null }, title = { Text("Nadpisać dokument?") },
            text = { Text("Dotychczasowa treść pliku $path zostanie zastąpiona.") },
            dismissButton = { TextButton(onClick = { overwrite = null }) { Text(stringResource(R.string.release_cancel)) } },
            confirmButton = { TextButton(enabled = !ui.busy, onClick = {
                overwrite = null
                if (ui.saveDocument(path, contents)) editing = null
            }) { Text("Nadpisz $path") } })
    }
}

@Composable
private fun OverflowMenu(label:String,open:Boolean,onOpen:(Boolean)->Unit,enabled:Boolean,content:@Composable ColumnScope.()->Unit) {
    Box {
        IconButton(onClick={ onOpen(true) },enabled=enabled,modifier=Modifier.size(48.dp)) {
            Text("⋮",style=MaterialTheme.typography.titleLarge,
                modifier=Modifier.semantics { contentDescription=label })
        }
        DropdownMenu(expanded=open,onDismissRequest={ onOpen(false) },content=content)
    }
}
private fun fileSize(size:Long):String = when {
    size<1024 -> "$size B"
    size<1024*1024 -> (size/1024).toString()+" kB"
    else -> java.text.NumberFormat.getNumberInstance().apply { maximumFractionDigits=1 }.format(size/1048576.0)+" MB"
}

@Composable
private fun WorkspaceArtifactPreview(ui: ChatUi,name: String,close: () -> Unit) {
    val workspace = ui.currentWorkspace
    if (name.endsWith(".pdf", ignoreCase = true) && workspace != null) {
        WorkspacePdfPreview(workspace, name, close)
        return
    }
    val read by produceState<Result<String>?>(null,name,workspace?.root) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { workspace?.readArtifact(name) ?: error("Nie znaleziono pliku projektu.") }
        }
    }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/html")) { uri ->
        if (uri != null) ui.exportFile(name,uri)
    }
    val html = read?.getOrNull()
    if (html != null) ArtifactPreview(name,html,close,onExport={ exporter.launch(name) })
    else AlertDialog(onDismissRequest=close,title={ Text(stringResource(R.string.artifact_preview)) }, text={
        Text(read?.exceptionOrNull()?.message ?: "Wczytuję podgląd…")
    }, confirmButton={ TextButton(onClick=close) { Text(stringResource(R.string.release_close)) } })
}

@Composable
private fun CreatePdfPanel(ui: ChatUi, close: () -> Unit, onStart: () -> Unit) {
    var brief by rememberSaveable(ui.sessionId) { mutableStateOf("") }
    Panel(stringResource(R.string.pdf_panel), close) {
        Text(stringResource(R.string.pdf_explain),
            style = MaterialTheme.typography.bodyMedium)
        OutlinedTextField(
            brief, { brief = it.take(5900) },
            Modifier.fillMaxWidth().padding(vertical = 12.dp).weight(1f),
            label = { Text(stringResource(R.string.pdf_description)) },
        )
        Button(onClick = {
            if (ui.submit("/pdf " + brief.trim())) onStart()
        }, enabled = brief.isNotBlank() && ui.state == ModelState.Ready && !ui.busy) { Text(stringResource(R.string.pdf_generate)) }
        Text(stringResource(R.string.pdf_where),
            Modifier.padding(vertical = 10.dp), style = MaterialTheme.typography.bodySmall)
    }
}
