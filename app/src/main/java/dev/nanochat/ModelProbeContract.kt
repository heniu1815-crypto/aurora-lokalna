package dev.nanochat

/** Import must verify actual instruction following, not just a nonempty native stream. */
internal object ModelProbeContract {
    data class Case(val prompt: String, val expected: String)
    val cases = listOf(
        Case("Reply only with the word OK.", "OK"),
        Case("Reply only with the digit 7.", "7"),
    )

    fun accepts(answer: String, test: Case): Boolean = answer.trim() == test.expected
}
