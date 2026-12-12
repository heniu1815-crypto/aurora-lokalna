package dev.nanochat

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.os.SystemClock
import android.provider.OpenableColumns
import android.util.AtomicFile
import com.google.ai.edge.litertlm.*
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.FileNotFoundException
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class TensorTpuContextProfile(val effectiveTokens: Int, val engineTokens: Int?)

internal data class TensorTpuModelSnapshot(
    val displayName: String, val sizeBytes: Long, val version: String, val contextTokens: Int,
    val custom: Boolean = false,
)

internal data class TensorTpuBundle(
    val displayName: String, val fileName: String, val sizeBytes: Long, val sha256: String,
    val contextTokens: Int, val url: String,
) {
    fun snapshot(effectiveContext: Int = contextTokens) =
        TensorTpuModelSnapshot(displayName, sizeBytes, sha256, effectiveContext)
}

/** Optional G6 AOT text inference; custom bundles must pass a probe in a separate process before selection. */
internal class TensorTpuRuntime(context: Context, probeOnly: Boolean = false) {
    private val app = context.applicationContext
    private val directory = File(app.noBackupFilesDir, "local-tensor-g6")
    private val settings = app.getSharedPreferences("selected-tensor-g6", Context.MODE_PRIVATE)
    private val index = AtomicFile(File(directory, "selected.model"))
    private val lock = Mutex()
    private var engine: Engine? = null // lock held by caller
    private var loadedVersion: String? = null
    @Volatile private var selected = if (probeOnly) null else loadSelection()
    @Volatile private var verifiedVersion: String? = null
    @Volatile private var closed = false

    val available: Boolean get() = !closed && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        Build.SUPPORTED_ABIS.contains("arm64-v8a") &&
        isGoogleG6(Build.MANUFACTURER, Build.SOC_MODEL, Build.HARDWARE, Build.MODEL) &&
        DISPATCH_LIBS.all { File(app.applicationInfo.nativeLibraryDir, it).isFile }

    fun snapshot(): TensorTpuModelSnapshot? = selected
    fun isVerified(snapshot: TensorTpuModelSnapshot): Boolean =
        available && snapshot == selected && verifiedVersion == snapshot.version

    suspend fun importModel(
        uri: Uri, onProbe: () -> Unit = {}, onProgress: (GgufImportProgress) -> Unit = {},
    ): TensorTpuModelSnapshot = lock.withLock {
        require(uri.scheme == "content") { "Wybierz pobrany plik .litertlm w systemowym oknie plików." }
        check(available) { "Ten tryb wymaga Pixela z Google Tensor G6 i biblioteką TPU." }
        coroutineScope {
            val signal = CancellationSignal()
            val stream = AtomicReference<Closeable?>()
            val worker = async(Dispatchers.IO) { importLocked(uri, signal, stream, onProbe, onProgress) }
            try { worker.await() }
            catch (e: CancellationException) {
                withContext(NonCancellable + Dispatchers.IO) {
                    runCatching { signal.cancel() }
                    runCatching { stream.get()?.close() }
                    worker.join()
                }
                throw e
            }
        }
    }

