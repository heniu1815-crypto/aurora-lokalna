package dev.nanochat

import androidx.compose.ui.res.stringResource
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.google.mlkit.genai.common.FeatureStatus
import dev.nanochat.ui.Nano
import dev.nanochat.ui.Shape
import dev.nanochat.ui.Space
import dev.nanochat.ui.WorkspaceNavigation
import dev.nanochat.ui.MoreDots
import dev.nanochat.ui.CopySymbol
import kotlinx.coroutines.delay

@Composable
fun ChatScreen(ui: ChatUi) {
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { ui.onResume() }
    // Declarative one-shot panel routing; existing direct routes (share, artifact, missions)
    // still enter via AssistantControls regardless of the visible destination.
    var destination by rememberSaveable { mutableStateOf<String?>(null) }
    var tab by rememberSaveable { mutableStateOf<String?>(null) }
    var openModes by rememberSaveable { mutableStateOf(false) }
    val paneStates = rememberSaveableStateHolder()
    androidx.activity.compose.BackHandler(enabled = tab != null) { tab = null }
    val keyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    Surface(color = MaterialTheme.colorScheme.background, contentColor = MaterialTheme.colorScheme.onBackground) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
            TopBar(ui, onHistory = { tab = null; destination = "history" }, onNew = { ui.newChat(); tab = null },
                onOpen = { target ->
                    if (target == "chat-modes") { tab = null; openModes = true } else destination = target
                })
            AssistantControls(ui, requested = destination, onConsumed = { destination = null })
            FactoryOverlay(ui)
            when (tab) {
                "files" -> Box(Modifier.weight(1f)) {
                    paneStates.SaveableStateProvider("files") {
                        WorkspacePanel(ui, close = { tab = null }, onArtifact = ui::previewArtifact,
                            inline = true, onLibrary = { destination = "library" })
                    }
                }
                "tasks" -> Box(Modifier.weight(1f)) {
                    paneStates.SaveableStateProvider("tasks") {
                        MissionCenterPanel(ui, close = { tab = null }, openChat = { tab = null }, inline = true)
                    }
                }
                else -> Column(Modifier.weight(1f)) {
                    paneStates.SaveableStateProvider("chat-pane") {
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                            val column = Modifier.widthIn(max = Space.content).fillMaxSize()
                            val hasThread = ui.messages.isNotEmpty() || ui.mission != null || ui.missionPlanning || ui.missionError != null || ui.missionCheckpointDamaged
                            when (val state = ui.state) {
                                ModelState.Ready -> if (hasThread) Messages(ui, column) else EmptyState(column, ui)
                                else -> if (hasThread) Messages(ui, column) else if (ui.ggufSettings.activeEngine != LocalTextEngine.AICORE) Column(column.padding(24.dp)) {
                                    if (state == ModelState.Checking) {
                                        Text(stringResource(R.string.local_model_preparing), style=MaterialTheme.typography.titleLarge)
                                        LinearProgressIndicator(Modifier.fillMaxWidth().padding(top=8.dp))
                                    } else {
                                        Text(stringResource(R.string.local_model_failed), style=MaterialTheme.typography.titleLarge)
                                        Text((state as? ModelState.Failed)?.reason ?: "Wybierz prawidłowy plik albo AICore. Narzędzia dokumentów działają też bez modelu.")
                                    }
                                } else SetupState(ui, state, column)
                            }
                        }
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            key(ui.projectId, ui.sessionId) { Composer(ui, openModes, onModesClosed = { openModes = false }) }
                        }
                    }
                }
            }
            if (!keyboardOpen) WorkspaceNavigation(tab) { tab = it }
        }
    }
}

// ---------- Top bar ----------

@Composable
private fun TopBar(ui: ChatUi, onHistory: () -> Unit, onNew: () -> Unit, onOpen: (String) -> Unit) {
    val moreDescription = stringResource(R.string.more_options)
    val c = MaterialTheme.colorScheme
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Row(
            Modifier.widthIn(max = 680.dp).fillMaxWidth()
                .padding(start = Space.l, end = 7.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Aurora", style = MaterialTheme.typography.titleLarge, color = c.onBackground,
                    modifier = Modifier.semantics { heading() })
                val project = ui.projects.firstOrNull { it.id == ui.projectId }?.name
                    ?.takeIf { ui.projectId != ProjectStore.DEFAULT }
                StatusLine(ui.state, project, ui.ggufSettings.activeEngine)
            }
            FilledTonalIconButton(onClick = onNew, enabled = !ui.busy, modifier = Modifier.size(48.dp)) {
                Icon(painterResource(R.drawable.ic_new_chat), contentDescription = stringResource(R.string.new_chat), modifier = Modifier.size(20.dp))
            }
            Box {
                var more by remember { mutableStateOf(false) }
                IconButton(onClick = { more = true }, modifier = Modifier.size(48.dp)) {
                    Box(Modifier.semantics { contentDescription = moreDescription }) { MoreDots() }
                }
                DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.menu_history)) }, enabled = !ui.busy,
                        onClick = { more = false; onHistory() })
                    DropdownMenuItem(text = { Text(stringResource(R.string.menu_task_modes)) }, enabled = !ui.busy,
                        onClick = { more = false; onOpen("chat-modes") })
                    DropdownMenuItem(text = { Text(stringResource(R.string.menu_all_tools)) }, onClick = { more = false; onOpen("directory") })
                    DropdownMenuItem(text = { Text(stringResource(R.string.settings)) }, onClick = { more = false; onOpen("settings") })
                    DropdownMenuItem(text = { Text(stringResource(R.string.menu_resume)) }, enabled = !ui.busy && ui.state == ModelState.Ready && ui.messages.isNotEmpty(),
                        onClick = { more = false; ui.continueRun() })
                    DropdownMenuItem(text = { Text(stringResource(R.string.menu_compact)) }, enabled = !ui.busy && ui.state == ModelState.Ready && ui.messages.isNotEmpty(),
                        onClick = { more = false; ui.compactNow() })
                }
            }
        }
    }
    HorizontalDivider(color = c.outlineVariant)
}

