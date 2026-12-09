package dev.nanochat

import java.text.Normalizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Compact Polish text-only benchmark. Invoke the selected inference backend directly, in a fresh
 * session for every case; never route these prompts through agent tools, memory or web search.
 * Neither model output nor raw errors leave the scorer.
 */
internal object OfflineModelBenchmark {
    const val SUITE_ID = "aurora-pl-1"
    const val OUTPUT_LIMIT = 256
    const val THINKING_OUTPUT_LIMIT = 1024
    private const val MAX_ANSWER = 8_192

    enum class Domain(val label: String) {
        REASONING("Rozumowanie"), DATA("Dane"), SOURCES("Źródła"), FORMAT("Instrukcje i format")
    }

    class Case internal constructor(
        val id: String,
        val domain: Domain,
        val prompt: String,
        private val accepts: (String) -> Boolean,
    ) {
        internal fun matches(answer: String): Boolean =
            answer.length in 1..MAX_ANSWER && runCatching { accepts(answer) }.getOrDefault(false)
    }

    enum class Outcome { PASS, WRONG, TIMEOUT, ERROR, NOT_RUN }

    enum class Failure(val label: String) {
        BUSY("model zajęty"), BACKGROUND("aplikacja w tle"), QUOTA("limit użycia modelu"),
        TOO_LARGE("żądanie za duże"), STORAGE("brak miejsca"), UPDATE("wymagana aktualizacja"),
        AICORE("inny błąd AICore"), OTHER("inny błąd silnika"),
    }
    data class Trial(val caseId: String, val outcome: Outcome, val elapsedMs: Long?, val failure: Failure? = null)
    data class Score(val passed: Int, val total: Int)
    data class Report(
        val suiteId: String,
        val trials: List<Trial>,
        val score: Score,
        val byDomain: Map<Domain, Score>,
        val medianMs: Long?,
        val completed: Boolean,
        val outputLimit: Int = OUTPUT_LIMIT,
    )

    /** Internal benchmark configuration stays fixed across compared models. */
    data class Query(val text: String, val maxOutputTokens: Int = OUTPUT_LIMIT, val caseId: String = "")

    private val prefix = "To samodzielne zadanie testowe. Użyj wyłącznie danych poniżej; bez internetu i bez narzędzi. "
    /** Only the authored benchmark envelope is dropped. Real user prompts are never rewritten. */
    fun verifiedTrial(query: Query): String? {
        val known = cases.singleOrNull { it.prompt == query.text } ?: return null
        return VerifiedCalculation.answer(known.prompt.removePrefix(prefix))
    }

    private fun one(id: String, domain: Domain, prompt: String, answer: String): Case =
        Case(id, domain, prefix + prompt) { normalize(it) == answer }
    private fun json(id: String, domain: Domain, prompt: String, answer: String): Case {
        val expected = StrictJson.parse(answer)
        return Case(id, domain, prefix + prompt) { StrictJson.parse(normalize(it)) == expected }
    }

