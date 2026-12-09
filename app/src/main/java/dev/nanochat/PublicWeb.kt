package dev.nanochat

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.IDN
import java.net.Inet6Address
import java.net.InetAddress
import java.net.Proxy
import java.net.URI
import java.net.UnknownHostException
import java.nio.charset.Charset
import java.util.Collections
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.GZIPInputStream

internal data class PublicWebResponse(val url: String, val contentType: String, val bytes: ByteArray) {
    fun text(): String {
        val name = Regex("""(?:^|;)\s*charset\s*=\s*["']?([a-zA-Z0-9._-]+)""", RegexOption.IGNORE_CASE)
            .find(contentType)?.groupValues?.get(1)?.lowercase(Locale.ROOT)
        val charset = if (name in setOf("utf-8", "utf8", "utf-16", "utf-16le", "utf-16be", "iso-8859-1", "iso-8859-2", "windows-1250", "windows-1252", "us-ascii"))
            runCatching { Charset.forName(name) }.getOrDefault(Charsets.UTF_8) else Charsets.UTF_8
        return bytes.toString(charset).removePrefix("\uFEFF")
    }
}

internal class PublicWebException(val status: Int, message: String) : IllegalStateException(message)

/** Only the transport may consume these DNS answers. The transport must keep the original HTTPS name. */
internal class PublicHopDns(
    private val host: String,
    private val resolve: (String) -> List<InetAddress>,
    private val checkAllowed: () -> Unit,
) : Dns {
    private var pinned: List<InetAddress>? = null

    @Synchronized override fun lookup(hostname: String): List<InetAddress> {
        checkAllowed()
        if (!hostname.equals(host, ignoreCase = true)) throw UnknownHostException("Niedozwolona domena połączenia.")
        pinned?.let { return it }
        val candidates = resolve(host).distinct()
        checkAllowed()
        if (candidates.isEmpty() || candidates.any { !PublicWeb.isPublicIp(it) })
            throw UnknownHostException("Domena nie ma wyłącznie publicznych adresów.")
        return Collections.unmodifiableList(candidates).also { pinned = it }
    }

    /** No new lookup here. Confirm the already-connected socket is from the exact vetted answer set. */
    @Synchronized fun acceptsPeer(address: InetAddress?): Boolean =
        address != null && pinned?.contains(address) == true
}

/** Only the explicit Internet screens call this. No WebView, cookies or file uploads. Only allowlisted search APIs can receive JSON. */
internal object PublicWeb {
    private const val HARD_LIMIT = 4 * 1024 * 1024
    private val jsonContentType = "application/json; charset=utf-8".toMediaType()
    private val transport by lazy {
        OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .cache(null)
            .connectTimeout(7, TimeUnit.SECONDS)
            .readTimeout(6500, TimeUnit.MILLISECONDS)
            .writeTimeout(7, TimeUnit.SECONDS)
            .build()
    }
    private val redirectCodes = setOf(301, 302, 303, 307, 308)

    fun safeUri(raw: String): URI {
        val s = raw.trim()
        require(s.length in 9..2048 && s.none { it.isISOControl() || it == '\\' }) { "Podaj poprawny publiczny adres HTTPS." }
        val uri = try { URI(s).normalize() } catch (_: Exception) { error("Niepoprawny adres HTTPS.") }
        require(uri.scheme.equals("https", true) && uri.rawUserInfo == null && (uri.port == -1 || uri.port == 443)) {
            "Obsługuję wyłącznie adresy HTTPS na standardowym porcie, bez danych logowania."
        }
        val host = uri.host?.trimEnd('.')?.lowercase(Locale.ROOT) ?: error("Adres nie zawiera poprawnej domeny.")
        require(host.length in 4..253 && '.' in host && !host.last().isDigit() && host.split('.').all {
            it.length in 1..63 && it.first().isLetterOrDigit() && it.last().isLetterOrDigit() &&
                it.all { c -> c.isLetterOrDigit() || c == '-' }
        } && !host.endsWith(".local") && !host.endsWith(".internal") && !host.endsWith(".localhost") &&
            !host.endsWith(".lan") && !host.endsWith(".home") && !host.endsWith(".onion")) {
            "Użyj publicznej nazwy domeny. Adresy lokalne i wpisy IP są niedostępne."
        }
        require(IDN.toASCII(host) == host) { "Użyj domeny w standardowym formacie HTTPS." }
        require(uri.rawAuthority.equals(host, true) || uri.rawAuthority.equals("$host:443", true)) { "Niepoprawna domena URL." }
        return URI.create(uri.toASCIIString().substringBefore('#'))
    }

