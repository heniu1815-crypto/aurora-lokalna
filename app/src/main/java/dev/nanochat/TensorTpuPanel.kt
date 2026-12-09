package dev.nanochat

import android.net.Uri
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

data class TensorTpuUiState(
    val available: Boolean = false,
    val name: String? = null,
    val bytes: Long? = null,
    val custom: Boolean = false,
    val probing: Boolean = false,
    val working: Boolean = false,
    val importing: Boolean = false,
    val copied: Long = 0,
    val total: Long? = null,
    val status: String? = null,
)

@Composable
internal fun TensorTpuSettingsContent(ui: ChatUi) {
    val tpu = ui.tpuSettings
    val current = ui.ggufSettings.activeEngine == LocalTextEngine.TENSOR_TPU
    var pending by rememberSaveable { mutableStateOf<Uri?>(null) }
    var remove by rememberSaveable { mutableStateOf(false) }
    var pickerProblem by remember { mutableStateOf(false) }
    val localDocument = remember { object : ActivityResultContracts.OpenDocument() {
        override fun createIntent(context: Context, input: Array<String>): Intent =
            super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
    } }
    val picker = rememberLauncherForActivityResult(localDocument) { pending = it }
    HubSection("Pakiet Tensor G6 · TPU")
    Text("Osobny silnik offline dla gotowych pakietów .litertlm na Pixela 11. GGUF nadal działa na CPU.")
    Text("Możesz wybrać gotową Gemmę albo własny tekstowy .litertlm skompilowany na Tensor G6, np. Bolt. Same pliki .tflite i GGUF nie są pakietami LiteRT-LM.")
    Text("Tryb tekstowy z krótszą instrukcją narzędziową. Nie dołącza się do AICore i nie przełącza po cichu na CPU.")
    if (!tpu.available) Text("Brak zgodnego urządzenia lub bibliotek Tensor. Ten tryb nie jest tu dostępny.",
        color=MaterialTheme.colorScheme.onSurfaceVariant)
    tpu.name?.let { name ->
        val size = tpu.bytes?.let { "%.2f GiB".format(java.util.Locale.forLanguageTag("pl-PL"), it / (1024.0 * 1024 * 1024)) }
        Text(listOfNotNull(name, size, "Własny".takeIf { tpu.custom }).joinToString(" · "), style=MaterialTheme.typography.titleSmall)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = {
            pickerProblem = false
            try { picker.launch(arrayOf("*/*")) } catch (_: Exception) { pickerProblem = true }
        }, enabled = tpu.available && !ui.busy && !tpu.working && !ui.ggufSettings.importing && !ui.ggufSettings.deleting) { 
            Text(if (tpu.name == null) "Wybierz plik TPU" else "Zmień plik TPU")
        }
        if (tpu.name != null && !current) TextButton(onClick = { remove = true },
            enabled = !ui.busy && !tpu.working) { Text("Usuń kopię") }
    }
    if (tpu.probing) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        Text("Testuję generowanie na Tensor G6…")
        TextButton(onClick = ui::cancelTpuImport) { Text("Przerwij test") }
    } else if (tpu.importing) {
        val total = tpu.total?.takeIf { it > 0L }
        if (total == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        else LinearProgressIndicator(progress={ (tpu.copied.toDouble()/total).toFloat().coerceIn(0f,1f) },modifier=Modifier.fillMaxWidth())
        Text("Skopiowano ${tpu.copied / (1024 * 1024)} MiB.")
        TextButton(onClick = ui::cancelTpuImport) { Text("Przerwij import") }
    } else if (tpu.working) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (pickerProblem) Text("Nie można otworzyć wyboru pliku.", color=MaterialTheme.colorScheme.error)
    tpu.status?.let { Text(it,style=MaterialTheme.typography.bodySmall) }
    if (!current && tpu.available && tpu.name != null) {
        TextButton(onClick = { ui.selectTextEngine(LocalTextEngine.TENSOR_TPU) },
            enabled = !ui.busy && !tpu.working && !ui.ggufSettings.importing && !ui.ggufSettings.deleting) {
            Text("Użyj modelu TPU")
        }
    }

    pending?.let { uri ->
        AlertDialog(onDismissRequest={ pending=null }, title={ Text("Przetestować ten pakiet TPU?") },
            text={ Text("Wybieraj pliki z zaufanego źródła. Aurora skopiuje plik i spróbuje wygenerować odpowiedź na Tensor G6. Nieudana próba nie zastąpi dotychczasowego modelu. Plik lokalny nie wymaga internetu.") },
            confirmButton={ TextButton(onClick={ pending=null; ui.importTpuModel(uri) },enabled=!ui.busy && !tpu.working) { Text("Kopiuj i testuj") } },
            dismissButton={ TextButton(onClick={ pending=null }) { Text("Anuluj") } })
    }
    if (remove) AlertDialog(onDismissRequest={ remove=false }, title={ Text("Usunąć kopię TPU?") },
        text={ Text("Oryginał wybrany z plików i dane projektów pozostaną bez zmian.") },
        confirmButton={ TextButton(onClick={ remove=false; ui.removeTpuModel() },enabled=!ui.busy && !current) { Text("Usuń") } },
        dismissButton={ TextButton(onClick={ remove=false }) { Text("Anuluj") } })
}
