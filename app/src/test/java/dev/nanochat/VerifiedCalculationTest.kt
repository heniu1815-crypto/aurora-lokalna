package dev.nanochat

import org.junit.Assert.*
import org.junit.Test

class VerifiedCalculationTest {
    private val request = """
        Masz 450 zł na zestaw do nagrywania. Kup dokładnie jeden mikrofon, jeden statyw i jedną kartę pamięci. Możesz mieszać sklepy. Dostawę dolicz raz za każdy sklep, w którym coś kupujesz.

        Sklep A: mikrofon 199 zł, statyw 89 zł, karta 119 zł, dostawa 19 zł.
        Sklep B: mikrofon 179 zł, statyw 109 zł, karta 139 zł, dostawa 9 zł.

        Znajdź najtańszy i drugi najtańszy zestaw mieszczący się w budżecie. Ktoś wspomniał o rabacie 10%, ale nie ma potwierdzenia, więc go nie licz. Nie używaj internetu. Odpowiedz po polsku, dokładnie w czterech liniach, bez wstępu:
        Najtaniej: [produkty, sklepy i łączny koszt]
        Druga opcja: [produkty, sklepy i łączny koszt]
        Zostaje: [ile z budżetu po najtańszym zakupie]
        Dlaczego: [jedno zdanie wyjaśniające różnicę w kosztach]
    """.trimIndent()

    @Test fun reproducesUserBasketWithAllFeesBudgetAndFormat() {
        val result = checkNotNull(VerifiedCalculation.answer(request)).lines()
        assertEquals(4, result.size)
        assertTrue(result[0].contains("mikrofon (B), statyw (A), karta (A), 415 zł z dostawą (28 zł)"))
        assertTrue(result[1].contains("mikrofon (A), statyw (A), karta (A), 426 zł z dostawą (19 zł)"))
        assertEquals("Zostaje: 35 zł", result[2])
    }

    @Test fun computesOtherItemsAndMoneyPrecisely() {
        val prompt = """
            Budżet: 20 zł. Kup dokładnie jedną lampę i jeden kubek. Możesz mieszać sklepy. Dostawę dolicz raz za każdy sklep.
            Sklep Alfa: lampa 8,25 zł; kubek 7,99 zł; dostawa 1,01 zł.
            Sklep Beta: lampa 9,30 zł; kubek 6,50 zł; dostawa 0,25 zł.
            Znajdź najtańszy i drugi najtańszy koszyk.
        """.trimIndent()
        val result = checkNotNull(VerifiedCalculation.answer(prompt)).lines()
        assertTrue(result[0].contains("16,01 zł"))
        assertTrue(result[1].contains("16,05 zł"))
        assertEquals("Zostaje: 3,99 zł", result[2])
    }

    @Test fun optsOutRatherThanIgnoringExtraConditionsAndMissingShipping() {
        assertNull(VerifiedCalculation.answer(request + "\nNie kupuj mikrofonu w B."))
        assertNull(VerifiedCalculation.answer(request.replace(", dostawa 9 zł", "")))
        assertNull(VerifiedCalculation.answer(request.replace("więc go nie licz", "więc go zastosuj")))
        assertNull(VerifiedCalculation.answer("Napisz scenkę, w której 1 + 1 = 3."))
    }

    @Test fun recognizesExactArithmeticWithoutAssumingOpenEndedProse() {
        assertEquals("415", VerifiedCalculation.answer("Oblicz 179 + 89 + 119 + 9 + 19"))
        assertEquals("28", VerifiedCalculation.answer("Policz 2 × (9 + 5)"))
        assertEquals("3 min = 0 godz. 3 min.", VerifiedCalculation.answer("3 min na godziny"))
    }

    @Test fun directChatUsesTheSameDeterministicRouteForClipboardVariants() {
        val fence = "\u0060".repeat(3)
        val variants = listOf(
            request,
            request.replace("\n", "\r\n"),
            request.replace(' ', '\u00a0'),
            fence + "text\n" + request.replace(' ', '\u202f') + "\n" + fence,
            request.lines().joinToString("\n") { if (it.isBlank()) ">" else "> $it" },
            java.text.Normalizer.normalize(request, java.text.Normalizer.Form.NFD),
        )
        for (text in variants) {
            val chat = Session()
            assertTrue(VerifiedChatReply.submit(chat, text))
            assertEquals(listOf(Role.USER, Role.ASSISTANT), chat.messages.map { it.role })
            assertEquals(text, chat.messages.first().text)
            val result = chat.messages.last()
            assertEquals(VerifiedChatReply.MARKER, result.tool)
            val lines = result.text.lines()
            assertTrue(lines[0].contains("415 zł"))
            assertTrue(lines[1].contains("426 zł"))
            assertEquals("Zostaje: 35 zł", lines[2])
        }
    }

    @Test fun changedDeliveryReordersTheBasketInChat() {
        val chat = Session()
        val changed = request.replace("dostawa 9 zł", "dostawa 40 zł")
        assertTrue(VerifiedChatReply.submit(chat, changed))
        val answer = chat.messages.last().text.lines()
        assertTrue(answer[0].contains("mikrofon (A), statyw (A), karta (A), 426 zł"))
        assertTrue(answer[1].contains("mikrofon (B), statyw (A), karta (A), 446 zł"))
        assertEquals("Zostaje: 24 zł", answer[2])
    }

    @Test fun retryRecalculatesOldModelReplyButDoesNotDuplicateNativeAnswer() {
        val chat = Session()
        chat.add(Role.USER, request)
        chat.add(Role.ASSISTANT, "317 zł")
        assertTrue(VerifiedChatReply.continueTurn(chat))
        assertEquals(VerifiedChatReply.MARKER, chat.messages.last().tool)
        assertTrue(chat.messages.last().text.contains("415 zł"))
        assertTrue(VerifiedChatReply.continueTurn(chat))
        assertEquals(3, chat.messages.size)
    }

    @Test fun ignoresMixedWrappersThatMayContainAdditionalConstraints() {
        val fence = "\u0060".repeat(3)
        val unknown = fence + "\n" + request + "\n" + fence + "\nNie kupuj mikrofonu w B."
        val chat = Session()
        assertFalse(VerifiedChatReply.submit(chat, unknown))
        assertTrue(chat.messages.isEmpty())
    }
}
