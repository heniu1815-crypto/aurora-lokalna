package dev.nanochat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ActionsTest {
    @Test fun parsesTaggedActionAndHidesTag() {
        val raw = "<action>{\"type\":\"timer\",\"seconds\":600,\"label\":\"Tea\"}</action>\nTimer ready."
        assertEquals(Action.Timer(600, "Tea"), parseAction(raw))
        assertEquals("Timer ready.", visibleText(raw))
    }

    @Test fun hidesPartialTagWhileStreaming() = assertEquals("Sure.", visibleText("Sure. <action>{\"type\":\"ti"))

    @Test fun acceptsBareJsonAndCodeFence() {
        assertEquals(Action.Search("rain"), parseAction("{\"type\":\"search\",\"query\":\"rain\"}"))
        assertEquals(Action.Search("rain"), parseAction("<action>```json\n{\"type\":\"search\",\"query\":\"rain\"}\n```</action>"))
    }

    @Test fun parsesEventTimeFormats() {
        val want = LocalDateTime.of(2026, 9, 29, 10, 0)
        assertEquals(Action.Event("Dentist", want, 60), parseAction("<action>{\"type\":\"event\",\"title\":\"Dentist\",\"start\":\"2026-09-29T10:00\"}</action>"))
        assertEquals(Action.Event("Dentist", want, 30), parseAction("<action>{\"type\":\"event\",\"title\":\"Dentist\",\"start\":\"2026-09-29 10:00\",\"minutes\":30}</action>"))
    }

    @Test fun rejectsUnsafeOrMalformed() {
        listOf(
            "{\"type\":\"open\",\"url\":\"javascript:alert(1)\"}",
            "{\"type\":\"open\",\"url\":\"intent://x#Intent;end\"}",
            "{\"type\":\"open\",\"url\":\"file:///sdcard/x\"}",
            "{\"type\":\"dial\",\"number\":\"*#06#; rm\"}",
            "{\"type\":\"sms\",\"number\":\"abc\",\"text\":\"hi\"}",
            "{\"type\":\"email\",\"to\":\"not-an-email\"}",
            "{\"type\":\"timer\",\"seconds\":0}",
            "{\"type\":\"timer\",\"seconds\":999999}",
            "{\"type\":\"alarm\",\"hour\":25,\"minute\":0}",
            "{\"type\":\"event\",\"title\":\"x\",\"start\":\"tomorrow\"}",
            "{\"type\":\"rm_rf\"}",
            "{\"type\":\"search\"}",
            "<action>{not json}</action>",
            "Just a normal answer with {braces}.",
        ).forEach { assertNull(it, parseAction(it)) }
    }

    @Test fun keepsHttpsLinks() = assertEquals(Action.Open("https://example.com/a?b=1"),
        parseAction("{\"type\":\"open\",\"url\":\"https://example.com/a?b=1\"}"))
}
