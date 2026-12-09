package dev.nanochat

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.ModelDownloadListener
import android.speech.RecognitionListener
import android.speech.RecognitionPart
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale
import java.util.concurrent.Executor

/** Main-thread controller. Never creates a default or remote recognizer. */
internal class ProVoiceRecognition(context: Context) {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val executor = Executor { main.post(it) }
    private var service: SpeechRecognizer? = null
    private var serial = 0
    private var noteMode = false
    private var noteStart = 0L
    private var lastSpeech = 0L
    private var noSpeech = 0
    private var stopping = false
    private val noteLimit = Runnable {
        if (busy && noteMode && capturing) {
            stop()
            status = "Osiągnięto limit 10 minut. Kończę ostatni fragment…"
        } else if (busy && noteMode) finish("Osiągnięto limit 10 minut.")
    }
    var parts by mutableStateOf<List<VoiceNotePart>>(emptyList())
        private set
    var partial by mutableStateOf("")
        private set
    var status by mutableStateOf("")
        private set
    var busy by mutableStateOf(false)
        private set
    var capturing by mutableStateOf(false)
        private set

    val available: Boolean
        get() = Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(app)

    private fun request() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pl-PL")
        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        if (Build.VERSION.SDK_INT >= 34) putExtra(RecognizerIntent.EXTRA_REQUEST_WORD_TIMING, true)
    }

    private fun closeSession() {
        serial++
        service?.let {
            runCatching { it.cancel() }
            runCatching { it.destroy() }
        }
        service = null
    }

    fun close() {
        closeSession()
        main.removeCallbacksAndMessages(null)
        partial = ""
        busy = false
        capturing = false
        stopping = false
    }

    fun clear() {
        close()
        parts = emptyList()
        status = ""
    }

    fun restore(draft: List<VoiceNotePart>) {
        close()
        parts = draft
        status = ""
    }

    fun start(asNote: Boolean, append: Boolean) {
        if (busy) return
        if (!available) {
            status = "Brak systemowego rozpoznawania mowy na urządzeniu (wymagany Android 12 lub nowszy). Nie użyto sieci."
            return
        }
        if (!append) parts = emptyList()
        noteMode = asNote
        noteStart = SystemClock.elapsedRealtime() - (if (append) (parts.lastOrNull()?.startMillis ?: 0L) + 1000 else 0)
        noSpeech = 0
        busy = true
        if (asNote) main.postDelayed(noteLimit, (600_000L - (SystemClock.elapsedRealtime() - noteStart)).coerceAtLeast(0L))
        next(checkInstalled = true)
    }

    fun stop() {
        if (!busy) return
        if (!capturing) { finish("Zatrzymano."); return }
        stopping = true
        status = "Kończenie rozpoznawania…"
        val token = serial
        runCatching { service?.stopListening() }.onFailure { finish("Zatrzymano.") }
        main.postDelayed({
            if (token == serial && stopping) {
                val last = partial.trim()
                if (last.isNotEmpty()) addPart(lastSpeech - noteStart, last)
                finish("Zatrzymano. Ostatni fragment może być niepełny.")
            }
        }, 3000)
    }

    private fun finish(message: String) {
        closeSession()
        main.removeCallbacks(noteLimit)
        partial = ""
        status = message
        busy = false
        capturing = false
        stopping = false
    }

    private fun issue(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Brak uprawnienia do mikrofonu."
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "System nie obsługuje mowy po polsku na tym urządzeniu."
        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "Brakuje polskiego modelu mowy. Pobierz go przed użyciem offline."
        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Nie rozpoznano mowy."
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "System zwrócił błąd trybu offline. Nie włączono rozpoznawania online."
        SpeechRecognizer.ERROR_AUDIO -> "Błąd mikrofonu. Sprawdź, czy inna aplikacja go nie zajmuje."
        else -> "Rozpoznawanie niedostępne (kod ${code}). Nie włączono rozpoznawania online."
    }

    private fun addPart(millis: Long, text: String) {
        if (text.isNotBlank()) parts = parts + VoiceNotePart(millis.coerceAtLeast(parts.lastOrNull()?.startMillis ?: 0L), text.trim())
    }

    private fun next(checkInstalled: Boolean) {
        closeSession()
        if (!busy) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            finish("Rozpoznawanie mowy offline wymaga Androida 12 lub nowszego.")
            return
        }
        val token = serial
        val offline = try {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(app)
        } catch (_: RuntimeException) {
            finish("Nie można uruchomić systemowego silnika offline.")
            return
        }
        service = offline
        val req = request()
        val begin = {
            if (token == serial) {
                status = if (noteMode) "Nagrywam notatkę. Naciśnij „Zatrzymaj”, aby zakończyć." else "Słucham po polsku, offline…"
                capturing = true
                lastSpeech = SystemClock.elapsedRealtime()
                runCatching { offline.startListening(req) }.onFailure { finish("Nie można uruchomić mikrofonu offline.") }
            }
        }
        val listener = object : RecognitionListener {
            private var readyAt = SystemClock.elapsedRealtime()
            override fun onReadyForSpeech(params: Bundle?) { if (token == serial) { readyAt = SystemClock.elapsedRealtime(); lastSpeech = readyAt } }
            override fun onBeginningOfSpeech() { if (token == serial) lastSpeech = SystemClock.elapsedRealtime() }
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() { if (token == serial) status = "Rozpoznaję fragment…" }
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
            override fun onPartialResults(results: Bundle?) {
                if (token == serial) partial = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
            }
            override fun onResults(results: Bundle?) {
                if (token != serial) return
                val best = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                val timing = if (Build.VERSION.SDK_INT >= 34) {
                    results?.getParcelableArrayList(SpeechRecognizer.RECOGNITION_PARTS, RecognitionPart::class.java)
                        ?.firstOrNull()?.timestampMillis?.takeIf { it >= 0L }?.let { readyAt + it }
                } else null
                addPart((timing ?: lastSpeech) - noteStart, best)
                noSpeech = 0
                nextOrFinish(if (best.isBlank()) "Nie rozpoznano mowy." else "Gotowe.")
            }
            override fun onError(error: Int) {
                if (token != serial) return
                if (noteMode && !stopping && error in setOf(SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT) && noSpeech++ < 3) {
                    nextOrFinish("Nie rozpoznano mowy.")
                } else finish(if (stopping) "Zatrzymano." else issue(error))
            }
            private fun nextOrFinish(done: String) {
                partial = ""
                if (noteMode && !stopping && parts.size < 180 && SystemClock.elapsedRealtime() - noteStart < 600_000L) {
                    capturing = false
                    closeSession()
                    val between = serial
                    main.postDelayed({ if (busy && between == serial) next(checkInstalled = false) }, 100)
                } else finish(if (noteMode && !stopping && parts.isNotEmpty()) "Zakończono po osiągnięciu limitu nagrania." else done)
            }
        }
        offline.setRecognitionListener(listener)
        if (Build.VERSION.SDK_INT >= 33 && checkInstalled) {
            status = "Sprawdzam polski model offline…"
            val watchdog = Runnable { if (token == serial && !capturing) finish("Nie udało się potwierdzić dostępności polskiego modelu offline.") }
            main.postDelayed(watchdog, 6000)
            runCatching {
                offline.checkRecognitionSupport(req, executor, object : RecognitionSupportCallback {
                    override fun onSupportResult(info: RecognitionSupport) {
                        main.removeCallbacks(watchdog)
                        if (token != serial) return
                        if (info.installedOnDeviceLanguages.any(::isPolish)) begin()
                        else finish("Polski model offline nie jest zainstalowany. Użyj przycisku „Pobierz model mowy”.")
                    }
                    override fun onError(error: Int) {
                        main.removeCallbacks(watchdog)
                        if (token != serial) return
                        // The API is optional for some on-device engines. Stay on the on-device service.
                        if (error == SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT) begin() else finish(issue(error))
                    }
                })
            }.onFailure { finish("Nie można sprawdzić polskiego modelu offline.") }
        } else begin()
    }

    fun downloadModel() {
        if (busy || !available) return
        if (Build.VERSION.SDK_INT < 33) {
            status = "Model offline zainstaluj w ustawieniach rozpoznawania mowy Androida."
            return
        }
        closeSession()
        val token = serial
        val offline = runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(app) }.getOrNull()
        if (offline == null) { status = "Nie można uruchomić systemowego silnika offline."; return }
        service = offline
        busy = true
        status = "Android pobiera polski model mowy. Nie przekazano mikrofonu ani notatek."
        runCatching {
            if (Build.VERSION.SDK_INT >= 34) {
                offline.triggerModelDownload(request(), executor, object : ModelDownloadListener {
                    override fun onProgress(completedPercent: Int) { if (token == serial) status = "Pobieranie polskiego modelu: ${completedPercent}%." }
                    override fun onScheduled() { if (token == serial) finish("Android zaplanował pobieranie. Spróbuj włączyć mikrofon za chwilę.") }
                    override fun onSuccess() { if (token == serial) finish("Polski model mowy jest gotowy.") }
                    override fun onError(error: Int) { if (token == serial) finish(issue(error)) }
                })
            } else {
                offline.triggerModelDownload(request())
                finish("Przekazano prośbę do Androida. Gdy model się pobierze, uruchom mikrofon ponownie.")
            }
        }.onFailure { finish("System nie rozpoczął pobierania. Sprawdź ustawienia rozpoznawania mowy.") }
    }

    private fun isPolish(tag: String) = Locale.forLanguageTag(tag.replace('_', '-')).language == "pl"
}
