package dev.nanochat

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.util.Locale
import kotlin.random.Random

@Composable
internal fun LocalImagePanel(settingsOnly: Boolean = false, onDismiss: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val engine = remember(context) { LocalImageEngine.get(context) }
    val scope = rememberCoroutineScope()
    var ready by remember { mutableStateOf(engine.hasModel) }
    var oldWeights by remember { mutableStateOf(engine.hasLegacyWeights) }
    var legacyConfirmation by remember { mutableStateOf(false) }
    var deleteConfirmation by remember { mutableStateOf(false) }
    var terms by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf("") }
    var prompt by remember { mutableStateOf("") }
    var seed by remember { mutableStateOf("") }
    var steps by remember { mutableIntStateOf(4) }
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var downloadProgress by remember { mutableStateOf<Float?>(null) }

    fun download() {
        job = scope.launch {
            status = "Łączę się z Hugging Face…"
            downloadProgress = 0f
            try {
                engine.download { done, total ->
                    scope.launch {
                        downloadProgress = (done.toFloat() / total).coerceIn(0f, 1f)
                        status = "Pobrano " + (done / 1_000_000) + " z " + (total / 1_000_000) + " MB."
                    }
                }
                ready = engine.hasModel
                status = "Model gotowy. Teraz działa offline."
            } catch (e: CancellationException) {
                status = "Anulowano. Ukończone pliki zostają na telefonie."
                throw e
            } catch (e: Exception) {
                status = e.message ?: "Nie udało się pobrać modelu."
            } finally { job = null; downloadProgress = null }
        }
    }

    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        val image = bitmap
        if (uri != null && image != null && job == null) job = scope.launch {
            try {
                engine.export(image, uri)
                status = "Zapisano plik PNG."
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { status = e.message ?: "Nie udało się zapisać obrazu." }
            finally { job = null }
        }
    }

    AlertDialog(
        onDismissRequest = { if (job == null) onDismiss() },
        title = { Text(if(settingsOnly) "Model obrazów" else "Generator ręczny") },
        text = {
            Column(
                Modifier.heightIn(max = 530.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("DreamShaper 8 LCM INT8 • 384 × 384 • CPU")
                if (!engine.supported) {
                    Text("Ten silnik wymaga telefonu z Androidem arm64.")
                } else {
                    if (oldWeights) TextButton(onClick = { legacyConfirmation = true }, enabled = job == null) {
                        Text("Usuń plik starego modelu i zwolnij miejsce")
                    }
                    if (!ready) {
                        Text("Pobierz około 1 GB przez Wi-Fi. Po pobraniu opisy i obrazy nie opuszczają telefonu.")
                        Button(onClick = { if (engine.accepted) download() else terms = engine.terms() },
                            enabled = job == null) { Text("Pobierz model") }
                    } else if(!settingsOnly) {
                        OutlinedTextField(
                            value = prompt, onValueChange = { prompt = it.take(420) },
                            label = { Text("Co wygenerować? (najlepiej po angielsku)") },
                            modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 4,
                            enabled = job == null
                        )
                        OutlinedTextField(
                            value = seed, onValueChange = { seed = it.filter(Char::isDigit).take(9) },
                            label = { Text("Ziarno (puste = losowe)") }, modifier = Modifier.fillMaxWidth(),
                            enabled = job == null, singleLine = true
                        )
                        TextButton(onClick = { steps = if (steps == 4) 6 else 4 }, enabled = job == null) {
                            Text(if (steps == 4) "Szybko • 4 kroki" else "Dokładniej • 6 kroków")
                        }
                        Button(onClick = {
                            val selectedSeed = seed.toIntOrNull() ?: Random.nextInt(1, 999_999_999)
                            job = scope.launch {
                                status = "Przygotowuję model i opis…"
                                try {
                                    val result = engine.generate(prompt, selectedSeed, steps) { step ->
                                        status = if (step > 0) "Generuję na telefonie: krok $step/$steps." else "Przygotowuję model i opis…"
                                    }
                                    bitmap = result.image
                                    val t = String.format(Locale.forLanguageTag("pl"), "%.1f s", result.elapsedMs / 1000.0)
                                    val load = String.format(Locale.forLanguageTag("pl"), "%.1f s", result.loadMs / 1000.0)
                                    status = "Obraz: $t. " + (if (result.warm) "Model był już w pamięci. " else "Ładowanie silnika: $load. ") + "Ziarno: $selectedSeed."
                                } catch (e: CancellationException) {
                                    status = "Anulowano generowanie."
                                    throw e
                                } catch (e: Exception) { status = e.message ?: "Generowanie nie powiodło się." }
                                finally { job = null }
                            }
                        }, enabled = job == null && prompt.isNotBlank()) { Text("Generuj 384 × 384") }
                    }
                    if (job != null) {
                        val p = downloadProgress
                        if (p == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                        else LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                    }
                    if (status.isNotBlank()) Text(status)
                    bitmap?.let {
                        Image(it.asImageBitmap(), "Wygenerowany obraz", Modifier.fillMaxWidth())
                        TextButton(onClick = { exporter.launch("Aurora-obraz.png") }, enabled = job == null) { Text("Zapisz PNG") }
                    }
                    if (ready) TextButton(onClick = { deleteConfirmation = true }, enabled = job == null) { Text("Usuń pobrany model") }
                    TextButton(onClick = { terms = engine.terms() }, enabled = job == null) { Text("Licencje i pochodzenie modelu") }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { job?.cancel() ?: onDismiss() }) { Text(if (job == null) "Zamknij" else "Anuluj") }
        }
    )
    if (terms != null) AlertDialog(
        onDismissRequest = { terms = null },
        title = { Text("Warunki używania modelu") },
        text = {
            Column(Modifier.heightIn(max = 450.dp).verticalScroll(rememberScrollState())) {
                Text("Q-Dream models by Q-P1NG — https://huggingface.co/Q-P1NG/qdream-models\n\nAurora pobiera niezmienione pliki DreamShaper 8 LCM. Używa własnego silnika próbkowania MNN i nie pobiera pełnego dekodera VAE. Używając modelu, zobowiązujesz się przestrzegać poniższych licencji i ograniczeń (w tym załącznika A).\n\n")
                Text(terms.orEmpty())
            }
        },
        confirmButton = { TextButton(onClick = {
            val needsDownload = !engine.accepted && !ready
            terms = null
            if (needsDownload) { engine.acceptTerms(); download() }
        }) { Text(if (engine.accepted) "Zamknij" else "Akceptuję i pobieram") } },
        dismissButton = { if (!engine.accepted) TextButton(onClick = { terms = null }) { Text("Nie teraz") } }
    )
    if (legacyConfirmation || deleteConfirmation) AlertDialog(
        onDismissRequest = { legacyConfirmation = false; deleteConfirmation = false },
        title = { Text("Usunąć plik modelu?") },
        text = { Text(if (legacyConfirmation) "Aurora usunie swoją kopię starego modelu. Pliki w Pobranych, zapisane obrazy i rozmowy zostaną." else "Żeby znów generować obrazy, pobierz model ponownie.") },
        confirmButton = { TextButton(onClick = {
            if (legacyConfirmation) {
                oldWeights = !engine.deleteLegacyWeights() && engine.hasLegacyWeights
                status = if (oldWeights) "Nie udało się usunąć pliku." else "Usunięto kopię starego modelu."
            } else job = scope.launch {
                try { engine.deleteModel(); ready = engine.hasModel; status = if (ready) "Nie udało się usunąć modelu." else "Usunięto model." }
                finally { job = null }
            }
            legacyConfirmation = false; deleteConfirmation = false
        }) { Text("Usuń plik") } },
        dismissButton = { TextButton(onClick = { legacyConfirmation = false; deleteConfirmation = false }) { Text("Zachowaj") } }
    )
}
