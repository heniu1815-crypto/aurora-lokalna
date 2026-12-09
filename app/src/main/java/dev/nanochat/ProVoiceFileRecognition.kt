package dev.nanochat

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognitionPart
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.concurrent.atomic.AtomicBoolean

/** This path never switches to microphone recognition if the engine ignores the audio source. */
internal class ProVoiceFileRecognition(context: Context) {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var service: SpeechRecognizer? = null
    private var source: ParcelFileDescriptor? = null
    private var generation = 0
    private var waiter: Thread? = null
    var busy by mutableStateOf(false)
        private set
    var status by mutableStateOf("")
        private set
    var parts by mutableStateOf<List<VoiceNotePart>>(emptyList())
        private set

    val available: Boolean
        get() = Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isOnDeviceRecognitionAvailable(app)

    fun transcribe(uri: Uri) {
        if (!available || busy) return
        close()
        busy = true
        status = "Sprawdzam format WAV…"
        parts = emptyList()
        val attempt = generation
        waiter = Thread({
            val data = runCatching {
                val stream = app.contentResolver.openInputStream(uri) ?: throw IllegalArgumentException("Nie można otworzyć pliku.")
                stream.use(ProVoiceWav::decode)
            }
            main.post {
                if (attempt != generation) return@post
                waiter = null
                data.onSuccess { recognize(it) }.onFailure {
                    finish(if (it is IllegalArgumentException) it.message.orEmpty() else "Nie można odczytać tego pliku WAV.")
                }
            }
        }, "aurora-wav-read").apply { isDaemon = true; start() }
        main.postDelayed({ if (attempt == generation && waiter != null && service == null) finish("Nie udało się odczytać pliku. Wybierz WAV zapisany w pamięci telefonu.") }, 20_000)
    }

    private fun recognize(samples: ByteArray) {
        if (Build.VERSION.SDK_INT < 33 || !busy) return
        val attempt = generation
        val recognizer = runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(app) }.getOrNull()
        if (recognizer == null) { finish("Silnik offline jest niedostępny."); return }
        service = recognizer
        val pipe = runCatching { ParcelFileDescriptor.createPipe() }.getOrNull()
        if (pipe == null) { finish("Nie można otworzyć strumienia dźwięku."); return }
        val read = pipe[0]
        val write = pipe[1]
        source = read
        val written = AtomicBoolean(false)
        val requested = AtomicBoolean(false)
        val segments = ArrayList<VoiceNotePart>()
        var rejected = false
        val lengthMillis = samples.size * 1000L / (2 * ProVoiceWav.SAMPLE_RATE)
        val options = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pl-PL")
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, read)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, ProVoiceWav.SAMPLE_RATE)
            putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
            if (Build.VERSION.SDK_INT >= 34) putExtra(RecognizerIntent.EXTRA_REQUEST_WORD_TIMING, true)
        }
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { if (attempt == generation) requested.set(true) }
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onPartialResults(partialResults: Bundle?) = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
            override fun onResults(results: Bundle?) {
                if (attempt == generation) {
                    rejected = true
                    finish("Silnik offline nie potwierdził transkrypcji z pliku. Nie użyto wyniku zwykłego rozpoznawania.")
                }
            }
            override fun onSegmentResults(segmentResults: Bundle) {
                if (attempt != generation) return
                requested.set(true)
                val phrase = segmentResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
                if (phrase.isBlank() || segments.size >= 180) return
                val millis = if (Build.VERSION.SDK_INT >= 34) {
                    segmentResults.getParcelableArrayList(SpeechRecognizer.RECOGNITION_PARTS, RecognitionPart::class.java)
                        ?.firstOrNull()?.timestampMillis?.takeIf { it in 0..lengthMillis }
                } else null
                segments += VoiceNotePart(millis ?: -1, phrase.take(4000))
                status = "Transkrybuję WAV lokalnie: ${segments.size} fragmentów…"
            }
            override fun onEndOfSegmentedSession() {
                if (attempt != generation) return
                if (!rejected && written.get() && segments.isNotEmpty()) {
                    parts = segments.toList()
                    finish(if (parts.any { it.startMillis < 0 }) "Gotowe. System nie zwrócił wszystkich czasów początku." else "Gotowe.")
                } else finish("Nie uzyskano transkrypcji WAV. Silnik może nie obsługiwać wejścia z pliku lub w nagraniu nie było mowy.")
            }
            override fun onError(error: Int) {
                if (attempt != generation) return
                val message = when (error) {
                    SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "Brak polskiego modelu offline. Pobierz go przyciskiem „Pobierz model mowy”."
                    SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "Ten systemowy silnik nie obsługuje mowy po polsku."
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Brak rozpoznanej mowy. Ten silnik może nie obsługiwać wejścia z pliku."
                    else -> "Silnik offline nie obsłużył wejścia z WAV (kod ${error}). Nie przełączono na mikrofon ani chmurę."
                }
                finish(message)
            }
        })
        try {
            recognizer.startListening(options)
        } catch (_: RuntimeException) {
            write.close()
            finish("Nie można rozpocząć transkrypcji WAV w silniku offline.")
            return
        }
        status = "Przekazuję plik polskiemu silnikowi mowy offline…"
        waiter = Thread({
            write.use { fd ->
                val descriptor = fd.fileDescriptor
                val ok = runCatching {
                    val flags = Os.fcntlInt(descriptor, OsConstants.F_GETFL, 0)
                    Os.fcntlInt(descriptor, OsConstants.F_SETFL, flags or OsConstants.O_NONBLOCK)
                    var cursor = 0
                    while (cursor < samples.size && !Thread.currentThread().isInterrupted) {
                        try {
                            cursor += Os.write(descriptor, samples, cursor, (samples.size - cursor).coerceAtMost(8192))
                        } catch (e: ErrnoException) {
                            if (e.errno == OsConstants.EAGAIN) Thread.sleep(8)
                            else if (e.errno != OsConstants.EINTR) throw e
                        }
                    }
                    cursor == samples.size
                }.getOrDefault(false)
                // Publish success before closing the writer; EOF triggers the final service callback.
                written.set(ok)
            }
        }, "aurora-wav-feed").apply { isDaemon = true; start() }
        main.postDelayed({
            if (attempt == generation && !requested.get() && !written.get()) {
                finish("Silnik offline nie otworzył strumienia WAV. Użyj nagrywania bezpośrednio w Aurorze.")
            }
        }, 12_000)
        main.postDelayed({
            if (attempt == generation) finish("Przekroczono czas transkrypcji WAV. Użyj krótszego pliku.")
        }, (lengthMillis * 2 + 20_000).coerceAtLeast(30_000))
    }

    private fun finish(message: String) {
        close()
        status = message
    }

    fun close() {
        generation++
        main.removeCallbacksAndMessages(null)
        waiter?.interrupt()
        waiter = null
        source?.let { runCatching { it.close() } }
        source = null
        service?.let {
            runCatching { it.cancel() }
            runCatching { it.destroy() }
        }
        service = null
        busy = false
    }

    fun cancel() = finish("Przerwano transkrypcję pliku.")
    fun clear() { close(); parts = emptyList(); status = "" }
}