    private suspend fun importLocked(
        uri: Uri, signal: CancellationSignal, stream: AtomicReference<Closeable?>,
        onProbe: () -> Unit, onProgress: (GgufImportProgress) -> Unit,
    ): TensorTpuModelSnapshot {
        val (knownSize, displayName) = try {
            app.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE, OpenableColumns.DISPLAY_NAME),
                null, null, null, signal)?.use { cursor ->
                val size = cursor.getColumnIndex(OpenableColumns.SIZE)
                val name = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (!cursor.moveToFirst()) null else
                    (if (size >= 0 && !cursor.isNull(size)) cursor.getLong(size).takeIf { it > 0 } else null) to
                    (if (name >= 0) cursor.getString(name) else null)
            } ?: (null to null)
        } catch (_: IllegalArgumentException) { null to null } catch (_: UnsupportedOperationException) { null to null }
        require(knownSize == null || knownSize in 16..TpuTrialFiles.MAX_BYTES) {
            "Nieprawidłowy rozmiar pakietu TPU (limit: 12 GiB)."
        }
        check(directory.mkdir() || directory.isDirectory) { "Nie udało się utworzyć folderu modeli TPU." }
        directory.listFiles()?.filter { TpuTrialFiles.isStaging(it.name) }?.forEach { it.delete() }
        val cacheExpiry = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
        app.cacheDir.listFiles()?.filter {
            it.name.matches(trialCachePattern) && it.lastModified() in 1 until cacheExpiry
        }?.forEach { it.deleteRecursively() }
        check(directory.usableSpace >= (knownSize ?: 0L) + SPACE_RESERVE) {
            "Brakuje miejsca na prywatną kopię modelu TPU."
        }
        val temporary = TpuTrialFiles.createStage(directory)
        val digest = MessageDigest.getInstance("SHA-256")
        var bytes = 0L
        var lastUpdate = 0L
        try {
            onProgress(GgufImportProgress(0, knownSize))
            val afd = app.contentResolver.openAssetFileDescriptor(uri, "r", signal)
                ?: error("Nie udało się otworzyć pliku modelu TPU.")
            afd.use { descriptor ->
                DataInputStream(descriptor.createInputStream().buffered(128 * 1024)).use { input ->
                    stream.set(input)
                    signal.throwIfCanceled()
                    val magic = ByteArray(8)
                    try { input.readFully(magic) } catch (_: java.io.EOFException) {
                        error("Plik jest pusty albo niekompletny.")
                    }
                    require(isLiteRtMagic(magic)) { "Wybierz gotowy pakiet .litertlm, nie surowy .tflite ani GGUF." }
                    FileOutputStream(temporary).use { raw ->
                        val output = raw.buffered(128 * 1024)
                        output.write(magic)
                        digest.update(magic)
                        bytes = magic.size.toLong()
                        val buffer = ByteArray(1024 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            signal.throwIfCanceled()
                            val n = input.read(buffer)
                            if (n < 0) break
                            check(n > 0) { "Odczyt pliku modelu został przerwany." }
                            require(bytes + n <= TpuTrialFiles.MAX_BYTES) { "Plik przekracza limit 12 GiB." }
                            check(directory.usableSpace >= SPACE_RESERVE + n) { "Brakuje miejsca na model TPU." }
                            output.write(buffer, 0, n)
                            digest.update(buffer, 0, n)
                            bytes += n
                            val now = SystemClock.elapsedRealtime()
                            if (now - lastUpdate >= 250) {
                                onProgress(GgufImportProgress(bytes, knownSize))
                                lastUpdate = now
                            }
                        }
                        output.flush()
                        raw.fd.sync()
                    }
                }
            }
            stream.set(null)
            val hash = hex(digest.digest())
            require(knownSize == null || bytes == knownSize) { "Kopia pliku jest niekompletna." }
            val pinned = bundles.firstOrNull { it.sizeBytes == bytes && it.sha256 == hash }
            onProgress(GgufImportProgress(bytes, knownSize ?: bytes))
            currentCoroutineContext().ensureActive()
            signal.throwIfCanceled()
            onProbe()
            val old = selected?.takeIf { it.version == hash }
            val installed = file(hash)
            val existing = old?.takeIf { installed.length() == bytes }
            check(old == null || existing != null) {
                "Kopia aktywnego pakietu TPU jest niekompletna. Usuń ją przed ponownym importem."
            }
            closeLoaded()
            val cap = pinned?.contextTokens ?: CUSTOM_CONTEXT_CAP
            // The helper is private to Aurora and receives only the basename of our staged file or an already
            // installed digest. Its native crash cannot kill the chat process or commit a model.
            val tokens = TpuProbeClient.run(app, (existing?.let { installed } ?: temporary).name, cap)
            currentCoroutineContext().ensureActive()
            signal.throwIfCanceled()
            if (existing != null) {
                check(existing.contextTokens == tokens) { "Zapisany pakiet TPU ma inny kontekst niż wcześniej." }
                verifiedVersion = hash
                cleanupModels(hash)
                return existing
            }
            val entry = pinned?.snapshot(tokens)
                ?: TensorTpuModelSnapshot(customModelName(displayName), bytes, hash, tokens, custom = true)
            val imported = ModelCandidateSwitch.activate(
                temporary, installed, entry,
                probe = { /* isolated qualification completed above for the same private file */ },
                beforeCommit = { signal.throwIfCanceled(); check(!closed) },
                writeSelection = ::storeSelection,
                readSelection = ::loadSelection,
            )
            selected = imported
            verifiedVersion = hash
            cleanupModels(hash)
            return imported
        } finally {
            stream.set(null)
            temporary.delete()
        }
    }

    /** Called only by the private probe service. Does not read or write the selection. */
    internal suspend fun inspectAndProbe(name: String, cap: Int): Int {
        check(available) { "Ten proces nie ma dostępu do środowiska Tensor G6." }
        val weights = TpuTrialFiles.resolve(directory, name)
        val metadata = inspectModel(weights, cap)
        var candidateEngine: Engine? = null
        val trialCache = java.nio.file.Files.createTempDirectory(app.cacheDir.toPath(), "au-tpu-trial-").toFile()
        try {
            withContext(Dispatchers.IO) {
                candidateEngine = openEngine(weights, metadata, trialCache)
            }
            val snapshot = TensorTpuModelSnapshot("", weights.length(), "", metadata.effectiveTokens)
            for (probe in ModelProbeContract.cases) {
                val result = withTimeoutOrNull(PROBE_TIMEOUT_MS) {
                    turnLocked(snapshot, "", probe.prompt, 16, {}, {}, candidate = checkNotNull(candidateEngine))
                } ?: error("Model TPU nie odpowiedział na czas.")
                check(ModelProbeContract.accepts(result, probe)) {
                    "Pakiet TPU działa, ale nie odpowiedział poprawnie w próbie zgodności."
                }
            }
            return metadata.effectiveTokens
        } finally {
            withContext(NonCancellable + Dispatchers.IO) {
                candidateEngine?.let { runCatching { it.close() } }
                trialCache.deleteRecursively()
            }
        }
    }

    suspend fun verify(snapshot: TensorTpuModelSnapshot): Boolean = lock.withLock {
        if (isVerified(snapshot)) return@withLock true
        withTimeoutOrNull(PROBE_TIMEOUT_MS) { turnLocked(snapshot, "", "Reply only OK.", 8, {}, {}) }
        isVerified(snapshot)
    }

    suspend fun deleteModel() = withContext(Dispatchers.IO) {
        lock.withLock {
            closeLoaded()
            selected?.let { model ->
                val saved = file(model.version)
                check(!saved.exists() || saved.delete()) { "Nie udało się usunąć modelu TPU." }
            }
            check(settings.edit().remove("version").remove("context_tokens").commit()) {
                "Nie udało się zapisać usunięcia modelu TPU."
            }
            index.delete()
            check(!index.baseFile.exists()) { "Nie udało się zapisać usunięcia modelu TPU." }
            selected = null
            cleanupModels(null)
        }
    }

    suspend fun unload() = withContext(Dispatchers.IO) { lock.withLock { closeLoaded() } }

    fun dispose() {
        closed = true
        disposalScope.launch {
            try { lock.withLock { closeLoaded() } }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { android.util.Log.w("AuroraTpu", "TPU cleanup failed during disposal") }
        }
    }

    fun agentModel(
        snapshot: TensorTpuModelSnapshot,
        skill: String? = null,
        metrics: (GgufTurnMetrics) -> Unit = {},
    ): AgentModel = object : AgentModel {
        private fun content(system: String, text: String): String =
            if (skill != null && system.startsWith("You are Aurora"))
                "Skill włączony przez użytkownika, podporządkowany zasadom Aurory:\n" + skill.take(12000) + "\n\nRozmowa:\n$text"
            else text
        override suspend fun limit(): Int = snapshot.contextTokens
        override suspend fun count(system: String, text: String): Int = upperTokenBound(system, content(system, text))
        override suspend fun reply(
            system: String, text: String, maxOutput: Int, onChunk: (String) -> Unit,
        ): String = lock.withLock { turnLocked(snapshot, system, content(system, text), maxOutput, onChunk, metrics) }
    }

    private suspend fun turnLocked(
        snapshot: TensorTpuModelSnapshot, system: String, text: String, maxOutput: Int,
        onChunk: (String) -> Unit, metrics: (GgufTurnMetrics) -> Unit, candidate: Engine? = null,
    ): String {
        val outputLimit = maxOutput.coerceIn(1, 2048)
        require(upperTokenBound(system, text).toLong() + outputLimit <= snapshot.contextTokens) {
            "Tekst jest za długi dla wybranego modelu TPU. Skróć rozmowę lub zmień model."
        }
        var active: Conversation? = null
        val signal = Channel<Unit>(Channel.CONFLATED)
        val terminal = CompletableDeferred<Throwable?>()
        val out = StringBuilder()
        val start = SystemClock.elapsedRealtime()
        var first: Long? = null
        try {
            currentCoroutineContext().ensureActive()
            withContext(Dispatchers.IO) {
                // Save the conversation before resuming the caller so cancellation during
                // native initialization cannot leak the conversation or dispatch context.
                active = (candidate ?: acquire(snapshot)).createConversation(ConversationConfig(
                    systemInstruction = system.takeUnless { it.isBlank() }?.let { Contents.of(it) },
                    automaticToolCalling = false,
                    maxOutputToken = outputLimit,
                ))
                currentCoroutineContext().ensureActive()
            }
            val conversation = checkNotNull(active)
            withContext(Dispatchers.IO) {
                conversation.sendMessageAsync(Contents.of(text), object : MessageCallback {
                    override fun onMessage(message: Message) {
                        val token = message.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }
                        if (token.isEmpty()) return
                        synchronized(out) {
                            if (first == null) first = SystemClock.elapsedRealtime() - start
                            out.append(token.take((OUTPUT_CHARS - out.length).coerceAtLeast(0)))
                        }
                        signal.trySend(Unit)
                    }
                    override fun onDone() { terminal.complete(null); signal.close() }
                    override fun onError(throwable: Throwable) { terminal.complete(throwable); signal.close() }
                }, maxOutputToken = outputLimit)
            }
            for (event in signal) onChunk(synchronized(out) { out.toString() })
            terminal.await()?.let { throw it }
            val result = synchronized(out) { out.toString() }
            check(result.isNotBlank()) { "Model TPU zwrócił pustą odpowiedź." }
            if (candidate == null) verifiedVersion = snapshot.version
            metrics(GgufTurnMetrics(synchronized(out) { first }, SystemClock.elapsedRealtime() - start, null))
            return result
        } catch (e: CancellationException) {
            throw e
        } catch (e: LinkageError) {
            if (candidate == null) verifiedVersion = null
            throw IllegalStateException("Brak zgodnego interfejsu LiteRT dla modelu TPU.", e)
        } catch (e: Exception) {
            if (candidate == null) verifiedVersion = null
            throw IllegalStateException("Nie udało się wykonać zapytania na TPU. Aurora nie przełącza modelu na CPU ani GPU.", e)
        } finally {
            withContext(NonCancellable + Dispatchers.IO) {
                active?.let { conversation ->
                    if (!terminal.isCompleted) runCatching { conversation.cancelProcess() }
                    runCatching { conversation.close() }
                }
            }
            signal.close()
        }
    }

    private fun acquire(snapshot: TensorTpuModelSnapshot): Engine {
        check(available && snapshot == selected) { "Nie ma aktywnego pliku zgodnego z Google Tensor G6." }
        val cap = bundles.firstOrNull { it.sha256 == snapshot.version }?.contextTokens ?: CUSTOM_CONTEXT_CAP
        engine?.takeIf { loadedVersion == snapshot.version }?.let { return it }
        closeLoaded()
        val weights = file(snapshot.version)
        check(weights.isFile && weights.length() == snapshot.sizeBytes) {
            "Brakuje kompletnego pliku .litertlm. Zaimportuj go ponownie."
        }
        val cache = File(app.cacheDir, "au-tensor-g6-" + snapshot.version.take(12))
        check(cache.mkdir() || cache.isDirectory) { "Nie udało się utworzyć pamięci podręcznej TPU." }
        val metadata = inspectModel(weights, cap)
        check(metadata.effectiveTokens == snapshot.contextTokens) {
            "Metadane modelu TPU zmieniły się. Zaimportuj go ponownie."
        }
        return openEngine(weights, metadata, cache).also {
            engine = it
            loadedVersion = snapshot.version
        }
    }

    private fun openEngine(weights: File, metadata: TensorTpuContextProfile, cache: File): Engine = try {
        Engine(EngineConfig(
            modelPath = weights.absolutePath,
            backend = Backend.NPU(nativeLibraryDir = app.applicationInfo.nativeLibraryDir),
            visionBackend = null, audioBackend = null,
            maxNumTokens = metadata.engineTokens,
            cacheDir = cache.absolutePath,
        )).also {
            try { it.initialize() }
            catch (e: Throwable) {
                runCatching { if (it.isInitialized()) it.close() }
                throw e
            }
        }
    } catch (e: LinkageError) {
        throw IllegalStateException("Brak zgodnej biblioteki LiteRT lub sterownika TPU w systemie.", e)
    } catch (e: Exception) {
        throw IllegalStateException("Model nie uruchomił się na TPU Google Tensor G6. Nie użyto CPU ani GPU jako zamiennika.", e)
    }

    private fun inspectModel(weights: File, cap: Int): TensorTpuContextProfile =
        try {
            ModelInfo.from(weights.absolutePath).use { info ->
                check(info is ModelInfo.Llm && BackendType.NPU in info.supportedBackends(Modality.TEXT)) {
                    "Pakiet nie deklaruje obsługi tekstu na TPU."
                }
                // Older exporters omit brand or SoC. Reject contradictions and require
                // actual text generation through the NPU backend on the G6 device.
                check(info.npuBrand(Modality.TEXT) in setOf(NpuBrand.GOOGLE_TENSOR, NpuBrand.UNKNOWN) &&
                    compatibleSocMetadata(info.socName(Modality.TEXT))) {
                    "Metadane TPU nie odpowiadają Google Tensor G6."
                }
                contextProfile(info.maxContextTokens(), info.isDynamicContext(), cap)
            }
        } catch (e: LinkageError) {
            throw IllegalStateException("Zainstalowany LiteRT nie obsługuje odczytu metadanych TPU.", e)
        } catch (e: Exception) {
            throw IllegalStateException("Nie można sprawdzić metadanych LiteRT dla Google Tensor G6: " +
                (e.message ?: "nieznany błąd"), e)
        }

    private fun closeLoaded() {
        val old = engine
        loadedVersion = null
        verifiedVersion = null
        try {
            old?.close()
        } catch (e: LinkageError) {
            throw IllegalStateException("Nie udało się bezpiecznie zwolnić silnika TPU.", e)
        }
        // Keep ownership on failure; a failed close cannot permit the next model to start.
        engine = null
    }

    private fun file(hash: String): File {
        require(isDigest(hash))
        return File(directory, "$hash.litertlm")
    }
    private fun loadSelection(): TensorTpuModelSnapshot? = runCatching {
        val record = try {
            DataInputStream(index.openRead()).use { input ->
                readRecord(input)
            }
        } catch (_: FileNotFoundException) {
            check(!index.baseFile.exists() && !File(index.baseFile.path + ".bak").exists()) {
                "Nie można odczytać istniejącego zapisu modelu TPU."
            }
            pinnedSelection(settings.getString("version", null), settings.getInt("context_tokens", 0))
        }
        record?.takeIf { file(it.version).isFile && file(it.version).length() == it.sizeBytes }
    }.getOrNull()

    private fun storeSelection(snapshot: TensorTpuModelSnapshot) {
        val raw = index.startWrite()
        try {
            writeRecord(DataOutputStream(raw), snapshot)
            raw.fd.sync()
            index.finishWrite(raw)
        } catch (e: Exception) {
            index.failWrite(raw)
            throw e
        }
    }
    private fun cleanupModels(keep: String?) {
        directory.listFiles()?.filter { TpuTrialFiles.isInstalled(it.name) && it.nameWithoutExtension != keep }
            ?.forEach {
                it.delete()
                File(app.cacheDir, "au-tensor-g6-" + it.nameWithoutExtension.take(12)).deleteRecursively()
            }
    }

    companion object {
        private const val PROBE_TIMEOUT_MS = 60_000L
        private const val SPACE_RESERVE = 256L * 1024 * 1024
        private const val OUTPUT_CHARS = 32_000
        private const val CUSTOM_CONTEXT_CAP = 8192
        private val digestPattern = Regex("[0-9a-f]{64}")
        private val trialCachePattern = Regex("au-tpu-trial-[0-9]+")
        internal fun isDigest(hash: String) = digestPattern.matches(hash)
        internal fun customModelName(name: String?): String =
            name.orEmpty().substringAfterLast('/').substringAfterLast('\\')
                .filterNot { Character.isISOControl(it) || Character.getType(it) == Character.FORMAT.toInt() }
                .trim().replace(Regex("(?i)[.]litertlm$"), "").trim().take(96)
                .ifBlank { "Własny model TPU" }

        private val disposalScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val DISPATCH_LIBS = listOf("libLiteRtDispatch_GoogleTensor.so", "liblitertlm_jni.so")

        val bundles: List<TensorTpuBundle> = listOf(
            TensorTpuBundle("Gemma 4 E2B • Tensor G6", "gemma-4-E2B-it_Google_Tensor_G6.litertlm",
                3_453_960_202L, "d6cbe8d625f4965a8c32565f65ae774d19598d0d967a4c2101a7e04988daaf58",
                8_192, "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/blob/2e12bfd869b2962984f97a1f2a26807316d534cc/gemma-4-E2B-it_Google_Tensor_G6.litertlm"),
            TensorTpuBundle("Gemma 3 1B • Tensor G6 (społeczność)", "Gemma3-1B-IT_int8_aot_ekv4096_G6.litertlm",
                2_110_160_272L, "de1caa5ed962eb99b8a3da63423085bfe39f2db09f66e226db523cf3a7126f55",
                4_096, "https://huggingface.co/litert-community/Gemma3-1B-IT-Tensor-NPU/blob/1e14d0b91070f0fab29071364412299b688e5b68/Gemma3-1B-IT_int8_aot_ekv4096_G6.litertlm"),
        )

        private fun pinnedSelection(hash: String?, tokens: Int): TensorTpuModelSnapshot? =
            bundles.firstOrNull { it.sha256 == hash && tokens in 512..it.contextTokens }?.snapshot(tokens)

        internal fun readRecord(input: DataInputStream): TensorTpuModelSnapshot? {
            val format = input.readInt()
            check(format in 1..2)
            val hash = input.readUTF()
            val tokens = input.readInt()
            val custom = if (format == 2 && input.readBoolean())
                TensorTpuModelSnapshot(input.readUTF(), input.readLong(), hash, tokens, custom = true) else null
            check(input.read() == -1)
            return if (custom == null) pinnedSelection(hash, tokens)
            else custom.takeIf { isDigest(hash) && tokens in 512..CUSTOM_CONTEXT_CAP &&
                it.sizeBytes in 16..TpuTrialFiles.MAX_BYTES && it.displayName.isNotBlank() && it.displayName.length <= 96 }
        }

        internal fun writeRecord(output: DataOutputStream, model: TensorTpuModelSnapshot) = with(output) {
            writeInt(2)
            writeUTF(model.version)
            writeInt(model.contextTokens)
            writeBoolean(model.custom)
            if (model.custom) { writeUTF(model.displayName); writeLong(model.sizeBytes) }
            flush()
        }

        fun isGoogleG6(manufacturer: String, soc: String, hardware: String, model: String): Boolean {
            if (!manufacturer.equals("Google", ignoreCase = true)) return false
            val socKey = soc.lowercase(java.util.Locale.ROOT).filter(Char::isLetterOrDigit)
            return socKey in setOf("tensorg6", "googletensorg6", "gs601", "malibu") ||
                hardware.equals("malibu", ignoreCase = true) ||
                model.lowercase(java.util.Locale.ROOT).trim() in
                setOf("pixel 11", "pixel 11 pro", "pixel 11 pro xl", "pixel 11 pro fold")
        }

        fun compatibleSocMetadata(name: String?): Boolean {
            val key = name.orEmpty().lowercase(java.util.Locale.ROOT).filter(Char::isLetterOrDigit)
            return key in setOf("", "unknown", "google", "googletensor",
                "googlenpu", "tensorg6", "googletensorg6", "g6", "gs601", "malibu", "googlelga101", "lga101")
        }

        fun contextProfile(maximum: Int, dynamic: Boolean, appCap: Int): TensorTpuContextProfile {
            check(maximum in 512..131_072 && appCap in 512..131_072) { "Brak prawidłowego limitu kontekstu TPU." }
            val effective = minOf(maximum, appCap)
            // Static AOT models already have an exact compiled shape; don't override it.
            return TensorTpuContextProfile(effective, if (dynamic) effective else null)
        }

        // The published Kotlin API counts tokens only after evaluation. Upper-bound estimate for
        // byte-fallback text tokenizers plus conservative chat template overhead.
        fun upperTokenBound(system: String, text: String): Int =
            (system.toByteArray(Charsets.UTF_8).size.toLong() + text.toByteArray(Charsets.UTF_8).size + 96)
                .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

        fun isLiteRtMagic(bytes: ByteArray): Boolean = bytes.contentEquals("LITERTLM".toByteArray(Charsets.US_ASCII))
        private fun hex(bytes: ByteArray): String = buildString(bytes.size * 2) {
            val digits = "0123456789abcdef"
            for (b in bytes) { val i = b.toInt() and 255; append(digits[i shr 4]); append(digits[i and 15]) }
        }
    }
}
