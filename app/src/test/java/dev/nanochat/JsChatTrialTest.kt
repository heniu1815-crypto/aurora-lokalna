package dev.nanochat

import org.junit.Assert.*
import org.junit.Test

class JsChatTrialTest {
    private val source = "function mergeIntervals(xs) { return xs; }"
    @Test fun requiresExactLeadingCommandAndAcceptsMultilinePlainCode() {
        assertTrue(JsChatTrial.requested(" \n/TEST-JS\t" + source))
        assertEquals(source, JsChatTrial.code("  /TEST-JS\n" + source))
        assertNull(JsChatTrial.code("/test-js-extra $source"))
        assertNull(JsChatTrial.code("<tool>/test-js $source</tool>"))
        assertNull(JsChatTrial.code("/zadanie /test-js $source"))
        assertNull(JsChatTrial.code("Wklej /test-js $source"))
    }
    @Test fun blocksEmptyFencedAndOversizedSources() {
        assertNull(JsChatTrial.code("/test-js"))
        assertNull(JsChatTrial.code("/test-js    "))
        assertNull(JsChatTrial.code("/test-js\n~~~javascript\n$source\n~~~"))
        assertNull(JsChatTrial.code("/test-js " + "x".repeat(4097)))
        assertNull(JsChatTrial.code("/test-js fun\u0000ction() {}"))
    }
}
