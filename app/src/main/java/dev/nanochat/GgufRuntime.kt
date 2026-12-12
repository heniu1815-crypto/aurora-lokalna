package dev.nanochat

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.os.SystemClock
import android.provider.OpenableColumns
import android.util.AtomicFile
import java.io.ByteArrayInputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal fun interface LocalGgufCallback { fun onToken(text: String) }

internal object LocalGgufNative {
    val available: Boolean by lazy {
        Build.SUPPORTED_ABIS.contains("arm64-v8a") &&
            runCatching { System.loadLibrary("aurora_gguf") }.isSuccess
    }

    external fun open(path: String, contextTokens: Int, threads: Int): Long
    external fun openWithOptions(path: String, contextTokens: Int, decodeThreads: Int, prefillThreads: Int, persistent: Boolean): Long
    external fun hasOptInKernels(): Boolean
    external fun openWithKernelOptions(path: String, contextTokens: Int, decodeThreads: Int, prefillThreads: Int, persistent: Boolean, experimental: Boolean): Long
    external fun stats(handle: Long): LongArray
    external fun close(handle: Long)
    external fun cancel(handle: Long)
    external fun limit(handle: Long): Int
    external fun count(handle: Long, roles: Array<String>, contents: Array<String>): Int
    external fun generate(
        handle: Long,
        roles: Array<String>,
        contents: Array<String>,
        maxTokens: Int,
        temperature: Float,
        topK: Int,
        seed: Int,
        callback: LocalGgufCallback,
    ): String
}

internal data class GgufInferenceConfig(
    val contextTokens: Int = 2048,
    val threads: Int = 4,
    val temperature: Float = 0.7f,
    val topK: Int = 40,
    val prefillThreads: Int = threads,
    val persistent: Boolean = true,
    val experimentalKernels: Boolean = false,
) {
    init {
        require(contextTokens in 512..8192 && threads in 1..8 && prefillThreads in 1..8 &&
            temperature.isFinite() && temperature in 0f..2f && topK in 1..128) {
            "Nieprawidłowe ustawienia silnika GGUF."
        }
    }
}

internal data class GgufModelSnapshot(val displayName: String, val sizeBytes: Long, val version: String)
internal data class GgufImportProgress(val copiedBytes: Long, val totalBytes: Long?)
internal data class GgufTurnMetrics(val firstTokenMs: Long?, val totalMs: Long, val phases: GgufPhaseStats? = null)

/** One runtime per chat state. Files, native handle, and selection changes are serialized. */
internal class GgufRuntime(context: Context) {
    private val app = context.applicationContext
    private val directory = File(app.noBackupFilesDir, "local-gguf")
    private val index = AtomicFile(File(directory, "selected.model"))
    private val lock = Mutex()
    private var loaded: Loaded? = null // accessed only while lock is held
    @Volatile private var selected = loadIndex()
    @Volatile private var closed = false

    private data class Loaded(val version: String, val context: Int, val threads: Int, val prefillThreads: Int, val persistent: Boolean, val experimentalKernels: Boolean, val handle: Long)
    private data class ProviderFile(val name: String, val size: Long?)

    val available: Boolean get() = !closed && LocalGgufNative.available
    val experimentalAvailable: Boolean get() = available && runCatching { LocalGgufNative.hasOptInKernels() }.getOrDefault(false)
    fun snapshot(): GgufModelSnapshot? = selected

    suspend fun importModel(
        uri: Uri,
        probeConfig: GgufInferenceConfig = GgufInferenceConfig(),
        onProgress: (GgufImportProgress) -> Unit = {},
    ): GgufModelSnapshot = lock.withLock {
        require(uri.scheme == "content") { "Wybierz plik GGUF w systemowym oknie plików." }
        check(available) { "Silnik GGUF jest niedostępny na tym urządzeniu." }
        coroutineScope {
            val signal = CancellationSignal()
            val stream = AtomicReference<Closeable?>()
            val task = async(Dispatchers.IO) { importLocked(uri, signal, stream, probeConfig.copy(experimentalKernels = false), onProgress) }
            try {
                task.await()
            } catch (e: CancellationException) {
                withContext(NonCancellable + Dispatchers.IO) {
                    runCatching { signal.cancel() }
                    runCatching { stream.get()?.close() }
                    task.join()
                }
                throw e
            }
        }
    }

