package dev.nanochat

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

internal object FastImageNative {
    val available = Build.SUPPORTED_ABIS.contains("arm64-v8a") &&
        runCatching { System.loadLibrary("aurora_mnn"); true }.getOrDefault(false)
    external fun open(path: String, threads: Int): Long
    external fun close(ptr: Long)
    external fun draw(ptr: Long, tokens: IntArray, steps: Int, seed: Int): IntArray
    external fun cancel(ptr: Long)
    external fun reset(ptr: Long)
    external fun phase(ptr: Long): Int
}

internal class FastClipTokeniser(model: JSONObject) {
    private val vocabulary = model.getJSONObject("vocab")
    private val ranks = HashMap<Pair<String, String>, Int>().apply {
        val merges = model.getJSONArray("merges")
        for (i in 0 until merges.length()) {
            val row = merges.getJSONArray(i)
            this[row.getString(0) to row.getString(1)] = i
        }
    }
    private val chars = CharArray(256).apply {
        var next = 256
        for (i in indices) this[i] = if (i in 33..126 || i in 161..172 || i in 174..255) i.toChar()
            else (next++).toChar()
    }
    private val words = Regex("""'s|'t|'re|'ve|'m|'ll|'d|[\p{L}]+|[\p{N}]|[^\s\p{L}\p{N}]+""")

    private fun ids(prompt: String): Sequence<Int> = sequence {
        val normalized = Normalizer.normalize(prompt, Normalizer.Form.NFC).lowercase(Locale.ROOT)
        for (token in words.findAll(normalized)) {
            val pieces = token.value.toByteArray(Charsets.UTF_8).map { chars[it.toInt() and 255].toString() }.toMutableList()
            pieces[pieces.lastIndex] += "</w>"
            while (pieces.size > 1) {
                val pair = pieces.zipWithNext().filter { it in ranks }.minByOrNull { ranks.getValue(it) } ?: break
                var index = 0
                while (index < pieces.lastIndex) {
                    if (pieces[index] == pair.first && pieces[index + 1] == pair.second) {
                        pieces[index] += pieces.removeAt(index + 1)
                    }
                    index++
                }
            }
            for (p in pieces) yield(vocabulary.optInt(p, 49407))
        }
    }

    fun count(prompt: String): Int = ids(prompt).take(76).count()

    fun encode(prompt: String): IntArray {
        val tokens = IntArray(77) { 49407 }
        tokens[0] = 49406
        ids(prompt).take(75).forEachIndexed { index, id -> tokens[index + 1] = id }
        return tokens
    }

}

internal class LocalImageEngine(private val context: Context) {
    private val dir = File(context.noBackupFilesDir, "aurora-fast-mnn-v1")
    private val oldModel = File(context.noBackupFilesDir, "local-diffusion/model.weights")
    private val prefs = context.getSharedPreferences("fast-image-terms", Context.MODE_PRIVATE)
    private val manifest by lazy {
        JSONObject(context.assets.open("fast-images/model.json").bufferedReader().use { it.readText() })
            .getJSONObject("files")
    }
    private val names = listOf("tokenizer/tokenizer.json", "taesd_decoder.mnn", "text_encoder.mnn", "unet.mnn")
    private val mutex = Mutex()
    private var engine = 0L
    private var tokenizer: FastClipTokeniser? = null
    private var readied = false
    private var idle: Job? = null
    private val idleScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val hasLegacyWeights: Boolean get() = oldModel.isFile
    val supported: Boolean get() = FastImageNative.available
    val accepted: Boolean get() = prefs.getBoolean("qdream-v1", false)
    fun acceptTerms() { prefs.edit().putBoolean("qdream-v1", true).apply() }
    fun deleteLegacyWeights() = oldModel.delete()
    val hasModel: Boolean get() = accepted && names.all { File(dir, it).length() == size(it) }

