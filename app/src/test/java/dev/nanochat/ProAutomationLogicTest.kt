package dev.nanochat

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

class ProAutomationLogicTest {
    private val zone = ZoneId.of("Europe/Warsaw")
    private val now = ZonedDateTime.of(2026, 12, 6, 15, 5, 0, 0, zone)

    @Test fun tomorrowAndRelativeUseLocalClock() {
        assertEquals(7, ProReminderDates.parse("jutro o 18", now).dayOfMonth)
        assertEquals(18, ProReminderDates.parse("jutro o 18", now).hour)
        assertEquals(now.plusMinutes(15), ProReminderDates.parse("za 15 minut", now))
        assertEquals(now.plusHours(2), ProReminderDates.parse("za 2 godziny", now))
    }

    @Test fun strictDatesRejectPastAndDstGaps() {
        assertTrue(runCatching { ProReminderDates.parse("31.02.2027 18:00", now) }.isFailure)
        assertTrue(runCatching { ProReminderDates.parse("dzisiaj o 12", now) }.isFailure)
        assertTrue(runCatching { ProReminderDates.parse("28.03.2027 02:15", now) }.isFailure)
    }

    @Test fun onlyExplicitChatCommandsMatch() {
        assertEquals(ProReminderCommand.Remind("jutro o 18:30", "zadzwonić do biura"),
            ProReminderCommand.parse("Przypomnij mi jutro o 18:30 żeby zadzwonić do biura"))
        assertEquals(ProReminderCommand.Remind("24.12.2026 18:00", "odebrać paczkę"),
            ProReminderCommand.parse("/przypomnij 24.12.2026 18:00 | odebrać paczkę"))
        assertEquals(ProReminderCommand.Task("posprzątać"), ProReminderCommand.parse("/zadanie posprzątać"))
        assertEquals(ProReminderCommand.NeedDetails, ProReminderCommand.parse("Przypomnij mi jutro o 18"))
        assertNull(ProReminderCommand.parse("Jak działa opcja przypomnij mi?"))
    }

    @Test fun extractiveBulletsDoNotInventFacts() {
        val content = "Strona 1\nAwaria wystąpiła o godzinie siedemnastej.\nNaprawę rozpoczęto następnego dnia.\n"
        assertEquals("- Awaria wystąpiła o godzinie siedemnastej.\n- Naprawę rozpoczęto następnego dnia.",
            WorkflowText.filter(content, WorkflowFilter.BULLETS))
    }

    @Test fun tasksAndPlainRespectInput() {
        val content = "Opis wydarzenia\n- [ ] Sprawdź raport\nZadzwoń do biura\n"
        assertEquals("- [ ] Sprawdź raport\nZadzwoń do biura", WorkflowText.filter(content, WorkflowFilter.TASKS))
        assertEquals(content, WorkflowText.filter(content, WorkflowFilter.ALL))
    }
}
