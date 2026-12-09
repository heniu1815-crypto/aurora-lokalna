package dev.nanochat

import android.content.Context
import android.content.res.Configuration
import androidx.compose.runtime.staticCompositionLocalOf
import java.util.Locale

internal enum class AuroraLanguage(val tag: String) {
    POLISH("pl"), ENGLISH("en");

    fun localizedContext(base: Context): Context =
        base.createConfigurationContext(Configuration(base.resources.configuration).apply {
            setLocale(Locale.forLanguageTag(tag))
        })

    fun select(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, tag).apply()
    }

    companion object {
        private const val PREFS = "aurora_language"
        private const val KEY = "language"
        fun current(context: Context): AuroraLanguage =
            entries.firstOrNull {
                it.tag == context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
            } ?: POLISH
    }
}

internal data class AuroraLanguageControl(
    val selected: AuroraLanguage,
    val select: (AuroraLanguage) -> Unit,
)

internal val LocalAuroraLanguage = staticCompositionLocalOf {
    AuroraLanguageControl(AuroraLanguage.POLISH) {}
}