    fun terms(): String = listOf("Q-Dream-Model-License.md", "CreativeML-OpenRAIL-M.txt",
        "CreativeML-OpenRAIL++-M-LCM-LoRA.txt", "NOTICE.md").joinToString("\n\n") { name ->
        context.assets.open("fast-images/" + name).bufferedReader().use { it.readText() }
    }
    private fun size(name: String) = manifest.getJSONObject(name).getLong("bytes")
    private fun digest(name: String) = manifest.getJSONObject(name).getString("sha256")
    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 255) }

    private suspend fun valid(name: String): Boolean {
        val f = File(dir, name)
        if (f.length() != size(name)) return false
        val h = MessageDigest.getInstance("SHA-256")
        f.inputStream().buffered().use { stream ->
            val block = ByteArray(1 shl 20)
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = stream.read(block)
                if (count < 0) break
                h.update(block, 0, count)
            }
        }
        return hex(h.digest()) == digest(name)
    }

    suspend fun download(progress: (Long, Long) -> Unit) = withContext(Dispatchers.IO) {
        val permit = PrivacyMode.begin()
        mutex.withLock {
            permit.check()
            check(accepted)
            check(dir.mkdirs() || dir.isDirectory)
            val total = names.sumOf(::size)
            val complete = names.filter { valid(it) }.toSet()
            check(dir.usableSpace >= total - complete.sumOf(::size) + 100_000_000L) { "Brakuje miejsca. Zwolnij około 1,1 GB." }
            var done = 0L
            for (name in names) {
                permit.check()
                if (name in complete) { done += size(name); continue }
                val dest = File(dir, name)
                dest.parentFile?.mkdirs()
                val tmp = File(dest.parentFile, dest.name + ".part")
                try {
                    // Hugging Face model files may redirect to a CDN. Recheck the
                    // same permit at each hop rather than letting Android follow it.
                    openWeights(URL(MODEL_BASE + name + "?download=true"), permit).use { download ->
                        val h = MessageDigest.getInstance("SHA-256")
                        var written = 0L
                        var last = 0L
                        permit.check()
                        download.connection.inputStream.buffered().use { input ->
                            tmp.outputStream().buffered().use { output ->
                                val block = ByteArray(1 shl 20)
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    permit.check()
                                    val count = input.read(block)
                                    if (count < 0) break
                                    written += count
                                    check(written <= size(name)) { "Plik modelu ma nieprawidłowy rozmiar." }
                                    output.write(block, 0, count)
                                    h.update(block, 0, count)
                                    val now = SystemClock.elapsedRealtime()
                                    if (now - last >= 250) { progress(done + written, total); last = now }
                                }
                            }
                        }
                        permit.check()
                        check(written == size(name) && hex(h.digest()) == digest(name)) { "Model nie przeszedł kontroli SHA-256. Spróbuj pobrać ponownie." }
                        check(tmp.renameTo(dest)) { "Nie udało się zapisać modelu." }
                    }
                } catch (e: java.io.IOException) {
                    permit.check()
                    throw e
                } finally {
                    tmp.delete()
                }
                done += size(name)
                progress(done, total)
            }
            readied = true
        }
    }

    private class WeightConnection(
        val connection: HttpURLConnection,
        val watch: AutoCloseable,
    ) : AutoCloseable {
        override fun close() {
            try { connection.disconnect() } finally { watch.close() }
        }
    }

    private fun openWeights(initial: URL, permit: PrivacyNetworkGate.Lease): WeightConnection {
        var next = initial
        repeat(6) {
            require(next.protocol.equals("https", true) && next.host.isNotBlank() &&
                next.userInfo == null && (next.port == -1 || next.port == 443)) {
                "Nieobsługiwane przekierowanie serwera modelu."
            }
            permit.check()
            val connection = next.openConnection() as HttpURLConnection
            var watch: AutoCloseable? = null
            var handedOff = false
            try {
                watch = permit.track(connection::disconnect)
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 12_000
                connection.readTimeout = 12_000
                connection.setRequestProperty("Accept-Encoding", "identity")
                permit.check()
                val status = connection.responseCode
                permit.check()
                if (status == 200) {
                    val ready = WeightConnection(connection, watch)
                    handedOff = true
                    return ready
                }
                check(status in setOf(301, 302, 303, 307, 308)) { "Serwer modelu zwrócił kod $status." }
                val location = checkNotNull(connection.getHeaderField("Location")) {
                    "Serwer modelu nie podał adresu przekierowania."
                }
                next = URL(next, location)
            } finally {
                if (!handedOff) try { connection.disconnect() } finally { watch?.close() }
            }
        }
        error("Za dużo przekierowań serwera modelu.")
    }

    data class Result(val image: Bitmap, val elapsedMs: Long, val loadMs: Long, val warm: Boolean, val prompt: String)
    suspend fun generate(prompt: String, seed: Int, steps: Int, finish: String = "", progress: (Int) -> Unit): Result = coroutineScope {
        require(prompt.isNotBlank() && prompt.length <= 420)
        // The model terms prohibit harmful impersonation and sexual exploitation of minors.
        val restricted = Regex("""(?iu)(?:child pornography|sexuali[sz]e.{0,30}(?:child|minor)|explicit.{0,24}(?:child|minor))""")
        require(!restricted.containsMatchIn("$prompt $finish")) { "Ten opis narusza warunki używania modelu." }
        mutex.withLock {
            check(supported && hasModel) { "Najpierw pobierz model." }
            idle?.cancel()
            val cancelled = AtomicBoolean(false)
            val warm = engine != 0L
            var loadMs = 0L
            try {
                if (!warm) withContext(Dispatchers.IO) {
                    if (!readied) {
                        check(names.all { valid(it) }) { "Uszkodzone pliki modelu. Usuń model i pobierz ponownie." }
                        readied = true
                    }
                    val start = SystemClock.elapsedRealtime()
                    tokenizer = FastClipTokeniser(JSONObject(File(dir, "tokenizer/tokenizer.json").readText()).getJSONObject("model"))
                    engine = FastImageNative.open(dir.absolutePath, 4)
                    check(engine != 0L) { "Nie udało się załadować silnika obrazów." }
                    loadMs = SystemClock.elapsedRealtime() - start
                }
                val ptr = engine
                FastImageNative.reset(ptr)
                val watcher = launch {
                    try {
                        while (isActive) {
                            progress(FastImageNative.phase(ptr))
                            delay(120)
                        }
                    } finally {
                        if (cancelled.get()) FastImageNative.cancel(ptr)
                    }
                }
                try {
                    val start = SystemClock.elapsedRealtime()
                    // Run native work asynchronously so cancellation can be signaled between diffusion steps.
                    val work = CoroutineScope(Dispatchers.IO).async {
                        val clip = checkNotNull(tokenizer)
                        val finalPrompt = ImagePrompt.Plan(prompt, finish).fit(clip::count)
                        val tokens = clip.encode(finalPrompt)
                        val pixels = FastImageNative.draw(ptr, tokens, steps, seed)
                        Bitmap.createBitmap(pixels, 384, 384, Bitmap.Config.ARGB_8888) to finalPrompt
                    }
                    val bitmap = try { work.await() } catch (e: CancellationException) {
                        cancelled.set(true)
                        FastImageNative.cancel(ptr)
                        withContext(NonCancellable) {
                            runCatching { work.await() }.getOrNull()?.first?.recycle()
                        }
                        throw e
                    }
                    Result(bitmap.first, SystemClock.elapsedRealtime() - start, loadMs, warm, bitmap.second)
                } finally { watcher.cancelAndJoin() }
            } finally {
                idle = idleScope.launch {
                    delay(90_000)
                    mutex.withLock { releaseUnlocked() }
                }
            }
        }
    }

    suspend fun releaseIfIdle() = withContext(Dispatchers.IO) {
        mutex.withLock { idle?.cancel(); releaseUnlocked() }
    }
    private fun releaseUnlocked() {
        if (engine != 0L) FastImageNative.close(engine)
        engine = 0
        tokenizer = null
    }
    suspend fun deleteModel() = withContext(Dispatchers.IO) {
        mutex.withLock { releaseUnlocked(); readied = false; dir.deleteRecursively() }
    }
    suspend fun export(bitmap: Bitmap, uri: Uri) = withContext(Dispatchers.IO) {
        context.contentResolver.openOutputStream(uri, "wt")?.use {
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) { "Nie udało się zapisać PNG." }
        } ?: error("Nie udało się otworzyć pliku.")
    }
    companion object {
        @Volatile private var shared: LocalImageEngine? = null
        fun get(context: Context): LocalImageEngine = shared ?: synchronized(this) {
            shared ?: LocalImageEngine(context.applicationContext).also { shared = it }
        }
        private const val MODEL_BASE = "https://huggingface.co/Q-P1NG/qdream-models/resolve/18c4f2e6edaf534331a6c5c1d01d7cdbde77ff7e/dreamshaper8-lcm-int8/"
    }
}