    /** Reject special-purpose addresses and all DNS names with at least one private answer. */
    fun isPublicIp(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
            address.isSiteLocalAddress || address.isMulticastAddress) return false
        val b = address.address.map { it.toInt() and 255 }
        if (address is Inet6Address) {
            // Global unicast only; conservatively exclude IANA special-purpose protocol blocks.
            if (b[0] !in 0x20..0x3f || b[0] == 0x20 && b[1] == 0x02) return false
            if (b[0] == 0x20 && b[1] == 0x01 &&
                (b[2] in 0..1 || b[2] == 0x0d && b[3] == 0xb8)) return false
            if (b[0] == 0x3f && b[1] == 0xff && b[2] in 0..15) return false
            return true
        }
        return when (b[0]) {
            0, 10, 127, 224, 225, 226, 227, 228, 229, 230, 231, 232, 233, 234, 235, 236, 237, 238, 239 -> false
            100 -> b[1] !in 64..127
            169 -> b[1] != 254
            172 -> b[1] !in 16..31
            192 -> !(b[1] == 168 || b[1] == 0 && (b[2] == 0 || b[2] == 2) ||
                b[1] == 88 && b[2] == 99)
            198 -> !(b[1] in 18..19 || b[1] == 51 && b[2] == 100)
            203 -> !(b[1] == 0 && b[2] == 113)
            else -> b[0] < 240
        }
    }

    suspend fun get(
        url: String,
        accept: String,
        maxBytes: Int = 1_500_000,
        headers: Map<String, String> = emptyMap(),
        sameHostRedirectsOnly: Boolean = false,
        jsonBody: String? = null,
    ): PublicWebResponse = runInterruptible(Dispatchers.IO) {
        val permit = PrivacyMode.begin()
        require(maxBytes in 1..HARD_LIMIT && accept.length in 1..240 && accept.none { it.isISOControl() })
        var uri = safeUri(url)
        require(WebSearchLogic.permitsRequest(uri,headers,jsonBody)) {
            "Dane dostępu można przekazać wyłącznie oficjalnemu API wybranego dostawcy."
        }
        val payloadBytes = jsonBody?.toByteArray(Charsets.UTF_8)
        val deadline = System.nanoTime() + 22_000_000_000L
        repeat(5) {
            checkBudget(deadline)
            permit.check()
            val request = request(uri, accept, headers, payloadBytes)
            // OkHttp's route planner consumes this exact resolver. Do not separately preflight
            // DNS and then give URLConnection the name to resolve again.
            val hopDns = PublicHopDns(request.url.host, Dns.SYSTEM::lookup) {
                checkBudget(deadline)
                permit.check()
            }
            val client = hopClient(request.url.host, hopDns, deadline, permit::check)
            val call = client.newCall(request)
            try {
                permit.track(call::cancel).use {
                    permit.check()
                    call.execute().use { response ->
                        permit.check()
                        val status = response.code
                        if (status in redirectCodes) {
                            uri = redirect(uri, response.header("Location"), sameHostRedirectsOnly,
                                hasCredentials = headers.isNotEmpty() || payloadBytes != null)
                        } else {
                            if (status !in 200..299) throw PublicWebException(status, when (status) {
                                401, 403 -> "Serwer odmówił dostępu ($status). Może wymagać klucza lub logowania."
                                404 -> "Nie znaleziono strony (404)."
                                429 -> "Serwer ograniczył liczbę zapytań (429). Spróbuj później."
                                else -> "Serwer zwrócił HTTP $status."
                            })
                            val body = response.body
                            val payload = readPayload(body.byteStream(), response.header("Content-Encoding"),
                                body.contentLength(), maxBytes, deadline, permit)
                            return@runInterruptible PublicWebResponse(uri.toASCIIString(),
                                response.header("Content-Type").orEmpty().take(500), payload)
                        }
                    }
                }
            } catch (e: IOException) {
                permit.check()
                throw e
            } finally {
                // In particular, do not allow reuse or HTTP/2 coalescing across redirect hops.
                call.cancel()
                client.connectionPool.evictAll()
            }
        }
        error("Za dużo przekierowań. Otwórz końcowy adres bezpośrednio.")
    }

    internal fun request(uri: URI, accept: String, headers: Map<String, String>, payloadBytes: ByteArray?): Request {
        val builder = Request.Builder()
            .url(uri.toASCIIString())
            .header("User-Agent", "AuroraLokalna/0.7 (Android; manual reader)")
            .header("Accept", accept)
            // Explicit header disables OkHttp transparent gzip; our bounded reader decodes it if sent anyway.
            .header("Accept-Encoding", "identity")
        headers.forEach { (key, value) -> builder.header(key, value) }
        val request = if (payloadBytes == null) builder.get().build() else builder.post(payloadBytes.toRequestBody(jsonContentType)).build()
        check(request.url.isHttps && request.url.host.equals(uri.host, true) && request.url.port == 443)
        // Provider allowlist used the original URI; ensure the credential-bearing wire path is exactly the same.
        if (headers.isNotEmpty() || payloadBytes != null)
            check(request.url.encodedPath == uri.rawPath && request.url.encodedQuery == uri.rawQuery)
        return request
    }

    internal fun redirect(from: URI, location: String?, sameHostOnly: Boolean, hasCredentials: Boolean): URI {
        require(!hasCredentials) { "Żądanie ze zmienionym adresem zostało przerwane. Klucz nie został przesłany dalej." }
        val next = safeUri(from.resolve(location ?: error("Serwer nie podał adresu przekierowania.")).toASCIIString())
        require(!sameHostOnly || from.host.equals(next.host, true)) {
            "Dostawca przekierował do innej domeny. Nie wysłano do niej zapytania."
        }
        return next
    }

    internal fun hopClient(host: String, dns: PublicHopDns, deadline: Long, checkAllowed: () -> Unit): OkHttpClient {
        checkBudget(deadline)
        val attempted = AtomicBoolean()
        return transport.newBuilder()
            // Explicitly new per hop; newBuilder would otherwise share the default pool.
            .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
            .dns(dns)
            .callTimeout(TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime()).coerceAtLeast(1), TimeUnit.MILLISECONDS)
            .addNetworkInterceptor { chain ->
                checkBudget(deadline)
                checkAllowed()
                if (!attempted.compareAndSet(false, true)) throw IOException("Automatyczne ponowienie zapytania zostało zablokowane.")
                val connection = chain.connection() ?: error("Brak połączenia HTTPS.")
                val req = chain.request()
                val peer = connection.socket().inetAddress
                if (!req.url.isHttps || !req.url.host.equals(host, true) || req.url.port != 443 ||
                    connection.handshake() == null || connection.route().proxy != Proxy.NO_PROXY ||
                    !dns.acceptsPeer(peer)) throw IOException("Połączenie nie odpowiada sprawdzonemu adresowi HTTPS.")
                chain.proceed(req)
            }
            // Keep normal platform trust manager and hostname/SNI verification; never substitute an IP in the URL.
            .build()
    }

    private fun checkBudget(deadline: Long) {
        if (Thread.currentThread().isInterrupted) throw InterruptedException()
        check(System.nanoTime() - deadline < 0L) { "Przekroczono czas odczytu z internetu." }
    }

    internal fun readPayload(
        input: InputStream,
        contentEncoding: String?,
        contentLength: Long,
        max: Int,
        deadline: Long,
        permit: PrivacyNetworkGate.Lease,
    ): ByteArray = input.use { stream ->
        val encoding = contentEncoding?.trim()?.lowercase(Locale.ROOT).orEmpty()
        require(encoding in setOf("", "identity", "gzip", "x-gzip")) { "Nieobsługiwane kodowanie serwera." }
        if (encoding.isEmpty() || encoding == "identity")
            require(contentLength <= max) { "Plik jest za duży do odczytu." }
        checkBudget(deadline)
        permit.check()
        val payload = if (encoding == "gzip" || encoding == "x-gzip")
            GZIPInputStream(stream).use { readBounded(it, max, deadline, permit) }
        else readBounded(stream, max, deadline, permit)
        permit.check()
        payload
    }

    private fun readBounded(input: InputStream, max: Int, deadline: Long, permit: PrivacyNetworkGate.Lease): ByteArray {
        val output = ByteArrayOutputStream(minOf(16_384, max))
        val buffer = ByteArray(8192)
        while (true) {
            checkBudget(deadline)
            permit.check()
            val n = input.read(buffer)
            if (n < 0) return output.toByteArray()
            require(output.size() + n <= max) { "Plik jest za duży do odczytu." }
            output.write(buffer, 0, n)
        }
    }
}
