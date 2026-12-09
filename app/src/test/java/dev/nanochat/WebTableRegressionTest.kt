package dev.nanochat

import org.junit.Assert.*
import org.junit.Test

class WebTableRegressionTest {
    @Test fun pixel10aBenchmarkKeepsBothRowsAndTheirContexts() {
        val url = "https://huggingface.co/Q-P1NG/qdream-models"
        val table = """<html><title>Q-Dream models</title><article><table>
<tr><td>Pixel 10a (Tensor G4), command-line engine, warm</td><td>CPU int8, 384 px, 6 steps</td><td>about 7 s</td></tr>
<tr><td>Pixel 10a, in the Q-P1NG app</td><td>CPU int8, 384 px, 6 steps</td><td>12–13 s (the app reloads the engine for each image)</td></tr>
</table></article></html>"""
        val article = WebReaderRules.extract(url,"text/html",table)
        val summary = WebReaderRules.compare(listOf(article), "Pixel 10a")
        val note = summary.notes(true)
        assertTrue(url in note)
        assertTrue("warm \\| CPU" in note)
        assertTrue("6 steps \\| about 7 s" in note)
        assertTrue("12–13 s (the app reloads" in note)
        assertFalse("Pixel 11" in note)
        assertTrue(summary.differences.isEmpty())
    }
}
