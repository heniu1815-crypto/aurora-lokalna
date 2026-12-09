package dev.nanochat

import java.math.BigDecimal
import java.math.RoundingMode

enum class ExportFormat(val ext: String, val mime: String, val table: Boolean = false) {
    PDF("pdf", "application/pdf"), DOCX("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
    XLSX("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", true),
    CSV("csv", "text/csv", true), HTML("html","text/html"), MD("md", "text/markdown"), TXT("txt", "text/plain");
    companion object {
        fun fromName(name: String) = entries.firstOrNull { it.ext.equals(name.substringAfterLast('.'), true) }
    }
}

object OfflineCommands {
    val help = """# Skróty Aurory
Czat: /plan — rozpisz plan; /zadanie — zaplanuj i wykonaj w rozmowie.
Kod: /test-js [funkcja mergeIntervals] — pięć fikcyjnych przypadków po osobnym potwierdzeniu. Bez plików.
Model: /benchmark lokalny — porównaj jakość i czas odpowiedzi aktualnie wybranego silnika.
Internet: /web, /czytaj-link, /rss. Zapytania internetowe wymagają decyzji użytkownika.
Folder dokumentów: /akta <pytanie>, /szukaj <fraza>. Indeks znajdziesz w Narzędzia → Dokumenty.
Treści i pliki: /pdf <opis>, /pdf-tekst <gotowa treść bez AI>, /docx, /xlsx, /csv, /md, /txt, /artefakt <opis>, /artefakt-tekst <Markdown>.
Obrazy: /obraz <opis po polsku>, /obraz-en <opis po angielsku>, /napis <tekst>.
Wyszukaj pozostałe narzędzia i ich skróty w Narzędziach.
Fabryka narzędzi: /fabryka <opis>, bez opisu otwiera zapisane narzędzia.
Biblioteka: pliki, projekty, kopia zapasowa, pamięć i skille.
Ustawienia: model, tempo odpowiedzi, dostawcy wyszukiwania i model obrazów.
Starsze skróty nadal działają: /spalanie, /trasa, /netto, /czas, /checklista."""
    fun describe(input: String): String? {
        val chunks = input.trim().split(Regex("\\s+"), limit = 9)
        val command = chunks.firstOrNull()?.lowercase() ?: return null
        if (command !in setOf("/pomoc", "/spalanie", "/trasa", "/netto", "/czas", "/checklista")) return null
        // The legacy cargo checklist is a bare shortcut. Arguments belong to the general skill.
        if (command == "/checklista" && chunks.size > 1) return null
        return runCatching {
            fun number(i: Int) = chunks[i].replace(',', '.').also {
                require(Regex("[0-9]{1,9}(\\.[0-9]{1,4})?").matches(it)) { "Podaj nieujemne liczby, oddzielone spacjami." }
            }.toBigDecimal()
            fun fmt(n: BigDecimal, scale: Int = 2) = n.setScale(scale, RoundingMode.HALF_UP).toPlainString().replace('.', ',')
            fun count(n: Int, example: String) { require(chunks.size == n + 1) { "Użyj: $example" } }
            when (command) {
                "/spalanie" -> {
                    count(2, "/spalanie 500 9,5")
                    val fuel = number(1).multiply(number(2)).movePointLeft(2)
                    "Szacowane zużycie paliwa: ${fmt(fuel)} l."
                }
                "/trasa" -> {
                    count(4, "/trasa 500 9,5 6,30 120")
                    val km = number(1); require(km.signum() > 0) { "Dystans musi być większy od zera." }
                    val fuel = km.multiply(number(2)).movePointLeft(2)
                    val fuelCost = fuel.multiply(number(3)); val extra = number(4); val total = fuelCost.add(extra)
                    "Paliwo: ${fmt(fuel)} l = ${fmt(fuelCost)} PLN\nInne koszty: ${fmt(extra)} PLN\nŁącznie: ${fmt(total)} PLN\nKoszt kilometra: ${fmt(total.divide(km, 4, RoundingMode.HALF_UP))} PLN/km\nSzacunek wyłącznie z podanych liczb."
                }
                "/netto" -> {
                    count(2, "/netto 1230 23")
                    val gross = number(1).setScale(2, RoundingMode.HALF_UP)
                    val rate = number(2).movePointLeft(2)
                    val net = gross.divide(BigDecimal.ONE.add(rate), 2, RoundingMode.HALF_UP)
                    "Brutto: ${fmt(gross)}\nNetto: ${fmt(net)}\nVAT: ${fmt(gross.subtract(net))}\nWyliczenie według wpisanej przez Ciebie stawki."
                }
                "/czas" -> {
                    count(1, "/czas 873")
                    val minutes = number(1).longValueExact()
                    "$minutes min = ${minutes / 60} godz. ${minutes % 60} min."
                }
                "/checklista" -> """# Checklista odbioru ładunku

- [ ] Potwierdź numer zlecenia i adres odbioru.
- [ ] Sprawdź liczbę sztuk lub palet i stan opakowań.
- [ ] Odnotuj widoczne uszkodzenia i braki.
- [ ] Sprawdź wymagane dokumenty, podpisy i zastrzeżenia.
- [ ] Zapisz datę, godzinę i osobę potwierdzającą odbiór."""
                else -> help
            }
        }.getOrElse { "Nie udało się policzyć: ${it.message ?: "sprawdź dane"}." }
    }
}