    private suspend fun importLocked(
        uri: Uri,
        signal: CancellationSignal,
        stream: AtomicReference<Closeable?>,
        probeConfig: GgufInferenceConfig,
        onProgress: (GgufImportProgress) -> Unit,
    ): GgufModelSnapshot {
        check(directory.mkdir() || directory.isDirectory) { "Nie udało się utworzyć folderu modeli." }
        directory.listFiles()?.filter { it.name.matches(tempName) }?.forEach { it.delete() }
        val source = providerFile(uri, signal)
        require(!splitName.containsMatchIn(source.name)) {
            "Podzielone modele nie są obsługiwane. Wybierz jeden pełny plik GGUF."
        }
        require(source.size == null || source.size <= MAX_MODEL_BYTES) { "Model przekracza limit 6 GiB." }
        check(directory.usableSpace >= (source.size ?: 0L) + SPACE_RESERVE) {
            "Za mało wolnego miejsca, żeby bezpiecznie skopiować model."
        }
        val temporary = File.createTempFile("import-", ".part", directory)
        val sha = MessageDigest.getInstance("SHA-256")
        var copied = 0L
        var lastUpdate = 0L
        try {
            onProgress(GgufImportProgress(0, source.size))
            val afd = app.contentResolver.openAssetFileDescriptor(uri, "r", signal)
                ?: error("Nie udało się otworzyć wybranego pliku.")
            afd.use { descriptor ->
                descriptor.createInputStream().buffered(128 * 1024).use { input ->
                    stream.set(input)
                    signal.throwIfCanceled()
                    DataInputStream(input).use { data ->
                        val header = ByteArray(GgufHeader.HEADER_BYTES)
                        data.readFully(header)
                        GgufHeader.readHeader(ByteArrayInputStream(header))
                        FileOutputStream(temporary).use { file ->
                            val output = file.buffered(128 * 1024)
                            output.write(header)
                            sha.update(header)
                            copied = header.size.toLong()
                            val buffer = ByteArray(1024 * 1024)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                signal.throwIfCanceled()
                                val n = data.read(buffer)
                                if (n < 0) break
                                if (n == 0) throw java.io.IOException("Odczyt pliku GGUF przerwany.")
                                require(copied + n <= MAX_MODEL_BYTES) { "Model przekracza limit 6 GiB." }
                                check(directory.usableSpace >= SPACE_RESERVE + n) { "Brakuje miejsca na model GGUF." }
                                output.write(buffer, 0, n)
                                sha.update(buffer, 0, n)
                                copied += n
                                val now = SystemClock.elapsedRealtime()
                                if (now - lastUpdate >= 250) {
                                    onProgress(GgufImportProgress(copied, source.size))
                                    lastUpdate = now
                                }
                            }
                            output.flush()
                            file.fd.sync()
                        }
                    }
                }
            }
            stream.set(null)
            require(source.size == null || source.size == copied) {
                "Plik zmienił się podczas importu lub jest niepełny."
            }
            temporary.inputStream().buffered(128 * 1024).use {
                GgufHeader.validateStandalone(it)
                require(it.read() >= 0) { "Plik GGUF nie zawiera danych modelu." }
            }
            onProgress(GgufImportProgress(copied, source.size))
            currentCoroutineContext().ensureActive()
            signal.throwIfCanceled()
            val version = hex(sha.digest())
            // Same content is not retained as a second model, regardless of provider filename.
            selected?.takeIf { old -> old.version == version && modelFile(version).length() == copied }?.let {
                qualifyCandidate(modelFile(version), probeConfig)
                currentCoroutineContext().ensureActive()
                signal.throwIfCanceled()
                cleanupModels(it.version)
                return it
            }
            val previous = selected
            check(previous?.version != version) {
                "Kopia aktywnego modelu jest niekompletna. Usuń ją przed ponownym importem."
            }
            val replacement = GgufModelSnapshot(source.name, copied, version)
            val committed = ModelCandidateSwitch.activate(
                temporary, modelFile(version), replacement,
                probe = { candidate -> qualifyCandidate(candidate, probeConfig) },
                beforeCommit = { signal.throwIfCanceled(); check(!closed) },
                writeSelection = ::storeIndex,
                readSelection = ::loadIndex,
            )
            selected = committed
            cleanupModels(version)
            return committed
        } finally {
            stream.set(null)
            temporary.delete()
        }
    }

    private suspend fun qualifyCandidate(weights: File, config: GgufInferenceConfig) {
        try { probeCandidate(weights, config) }
        catch (e: CancellationException) { throw e }
        catch (e: LinkageError) {
            throw IllegalStateException("Silnik próbny GGUF jest niedostępny. Dotychczasowy wybór zachowano.", e)
        }
        catch (e: Exception) {
            throw IllegalStateException("Nowy GGUF nie przeszedł próbnej generacji. Dotychczasowy wybór zachowano.", e)
        }
    }

    private suspend fun probeCandidate(weights: File, config: GgufInferenceConfig) {
        // Only one set of mapped weights plus KV cache: unloading is not deletion. If the
        // candidate fails, acquire() can reopen the existing file using the unchanged index.
        closeLoaded()
        checkLoadHeadroom(weights.length())
        val handle = LocalGgufNative.openWithOptions(weights.absolutePath, config.contextTokens,
            config.threads, config.prefillThreads, config.persistent)
        check(handle != 0L) { "Nie można otworzyć modelu GGUF do próby." }
        try {
            currentCoroutineContext().ensureActive()
            for (probe in ModelProbeContract.cases) {
                val result = withTimeoutOrNull(PROBE_TIMEOUT_MS) {
                    coroutineScope {
                        val worker = async(Dispatchers.IO) {
                            currentCoroutineContext().ensureActive()
                            LocalGgufNative.generate(handle, arrayOf("user"), arrayOf(probe.prompt),
                                16, 0f, 1, 42) {}
                        }
                        try { worker.await() }
                        catch (e: CancellationException) {
                            withContext(NonCancellable + Dispatchers.IO) {
                                while (!worker.isCompleted) {
                                    LocalGgufNative.cancel(handle)
                                    withTimeoutOrNull(40) { worker.join() }
                                }
                            }
                            throw e
                        }
                    }
                } ?: error("Model GGUF nie odpowiedział na czas.")
                check(ModelProbeContract.accepts(result, probe)) { "Model GGUF działa, ale nie odpowiedział poprawnie w próbie zgodności." }
            }
        } finally {
            LocalGgufNative.close(handle)
        }
    }

    private fun providerFile(uri: Uri, signal: CancellationSignal): ProviderFile {
        var name: String? = null
        var size: Long? = null
        try {
            app.contentResolver.query(
                uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null, signal,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIndex >= 0 && !cursor.isNull(nameIndex)) name = cursor.getString(nameIndex)
                    if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) size = cursor.getLong(sizeIndex).takeIf { it > 0 }
                }
            }
        } catch (_: IllegalArgumentException) {
            // Some document providers open valid content but don't support querying metadata.
        } catch (_: UnsupportedOperationException) {
            // Same as above. The streaming limit applies even when the size is unknown.
        }
        return ProviderFile(safeName(name), size)
    }

    suspend fun deleteModel() = withContext(Dispatchers.IO) {
        lock.withLock {
            closeLoaded()
            val previous = selected
            if (previous != null) {
                val file = modelFile(previous.version)
                check(!file.exists() || file.delete()) { "Nie udało się usunąć pliku modelu." }
            }
            index.delete()
            selected = null
            cleanupModels(null)
        }
    }

    /** Frees weights; a later selection of the same model can load them again. */
    suspend fun unload() = withContext(Dispatchers.IO) {
        lock.withLock { closeLoaded() }
    }

    suspend fun release() {
        closed = true
        withContext(NonCancellable + Dispatchers.IO) { lock.withLock { closeLoaded() } }
    }

    /** Call on VM disposal after cancelling its active generation job. Safe to call twice. */
    fun dispose() {
        closed = true
        disposalScope.launch { release() }
    }

    fun agentModel(
        snapshot: GgufModelSnapshot,
        config: GgufInferenceConfig = GgufInferenceConfig(),
        skill: String? = null,
        metrics: (GgufTurnMetrics) -> Unit = {},
    ): AgentModel = object : AgentModel {
        private fun messages(system: String, text: String): Pair<Array<String>, Array<String>> {
            val enhanced = if (skill != null && system.startsWith("You are Aurora"))
                "Włączony przez użytkownika skill, podporządkowany zasadom Aurory:\n${skill.take(12000)}\n\nRozmowa:\n$text"
            else text
            return if (system.isBlank()) arrayOf("user") to arrayOf(enhanced)
            else arrayOf("system", "user") to arrayOf(system, enhanced)
        }

        override suspend fun limit(): Int {
            checkNoDrainingReply()
            return lock.withLock {
                withContext(Dispatchers.IO) { LocalGgufNative.limit(acquire(snapshot, config)) }
            }
        }

        override suspend fun count(system: String, text: String): Int {
            checkNoDrainingReply()
            return lock.withLock {
                withContext(Dispatchers.IO) {
                    val (roles, contents) = messages(system, text)
                    LocalGgufNative.count(acquire(snapshot, config), roles, contents)
                }
            }
        }

        override suspend fun reply(
            system: String, text: String, maxOutput: Int, onChunk: (String) -> Unit,
        ): String = coroutineScope {
            checkNoDrainingReply()
            val abort = GgufReplyAbort()
            val (roles, contents) = messages(system, text)
            val chunks = Channel<String>(Channel.CONFLATED)
            val started = SystemClock.elapsedRealtime()
            val firstToken = AtomicLong(-1)
            val consumer = launch(start = CoroutineStart.UNDISPATCHED) {
                for (piece in chunks) onChunk(piece)
            }
            // Own the lock AND native handle in the worker, not in the cancelling caller.
            // A stuck JNI call must never be freed underneath its executing thread.
            val worker = disposalScope.async {
                lock.withLock {
                    if (abort.stopRequested) throw CancellationException("GGUF cancelled before load")
                    val handle = acquire(snapshot, config)
                    if (!abort.bind(handle)) throw CancellationException("GGUF cancelled before decode")
                    try {
                        val result = LocalGgufNative.generate(
                            handle, roles, contents, maxOutput.coerceIn(1, 2048),
                            config.temperature, config.topK, -1,
                        ) {
                            if (!abort.stopRequested) {
                                if (it.isNotEmpty()) firstToken.compareAndSet(-1, SystemClock.elapsedRealtime() - started)
                                chunks.trySend(it)
                            }
                        }
                        val phases = GgufPhaseStats.fromNative(LocalGgufNative.stats(handle))
                        result to phases
                    } finally {
                        abort.unbind()
                    }
                }
            }
            try {
                val (result, phases) = worker.await()
                chunks.close()
                consumer.join()
                metrics(GgufTurnMetrics(firstToken.get().takeIf { it >= 0 }, SystemClock.elapsedRealtime() - started, phases))
                result
            } catch (e: CancellationException) {
                abort.requestStop()
                if (!worker.isCompleted) {
                    drainingReplies.incrementAndGet()
                    worker.invokeOnCompletion { drainingReplies.decrementAndGet() }
                    disposalScope.launch {
                        // Repeat in case generation cleared the JNI abort flag just after dispatch.
                        var attempts = 0
                        while (!worker.isCompleted) {
                            abort.signal(LocalGgufNative::cancel)
                            kotlinx.coroutines.delay(if (++attempts < 20) 40L else 250L)
                        }
                    }
                }
                throw e
            } finally {
                chunks.close()
            }
        }
    }

    private fun checkNoDrainingReply() {
        check(!isReplyDraining) {
            "Silnik GGUF kończy anulowaną operację. Poczekaj lub otwórz Aurorę ponownie."
        }
    }


    private fun acquire(snapshot: GgufModelSnapshot, config: GgufInferenceConfig): Long {
        check(available) { "Silnik GGUF jest niedostępny." }
        check(snapshot == selected) { "Model GGUF się zmienił. Spróbuj ponownie z nową konfiguracją." }
        loaded?.takeIf { it.version == snapshot.version && it.context == config.contextTokens && it.threads == config.threads &&
            it.prefillThreads == config.prefillThreads && it.persistent == config.persistent &&
            it.experimentalKernels == config.experimentalKernels }
            ?.let { return it.handle }
        closeLoaded()
        val file = modelFile(snapshot.version)
        check(file.isFile && file.length() == snapshot.sizeBytes) {
            "Brakuje poprawnego pliku GGUF. Zaimportuj go ponownie."
        }
        checkLoadHeadroom(snapshot.sizeBytes)
        val handle = if (config.experimentalKernels) {
            check(experimentalAvailable) { "Eksperymentalne jądra CPU nie są dostępne." }
            LocalGgufNative.openWithKernelOptions(file.absolutePath, config.contextTokens, config.threads,
                config.prefillThreads, config.persistent, true)
        } else LocalGgufNative.openWithOptions(file.absolutePath, config.contextTokens, config.threads,
            config.prefillThreads, config.persistent)
        check(handle != 0L) { "Nie udało się uruchomić modelu GGUF." }
        loaded = Loaded(snapshot.version, config.contextTokens, config.threads, config.prefillThreads, config.persistent, config.experimentalKernels, handle)
        return handle
    }

    private fun checkLoadHeadroom(modelBytes: Long) {
        val manager = checkNotNull(app.getSystemService(android.app.ActivityManager::class.java))
        val memory = android.app.ActivityManager.MemoryInfo()
        manager.getMemoryInfo(memory)
        check(EngineHandoff.memoryAllowsLoad(memory.availMem, memory.threshold, memory.lowMemory, modelBytes)) {
            "Za mało dostępnej pamięci na ten plik GGUF. Wybierz mniejszy model."
        }
    }

    private fun closeLoaded() {
        val old = loaded ?: return
        LocalGgufNative.close(old.handle)
        loaded = null
    }

    private fun modelFile(version: String): File {
        require(version.matches(digestPattern)) { "Nieprawidłowy identyfikator modelu GGUF." }
        return File(directory, "$version.gguf")
    }

    private fun loadIndex(): GgufModelSnapshot? = runCatching {
        DataInputStream(index.openRead()).use { data ->
            require(data.readInt() == 1)
            val version = data.readUTF()
            val size = data.readLong()
            val name = safeName(data.readUTF())
            require(size in (GgufHeader.HEADER_BYTES + 1).toLong()..MAX_MODEL_BYTES)
            require(modelFile(version).isFile && modelFile(version).length() == size)
            GgufModelSnapshot(name, size, version)
        }
    }.getOrNull()

    private fun storeIndex(entry: GgufModelSnapshot) {
        val raw = index.startWrite()
        try {
            DataOutputStream(raw).apply {
                writeInt(1)
                writeUTF(entry.version)
                writeLong(entry.sizeBytes)
                writeUTF(entry.displayName)
                flush()
            }
            raw.fd.sync()
            index.finishWrite(raw)
        } catch (e: Exception) {
            index.failWrite(raw)
            throw e
        }
    }

    private fun cleanupModels(keep: String?) {
        val retained = keep?.let { "$it.gguf" }
        directory.listFiles()?.forEach {
            if (it.name != retained && (it.name.matches(modelName) || it.name.matches(tempName))) it.delete()
        }
    }

    internal companion object {
        const val MAX_MODEL_BYTES = 6L * 1024 * 1024 * 1024
        private val drainingReplies = java.util.concurrent.atomic.AtomicInteger()
        val isReplyDraining: Boolean get() = drainingReplies.get() > 0
        private val disposalScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private const val PROBE_TIMEOUT_MS = 60_000L
        private const val SPACE_RESERVE = 256L * 1024 * 1024
        private val splitName = Regex("""-[0-9]{5}-of-[0-9]{5}[.]gguf$""", RegexOption.IGNORE_CASE)
        private val digestPattern = Regex("[0-9a-f]{64}")
        private val modelName = Regex("""[0-9a-f]{64}[.]gguf""")
        private val tempName = Regex("""import-[0-9]+[.]part""")

        fun safeName(value: String?): String =
            value.orEmpty().take(1000).filterNot { it.isISOControl() || it == '/' || it == '\\' || Character.getType(it) == Character.FORMAT.toInt() }
                .trim().take(120).ifBlank { "Model GGUF" }

        private fun hex(bytes: ByteArray): String = buildString(bytes.size * 2) {
            val digits = "0123456789abcdef"
            for (byte in bytes) {
                val v = byte.toInt() and 255
                append(digits[v shr 4]); append(digits[v and 15])
            }
        }
    }
}