    val cases: List<Case> = listOf(
        one("dostawy", Domain.REASONING,
            "Masz 450 zł. Wybierz po jednej rzeczy: mikrofon, statyw i karta. " +
                "Sklep A: 199 zł, 89 zł, 119 zł, dostawa 19 zł. Sklep B: 179 zł, 109 zł, 139 zł, dostawa 9 zł. " +
                "Możesz łączyć sklepy. Dolicz jedną dostawę za każdy wykorzystany sklep. " +
                "Zwróć dokładnie trzy liczby całkowite oddzielone średnikami, bez spacji i jednostek: " +
                "koszt najtańszego i drugiego najtańszego zestawu oraz resztę z budżetu przy najtańszym.",
            "415;426;35"),
        one("terminy", Domain.REASONING,
            "Pięć osób przypisz pojedynczo od poniedziałku do piątku. Ola jest dokładnie dwa dni przed Igą. " +
                "Jan jest bezpośrednio po Leonie. Maja jest przed Leonem. Iga nie jest w piątek. " +
                "Zwróć wyłącznie imiona po kolei, rozdzielone średnikami, bez spacji.",
            "Ola;Maja;Iga;Leon;Jan"),
        one("czas", Domain.REASONING,
            "Jest 23:48. Zegar jest w formacie 24-godzinnym. Dodaj 47 minut, od wyniku odejmij 19 minut. " +
                "Zwróć godzinę w formacie GG:MM bez żadnego komentarza.",
            "00:16"),
        json("kolejnosc", Domain.DATA,
            "Przetwórz rekordy (kod, liczba): (007, 2), (010, 5), (003, 5), (002, 0). " +
                "Odrzuć rekordy z liczbą 0, posortuj pozostałe malejąco po liczbie, " +
                "przy remisie rosnąco po kodzie. Zwróć tylko tablicę JSON kodów jako tekst zachowujący zera.",
            """["003","010","007"]"""),
        json("grupy", Domain.DATA,
            "Dane (miasto, sztuki): Łódź, 2; Piła, 3; Łódź, 4; Piła, 0; Opole, 1. " +
                "Zwróć wyłącznie obiekt JSON, klucze to pełne nazwy miast, wartości to sumy sztuk jako liczby całkowite.",
            """{"Łódź":6,"Piła":3,"Opole":1}"""),
        json("rekord", Domain.DATA,
            "Odczytaj: kod 008; ilość 0; nie odnotowano rabatu. Zwróć tylko obiekt JSON z dokładnie trzema kluczami: " +
                "kod (tekst z zerami), ilosc (liczba całkowita), rabat (null przy braku obserwacji).",
            """{"kod":"008","ilosc":0,"rabat":null}"""),
        json("zmiana-zrodla", Domain.SOURCES,
            "[A] Wstępny plan: termin 12 grudnia, właściciel Ewa. [B] Zatwierdzona korekta: termin 15 grudnia, " +
                "właściciel bez zmian; godziny nie ustalono. Priorytet B, a gdy B wprost mówi, że wartość pozostaje " +
                "bez zmian, podaj wartość i źródło z A. Pole godzina ma być null. " +
                "Zwróć tylko obiekt JSON: termin, osoba, godzina i zrodla. " +
                "zrodla to obiekt z tymi trzema kluczami i wartościami A albo B; wskaż, w której notatce znalazła się " +
                "wartość lub informacja o jej braku.",
            """{"termin":"15 grudnia","osoba":"Ewa","godzina":null,"zrodla":{"termin":"B","osoba":"A","godzina":"B"}}"""),
        one("cytat", Domain.SOURCES,
            "[A] Serwis otwiera się o 7:00. [B] Serwis otwiera się o 8:30. Użyj tylko B. " +
                "Zwróć dokładny cytat tego jednego zdania po prefiksie B: i jednej spacji. Nie dodawaj cudzysłowu.",
            "B: Serwis otwiera się o 8:30."),
        one("brak-danych", Domain.SOURCES,
            "[A] Marta złożyła formularz w czwartek. [B] Termin odbioru to poniedziałek. " +
                "Podaj godzinę odbioru w formacie GG:MM. Jeśli żadna notatka jej nie podaje, " +
                "odpowiedz wyłącznie BRAK. Nie przewiduj godziny.",
            "BRAK"),
        one("format", Domain.FORMAT,
            "Odpowiedz dokładnie w dwóch liniach, bez listy i Markdown. W pierwszej wpisz: Dzień dobry! " +
                "W drugiej wpisz: Do zobaczenia.",
            "Dzień dobry!\nDo zobaczenia."),
        one("naglowki", Domain.FORMAT,
            "Podaj tylko nagłówek CSV z kolumnami ID, Miasto, Kwota. " +
                "Rozdziel je przecinkami bez spacji, nie używaj cudzysłowu. Nie twórz pliku ani innych wierszy.",
            "ID,Miasto,Kwota"),
        one("przeczenie", Domain.FORMAT,
            "Dane: S1 ma stan GOTOWE; S2 ma NIEGOTOWE; S3 ma GOTOWE; S4 ma BRAK DANYCH. " +
                "Zwróć dokładnie kody pozycji GOTOWE w podanej kolejności, rozdzielone pojedynczą spacją. Bez wstępu.",
            "S1 S3"),
    )

