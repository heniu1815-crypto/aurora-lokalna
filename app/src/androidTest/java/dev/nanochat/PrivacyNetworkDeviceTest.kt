package dev.nanochat

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PrivacyNetworkDeviceTest {
    @Test fun persistedBlockRejectsWebAndWeightsWithoutOpeningAConnection() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        PrivacyMode.initialize(app)
        val before = PrivacyMode.blocked.value
        try {
            assertTrue(PrivacyMode.change(true))
            assertTrue(PrivacyMode.blocked.value)
            val prefs = app.getSharedPreferences("aurora-network-privacy-v1", android.content.Context.MODE_PRIVATE)
            assertTrue(prefs.getBoolean("restrict-direct-internet", false))
            // Invalid input is deliberate: the assertion confirms that the
            // transport rejects before any destination/DNS or request handling.
            val web = runCatching { PublicWeb.get("invalid-network-address", "text/plain") }.exceptionOrNull()
            assertTrue(web is PrivacyNetworkBlocked)
            val image = runCatching { LocalImageEngine(app).download { _, _ -> fail("download started") } }
                .exceptionOrNull()
            assertTrue(image is PrivacyNetworkBlocked)
        } finally {
            assertTrue(PrivacyMode.change(before))
        }
    }
}
