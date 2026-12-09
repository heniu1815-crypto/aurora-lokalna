package dev.nanochat

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.Locale

internal class ProPolishReader(context: Context) {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var voice: Voice? = null
    private var serial = 0
    private var active = ""
    private var chunks = emptyList<String>()
    private var index = 0
    private var at = 0
    private var offset = 0
    private var closed = false
    var playing by mutableStateOf(false)
        private set
    var paused by mutableStateOf(false)
        private set
    var ready by mutableStateOf(false)
        private set
    var status by mutableStateOf("")
        private set
    var speed by mutableFloatStateOf(1f)
        private set

    fun initialize() {
        if (tts != null || closed) return
        status = "Sprawdzam polski głos offline…"
        tts = TextToSpeech(app) { code ->
            main.post {
                if (closed) return@post
                val engine = tts
                if (code != TextToSpeech.SUCCESS || engine == null) {
                    status = "Nie udało się uruchomić systemowego czytania."
                    return@post
                }
                val installed = runCatching { engine.voices.orEmpty() }.getOrDefault(emptySet())
                    .filter { it.locale.language == "pl" && !it.isNetworkConnectionRequired &&
                        TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty() }
                    .sortedWith(compareByDescending<Voice> { it.locale.country == "PL" }.thenByDescending { it.quality })
                voice = installed.firstOrNull { candidate ->
                    runCatching { engine.setVoice(candidate) == TextToSpeech.SUCCESS &&
                        engine.voice?.name == candidate.name && engine.voice?.isNetworkConnectionRequired == false }.getOrDefault(false)
                }
                ready = voice != null
                status = if (ready) "Polski głos offline gotowy." else "Brak zainstalowanego polskiego głosu offline. Dodaj go w ustawieniach syntezy mowy Androida."
                engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) = Unit
                    override fun onDone(utteranceId: String?) {
                        main.post {
                            if (utteranceId != active || !playing || closed) return@post
                            index++
                            at = 0
                            say()
                        }
                    }
                    @Deprecated("Compatibility callback")
                    override fun onError(utteranceId: String?) = playbackError(utteranceId)
                    override fun onError(utteranceId: String?, errorCode: Int) = playbackError(utteranceId)
                    override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
                        main.post { if (utteranceId == active && playing && !closed) at = offset + start }
                    }
                })
            }
        }
    }

    private fun playbackError(id: String?) {
        main.post {
            if (id == active && playing && !closed) {
                halt()
                status = "Odtwarzanie offline nie powiodło się. Sprawdź zainstalowany polski głos."
            }
        }
    }

    fun play(text: String) {
        if (!ready || text.isBlank()) return
        halt()
        chunks = ProVoiceNotes.speechChunks(text)
        if (chunks.isNotEmpty()) { playing = true; say() }
    }

    private fun say() {
        if (index >= chunks.size) {
            playing = false
            paused = false
            active = ""
            status = "Koniec czytania."
            return
        }
        val safeVoice = voice
        val engine = tts
        if (safeVoice == null || engine == null ||
            !runCatching { engine.voice?.name == safeVoice.name && engine.voice?.isNetworkConnectionRequired == false }.getOrDefault(false)
        ) {
            halt()
            ready = false
            status = "Polski głos offline nie jest już dostępny."
            return
        }
        val original = chunks[index]
        val bounded = at.coerceIn(0, original.lastIndex)
        offset = if (bounded > 0 && Character.isLowSurrogate(original[bounded])) bounded - 1 else bounded
        active = "aurora-voice-${++serial}"
        status = "Czytam offline…"
        engine.setSpeechRate(speed)
        val result = engine.speak(original.substring(offset), TextToSpeech.QUEUE_FLUSH, null, active)
        if (result != TextToSpeech.SUCCESS) playbackError(active)
    }

    fun pace(newSpeed: Float) {
        speed = newSpeed.coerceIn(.6f, 1.6f)
    }

    fun applyPace() {
        if (playing) { pause(); resume() }
    }

    fun halt() {
        playing = false
        paused = false
        active = ""
        index = 0
        at = 0
        offset = 0
        tts?.stop()
        if (ready) status = "Polski głos offline gotowy."
    }

    fun pause() {
        if (!playing) return
        playing = false
        paused = true
        active = ""
        tts?.stop()
        status = "Pauza. Jeśli system nie wskazuje słowa, wznowię od początku bieżącego zdania."
    }

    fun resume() {
        if (!paused || !ready) return
        paused = false
        playing = true
        say()
    }

    fun close() {
        closed = true
        halt()
        tts?.shutdown()
        tts = null
        main.removeCallbacksAndMessages(null)
    }
}

