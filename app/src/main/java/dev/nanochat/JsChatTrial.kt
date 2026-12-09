package dev.nanochat

/** Chat composer parser only; never included in the agent/tool registry. */
internal object JsChatTrial {
    const val COMMAND = "/test-js"
    const val INPUT_LIMIT = 4096
    fun requested(text: String): Boolean =
        text.trimStart().takeWhile { !it.isWhitespace() }.equals(COMMAND, ignoreCase = true)

    fun code(text: String): String? {
        val raw = text.trimStart()
        if (!requested(raw)) return null
        // Intentionally accept only an unfenced snippet, with no files and
        // no markdown/agent protocol. Engine does not provide any host data.
        val code = raw.drop(COMMAND.length).trim()
        return code.takeIf {
            it.length in 1..INPUT_LIMIT &&
                !it.startsWith("```") && !it.startsWith("~~~") &&
                it.none { c -> c.isISOControl() && c !in "\r\n\t" }
        }
    }

    // Only the explicit composer dialog is allowed to pass code to the implementation.
    // Generic submit, skill expansion, attachments, model tool tags and missions do not.
    const val GUIDE = "Po /test-js wklej sam JavaScript (do 4096 znaków), definiujący mergeIntervals(intervals). Nie dodawaj załączników ani bloków Markdown."
}
