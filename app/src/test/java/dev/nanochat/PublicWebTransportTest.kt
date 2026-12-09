package dev.nanochat

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.zip.GZIPOutputStream

class PublicWebTransportTest {
    private val host = "offers.example.com"
    private val ipv4 = InetAddress.getByAddress(byteArrayOf(1, 1, 1, 1))
    private val secondary = InetAddress.getByAddress(byteArrayOf(8, 8, 8, 8))
    private val local = InetAddress.getByAddress(byteArrayOf(10, 0, 0, 5))
    private fun deadline() = System.nanoTime() + 10_000_000_000L

    @Test fun transportConsumesExactlyThePreviouslyVettedSetForTheSameHop() {
        var lookups = 0
        val answers = mutableListOf(ipv4, secondary, ipv4)
        val dns = PublicHopDns(host, {
            assertEquals(host, it)
            lookups++
            answers
        }, {})
        val client = PublicWeb.hopClient(host, dns, deadline()) {}
        assertSame(dns, client.dns)
        assertFalse(dns.acceptsPeer(ipv4))
        assertEquals(listOf(ipv4, secondary), client.dns.lookup(host))
        answers.clear()
        answers.add(local)
        assertEquals(listOf(ipv4, secondary), client.dns.lookup(host.uppercase()))
        assertEquals(1, lookups)
        assertTrue(dns.acceptsPeer(ipv4))
        assertTrue(dns.acceptsPeer(secondary))
        assertFalse(dns.acceptsPeer(local))
        assertThrows(UnknownHostException::class.java) { client.dns.lookup("other.example.org") }
        assertEquals(1, lookups)
    }

    @Test fun mixedOrEmptyDnsIsRejectedWithoutAnyPermittedPeer() {
        for (answers in listOf(listOf(ipv4, local), listOf(local), emptyList())) {
            val dns = PublicHopDns(host, { answers }, {})
            assertThrows(UnknownHostException::class.java) { dns.lookup(host) }
            assertFalse(dns.acceptsPeer(ipv4))
            assertFalse(dns.acceptsPeer(local))
        }
    }

    @Test fun privacyRevocationDuringResolutionAndAfterResolutionBothFailClosed() {
        val gate = PrivacyNetworkGate(false)
        val lease = gate.allowRequest()
        val dns = PublicHopDns(host, {
            gate.setRestricted(true)
            listOf(ipv4)
        }, lease::check)
        assertThrows(PrivacyNetworkBlocked::class.java) { dns.lookup(host) }
        assertFalse(dns.acceptsPeer(ipv4))

        gate.setRestricted(false)
        val next = gate.allowRequest()
        val cached = PublicHopDns(host, { listOf(ipv4) }, next::check)
        assertEquals(listOf(ipv4), cached.lookup(host))
        gate.setRestricted(true)
        gate.setRestricted(false)
        assertThrows(PrivacyNetworkBlocked::class.java) { cached.lookup(host) }
    }

    @Test fun clientIsDirectAndEachRedirectHopGetsNewPoolAndResolver() {
        val firstDns = PublicHopDns(host, { listOf(ipv4) }, {})
        val secondHost = "another.example.net"
        val secondDns = PublicHopDns(secondHost, { listOf(secondary) }, {})
        val first = PublicWeb.hopClient(host, firstDns, deadline()) {}
        val second = PublicWeb.hopClient(secondHost, secondDns, deadline()) {}
        assertSame(Proxy.NO_PROXY, first.proxy)
        assertFalse(first.followRedirects)
        assertFalse(first.followSslRedirects)
        assertFalse(first.retryOnConnectionFailure)
        assertNull(first.cache)
        assertNotSame(first.connectionPool, second.connectionPool)
        assertThrows(UnknownHostException::class.java) { second.dns.lookup(host) }
        assertEquals(listOf(secondary), second.dns.lookup(secondHost))
        assertFalse(secondDns.acceptsPeer(ipv4))
    }

    @Test fun providerUsesOriginalHttpsHostnameAndExactAllowlistedEndpoint() {
        val uri = PublicWeb.safeUri("https://api.tavily.com/search")
        val headers = mapOf("Authorization" to "Bearer example-only")
        val body = """{"query":"tekst"}"""
        assertTrue(WebSearchLogic.permitsRequest(uri, headers, body))
        val request = PublicWeb.request(uri, "application/json", headers, body.toByteArray())
        assertEquals("api.tavily.com", request.url.host)
        assertEquals("/search", request.url.encodedPath)
        assertTrue(request.url.isHttps)
        assertEquals("POST", request.method)
        assertEquals("Bearer example-only", request.header("Authorization"))
        assertEquals("identity", request.header("Accept-Encoding"))
        assertThrows(IllegalArgumentException::class.java) {
            PublicWeb.redirect(uri, "/search", sameHostOnly = false, hasCredentials = true)
        }
    }

    @Test fun redirectsAreLocalDecisionsAndRetainPublicHttpsPolicy() {
        val uri = PublicWeb.safeUri("https://$host/today/start")
        assertEquals("https://$host/today/next", PublicWeb.redirect(uri, "next", true, false).toString())
        assertEquals("another.example.net", PublicWeb.redirect(uri, "https://another.example.net/", false, false).host)
        assertThrows(IllegalArgumentException::class.java) {
            PublicWeb.redirect(uri, "https://another.example.net/", true, false)
        }
        assertThrows(IllegalArgumentException::class.java) {
            PublicWeb.redirect(uri, "http://$host/next", false, false)
        }
    }

    @Test fun boundedGzipAndRevokedReadsNeverReturnAnOversizeOrRevokedBody() {
        val text = "Zażółć gęślą jaźń".toByteArray()
        val output = ByteArrayOutputStream()
        GZIPOutputStream(output).use { it.write(text) }
        val payload = output.toByteArray()
        val gate = PrivacyNetworkGate(false)
        val lease = gate.allowRequest()
        assertArrayEquals(text, PublicWeb.readPayload(payload.inputStream(), "x-gzip", payload.size.toLong(),
            text.size, deadline(), lease))
        assertThrows(IllegalArgumentException::class.java) {
            PublicWeb.readPayload(payload.inputStream(), "gzip", payload.size.toLong(), text.size - 1, deadline(), lease)
        }
        assertThrows(IllegalArgumentException::class.java) {
            PublicWeb.readPayload(text.inputStream(), "identity", text.size.toLong(), text.size - 1, deadline(), lease)
        }
        gate.setRestricted(true)
        assertThrows(PrivacyNetworkBlocked::class.java) {
            PublicWeb.readPayload(text.inputStream(), null, -1, text.size, deadline(), lease)
        }
    }

    @Test fun blocksSpecialIpv6NetworksBeforeConnecting() {
        for (address in listOf("2001:2::1", "2001:10::1", "3fff:1::1"))
            assertFalse(PublicWeb.isPublicIp(InetAddress.getByName(address)))
    }
}
