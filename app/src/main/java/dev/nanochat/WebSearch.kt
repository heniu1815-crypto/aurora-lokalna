package dev.nanochat

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.security.KeyStore
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal data class WebSearchConfig(
    val keys: Set<WebSearchProvider> = emptySet(), val searEndpoint: String? = null,
    val preferred: WebSearchProvider? = null,
) {
    fun ready(provider: WebSearchProvider): Boolean = when {
        provider.needsKey -> provider in keys
        provider.viaSear -> searEndpoint != null
        else -> true
    }
    fun address(provider: WebSearchProvider): String = when {
        provider.viaSear -> searEndpoint?.let { java.net.URI(it).host }.orEmpty()
        provider.keyHost != null -> provider.keyHost
        else -> "pl.wikipedia.org"
    }
    val default: WebSearchProvider get() = preferred?.takeIf(::ready) ?: listOf(
        WebSearchProvider.BRAVE, WebSearchProvider.SEARXNG, WebSearchProvider.WIKIPEDIA
    ).first(::ready)
    fun label(provider: WebSearchProvider = default): String =
        provider.title + address(provider).takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
}
internal data class WebSearchRoute(val provider: WebSearchProvider, val endpoint: String? = null, val label: String)

internal class WebSearch(context: Context) {
    private val store = WebSearchPrivateStore(context.applicationContext.noBackupFilesDir)

    suspend fun configuration(): WebSearchConfig = withContext(Dispatchers.IO) { store.config() }
    suspend fun route(): WebSearchRoute {
        val c = configuration()
        return WebSearchRoute(c.default,c.searEndpoint.takeIf { c.default.viaSear },c.label())
    }
    suspend fun setDefault(provider: WebSearchProvider) = withContext(Dispatchers.IO) { store.setDefault(provider) }
    suspend fun saveKey(provider: WebSearchProvider,value: String) = withContext(Dispatchers.IO) { store.saveKey(provider,value) }
    suspend fun forgetKey(provider: WebSearchProvider) = withContext(Dispatchers.IO) { store.forgetKey(provider) }
    suspend fun saveSearEndpoint(endpoint: String) = withContext(Dispatchers.IO) { store.saveSearEndpoint(endpoint) }
    suspend fun forgetSearEndpoint() = withContext(Dispatchers.IO) { store.forgetSearEndpoint() }

    /** Invoked by the manual Search action only. No history, retries or model/tool context. */
    suspend fun search(
        query: String,
        provider: WebSearchProvider,
        site: String = "",
        recency: WebSearchRecency = WebSearchRecency.ANY,
        approved: WebSearchRoute? = null,
    ): WebSearchOutcome {
        val settings = configuration()
        require(settings.ready(provider)) { "Skonfiguruj " + provider.title + " w ustawieniach wyszukiwania." }
        if (approved != null) {
            require(approved.provider == provider &&
                approved.endpoint == settings.searEndpoint.takeIf { provider.viaSear } &&
                approved.label == settings.label(provider)) { "Ustawienia dostawcy się zmieniły. Wybierz ponownie." }
        }
        val uri = WebSearchLogic.requestUrl(provider,query,site,recency,settings.searEndpoint)
        val body = WebSearchLogic.requestBody(provider,query,site,recency)
        val headers = if (provider.needsKey) {
            val key = try { withContext(Dispatchers.IO) { store.readKey(provider) } }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { error("Nie można odblokować klucza " + provider.title + ". Zapisz klucz ponownie.") }
            when (provider) {
                WebSearchProvider.BRAVE -> mapOf("X-Subscription-Token" to key)
                WebSearchProvider.TAVILY -> mapOf("Authorization" to "Bearer $key")
                WebSearchProvider.EXA -> mapOf("x-api-key" to key)
                else -> error("Nieznany dostawca.")
            }
        } else emptyMap()

        val response = try {
            PublicWeb.get(uri, "application/json", 780_000, headers, sameHostRedirectsOnly = true, jsonBody = body)
        } catch (e: CancellationException) { throw e }
        catch (e: PrivacyNetworkBlocked) { throw e }
        catch (e: PublicWebException) {
            throw IllegalStateException(httpProblem(provider, e.status))
        } catch (_: Exception) {
            throw IllegalStateException("Nie udało się połączyć z " + provider.title + " po HTTPS. Sprawdź połączenie i ustawienia.")
        }
        val mime = response.contentType.substringBefore(';').trim().lowercase(Locale.ROOT)
        if (!(mime == "application/json" || mime.endsWith("+json"))) {
            error(if (provider.viaSear)
                "Instancja nie zwróciła JSON. W jej ustawieniach włącz format json dla /search."
                else "Usługa nie zwróciła odpowiedzi JSON. Spróbuj ponownie później.")
        }
        return try { withContext(Dispatchers.Default) { WebQuality.filter(query,WebSearchLogic.parse(provider, response.text(), site)) } }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { error("Nie można odczytać wyników tej usługi. Spróbuj ponownie później.") }
    }

    private fun httpProblem(provider: WebSearchProvider, status: Int): String {
        if (status == 429) return "Dostawca ograniczył liczbę zapytań (429). Spróbuj później."
        if (provider.needsKey && status in listOf(401,403))
            return provider.title + " odrzucił klucz lub dostęp. Sprawdź klucz i uprawnienia."
        if (provider.needsKey && status in listOf(402,432,433))
            return provider.title + " nie udostępnił zapytania. Sprawdź limit i stan konta."
        if (provider.viaSear && status in listOf(401, 403))
            return "Instancja SearXNG odmówiła dostępu. Sprawdź, czy /search udostępnia format json bez logowania."
        if (provider.viaSear && status == 404)
            return "Nie znaleziono /search w tej instancji SearXNG. Sprawdź jej adres."
        return "Usługa wyszukiwania zwróciła błąd HTTP $status."
    }
}