@Composable
private fun StatusLine(state: ModelState, project: String?, engine: LocalTextEngine) {
    val c = MaterialTheme.colorScheme
    val (label, dot) = when (state) {
        ModelState.Ready -> (when (engine) { LocalTextEngine.GGUF -> "GGUF · CPU"; LocalTextEngine.TENSOR_TPU -> "Tensor · TPU"; LocalTextEngine.AICORE -> stringResource(R.string.model_ready) }) to c.tertiary
        ModelState.Checking -> stringResource(R.string.model_checking) to c.onSurfaceVariant
        is ModelState.Downloading -> stringResource(R.string.model_downloading) to c.onSurfaceVariant
        ModelState.Unsupported, is ModelState.Failed -> stringResource(R.string.model_unavailable) to c.error
    }
    Row(
        Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).background(dot, CircleShape))
        Spacer(Modifier.width(6.dp))
        Text(listOfNotNull(label, project).joinToString(" · "), style = MaterialTheme.typography.labelMedium,
            color = c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private fun statusLabel(s: Int?) = when (s) {
    FeatureStatus.AVAILABLE -> "Gotowy"
    FeatureStatus.DOWNLOADING -> "Pobieranie"
    FeatureStatus.DOWNLOADABLE -> "Pobranie po wyborze"
    FeatureStatus.UNAVAILABLE -> "Niedostępny na tym telefonie"
    else -> "Sprawdzanie"
}

@Composable
internal fun ModelPicker(ui: ChatUi) {
    val c = MaterialTheme.colorScheme
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(
            onClick = { open = true },
            border = BorderStroke(1.dp, c.outline),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = c.onSurface),
            contentPadding = PaddingValues(start = Space.m, end = Space.s),
            modifier = Modifier.heightIn(min = 40.dp)
                .semantics { contentDescription = "Model: ${ui.variant.label}. Zmień model" },
        ) {
            Text(ui.variant.label, style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.width(2.dp))
            Icon(painterResource(R.drawable.ic_expand_more), null, Modifier.size(20.dp), tint = c.onSurfaceVariant)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Variant.entries.forEach { v ->
                val status = ui.variantStatus[v]
                DropdownMenuItem(
                    text = {
                        Column(Modifier.padding(vertical = Space.xs)) {
                            Text(v.label, style = MaterialTheme.typography.titleSmall)
                            Text("${v.blurb}. ${statusLabel(status)}", style = MaterialTheme.typography.bodyMedium,
                                color = c.onSurfaceVariant)
                        }
                    },
                    leadingIcon = {
                        if (v == ui.variant) Icon(painterResource(R.drawable.ic_check), "Wybrano", tint = c.primary)
                        else Spacer(Modifier.size(24.dp))
                    },
                    enabled = status != FeatureStatus.UNAVAILABLE && !ui.busy,
                    onClick = { open = false; ui.select(v) },
                )
            }
        }
    }
}

// ---------- Setup states ----------

