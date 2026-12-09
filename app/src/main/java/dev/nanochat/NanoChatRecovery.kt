package dev.nanochat

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

/** A single local retry of an unfinished inference, never a replay of an agent round. */
internal class NanoChatRecovery(
    private val isComputeFailure: (Exception) -> Boolean,
    private val onRetry: () -> Unit,
    private val timeoutMs: Long = 12_000,
) {
    private var used = false
    var recovered = false
        private set

    suspend fun reply(
        primary: suspend ((String) -> Unit) -> String,
        fast: suspend () -> String,
        onChunk: (String) -> Unit,
    ): String {
        var sawAnswer = false
        try {
            return primary { text ->
                if (text.isNotBlank()) sawAnswer = true
                onChunk(text)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (used || sawAnswer || !isComputeFailure(e)) throw e
            currentCoroutineContext().ensureActive()
            used = true
            onRetry()
            // Don't stream a second incomplete draft or dispatch any tools until it finishes.
            val output = withTimeoutOrNull(timeoutMs) { fast() }?.takeIf { it.isNotBlank() && !controlTag.containsMatchIn(it) && parseAction(it) == null }
                ?: throw e
            currentCoroutineContext().ensureActive()
            recovered = true
            return output
        }
    }

    companion object {
        private val controlTag = Regex("""</?\s*(?:tool|action)\b""", RegexOption.IGNORE_CASE)
        const val TEXT_ONLY = "Recovery attempt: answer in text only. Do not output tool or action calls. Only claim completed work if an existing tool result confirms it."
        const val NOTICE_TOOL = "nano_chat_recovered"
        const val NOTICE = "Tryb myślenia przerwał odpowiedź. Aurora ponowiła jedną próbę lokalnie, bez myślenia. Ustawienia pozostały bez zmian."
    }
}