/** App-private, non-backed-up storage. The token exists on disk only as AndroidKeyStore-encrypted AES-GCM. */
private class WebSearchPrivateStore(noBackup: File) {
    private val directory = File(noBackup, "web-search-v1")
    private fun keyFile(provider: WebSearchProvider): AtomicFile {
        require(provider.needsKey)
        return AtomicFile(File(directory,provider.name.lowercase(Locale.ROOT) + ".gcm"))
    }
    private fun alias(provider: WebSearchProvider) = "aurora.web.search." + provider.name.lowercase(Locale.ROOT) + ".aes-v1"
    private fun aad(provider: WebSearchProvider) = ("aurora.web.search:" + provider.name.lowercase(Locale.ROOT) + ":v1").toByteArray(Charsets.UTF_8)
    private val selected = AtomicFile(File(directory,"provider.txt"))
    private val sear = AtomicFile(File(directory, "sear-endpoint.txt"))

    fun config(): WebSearchConfig = synchronized(lock) {
        val endpoint = runCatching {
            val value = sear.openRead().use { it.readBounded(1200).toString(Charsets.UTF_8) }
            WebSearchLogic.searEndpoint(value)
        }.getOrNull()
        val installed = WebSearchProvider.entries.filter { it.needsKey }.filterTo(mutableSetOf()) {
            val f = keyFile(it).baseFile
            f.isFile || File(f.path + ".bak").isFile
        }
        val default = runCatching { selected.openRead().use {
            WebSearchProvider.valueOf(it.readBounded(100).toString(Charsets.UTF_8))
        } }.getOrNull()
        WebSearchConfig(installed,endpoint,default)
    }

    fun setDefault(provider: WebSearchProvider) = synchronized(lock) {
        require(config().ready(provider))
        store(selected,provider.name.toByteArray(Charsets.UTF_8))
    }

    fun saveKey(provider: WebSearchProvider,raw: String) {
        require(provider.needsKey)
        val value = raw.trim()
        require(value.length in 8..256 && value.all { it in '!'..'~' }) {
            "Wklej własny klucz API bez spacji."
        }
        synchronized(lock) {
            val plain = value.toByteArray(Charsets.UTF_8)
            try {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.ENCRYPT_MODE, key(provider,allowCreate = true))
                cipher.updateAAD(aad(provider))
                val iv = cipher.iv
                check(iv.size == 12)
                val encrypted = cipher.doFinal(plain)
                val payload = ByteBuffer.allocate(1 + iv.size + encrypted.size).put(1.toByte()).put(iv).put(encrypted).array()
                store(keyFile(provider), payload)
            } catch (_: Exception) {
                error("Nie udało się bezpiecznie zapisać klucza w magazynie Androida.")
            } finally { plain.fill(0) }
        }
    }

    fun readKey(provider: WebSearchProvider): String = synchronized(lock) {
        val packed = keyFile(provider).openRead().use { it.readBounded(512) }
        require(packed.size in 37..285 && packed[0] == 1.toByte())
        val iv = packed.copyOfRange(1, 13)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(provider,allowCreate = false), GCMParameterSpec(128, iv))
        cipher.updateAAD(aad(provider))
        val bytes = cipher.doFinal(packed, 13, packed.size - 13)
        try { bytes.toString(Charsets.UTF_8) } finally { bytes.fill(0) }
    }

    fun forgetKey(provider: WebSearchProvider) = synchronized(lock) {
        keyFile(provider).delete()
        // An old token cannot be recovered with the app if a stale ciphertext copy exists.
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (keys.containsAlias(alias(provider))) keys.deleteEntry(alias(provider))
    }

    fun saveSearEndpoint(raw: String) = synchronized(lock) {
        val endpoint = WebSearchLogic.searEndpoint(raw)
        PublicWeb.safeUri(endpoint) // Syntax only; saving never sends a query or tests the endpoint.
        store(sear, endpoint.toByteArray(Charsets.UTF_8))
    }

    fun forgetSearEndpoint() = synchronized(lock) { sear.delete() }

    private fun key(provider: WebSearchProvider,allowCreate: Boolean): SecretKey {
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keys.getKey(alias(provider), null) as? SecretKey)?.let { return it }
        check(allowCreate)
        val parameters = KeyGenParameterSpec.Builder(alias(provider), KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(parameters)
            generateKey()
        }
    }

    private fun store(file: AtomicFile, data: ByteArray) {
        check(directory.isDirectory || directory.mkdirs())
        val stream = file.startWrite()
        try {
            stream.write(data)
            file.finishWrite(stream)
        } catch (e: Exception) {
            file.failWrite(stream)
            throw e
        }
    }

    private fun java.io.InputStream.readBounded(limit: Int): ByteArray {
        val result = ByteArray(limit + 1)
        var size = 0
        while (size < result.size) {
            val count = read(result, size, result.size - size)
            if (count < 0) break
            if (count == 0) break
            size += count
        }
        require(size <= limit)
        return result.copyOf(size)
    }

    companion object {
        private val lock = Any()
    }
}
