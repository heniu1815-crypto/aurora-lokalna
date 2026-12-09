package dev.nanochat

import androidx.compose.ui.res.stringResource
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.text.NumberFormat
import java.util.Locale

enum class LocalTextEngine(val label: String) {
    AICORE("Gemini Nano · AICore"),
    GGUF("Własny model · GGUF"),
    TENSOR_TPU("Google Tensor · TPU"),
}

/** UI-safe snapshot: no filesystem paths or backend objects. Progress may not have a known total. */
data class GgufSettingsUiState(
    val activeEngine: LocalTextEngine = LocalTextEngine.AICORE,
    val available: Boolean = false,
    val modelName: String? = null,
    val modelBytes: Long? = null,
    val contextTokens: Int = 2048,
    val threads: Int = 4,
    val prefillThreads: Int = 4,
    val testing: Boolean = false,
    val benchmarkResult: String? = null,
    val experimentalAvailable: Boolean = false,
    val experimentalQualified: Boolean = false,
    val experimentalActive: Boolean = false,
    val importing: Boolean = false,
    val copiedBytes: Long = 0,
    val totalBytes: Long? = null,
    val deleting: Boolean = false,
    val status: String? = null,
    val lastPerformance: String? = null,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ColumnScope.GgufSettingsContent(ui: ChatUi) {
    val settings = ui.ggufSettings
    val changing = settings.importing || settings.deleting || settings.testing
    val canChange = !ui.busy && !changing && !ui.tpuSettings.working
    val canUseGguf = settings.available && settings.modelName != null
    var pendingUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var context by rememberSaveable(settings.contextTokens) { mutableIntStateOf(settings.contextTokens) }
    var threads by rememberSaveable(settings.threads) { mutableIntStateOf(settings.threads) }
    var prefillThreads by rememberSaveable(settings.prefillThreads) { mutableIntStateOf(settings.prefillThreads) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            error = null
            pendingUri = uri
        }
    }

    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item("engine") {
            HubSection("Aktywny silnik rozmowy")
            Column(Modifier.fillMaxWidth().selectableGroup()) {
                EngineOption(LocalTextEngine.AICORE.label,
                    "Model Google zarządzany przez Androida. Nie wymaga ręcznego importu pliku.",
                    selected = settings.activeEngine == LocalTextEngine.AICORE, enabled = canChange,
                ) { ui.selectTextEngine(LocalTextEngine.AICORE) }
                HorizontalDivider()
                EngineOption(LocalTextEngine.GGUF.label,
                    "Model tekstowy z Twojego pliku. Działa lokalnie na CPU, nie na TPU.",
                    selected = settings.activeEngine == LocalTextEngine.GGUF,
                    enabled = canChange && canUseGguf,
                ) { ui.selectTextEngine(LocalTextEngine.GGUF) }
                HorizontalDivider()
                EngineOption(LocalTextEngine.TENSOR_TPU.label, "Gotowy model LiteRT-LM na Tensor G6. Nie ładuje GGUF.",
                    selected = settings.activeEngine == LocalTextEngine.TENSOR_TPU,
                    enabled = canChange && ui.tpuSettings.available && ui.tpuSettings.name != null
                ) { ui.selectTextEngine(LocalTextEngine.TENSOR_TPU) }
            }
            if (settings.activeEngine == LocalTextEngine.AICORE) {
                Spacer(Modifier.height(8.dp))
                ModelPicker(ui)
            }
            Text(stringResource(R.string.gguf_no_mix),
                Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        item("tensor-tpu") { TensorTpuSettingsContent(ui) }
        item("model") {
            HubSection("Plik GGUF")
            val name = settings.modelName
            Text(name ?: "Nie wybrano pliku", style = MaterialTheme.typography.titleSmall)
            val bytes = settings.modelBytes
            if (bytes != null) Text("Lokalna kopia: " + ggufSize(bytes), style = MaterialTheme.typography.bodySmall)
            Text(when {
                !settings.available -> "Silnik GGUF nie jest dostępny na tym urządzeniu lub w tej kompilacji."
                name == null -> "Wybierz pojedynczy model czatu Instruct w formacie GGUF, nie część modelu ani adapter."
                settings.activeEngine == LocalTextEngine.GGUF -> "Wybrany do rozmów. Model ładuje się przy użyciu; zgodność i wydajność zależą od pliku i pamięci telefonu."
                else -> "Plik jest na urządzeniu. Wybierz GGUF powyżej, aby użyć go w rozmowie."
            }, Modifier.padding(top = 5.dp), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(onClick = {
                    error = null
                    try { picker.launch(arrayOf("*/*")) }
                    catch (_: Exception) { error = "Nie można otworzyć wyboru pliku na tym urządzeniu." }
                }, enabled = canChange && settings.available, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(if (name == null) "Wybierz plik GGUF" else "Zastąp plik GGUF")
                }
                if (name != null) TextButton(onClick = { confirmDelete = true },
                    enabled = canChange && settings.activeEngine != LocalTextEngine.GGUF,
                    modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.gguf_remove)) }
            }
            if (name != null && settings.activeEngine == LocalTextEngine.GGUF)
                Text("Aby usunąć kopię, najpierw przełącz się na AICore.", style = MaterialTheme.typography.bodySmall)

            if (settings.importing) {
                val total = settings.totalBytes?.takeIf { it > 0 }
                if (total == null) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 6.dp))
                else LinearProgressIndicator(
                    progress = { (settings.copiedBytes.toDouble() / total).toFloat().coerceIn(0f,1f) },
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                )
                Text("Kopiuję model: " + ggufSize(settings.copiedBytes) + if (total == null) "" else " / " + ggufSize(total),
                    Modifier.padding(top = 5.dp), style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = ui::cancelGgufImport,
                    modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.gguf_cancel_import)) }
            } else if (settings.deleting) LinearProgressIndicator(Modifier.fillMaxWidth())
            error?.let { Text(it,Modifier.semantics { liveRegion = LiveRegionMode.Polite },color=MaterialTheme.colorScheme.error) }
            settings.status?.let { Text(it,Modifier.padding(top = 5.dp).semantics { liveRegion = LiveRegionMode.Polite },
                style=MaterialTheme.typography.bodySmall) }
        }
        if (settings.available) item("performance") {
            HubSection("Wydajność GGUF")
            Text(stringResource(R.string.gguf_context),style=MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                (listOf(2048,4096,8192) + settings.contextTokens).distinct().sorted().forEach { n ->
                    FilterChip(context==n,{ context=n },label={ Text(n.toString()) },enabled=canChange)
                }
            }
            Text("Większy kontekst mieści więcej historii, ale zużywa więcej RAM. Na początek: 4096. Przy małym kontekście Aurora skraca budżet odpowiedzi.",
                style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(7.dp))
            Text(stringResource(R.string.gguf_threads),style=MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                (listOf(2,4,6) + settings.threads).distinct().sorted().forEach { n ->
                    FilterChip(threads==n,{ threads=n },label={ Text(n.toString()) },enabled=canChange)
                }
            }
            Text("Więcej wątków nie musi przyspieszać odpowiedzi i może zwiększać zużycie baterii.",
                style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(7.dp))
            Text(stringResource(R.string.gguf_prompt_threads),style=MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                (listOf(2,4,6,8) + prefillThreads).distinct().sorted().forEach { n ->
                    FilterChip(prefillThreads==n,{ prefillThreads=n },label={ Text(n.toString()) },enabled=canChange)
                }
            }
            Button(onClick={ ui.saveGgufConfig(context,threads); ui.saveGgufPrefillThreads(prefillThreads) },
                enabled=canChange && (context!=settings.contextTokens || threads!=settings.threads || prefillThreads!=settings.prefillThreads),
                modifier=Modifier.heightIn(min=48.dp).padding(top=7.dp)) { Text(stringResource(R.string.gguf_save)) }
            settings.lastPerformance?.let { Text("Ostatnia odpowiedź GGUF: $it",style=MaterialTheme.typography.bodySmall) }
        }
        if (canUseGguf) item("benchmark") {
            HubSection("Benchmark GGUF · CPU")
            Text("Cztery krótkie próby na tym samym modelu i zapisanych ustawieniach. Porównuję stałą pulę wątków z odtwarzaniem puli. Nic nie wysyłam do sieci.", style=MaterialTheme.typography.bodySmall)
            if (settings.testing) {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(top=8.dp))
                TextButton(onClick=ui::cancelGgufBenchmark) { Text("Przerwij benchmark") }
            } else FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                Button(onClick={ ui.runGgufBenchmark(false) },enabled=canChange && settings.activeEngine == LocalTextEngine.GGUF) {
                    Text("Test puli A/B")
                }
                if (settings.experimentalAvailable) OutlinedButton(onClick={ ui.runGgufBenchmark(true) },
                    enabled=canChange && settings.activeEngine == LocalTextEngine.GGUF) {
                    Text("Test KleidiAI A/B")
                }
            }
            if (settings.experimentalAvailable) Text("Test KleidiAI nie zmienia ustawień rozmowy. Optymalizacja może nie zadziałać na danym kwancie.",
                style=MaterialTheme.typography.bodySmall)
            if (settings.experimentalQualified) Row(verticalAlignment=Alignment.CenterVertically) {
                Switch(checked=settings.experimentalActive, onCheckedChange=ui::useTestedGgufKernels, enabled=canChange)
                Text("Używaj w rozmowie do restartu aplikacji", Modifier.padding(start=8.dp),
                    style=MaterialTheme.typography.bodySmall)
            }
            settings.benchmarkResult?.let {
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text(it,Modifier.padding(top=6.dp).semantics { liveRegion = LiveRegionMode.Polite },style=MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
    if (pendingUri != null) AlertDialog(
        onDismissRequest={ pendingUri=null },
        title={ Text(if (settings.modelName == null) "Skopiować model do Aurory?" else "Zastąpić model GGUF?") },
        text={ Text(if (settings.modelName == null)
            "Aurora utworzy prywatną kopię pliku, która może zajmować dużo miejsca. Oryginał pozostanie bez zmian."
            else "Stara kopia zostanie zastąpiona dopiero po poprawnym imporcie nowej. Oba pliki mogą chwilowo zajmować miejsce na telefonie.") },
        confirmButton={ TextButton(onClick={
            val uri = pendingUri ?: return@TextButton
            pendingUri=null
            ui.importGgufModel(uri)
        },enabled=canChange && settings.available) { Text(stringResource(R.string.gguf_copy)) } },
        dismissButton={ TextButton(onClick={ pendingUri=null }) { Text(stringResource(R.string.release_cancel)) } },
    )
    if (confirmDelete) AlertDialog(
        onDismissRequest={ confirmDelete=false },
        title={ Text(stringResource(R.string.gguf_remove_confirm)) },
        text={ Text(stringResource(R.string.gguf_remove_assurance)) },
        confirmButton={ TextButton(onClick={ confirmDelete=false; ui.removeGgufModel() },
            enabled=canChange && settings.activeEngine!=LocalTextEngine.GGUF) { Text(stringResource(R.string.gguf_remove)) } },
        dismissButton={ TextButton(onClick={ confirmDelete=false }) { Text(stringResource(R.string.release_cancel)) } },
    )
}

@Composable
private fun EngineOption(title:String, description:String, selected:Boolean, enabled:Boolean, choose:()->Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min=56.dp).selectable(selected,enabled=enabled,role=Role.RadioButton,onClick=choose)
        .padding(vertical=7.dp),verticalAlignment=Alignment.CenterVertically) {
        RadioButton(selected,onClick=null,enabled=enabled,modifier=Modifier.padding(horizontal=11.dp))
        Column(Modifier.weight(1f).padding(end=7.dp)) {
            Text(title,style=MaterialTheme.typography.titleSmall)
            Text(description,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun ggufSize(bytes:Long):String {
    if (bytes < 1024) return "${bytes.coerceAtLeast(0)} B"
    val unit = when {
        bytes >= 1024L * 1024 * 1024 -> (1024L * 1024 * 1024) to "GiB"
        bytes >= 1024L * 1024 -> (1024L * 1024) to "MiB"
        else -> 1024L to "KiB"
    }
    val formatted = NumberFormat.getNumberInstance(Locale.forLanguageTag("pl-PL")).apply { maximumFractionDigits=1 }
        .format(bytes.toDouble() / unit.first)
    return "$formatted ${unit.second}"
}