/** Dictation and recording live on the device; no audio or transcript goes to a network service. */
@Composable
internal fun ProVoicePanel(
    lastAnswer: String,
    onUseText: (String) -> Unit,
    onDismiss: () -> Unit,
    openReadAloud: Boolean = false,
) {
    val context = LocalContext.current
    val current = LocalLifecycleOwner.current
    val recognition = remember(context) { ProVoiceRecognition(context) }
    val fileRecognition = remember(context) { ProVoiceFileRecognition(context) }
    val reader = remember(context) { ProPolishReader(context) }
    var mode by remember { mutableIntStateOf(if (openReadAloud) 1 else 0) }
    var pendingMode by remember { mutableIntStateOf(0) }
    var spokenDraft by remember { mutableStateOf<List<VoiceNotePart>>(emptyList()) }
    var noteDraft by remember { mutableStateOf<List<VoiceNotePart>>(emptyList()) }
    var localStatus by remember { mutableStateOf("") }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) recognition.start(pendingMode == 2, append = pendingMode == 2 && recognition.parts.isNotEmpty())
        else localStatus = "Nie przyznano dostępu do mikrofonu. Czytanie nadal działa bez tego uprawnienia."
    }
    val chooseWav = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            localStatus = ""
            fileRecognition.transcribe(uri)
        }
    }
    DisposableEffect(current, recognition, fileRecognition, reader) {
        val events = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                if (recognition.capturing) recognition.close()
                if (fileRecognition.busy) fileRecognition.cancel()
                reader.pause()
            }
        }
        current.lifecycle.addObserver(events)
        onDispose {
            current.lifecycle.removeObserver(events)
            recognition.close()
            fileRecognition.close()
            reader.close()
        }
    }
    DisposableEffect(mode, reader) {
        if (mode == 1) reader.initialize()
        onDispose { if (mode == 1) reader.halt() }
    }
    AlertDialog(
        onDismissRequest = {
            if (!recognition.capturing && recognition.parts.isEmpty() && spokenDraft.isEmpty() && noteDraft.isEmpty() && !fileRecognition.busy && fileRecognition.parts.isEmpty()) onDismiss()
            else localStatus = "Użyj „Zamknij”; nieskopiowany tekst nie zostanie zapisany."
        },
        title = { Text("Głos offline") },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 470.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                    listOf("Dyktuj", "Czytaj", "Notatka", "Plik WAV").forEachIndexed { index, label ->
                        TextButton(
                            onClick = {
                                if (index != mode) {
                                    localStatus = ""
                                    if (mode == 0) spokenDraft = recognition.parts
                                    if (mode == 2) noteDraft = recognition.parts
                                    recognition.restore(when (index) {
                                        0 -> spokenDraft
                                        2 -> noteDraft
                                        else -> emptyList()
                                    })
                                    mode = index
                                }
                            },
                            enabled = !recognition.busy && !fileRecognition.busy && mode != index
                        ) { Text(label) }
                    }
                }
                if (mode == 1) {
                    Text("Czytanie odpowiedzi po polsku", style = MaterialTheme.typography.titleSmall)
                    if (lastAnswer.isBlank()) Text("W tym czacie nie ma jeszcze odpowiedzi do odczytania.")
                    Text(String.format(Locale.forLanguageTag("pl-PL"), "Tempo: %.1f×", reader.speed))
                    Slider(value = reader.speed, onValueChange = reader::pace,
                        onValueChangeFinished = reader::applyPace, valueRange = .6f..1.6f, steps = 9)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(enabled = reader.ready && lastAnswer.isNotBlank(), onClick = {
                            when {
                                reader.playing -> reader.pause()
                                reader.paused -> reader.resume()
                                else -> reader.play(lastAnswer)
                            }
                        }) { Text(if (reader.playing) "Pauza" else if (reader.paused) "Wznów" else "Czytaj") }
                        if (reader.playing || reader.paused) OutlinedButton(onClick = reader::halt) { Text("Zatrzymaj") }
                    }
                    if (reader.status.isNotBlank()) Text(reader.status)
                } else if (mode == 3) {
                    Text("Transkrypcja z pliku, offline", style = MaterialTheme.typography.titleSmall)
                    Text("Wybierz zapisany na tym urządzeniu plik WAV PCM (mono, 16 bitów, 16 kHz, do 3 min). Funkcja wymaga Androida 13+ i obsługi wejścia z pliku przez systemowy silnik mowy. Czasy będą tylko tam, gdzie silnik je zwróci.")
                    if (!fileRecognition.available) Text("Silnik offline albo wymagany Android 13 nie jest dostępny.")
                    if (fileRecognition.busy) OutlinedButton(onClick = fileRecognition::cancel) { Text("Przerwij") }
                    else Button(
                        enabled = fileRecognition.available,
                        onClick = { chooseWav.launch(arrayOf("audio/*", "application/octet-stream")) },
                    ) { Text("Wybierz WAV") }
                    if (fileRecognition.status.isNotBlank()) Text(fileRecognition.status)
                    if (fileRecognition.parts.isNotEmpty()) {
                        val report = remember(fileRecognition.parts) { ProVoiceNotes.report(fileRecognition.parts) }
                        Text(report)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { onUseText(report) }) { Text("Wstaw do czatu") }
                            TextButton(onClick = {
                                context.getSystemService(ClipboardManager::class.java)
                                    .setPrimaryClip(ClipData.newPlainText("Aurora · notatka z WAV", report))
                                localStatus = "Skopiowano tekst."
                            }) { Text("Kopiuj") }
                        }
                    }
                } else {
                    val asNote = mode == 2
                    Text(if (asNote)
                        "Mów krótkimi fragmentami (do 10 min na notatkę). Po zatrzymaniu dostaniesz transkrypcję z czasami, najważniejsze cytaty i propozycje zadań. Nie zapisuję dźwięku."
                    else "Podyktuj tekst, a potem wstaw go do czatu. Nic nie wyślę za Ciebie.")
                    if (!recognition.available) Text("Brak obsługi rozpoznawania mowy offline na tym urządzeniu.")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (recognition.busy) OutlinedButton(onClick = recognition::stop) { Text("Zatrzymaj") }
                        else Button(enabled = recognition.available, onClick = {
                            localStatus = ""
                            if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                                recognition.start(asNote, append = asNote && recognition.parts.isNotEmpty())
                            } else {
                                pendingMode = mode
                                permission.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        }) { Text(if (asNote && recognition.parts.isNotEmpty()) "Dograj" else "Uruchom mikrofon") }
                        if (recognition.parts.isNotEmpty() && !recognition.busy) TextButton(onClick = recognition::clear) { Text("Wyczyść") }
                    }
                    if (recognition.available && !recognition.busy) TextButton(onClick = recognition::downloadModel) {
                        Text("Pobierz model mowy")
                    }
                    if (recognition.status.isNotBlank()) Text(recognition.status)
                    if (recognition.partial.isNotBlank()) Text(recognition.partial, color = MaterialTheme.colorScheme.secondary)
                    if (recognition.parts.isNotEmpty()) {
                        val result = remember(asNote, recognition.parts) {
                            if (asNote) ProVoiceNotes.report(recognition.parts)
                            else recognition.parts.joinToString(" ") { it.text }
                        }
                        Text(result, Modifier.padding(top = 4.dp))
                        if (!recognition.busy) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { onUseText(result) }) { Text("Wstaw do czatu") }
                                TextButton(onClick = {
                                    context.getSystemService(ClipboardManager::class.java)
                                        .setPrimaryClip(ClipData.newPlainText("Aurora · notatka głosowa", result))
                                    localStatus = "Skopiowano tekst."
                                }) { Text("Kopiuj") }
                            }
                        }
                    }
                }
                if (localStatus.isNotBlank()) Text(localStatus)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Zamknij") } },
    )
}
