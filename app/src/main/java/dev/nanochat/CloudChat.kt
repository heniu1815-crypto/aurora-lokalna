package dev.nanochat

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.net.Proxy
import java.net.URL
import java.security.KeyStore
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** No credentials enter Session, Workspace, exports or compose saved state. */
internal class CloudChatConfig(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("cloud-chat-v1", Context.MODE_PRIVATE)
    data class Public(val model: String, val hasKey: Boolean, val zdr: Boolean)
    fun status(p: CloudTextProvider) = Public(preferences.getString(p.id + ".model", "").orEmpty(),
        preferences.contains(p.id + ".secret"), preferences.getBoolean(p.id + ".zdr", false))
    private fun alias(p: CloudTextProvider) = "aurora.cloud-chat.v1." + p.id
    private fun keystore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    fun save(p: CloudTextProvider, model: String, key: String, zdr: Boolean) = synchronized(lock) {
        require(CloudChatProtocol.validModel(model)) { "Wpisz dokładne ID modelu z katalogu dostawcy, bez opcji auto i :online." }
        val edit = preferences.edit().putString(p.id + ".model", model).putBoolean(p.id + ".zdr", zdr)
        if (key.isNotEmpty()) {
            require(CloudChatProtocol.validKey(key)) { "Klucz API ma nieprawidłowy format." }
            val alias = alias(p)
            val encKey = (keystore().getKey(alias, null) as? SecretKey) ?: KeyGenerator
                .getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
                    init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
                    generateKey()
                }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, encKey)
            cipher.updateAAD(p.id.toByteArray())
            val plain = key.toByteArray(Charsets.UTF_8)
            val ciphertext = try { cipher.doFinal(plain) } finally { plain.fill(0) }
            edit.putString(p.id + ".secret", Base64.encodeToString(cipher.iv + ciphertext, Base64.NO_WRAP))
        } else require(preferences.contains(p.id + ".secret")) { "Wklej klucz API." }
        check(edit.commit()) { "Nie udało się zapisać ustawień dostawcy." }
    }

    fun remove(p: CloudTextProvider) = synchronized(lock) {
        keystore().deleteEntry(alias(p))
        check(preferences.edit().remove(p.id + ".secret").commit()) { "Nie udało się zapisać zmiany." }
    }

    private fun loadKey(p: CloudTextProvider, expected: Public): String = synchronized(lock) {
        check(status(p) == expected && expected.hasKey) { "Ustawienia zmieniły się. Sprawdź dostawcę i model." }
        val blob = Base64.decode(preferences.getString(p.id + ".secret", null), Base64.NO_WRAP)
        check(blob.size in 38..540) { "Zapisany klucz ma nieprawidłowy format." }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val key = keystore().getKey(alias(p), null) ?: error("Zapisany klucz jest niedostępny.")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, blob.copyOfRange(0, 12)))
        cipher.updateAAD(p.id.toByteArray())
        val plain = cipher.doFinal(blob, 12, blob.size - 12)
        try { plain.toString(Charsets.UTF_8) } finally { plain.fill(0) }
    }

    suspend fun ask(p: CloudTextProvider, config: Public, prompt: String, cap: Int, english: Boolean = false): CloudChatProtocol.Result =
        withTimeout(65_000) {
            val payload = CloudChatProtocol.request(p, config.model, prompt, cap, config.zdr, english).toByteArray(Charsets.UTF_8)
            val lease = PrivacyMode.begin()
            suspendCancellableCoroutine { continuation ->
                val socket = AtomicReference<HttpsURLConnection?>()
                val cancelled = AtomicBoolean(false)
                continuation.invokeOnCancellation {
                    cancelled.set(true)
                    socket.getAndSet(null)?.let { connection -> CoroutineScope(Dispatchers.IO).launch { connection.disconnect() } }
                }
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val secret = try { loadKey(p, config) } catch (_: Exception) {
                            error("Aurora nie może odczytać klucza. Zapisz klucz ponownie.")
                        }
                        if (cancelled.get()) return@launch
                        val conn = URL(p.url).openConnection(Proxy.NO_PROXY) as HttpsURLConnection
                        socket.set(conn)
                        val result = lease.track { conn.disconnect() }.use {
                            check(!cancelled.get())
                            lease.check()
                            conn.requestMethod = "POST"
                            conn.instanceFollowRedirects = false
                            conn.useCaches = false
                            conn.connectTimeout = 12_000
                            conn.readTimeout = 35_000
                            conn.doOutput = true
                            conn.setRequestProperty("Authorization", "Bearer $secret")
                            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                            conn.setRequestProperty("Accept", "application/json")
                            conn.setFixedLengthStreamingMode(payload.size)
                            lease.check()
                            check(!cancelled.get())
                            conn.outputStream.use { it.write(payload) }
                            lease.check()
                            val status = conn.responseCode
                            check(status in 200..299) { CloudChatProtocol.httpError(status) }
                            val raw = conn.inputStream.use { input ->
                                val out = ByteArrayOutputStream()
                                val buffer = ByteArray(8192)
                                var total = 0
                                while (true) {
                                    val n = input.read(buffer)
                                    if (n < 0) break
                                    lease.check()
                                    check(!cancelled.get())
                                    total += n
                                    check(total <= CloudChatProtocol.MAX_RESPONSE_BYTES) { "Odpowiedź dostawcy jest za duża." }
                                    out.write(buffer, 0, n)
                                }
                                out.toString("UTF-8")
                            }
                            lease.check()
                            CloudChatProtocol.response(raw)
                        }
                        if (continuation.isActive) continuation.resume(result)
                    } catch (e: Exception) {
                        val safe = when (e) {
                            is PrivacyNetworkBlocked -> e
                            is IllegalStateException, is IllegalArgumentException -> e
                            else -> IllegalStateException("Połączenie nie zwróciło poprawnej odpowiedzi. Aurora nie ponowi żądania.")
                        }
                        if (continuation.isActive) continuation.resumeWithException(safe)
                    } finally {
                        payload.fill(0)
                        socket.getAndSet(null)?.disconnect()
                    }
                }
            }
        }

    private companion object { val lock = Any() }
}