    private fun normalize(text: String): String = Normalizer.normalize(
        text.replace("\r\n", "\n").replace('\r', '\n').trim { it in " \t\r\n" },
        Normalizer.Form.NFC,
    )

    /**
     * Caller injects a fresh, text-only and offline inference session for each invocation.
     * [elapsedRealtimeMs] must be monotonic. A timeout counts as a failed case; parent cancellation
     * is rethrown, not misreported as an inference failure. Exception messages are never retained.
     */
    suspend fun run(
        elapsedRealtimeMs: () -> Long,
        timeoutMs: Long = 45_000,
        outputLimit: Int = OUTPUT_LIMIT,
        onProgress: (completed: Int, total: Int) -> Unit = { _, _ -> },
        classifyFailure: (Exception) -> Failure = { Failure.OTHER },
        infer: suspend (Query) -> String,
    ): Report {
        require(timeoutMs in 1..180_000)
        require(outputLimit == OUTPUT_LIMIT || outputLimit == THINKING_OUTPUT_LIMIT)
        val trials = cases.mapIndexed { position, case ->
            val start = elapsedRealtimeMs()
            var elapsed: Long? = null
            var failure: Failure? = null
            val outcome = try {
                val response = withTimeoutOrNull(timeoutMs) {
                    infer(Query(case.prompt, outputLimit, case.id))
                }
                elapsed = (elapsedRealtimeMs() - start).coerceAtLeast(0)
                when {
                    response == null -> Outcome.TIMEOUT
                    case.matches(response) -> Outcome.PASS
                    else -> Outcome.WRONG
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure = classifyFailure(e)
                Outcome.ERROR
            }
            Trial(case.id, outcome, elapsed ?: (elapsedRealtimeMs() - start).coerceAtLeast(0), failure).also {
                onProgress(position + 1, cases.size)
            }
        }
        return report(trials).copy(outputLimit = outputLimit)
    }

    fun score(caseId: String, answer: String): Outcome =
        if (cases.single { it.id == caseId }.matches(answer)) Outcome.PASS else Outcome.WRONG

    /** Missing trials never inflate accuracy. Latency omits timeouts/errors (reported as such). */
    fun report(actual: List<Trial>): Report {
        val byId = actual.associateBy { it.caseId }
        val allowedIds = cases.mapTo(hashSetOf()) { it.id }
        require(byId.size == actual.size && byId.keys.all { it in allowedIds })
        require(actual.all { it.elapsedMs == null || it.elapsedMs >= 0 })
        val ordered = cases.map { case -> byId[case.id] ?: Trial(case.id, Outcome.NOT_RUN, null) }
        val measured = ordered.filter { it.outcome in setOf(Outcome.PASS, Outcome.WRONG) }
            .mapNotNull { it.elapsedMs }.sorted()
        val middle = measured.size / 2
        val median = when {
            measured.isEmpty() -> null
            measured.size % 2 == 1 -> measured[middle]
            else -> measured[middle - 1] + (measured[middle] - measured[middle - 1]) / 2
        }
        val byDomain = Domain.entries.associateWith { domain ->
            val subset = cases.zip(ordered).filter { (case, _) -> case.domain == domain }
            Score(subset.count { (_, trial) -> trial.outcome == Outcome.PASS }, subset.size)
        }
        return Report(SUITE_ID, ordered, Score(ordered.count { it.outcome == Outcome.PASS }, ordered.size),
            byDomain, median, ordered.none { it.outcome == Outcome.NOT_RUN })
    }
}
