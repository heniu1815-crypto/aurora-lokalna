package dev.nanochat

import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress

class PublicWebTest {
    @Test fun neverAcceptsCredentialsOrLocalSchemes() {
        for (invalid in listOf(
            "http://example.org/", "file:///etc/hosts", "content://local.provider/private",
            "https://127.0.0.1", "https://[::1]/", "https://192.168.1.1/",
            "https://api.local/", "https://unsafe.internal/", "https://example.org:8443/path",
            "https://good.org@evil.net/file", "https://a.org\\@another.org/", "https://%.evil.org",
            "https://www.example.org./", "https://example.org/\nX"
        )) assertThrows(invalid, RuntimeException::class.java) { PublicWeb.safeUri(invalid) }
        assertEquals("https://example.org/has%20spaces?q=%C5%82", PublicWeb.safeUri("https://example.org/a/../has%20spaces?q=%C5%82#frag").toString())
    }

    @Test fun dnsPolicyBlocksPrivateAndSpecialNetworks() {
        for (address in listOf("127.0.0.1","169.254.169.254","10.0.0.5","172.16.0.1","192.168.1.10",
            "100.64.1.1","0.0.0.0","192.0.2.3","198.51.100.1","203.0.113.1","240.0.2.3","::1",
            "::ffff:127.0.0.1","fc00::1","64:ff9b::a00:1","2002:7f00:1::","2001:db8::9"))
            assertFalse(address, PublicWeb.isPublicIp(InetAddress.getByName(address)))
        assertTrue(PublicWeb.isPublicIp(InetAddress.getByName("1.1.1.1")))
        assertTrue(PublicWeb.isPublicIp(InetAddress.getByName("2606:4700:4700::1111")))
    }

    @Test fun handlesPolishLegacyCharsetAndUtf8() {
        val text = "Zażółć gęślą jaźń"
        val response = PublicWebResponse("https://example.org", "text/html; charset=windows-1250",
            text.toByteArray(Charsets.UTF_8))
        val legacy = response.copy(bytes = text.toByteArray(charset("windows-1250")))
        assertEquals(text, legacy.text())
        assertEquals(text, response.copy(contentType = "text/plain").text())
    }
}
