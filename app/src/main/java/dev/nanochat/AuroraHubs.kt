package dev.nanochat

import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role as UiRole
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun HubSection(label:String,modifier:Modifier=Modifier) {
    Text(label,modifier.padding(top=16.dp,bottom=7.dp).semantics { heading() },
        style=MaterialTheme.typography.titleSmall,color=MaterialTheme.colorScheme.primary)
}

@Composable
internal fun HubItem(
    title:String,description:String,onClick:()->Unit,
    badge:String="",enabled:Boolean=true,first:Boolean=false,last:Boolean=false,
) {
    val radius=12.dp
    val shape=androidx.compose.foundation.shape.RoundedCornerShape(
        topStart=if(first) radius else 0.dp,topEnd=if(first) radius else 0.dp,
        bottomStart=if(last) radius else 0.dp,bottomEnd=if(last) radius else 0.dp)
    Surface(shape=shape,color=MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().heightIn(min=54.dp).clickable(enabled=enabled,role=UiRole.Button,onClick=onClick)
                .padding(horizontal=14.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                    Text(title,style=MaterialTheme.typography.titleSmall,
                        color=if(enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                    if(description.isNotBlank()) Text(description,style=MaterialTheme.typography.bodySmall,
                        color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=3,overflow=TextOverflow.Ellipsis)
                    if(badge.isNotBlank()) Text(badge,style=MaterialTheme.typography.labelSmall,
                        color=MaterialTheme.colorScheme.primary)
                }
                if(enabled) Icon(painterResource(R.drawable.ic_nav_arrow),null,
                    Modifier.padding(start=8.dp).size(20.dp),tint=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if(!last) HorizontalDivider(Modifier.padding(horizontal=14.dp),color=MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

@Composable
internal fun ToolDirectory(ui:ChatUi,onOpen:(String)->Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var sectionName by rememberSaveable { mutableStateOf<String?>(null) }
    var technicalExpanded by rememberSaveable { mutableStateOf(false) }
    var show by remember { mutableStateOf(false) }
    val section=ToolSection.entries.firstOrNull { it.name==sectionName }
    val routes=remember(query,section,technicalExpanded) { NavigationCatalog.visible(section,query,technicalExpanded) }
    val browseAll = section == null && query.isBlank()
    val technicalCount = remember { NavigationCatalog.find(ToolSection.UTILITIES,"").size }
    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(query,{ query=it.take(100) },Modifier.fillMaxWidth(),
            label={ Text("Szukaj funkcji albo skrótu") },singleLine=true,
            leadingIcon={ Icon(painterResource(R.drawable.ic_search),null,Modifier.size(20.dp)) },
            trailingIcon={ if(query.isNotBlank()) TextButton(onClick={ query="" }) { Text("Wyczyść") } })
        Row(Modifier.fillMaxWidth().padding(top=7.dp),verticalAlignment=Alignment.CenterVertically) {
            Box {
                OutlinedButton(onClick={ show=true }) { Text((section?.short ?: "Wszystkie grupy")+" ▾") }
                DropdownMenu(expanded=show,onDismissRequest={ show=false }) {
                    DropdownMenuItem(text={ Text("Wszystkie grupy") },onClick={ sectionName=null;show=false })
                    ToolSection.entries.forEach { kind ->
                        DropdownMenuItem(text={ Text(kind.label) },onClick={ sectionName=kind.name;show=false })
                    }
                }
            }
            Spacer(Modifier.width(10.dp))
            Text("Widoczne: "+routes.size,style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LazyColumn(Modifier.weight(1f),contentPadding=PaddingValues(bottom=20.dp)) {
            if(routes.isEmpty()) item {
                Text("Nic nie pasuje. Spróbuj np. „OCR”, „Tavily” albo „kalkulator”.",
                    Modifier.padding(vertical=20.dp),style=MaterialTheme.typography.bodyMedium)
            }
            ToolSection.entries.forEach { kind ->
                val group=routes.filter { it.section==kind }
                if (kind==ToolSection.UTILITIES && browseAll) item("technical-disclosure") {
                    HubItem(
                        if(technicalExpanded) "Zwiń polecenia techniczne" else "Polecenia techniczne",
                        "$technicalCount skrótów do obliczeń, tekstu, dat i plików. Znajdziesz je też przez wyszukiwanie.",
                        { technicalExpanded=!technicalExpanded }, badge=if(technicalExpanded) "Rozwinięte" else "Zwinięte",
                        first=true,last=true,
                    )
                }
                if(group.isNotEmpty()) {
                    if(kind!=ToolSection.UTILITIES || !browseAll) item("section-"+kind.name) { HubSection(kind.label) }
                    itemsIndexed(group,key={ _,it -> it.route }) { i,entry ->
                        val blocked=when {
                            ui.busy && entry.access!=ToolAccess.ALWAYS -> "Najpierw zakończ bieżącą pracę."
                            entry.access==ToolAccess.MODEL && ui.state!=ModelState.Ready -> "Wymaga gotowego modelu."
                            entry.access==ToolAccess.REPLY && ui.messages.none { it.role==Role.ASSISTANT } -> "Najpierw uzyskaj odpowiedź w czacie."
                            else -> null
                        }
                        HubItem(entry.title,entry.description,{ onOpen(entry.route) },blocked?:entry.badge,
                            enabled=blocked==null,first=i==0,last=i==group.lastIndex)
                    }
                }
            }
            if (browseAll) item("assistant-skills") {
                HubSection("Instrukcje asystentki")
                HubItem("Skille do rozmów","Przeglądaj i wybieraj instrukcje dla Aurory. To nie są narzędzia wykonawcze.",
                    { onOpen("skills") },enabled=!ui.busy,first=true,last=true)
            }
        }
    }
}

@Composable
internal fun LibraryHub(ui:ChatUi,onOpen:(String)->Unit) {
    val name=ui.projects.firstOrNull { it.id==ui.projectId }?.name ?: "Ogólny"
    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(bottom=20.dp)) {
        item { HubSection("Bieżący projekt") }
        item { HubItem("Pliki projektu","Otwórz dokumenty, obrazy i artefakty albo zaimportuj nowe.",{ onOpen("workspace") },
            "Projekt: "+name+" · pliki: "+ui.files.size,first=true) }
        item { HubItem("Projekty i kopia zapasowa","Zmień projekt, utwórz nowy lub zapisz szyfrowaną kopię.",{ onOpen("vault") },
            if(ui.busy) "Dostępne po zakończeniu bieżącej pracy" else "",enabled=!ui.busy) }
        item { HubItem("Centrum zadań","Wznów zadania projektu, przejrzyj wyniki albo porównaj oferty lub wersje pliku.",
            { onOpen("mission-center") },last=true) }
        item { HubItem("Skrzynka udostępnień","Przejrzyj tekst i pliki przesłane z innych aplikacji przez Udostępnij.",
            { onOpen(ShareWorkInbox.ROUTE) },enabled=!ui.busy,first=true,last=true) }
        item { HubSection("Wiedza i szablony") }
        item { HubItem("Teczka dowodowa","Zbierz cytaty z dokumentów lub ukończonego zadania i wyeksportuj raport.",
            { onOpen("evidence-dossier") },first=true) }
        item { HubItem("Fabryka narzędzi i Studio Artefaktów",
            "Otwórz zapisane narzędzia projektu albo wypróbuj gotowy przykład.",{ onOpen("factory") },enabled=!ui.busy) }
        item { HubItem("Pamięć lokalna","Przeglądaj fakty zapamiętane w tym projekcie.",{ onOpen("memory") }) }
        item { HubItem("Skille","Wybierz lub zaimportuj instrukcje dla asystentki.",{ onOpen("skills") },
            ui.activeSkill?.let { "Aktywny: "+it }.orEmpty(),enabled=!ui.busy,last=true) }
    }
}
 
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsHub(ui:ChatUi,onOpen:(String)->Unit) {
    val textSettings = ui.ggufSettings
    val gguf = textSettings.activeEngine == LocalTextEngine.GGUF
    val tpu = textSettings.activeEngine == LocalTextEngine.TENSOR_TPU
    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(bottom=20.dp)) {
        item {
            val language = LocalAuroraLanguage.current
            HubSection(stringResource(R.string.app_language))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = language.selected == AuroraLanguage.POLISH,
                    onClick = { language.select(AuroraLanguage.POLISH) }, label = { Text("Polski") }, enabled = !ui.busy)
                FilterChip(selected = language.selected == AuroraLanguage.ENGLISH,
                    onClick = { language.select(AuroraLanguage.ENGLISH) }, label = { Text("English") }, enabled = !ui.busy)
            }
        }
        item { HubSection(stringResource(R.string.settings_models)) }
        item {
            HubItem(stringResource(R.string.text_engine),"Gemini Nano, GGUF na CPU lub własny pakiet na Tensor G6.",
                { onOpen("text-engine") },badge=textSettings.activeEngine.label,first=true,last=true)
            Spacer(Modifier.height(8.dp))
        }
        item {
            Surface(shape=MaterialTheme.shapes.medium,color=MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(Modifier.fillMaxWidth().padding(14.dp),verticalArrangement=Arrangement.spacedBy(5.dp)) {
                    Text(if (gguf) textSettings.modelName ?: "Nie wybrano pliku GGUF"
                        else if(tpu) ui.tpuSettings.name ?: "Brak pakietu TPU" else ui.modelName ?: "Gemini Nano na urządzeniu",style=MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        AuroraRunMode.entries.forEach { mode ->
                            FilterChip(selected=ui.proMode==mode,enabled=!ui.busy,
                                onClick={ ui.chooseRunMode(mode) },label={
                                    Text(if (!gguf && !tpu) mode.label else if (mode == AuroraRunMode.QUICK) "Krócej" else "Dłużej")
                                })
                        }
                    }
                    Text(if (gguf || tpu) "Zmiana limitu długości odpowiedzi. Nie włącza systemowego trybu myślenia."
                        else if(ui.proMode==AuroraRunMode.QUICK) "Krótsze odpowiedzi bez trybu myślenia."
                        else if(ui.thinkingAvailable==true) "Dłuższe odpowiedzi z myśleniem."
                        else "Dłuższe odpowiedzi. Model nie potwierdził obsługi myślenia.",
                        style=MaterialTheme.typography.bodySmall)
                    (if (gguf) textSettings.lastPerformance else ui.lastPerformance)?.let {
                        Text("Ostatnia generacja: "+it,style=MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
        item { HubSection(stringResource(R.string.settings_connections)) }
        item { HubItem(stringResource(R.string.settings_api),"NanoGPT i OpenRouter: osobne zapytania bez historii i plików.",
            { onOpen("cloud-chat") },enabled=!ui.busy,first=true) }
        item { HubItem(stringResource(R.string.settings_search),"Ustaw domyślną wyszukiwarkę i zarządzaj kluczami API.",
            { onOpen("providers") },enabled=!ui.busy,first=true) }
        item { HubItem(stringResource(R.string.settings_images),"Pobierz lub zwolnij miejsce po modelu do obrazów offline.",
            { onOpen("image-config") },enabled=!ui.busy,last=true) }
        item { Spacer(Modifier.height(8.dp)); PrivacySettingsCard() }
        item { HubSection(stringResource(R.string.settings_conversation)) }
        item { HubItem(stringResource(R.string.settings_resume),"Nie wznawia Trybu zadania. Misja ma własne przyciski przy planie.",
            { onOpen("continue-chat") },enabled=!ui.busy&&ui.state==ModelState.Ready&&ui.messages.isNotEmpty(),first=true) }
        item { HubItem(stringResource(R.string.menu_compact),"Zachowaj podsumowanie długiej rozmowy przed kolejną odpowiedzią.",
            { onOpen("compact") },enabled=!ui.busy&&ui.state==ModelState.Ready&&ui.messages.isNotEmpty(),last=true) }
    }
}
