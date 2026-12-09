package dev.nanochat

import android.content.Intent
import android.net.Uri
import android.os.Build

object ProEntryActions {
    const val VOICE = "dev.aurora.local.VOICE"
    const val DOCS = "dev.aurora.local.DOCS"
    const val SCAN = "dev.aurora.local.SCAN"
    // In-app routes only: not accepted from external Android intents.
    const val WEB_SEARCH = "web-search"
    const val WEB_READER = "web-reader"
    const val WEB_FEED = "web-feed"

    const val PROJECT = "dev.aurora.local.PROJECT"
    const val REMINDERS = "dev.aurora.local.REMINDERS"

    fun parse(intent: Intent?): ProEntryRequest? {
        intent ?: return null
        return runCatching {
            when (intent.action) {
                VOICE -> ProEntryRequest(VOICE)
                DOCS, SCAN -> ProEntryRequest(SCAN)
                PROJECT -> ProEntryRequest(PROJECT)
                REMINDERS -> ProEntryRequest(REMINDERS)
                Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> {
                    val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.take(6000)?.toString()
                    val urls = readUris(intent)
                    if (text.isNullOrBlank() && urls.isEmpty()) null else ProEntryRequest(DOCS, text, urls)
                }
                else -> null
            }
        }.getOrNull()
    }

    @Suppress("DEPRECATION")
    private fun readUris(intent: Intent): List<Uri> {
        val streams: List<Uri> = if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
            if (Build.VERSION.SDK_INT >= 33) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
        } else listOfNotNull(
            if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
        )
        val clip = intent.clipData
        return (streams.take(16) + (0 until minOf(clip?.itemCount ?: 0, 16))
            .mapNotNull { clip?.getItemAt(it)?.uri }).asSequence()
            .filter { it.scheme == "content" && it.authority != null }.distinct().take(16).toList()
    }
}

data class ProEntryRequest(val feature: String, val text: String? = null, val uris: List<Uri> = emptyList())
