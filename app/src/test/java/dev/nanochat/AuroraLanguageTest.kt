package dev.nanochat

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AuroraLanguageTest {
    @Test fun polishDefaultThenEnglishAndBackWithPreservedUnrelatedState() {
        val app = RuntimeEnvironment.getApplication()
        val unrelated = app.getSharedPreferences("nanochat", Context.MODE_PRIVATE)
        val state = app.filesDir.resolve("sessions/language-switch-test-chat.json").also { it.parentFile?.mkdirs() }
        unrelated.edit().putString("textEngine", "TENSOR_TPU").commit()
        state.writeText("synthetic chat")
        assertEquals(AuroraLanguage.POLISH, AuroraLanguage.current(app))
        assertEquals("Ustawienia", AuroraLanguage.POLISH.localizedContext(app).getString(R.string.settings))
        val english = AuroraLanguage.ENGLISH
        english.select(app)
        assertEquals(english, AuroraLanguage.current(app))
        assertEquals("Settings", AuroraLanguage.current(app).localizedContext(app).getString(R.string.settings))
        assertEquals("Message Aurora", english.localizedContext(app).getString(R.string.composer_chat))
        AuroraLanguage.POLISH.select(app)
        assertEquals(AuroraLanguage.POLISH, AuroraLanguage.current(app))
        assertEquals("Napisz do Aurory", AuroraLanguage.current(app).localizedContext(app).getString(R.string.composer_chat))
        assertEquals("TENSOR_TPU", unrelated.getString("textEngine", null))
        assertEquals("synthetic chat", state.readText())
    }
}