@Composable
private fun SetupState(ui: ChatUi, s: ModelState, modifier: Modifier) {
    val t = MaterialTheme.typography
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(horizontal = Space.xl, vertical = Space.xl),
        verticalArrangement = Arrangement.spacedBy(Space.s),
    ) {
        when (s) {
            ModelState.Checking -> {
                CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
                Spacer(Modifier.height(Space.s))
                Text(stringResource(R.string.setup_checking), style = t.titleMedium)
            }
            is ModelState.Downloading -> {
                val now by produceState(SystemClock.elapsedRealtime()) {
                    while (true) { delay(15_000); value = SystemClock.elapsedRealtime() }
                }
                Text("Pobieranie Gemini Nano ${ui.variant.label}", style = t.headlineSmall, modifier = Modifier.semantics { heading() })
                Text(
                    "Usługa AICore pobiera model Gemini Nano. " +
                        "W tym czasie nadal możesz używać lokalnych narzędzi.",
                    style = t.bodyMedium, color = muted,
                )
                Spacer(Modifier.height(Space.s))
                val known = s.total > 0 && s.done > 0
                if (known) {
                    LinearProgressIndicator(progress = { (s.done.toFloat() / s.total).coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                val mins = (now - s.since) / 60_000
                Text(
                    when {
                        known -> "${size(s.done)} z ${size(s.total)}"
                        mins < 1 -> "AICore rozpoczyna pobieranie"
                        else -> "AICore pobiera już $mins min. Nie zawsze pokazuje postęp."
                    },
                    style = t.labelMedium, color = muted,
                )
                SwitchHint(ui)
                Help(ui)
            }
            ModelState.Unsupported -> {
                Text("Gemini Nano ${ui.variant.label} nie jest gotowy", style = t.headlineSmall,
                    modifier = Modifier.semantics { heading() })
                Text(
                    "Sprawdź, czy AICore jest aktualny. " +
                        "Warianty Preview mogą wymagać włączenia wersji dla deweloperów w AICore. " +
                        "Możesz też wybrać dostępny wariant stabilny.",
                    style = t.bodyMedium, color = muted,
                )
                SwitchHint(ui)
                Help(ui)
            }
            is ModelState.Failed -> {
                Text("Nie udało się uruchomić modelu", style = t.headlineSmall, modifier = Modifier.semantics { heading() })
                Text(s.reason, style = t.bodyMedium)
                SwitchHint(ui)
                Help(ui)
            }
            ModelState.Ready -> Unit
        }
    }
}

/** If the other variant is already on the phone, offer it instead of waiting. */
@Composable
private fun SwitchHint(ui: ChatUi) {
    val other = Variant.entries.firstOrNull { it != ui.variant && ui.variantStatus[it] == FeatureStatus.AVAILABLE } ?: return
    val c = MaterialTheme.colorScheme
    Surface(
        color = Nano.colors.raised, shape = Shape.card, border = BorderStroke(1.dp, c.outline),
        modifier = Modifier.fillMaxWidth().padding(top = Space.m),
    ) {
        Column(Modifier.padding(Space.l), verticalArrangement = Arrangement.spacedBy(Space.s)) {
            Text("${other.label} jest gotowy", style = MaterialTheme.typography.titleSmall, color = c.onSurface)
            Text("Możesz używać ${other.label}, zanim ${ui.variant.label} będzie gotowy. Model zmienisz również w Ustawieniach.",
                style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
            Button(onClick = { ui.select(other) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Użyj ${other.label}") }
        }
    }
}

private const val AICORE = "com.google.android.aicore"

private data class Conditions(val online: Boolean, val unmetered: Boolean, val charging: Boolean, val aicore: String?)

@Suppress("DEPRECATION")
private fun readConditions(ctx: Context): Conditions {
    val cm = ctx.getSystemService(ConnectivityManager::class.java)
    val online = cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    val charging = ctx.getSystemService(BatteryManager::class.java).isCharging
    val aicore = runCatching { ctx.packageManager.getPackageInfo(AICORE, 0).versionName ?: "zainstalowany" }.getOrNull()
    return Conditions(online, online && !cm.isActiveNetworkMetered, charging, aicore)
}

/** Starts the first intent an installed app can handle. */
private fun launch(ctx: Context, intents: List<Intent>): Boolean = intents.any { i ->
    try { ctx.startActivity(i); true } catch (_: ActivityNotFoundException) { false } catch (_: SecurityException) { false }
}

@Composable
private fun Help(ui: ChatUi) {
    val ctx = LocalContext.current
    val t = MaterialTheme.typography
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val cond by produceState(readConditions(ctx)) {
        while (true) { delay(3_000); value = readConditions(ctx) }
    }
    Column(Modifier.fillMaxWidth().padding(top = Space.xl), verticalArrangement = Arrangement.spacedBy(Space.m)) {
        Text("Co możesz sprawdzić", style = t.titleMedium, modifier = Modifier.semantics { heading() })
        Check(
            cond.unmetered,
            when {
                !cond.online -> "Brak internetu."
                cond.unmetered -> "Połączenie bez limitu danych."
                else -> "Ta sieć ma limit danych i Android może wstrzymać pobieranie. " +
                    "Spróbuj połączyć się z Wi-Fi bez limitu danych."
            },
        )
        Check(cond.charging, if (cond.charging) "Telefon się ładuje." else "Podłączenie ładowarki może pomóc w pobieraniu w tle.")
        Check(
            cond.aicore != null,
            cond.aicore?.let { "AICore jest zainstalowany (wersja $it). Jeśli nie działa, sprawdź aktualizację." }
                ?: "Nie znaleziono AICore. Sprawdź dostępność w Sklepie Play.",
        )
        Text("Jeśli długo nie ma postępu, uruchom ponownie telefon i otwórz aplikację.", style = t.bodyMedium, color = muted)
        Spacer(Modifier.height(Space.xs))
        Button(onClick = ui::prepare, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Sprawdź ponownie") }
        OutlinedButton(
            onClick = {
                launch(ctx, listOf(
                    Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$AICORE")),
                    Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$AICORE")),
                ))
            },
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) { Text("Aktualizuj AICore") }
        TextButton(
            onClick = { launch(ctx, listOf(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", AICORE, null)))) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) { Text("Ustawienia AICore") }
        Text(
            "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}, AICore ${cond.aicore ?: "missing"}, " +
                "Stan ${ui.variant.label}: ${ui.featureStatus ?: "nieznany"}",
            style = t.labelSmall, color = muted,
        )
    }
}

@Composable
private fun Check(ok: Boolean, text: String) {
    val c = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.Top) {
        Icon(
            painterResource(if (ok) R.drawable.ic_check else R.drawable.ic_attention),
            contentDescription = if (ok) "OK:" else "Wymaga uwagi:",
            tint = if (ok) c.tertiary else c.error,
            modifier = Modifier.padding(top = 2.dp).size(20.dp),
        )
        Spacer(Modifier.width(Space.m))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = c.onBackground)
    }
}

// ---------- Chat ----------

@Composable
private fun EmptyState(modifier: Modifier, ui: ChatUi) {
    dev.nanochat.ui.AuroraHome(modifier, ui::insertDraft)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Messages(ui: ChatUi, modifier: Modifier) {
    val list = key(ui.sessionId) { rememberLazyListState() }
    val m = ui.mission.takeUnless { ui.missionPlanning }
    val progressKey = m?.steps?.map { it.status }
    var showAllSteps by rememberSaveable(ui.sessionId, m?.id) { mutableStateOf(false) }
    val count = ui.messages.size
    LaunchedEffect(m?.id, ui.missionPlanning) {
        if (m != null || ui.missionPlanning) list.scrollToItem(0)
    }
    LaunchedEffect(count, progressKey) {
        if (list.firstVisibleItemIndex <= 1) list.scrollToItem(0)
    }
    // reverseLayout keeps the view pinned to the newest message while it streams,
    // and leaves it alone if the user has scrolled up.
    LazyColumn(
        modifier,
        state = list,
        reverseLayout = true,
        contentPadding = PaddingValues(horizontal = Space.l, vertical = Space.l),
        verticalArrangement = Arrangement.spacedBy(Space.xl),
    ) {
        if (ui.missionCheckpointDamaged) item("mission-damaged-checkpoint") {
            Text("Nie można odczytać zapisu zadania. Zachowano oryginał. Otwórz nową rozmowę, aby zacząć inne zadanie.",
                color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }
        ui.missionError?.let { error ->
            item("mission-error") { Text(error,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall) }
        }
        if (ui.missionPlanning) item("mission-planning") {
            Column(verticalArrangement=Arrangement.spacedBy(6.dp)) {
                Text("Układam plan i dobieram narzędzia…",style=MaterialTheme.typography.bodyMedium)
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
        if (m != null) {
            item("mission-controls-" + m.id) { MissionChatControls(ui,m) }
            val featured = if (m.complete) m.steps.indexOfLast { it.file != null || it.result.isNotBlank() } else m.next
            val shownSteps = if (showAllSteps) m.steps.indices.toList() else listOf(featured).filter { it in m.steps.indices }
            shownSteps.asReversed().forEach { i ->
                item("mission-step-" + m.id + "-" + i) { MissionChatStep(m,i,ui) }
            }
            if (m.steps.size > 1) item("mission-steps-toggle-" + m.id) {
                TextButton(onClick = { showAllSteps = !showAllSteps }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(if (showAllSteps) "Zwiń kroki" else "Pokaż wszystkie kroki (${m.steps.size})")
                }
            }
            item("mission-heading-" + m.id) { MissionChatHeading(m) }
        }
        val newestId = ui.messages.lastOrNull()?.id
        val visible = ui.messages.filter { m ->
            m.role != Role.ASSISTANT || m.action != null || m.error != null ||
                assistantText(m.text).isNotBlank() || (ui.busy && m.id == newestId && m.text.isBlank())
        }
        items(visible.asReversed(), key = { it.id }) { m ->
            Column {
                when (m.role) {
                    Role.USER -> UserBubble(m.text)
                    Role.ASSISTANT -> AssistantMessage(ui, m, canRetry = m.id == newestId && !ui.busy && ui.state == ModelState.Ready)
                    Role.TOOL -> Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = Shape.card) {
                        Column(Modifier.fillMaxWidth().padding(12.dp)) {
                            Text(toolLabel(m.tool), style = MaterialTheme.typography.labelLarge)
                            if (m.artifact != null && m.error == null) {
                                ChatEvidenceLabels(
                                    ChatEvidence.Completion.COMPLETE,
                                    if (m.artifactDraft) ChatEvidence.Origin.MODEL_DRAFT else ChatEvidence.Origin.OTHER,
                                    recordedArtifact(ui, m.artifact),
                                )
                            }
                            val toolText = if (m.tool == "generate_image") m.text.substringBefore(ImagePrompt.resultMarker) else m.text
                            var expanded by remember { mutableStateOf(false) }
                            val isEvidence = m.tool == "local_evidence"
                            SelectionContainer {
                                Text(if (expanded || toolText.length <= 250) toolText else toolText.take(250) + "…",
                                    style = MaterialTheme.typography.bodySmall)
                            }
                            if (toolText.length > 250 || isEvidence) FlowRow {
                                if (toolText.length > 250) TextButton(onClick = { expanded = !expanded }) {
                                    Text(if (expanded) "Zwiń" else if (isEvidence) "Pokaż pełne cytaty" else "Pokaż wynik")
                                }
                                if (isEvidence) TextButton(onClick = { ui.saveUtility(toolText) }, enabled = !ui.busy) { Text("Zapisz TXT") }
                            }
                            if (m.tool == "generate_image" || m.tool == "edit_image") ChatImageResult(ui, m)
                            else m.artifact?.let { name -> DocumentArtifactCard(ui, name) }
                            FactoryChatAction(ui, m.tool)
                        }
                    }
                    Role.NOTICE -> if (m.tool == "document_failed" || m.tool == "chat_failed") {
                        ErrorNote(m.text, m.id == newestId && !ui.busy && ui.state == ModelState.Ready, ui::retry)
                    } else Text(m.text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (!ui.busy && (m.role == Role.USER || m.role == Role.ASSISTANT)) {
                    MessageActions(ui, m, Modifier.align(Alignment.End))
                }
            }
        }
    }
}

@Composable
private fun MessageActions(ui: ChatUi, msg: Msg, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val isAnswer = msg.role == Role.ASSISTANT
    val text = if (isAnswer) assistantText(msg.text) else msg.text
    var expanded by remember(msg.id) { mutableStateOf(false) }
    var read by remember(msg.id) { mutableStateOf(false) }
    val conversation = ui.sessionId
    val project = ui.projectId
    var export by rememberSaveable(conversation, project, msg.id) { mutableStateOf(false) }
    fun copy() {
        context.getSystemService(android.content.ClipboardManager::class.java)
            ?.setPrimaryClip(android.content.ClipData.newPlainText("Aurora", text))
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (isAnswer && text.isNotBlank()) {
            IconButton(onClick = ::copy, modifier = Modifier.size(48.dp)) {
                Box(Modifier.semantics { contentDescription = "Kopiuj odpowiedź" }) { CopySymbol() }
            }
        }
        Box {
            IconButton(onClick = { expanded = true }, modifier = Modifier.size(48.dp)) {
                Box(Modifier.semantics { contentDescription = "Działania wiadomości" }) { MoreDots() }
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                if (!isAnswer && text.isNotBlank()) DropdownMenuItem(text = { Text("Kopiuj") }, onClick = {
                    expanded = false; copy()
                })
                if (isAnswer && text.isNotBlank()) DropdownMenuItem(text = { Text("Czytaj na głos") }, onClick = {
                    expanded = false; read = true
                })
                if (isAnswer && text.isNotBlank() && msg.action == null && msg.error == null)
                    DropdownMenuItem(text = { Text("Zapisz jako plik") }, onClick = {
                        expanded = false; export = true
                    })
                DropdownMenuItem(text = { Text("Odgałęź stąd") }, onClick = {
                    expanded = false; ui.branch(msg.id)
                })
            }
        }
    }
    if (export) FormatPicker("Zapisz tę odpowiedź", { export = false }) { format ->
        export = false
        ui.saveReply(msg.id, conversation, project, format)
    }
    if (read) ProVoicePanel(lastAnswer = text, onUseText = {
        ui.insertDraft(it); read = false
    }, onDismiss = { read = false }, openReadAloud = true)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChatImageResult(ui: ChatUi, m: Msg) {
    var setup by remember { mutableStateOf(false) }
    val name = m.artifact
    if (name == null) {
        if (m.text.startsWith("Najpierw pobierz") && !ui.busy) {
            TextButton(onClick = { setup = true }) { Text("Pobierz model obrazów") }
            if (setup) LocalImagePanel { setup = false }
        }
        return
    }
    val preview by produceState<android.graphics.Bitmap?>(null, name) {
        value = ui.imagePreview(name)
    }
    preview?.let { Image(it.asImageBitmap(), "Wygenerowany obraz", Modifier.fillMaxWidth().padding(vertical = 6.dp)) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        if (uri != null) ui.exportFile(name, uri)
    }
    var showEditor by remember(name) { mutableStateOf(false) }
    FlowRow {
        TextButton(onClick = { save.launch(name) }, enabled = !ui.busy) { Text("Zapisz PNG") }
        TextButton(onClick = { showEditor = true }, enabled = preview != null && !ui.busy) { Text("Edytuj obraz") }
    }
    if (showEditor) preview?.let { ImageEditorPanel(ui, name, it) { showEditor = false } }
    val prompt = m.text.substringAfter(ImagePrompt.resultMarker, "")
    if (prompt.isNotBlank()) {
        val ctx = LocalContext.current
        var show by remember(m.id) { mutableStateOf(false) }
        var edit by remember(m.id) { mutableStateOf<String?>(null) }
        TextButton(onClick = { show = !show }) { Text(if (show) "Ukryj prompt EN" else "Pokaż prompt EN") }
        if (show) {
            SelectionContainer { Text(prompt, style = MaterialTheme.typography.bodySmall) }
            FlowRow {
                TextButton(onClick = {
                    ctx.getSystemService(android.content.ClipboardManager::class.java)
                        ?.setPrimaryClip(android.content.ClipData.newPlainText("Prompt EN", prompt))
                }) { Text("Kopiuj") }
                TextButton(onClick = { edit = prompt }, enabled = !ui.busy) { Text("Popraw i wygeneruj") }
            }
        }
        if (edit != null) AlertDialog(
            onDismissRequest = { edit = null },
            title = { Text("Popraw prompt po angielsku") },
            text = { OutlinedTextField(
                value = edit.orEmpty(), onValueChange = { edit = it.take(420) }, minLines = 3,
                label = { Text("Prompt EN bez dodatkowych zmian") }
            ) },
            confirmButton = {
                TextButton(onClick = {
                    val text = edit.orEmpty().trim()
                    edit = null
                    ui.send("/obraz-en $text")
                }, enabled = !ui.busy && !edit.isNullOrBlank()) { Text("Generuj") }
            },
            dismissButton = { TextButton(onClick = { edit = null }) { Text("Anuluj") } }
        )
    }

}

@Composable
private fun UserBubble(text: String) {
    val c = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(start = 48.dp), horizontalArrangement = Arrangement.End) {
        Surface(color = c.primaryContainer, contentColor = c.onPrimaryContainer, shape = Shape.bubble) {
            SelectionContainer {
                Text(text, style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
            }
        }
    }
}

@Composable
private fun AssistantMessage(ui: ChatUi, m: Msg, canRetry: Boolean) {
    val c = MaterialTheme.colorScheme
    val shown = remember(m.text) { assistantText(m.text) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.s)) {
        if (shown.isNotEmpty()) {
            Text("Aurora", style = MaterialTheme.typography.labelMedium, color = c.primary)
            if (m.error == null && m.action == null) {
                val origin = if (m.tool == VerifiedChatReply.MARKER) ChatEvidence.Origin.CALCULATION
                    else ChatEvidence.Origin.MODEL_DRAFT
                val completion = if (ui.busy && ui.messages.lastOrNull()?.id == m.id)
                    ChatEvidence.Completion.PENDING else ChatEvidence.Completion.COMPLETE
                ChatEvidenceLabels(completion, origin)
            }
            SelectionContainer {
                Text(remember(shown) { markdownLite(shown) }, style = MaterialTheme.typography.bodyLarge, color = c.onBackground)
            }
        } else if (m.error == null && m.action == null && !m.text.contains("<tool>")) {
            if (ui.busy) TypingIndicator() else Text("Runda zakończona", style = MaterialTheme.typography.labelSmall)
        }
        m.action?.let { ActionCard(ui, m.id, it, m.actionState) }
        m.error?.let { ErrorNote(it, canRetry, ui::retry) }
    }
}

@Composable
private fun ActionCard(ui: ChatUi, id: Long, action: Action, state: ActionState) {
    val c = MaterialTheme.colorScheme
    val t = MaterialTheme.typography
    val ctx = LocalContext.current
    val copy = remember(action) { action.describe() }
    Surface(color = Nano.colors.raised, shape = Shape.card, border = BorderStroke(1.dp, c.outline), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = Space.l, end = Space.l, top = Space.l, bottom = Space.s)) {
            Row(verticalAlignment = Alignment.Top) {
                Icon(painterResource(copy.icon), null, Modifier.padding(top = 1.dp).size(22.dp), tint = c.primary)
                Spacer(Modifier.width(Space.m))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(copy.title, style = t.titleSmall, color = c.onSurface)
                    Text(copy.detail, style = t.bodyMedium, color = c.onSurfaceVariant)
                }
            }
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(top = Space.xs)
                    .semantics(mergeDescendants = state != ActionState.Pending) { liveRegion = LiveRegionMode.Polite },
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                when (state) {
                    ActionState.Pending -> {
                        TextButton(onClick = { ui.actionResult(id, ActionState.Dismissed) }) { Text("Odrzuć") }
                        Spacer(Modifier.width(Space.s))
                        Button(onClick = {
                            ui.actionResult(id, if (launch(ctx, action.intents())) ActionState.Done else ActionState.Failed)
                        }) { Text(copy.verb) }
                    }
                    ActionState.Done -> Outcome(R.drawable.ic_check, c.tertiary, copy.done)
                    ActionState.Failed -> Outcome(R.drawable.ic_attention, c.error, "Żadna aplikacja na telefonie nie wykona tej akcji.")
                    ActionState.Dismissed -> Text("Odrzucono", style = t.labelLarge, color = c.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun Outcome(icon: Int, tint: androidx.compose.ui.graphics.Color, text: String) {
    Icon(painterResource(icon), null, Modifier.size(18.dp), tint = tint)
    Spacer(Modifier.width(6.dp))
    Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
}

@Composable
private fun ErrorNote(message: String, canRetry: Boolean, onRetry: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val knownCompute = LocalInferenceRecovery.isComputeFailure(message)
    var details by remember(message) { mutableStateOf(false) }
    Surface(
        color = c.errorContainer, contentColor = c.onErrorContainer, shape = Shape.card,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = Space.m)) {
            Text(if (knownCompute) "Model lokalny przerwał odpowiedź." else message,
                modifier = Modifier.padding(vertical = Space.s), style = MaterialTheme.typography.bodyMedium)
            if (canRetry || knownCompute) Row(verticalAlignment = Alignment.CenterVertically) {
                if (canRetry) TextButton(onClick = onRetry, colors = ButtonDefaults.textButtonColors(contentColor = c.onErrorContainer)) {
                    Text("Ponów")
                }
                if (knownCompute) TextButton(onClick = { details = !details },
                    colors = ButtonDefaults.textButtonColors(contentColor = c.onErrorContainer)) {
                    Text(if (details) "Ukryj szczegóły" else "Szczegóły")
                }
            }
            if (knownCompute && details) SelectionContainer {
                Text(message, Modifier.padding(bottom = Space.s), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun TypingIndicator() {
    val dot = MaterialTheme.colorScheme.onSurfaceVariant
    val t = rememberInfiniteTransition(label = "typing")
    Row(
        Modifier.height(24.dp).semantics { contentDescription = "Piszę odpowiedź" },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(3) { i ->
            val a by t.animateFloat(
                initialValue = 0.25f, targetValue = 1f,
                animationSpec = infiniteRepeatable(tween(600), RepeatMode.Reverse, StartOffset(i * 150)),
                label = "dot$i",
            )
            Box(Modifier.size(7.dp).graphicsLayer { alpha = a }.background(dot, CircleShape))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Composer(ui: ChatUi, showMode: Boolean, onModesClosed: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val t = MaterialTheme.typography
    // Code pasted for /test-js is volatile; do not retain it in saved Android state.
    var input by rememberSaveable(ui.sessionId, ui.projectId, stateSaver = Saver<String, String>(
        save = { if (JsChatTrial.requested(it)) "" else it }, restore = { it }
    )) { mutableStateOf("") }
    var pendingJs by remember(ui.sessionId, ui.projectId) { mutableStateOf<String?>(null) }
    var jsHint by remember(ui.sessionId, ui.projectId) { mutableStateOf<String?>(null) }
    var editedByUser by remember(ui.sessionId, ui.projectId) { mutableStateOf(false) }
    val scopeKey = ui.projectId + ":" + ui.sessionId
    var attachments by rememberSaveable(scopeKey) { mutableStateOf(arrayListOf<android.net.Uri>()) }
    var pickerScope by rememberSaveable { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { picked ->
        if (pickerScope == scopeKey && !ui.busy && picked.isNotEmpty()) {
            val selection = (attachments + picked).distinct()
            attachments = ArrayList(selection.take(5))
            ui.clearComposerHint()
            jsHint = if (selection.size > 5) "Dodano pierwsze 5 plików. To limit jednej wiadomości." else null
        }
        pickerScope = null
    }
    LaunchedEffect(ui.draftInsertion) {
        ui.draftInsertion?.let { inserted ->
            editedByUser = false
            val starter = inserted.trimStart()
            input = if (starter.startsWith('/') && input.isNotBlank() && !input.trimStart().startsWith('/'))
                (starter.trimEnd() + " " + input.trimStart()).take(6000)
            else if (input.isBlank()) starter.take(6000)
            else if (!starter.startsWith('/')) (input.trimEnd() + "\n" + starter).take(6000)
            else input // A second command starter must not replace an already written command.
            ui.insertDraft(null)
        }
    }
    val rawInput = input.trimStart()
    val missionInput = ui.missionMode != MissionMode.CHAT && !rawInput.startsWith('/') ||
        rawInput.takeWhile { !it.isWhitespace() }.lowercase() in setOf("/zadanie", "/plan")
    val tooLong = missionInput && input.trim().length > MissionPlan.GOAL
    val canSend = input.isNotBlank() && (!ui.busy || ui.acceptsQueuedChat && attachments.isEmpty()) && (!missionInput ||
        (!ui.busy && ui.mission?.complete != false && !tooLong))
    val activeSkill = ui.activeSkill?.let { name -> presets.firstOrNull { it.name == name }?.label ?: name }
    val runLabel = listOfNotNull(
        ui.runStatus.takeIf { it.isNotBlank() && (ui.busy || ui.queuedCount > 0) },
        if (ui.queuedCount > 0) "W kolejce: ${ui.queuedCount}" else null,
    ).joinToString(" · ")
    pendingJs?.let { snippet ->
        AlertDialog(
            onDismissRequest = { pendingJs = null },
            title = { Text("Uruchomić test JavaScript?") },
            text = { Text("Pięć fikcyjnych testów funkcji mergeIntervals. Zwróć posortowaną tablicę połączonych przedziałów domkniętych, również gdy stykają się końcami. Bez załączników, historii czatu i modelu. Nie wklejaj poufnych danych. Wynik dotyczy tylko tych prób.") },
            confirmButton = {
                Button(onClick = {
                    pendingJs = null
                    if (ui.testSyntheticJsFromComposer(snippet)) input = ""
                }, enabled = !ui.busy && attachments.isEmpty()) { Text("Uruchom lokalnie") }
            },
            dismissButton = { TextButton(onClick = { pendingJs = null }) { Text("Anuluj") } }
        )
    }
    Column(Modifier.widthIn(max = Space.content).fillMaxWidth().padding(horizontal = Space.m, vertical = Space.s)) {
        (jsHint ?: ui.composerHint)?.let { hint ->
            Text(hint, Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                .semantics { liveRegion = LiveRegionMode.Polite }, color = c.error, style = t.bodySmall)
        }
        if (runLabel.isNotEmpty()) Text(
            modifier = Modifier.padding(start = Space.s, bottom = 5.dp).semantics { liveRegion = LiveRegionMode.Polite },
            text = runLabel, maxLines = 2, overflow = TextOverflow.Ellipsis,
            color = c.onSurfaceVariant, style = t.labelMedium,
        )
        Surface(
            shape = Shape.field,
            color = Nano.colors.raised,
            border = BorderStroke(1.dp, c.outline),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column {
                if (attachments.isNotEmpty()) FlowRow(Modifier.padding(horizontal = 8.dp)) {
                    val context = LocalContext.current
                    val documents = remember(context, ui.projectId) { ProDocuments(context, ui.projectId) }
                    attachments.forEachIndexed { index, uri ->
                        var display by remember(uri, scopeKey) { mutableStateOf("Plik ${index + 1}") }
                        LaunchedEffect(uri, scopeKey) {
                            display = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { documents.displayName(uri) }
                        }
                        InputChip(selected = true, enabled = !ui.busy,
                            onClick = { attachments = ArrayList(attachments.filterNot { it == uri }); ui.clearComposerHint() },
                            label = { Text(display.take(38), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Usuń załącznik: $display" })
                    }
                }
                BasicTextField(
                    value = input,
                    onValueChange = {
                        if (it.length <= 6000) {
                            input = it; editedByUser = true; jsHint = null; ui.clearComposerHint()
                        } else {
                            jsHint = "Limit wiadomości: 6000 znaków. Zachowano poprzednią treść. Dłuższy tekst dołącz jako plik."
                        }
                    },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 13.dp)
                        .heightIn(min = 45.dp).semantics { contentDescription = "Wiadomość" },
                    textStyle = t.bodyLarge.copy(color = c.onSurface),
                    cursorBrush = SolidColor(c.primary),
                    maxLines = 5,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    decorationBox = { inner ->
                        Box(Modifier.fillMaxWidth().padding(top = 11.dp, bottom = 3.dp)) {
                            if (input.isEmpty()) Text(
                                when {
                                    ui.busy && ui.missionMode != MissionMode.CHAT -> stringResource(R.string.composer_working)
                                    ui.busy -> stringResource(R.string.composer_hint)
                                    ui.missionMode != MissionMode.CHAT && ui.mission?.complete == false -> stringResource(R.string.composer_pending)
                                    ui.missionMode == MissionMode.TASK -> stringResource(R.string.composer_task)
                                    ui.missionMode == MissionMode.PLAN -> stringResource(R.string.composer_plan)
                                    ui.state != ModelState.Ready -> stringResource(R.string.composer_offline)
                                    else -> stringResource(R.string.composer_chat)
                                },
                                style = t.bodyLarge, color = c.onSurfaceVariant,
                            )
                            inner()
                        }
                    },
                )
                Row(
                    Modifier.fillMaxWidth().padding(start = 4.dp, end = 5.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = {
                        pickerScope = scopeKey
                        picker.launch(arrayOf("application/pdf", "text/*", "image/*",
                            "application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
                    }, enabled = !ui.busy, modifier = Modifier.size(48.dp)) {
                        Icon(painterResource(R.drawable.ic_attach_file), stringResource(R.string.composer_attachments), Modifier.size(20.dp))
                    }
                    if (showMode || ui.missionMode != MissionMode.CHAT)
                        ComposerMode(ui, openInitially = showMode, onClosed = onModesClosed)
                    Text(
                        if (tooLong) "Cel: do ${MissionPlan.GOAL} znaków" else activeSkill.orEmpty(),
                        modifier = Modifier.weight(1f).padding(horizontal = 3.dp),
                        style = t.labelMedium,
                        color = if (tooLong) c.error else c.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (ui.busy && ui.mission?.let { it.active && !it.complete } != true) IconButton(onClick = ui::stop, modifier = Modifier.size(48.dp)) {
                        Icon(painterResource(R.drawable.ic_stop), stringResource(R.string.composer_stop), Modifier.size(18.dp), tint = c.error)
                    }
                    if (!ui.busy || canSend) FilledIconButton(
                        onClick = {
                            jsHint = null
                            if (JsChatTrial.requested(input)) {
                                val code = JsChatTrial.code(input)
                                when {
                                    ui.busy -> jsHint = "Najpierw zakończ bieżącą pracę."
                                    attachments.isNotEmpty() -> jsHint = "Usuń załączniki przed testem JavaScript."
                                    !editedByUser || code == null -> jsHint = JsChatTrial.GUIDE
                                    else -> pendingJs = code
                                }
                            } else {
                                val accepted = if (attachments.isEmpty()) ui.submit(input) else ui.submitAttached(input, attachments.toList())
                                if (accepted) { input = ""; attachments = arrayListOf() }
                            }
                        },
                        enabled = canSend,
                        modifier = Modifier.size(48.dp),
                        shape = Shape.card,
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_send),
                            if (ui.busy) "Dodaj wiadomość do kolejki" else stringResource(R.string.composer_send),
                            Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ComposerMode(ui: ChatUi, openInitially: Boolean = false, onClosed: () -> Unit = {}) {
    var expanded by remember { mutableStateOf(openInitially) }
    LaunchedEffect(openInitially) { if (openInitially) expanded = true }
    fun closeMenu() { expanded = false; onClosed() }
    var templates by rememberSaveable(ui.sessionId) { mutableStateOf(false) }
    val c = MaterialTheme.colorScheme
    Box {
        TextButton(
            onClick = { expanded = true },
            enabled = !ui.busy,
            modifier = Modifier.heightIn(min = 48.dp)
                .semantics { contentDescription = "Tryb: ${ui.missionMode.label}. Zmień tryb" },
            contentPadding = PaddingValues(start = 9.dp, end = 5.dp),
        ) {
            Text(when (ui.missionMode) {
                MissionMode.CHAT -> "Rozmowa"
                MissionMode.PLAN -> "Tylko plan"
                MissionMode.TASK -> "Zadanie"
            })
            Icon(painterResource(R.drawable.ic_expand_more), null, Modifier.size(17.dp))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { closeMenu() }) {
            MissionMode.entries.forEach { mode ->
                DropdownMenuItem(
                    text = { Column {
                        Text(mode.label, style = MaterialTheme.typography.labelLarge)
                        Text(when (mode) {
                            MissionMode.CHAT -> "Odpowiedz w rozmowie"
                            MissionMode.PLAN -> "Pokaż kroki przed wykonaniem"
                            MissionMode.TASK -> "Zaplanuj zadanie i wykonaj dozwolone kroki"
                        }, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                    } },
                    leadingIcon = {
                        if (mode == ui.missionMode) Icon(painterResource(R.drawable.ic_check), "Wybrany tryb", tint = c.primary)
                        else Spacer(Modifier.size(24.dp))
                    },
                    onClick = { ui.chooseMissionMode(mode); closeMenu() },
                )
            }
            if (ui.missionTemplates.isNotEmpty()) {
                HorizontalDivider()
                DropdownMenuItem(text = { Text("Zapisane wzory zadań") }, onClick = { expanded = false; templates = true })
            }
        }
    }
    if (templates) MissionTemplatesPanel(ui) { templates = false; onClosed() }
}

// Nano replies in light Markdown. Render bullets, headings and **bold**; leave the rest as text.
internal fun markdownLite(text: String): AnnotatedString = buildAnnotatedString {
    val bold = SpanStyle(fontWeight = FontWeight.SemiBold)
    text.lines().forEachIndexed { i, raw ->
        if (i > 0) append('\n')
        val heading = raw.startsWith("#")
        var line = if (heading) raw.trimStart('#').trimStart() else raw
        val t = line.trimStart()
        if (t.startsWith("* ") || t.startsWith("- ")) {
            append(line.take(line.length - t.length))
            append("•  ")
            line = t.drop(2)
        }
        line.split("**").forEachIndexed { j, part ->
            if (heading || j % 2 == 1) withStyle(bold) { append(part) } else append(part)
        }
    }
}

private fun size(bytes: Long) =
    if (bytes >= 1_000_000_000) "%.1f GB".format(bytes / 1e9) else "%.0f MB".format(bytes / 1e6)
