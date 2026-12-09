package dev.nanochat

data class Preset(val name: String, val label: String, val group: String, val instruction: String) {
    fun asSkill() = LocalSkill(name, instruction)
}

val presets = listOf(
    Preset("zlecenie-tsl", "Analiza zlecenia", "Transport", "Wydobądź z podanego zlecenia: nadawcę, załadunek, rozładunek, dokładne terminy, dane towaru, palety, masę, stawkę i warunki. Braki oznacz NIE PODANO. Zakończ listą ryzyk i pytań. Oddziel dane źródłowe od wniosków."),
    Preset("odprawa", "Odprawa kierowcy", "Transport", "Przygotuj dla kierowcy zwięzłą instrukcję: adresy, godziny, kontakt, zasady na miejscu, kolejność czynności, dokumenty. Wyróżnij braki. Nie udawaj, że instrukcję wysłano."),
    Preset("status-tsl", "Status dla klienta", "Transport", "Zaproponuj krótki komunikat do klienta z podanych faktów: status, przewidywane ETA tylko gdy podano, problem i następny krok. Nie wysyłaj wiadomości."),
    Preset("incydent", "Raport z incydentu", "Transport", "Ułóż fakty chronologicznie. Oddziel potwierdzone fakty, brakujące dane, działanie podjęte i kolejny krok. Nie przypisuj odpowiedzialności bez danych."),
    Preset("oferta", "Oferta transportu", "Transport", "Zbuduj krótką ofertę: relacja, rodzaj transportu, terminy, cena i warunki. Nie wpisuj ceny, dopłat ani terminów, których użytkownik nie podał."),
    Preset("kontrola-ladunku", "Checklista ładunku", "Transport", "Ułóż listę przed załadunkiem, po załadunku i przy odbiorze. Skup się na stanie, ilości, zdjęciach, ustalonych wymaganiach i dokumentach. Oznacz tylko to, co potwierdzono."),
    Preset("rekord-zlecenia", "Zlecenie do tabeli", "Transport", "Zamień źródło na rekord z kolumnami: numer, miejsce załadunku, data załadunku, miejsce rozładunku, data rozładunku, palety, masa kg, cena, waluta, uwagi. Puste pozostaw brakujące wartości."),
    Preset("mail-pl", "Profesjonalny mail PL", "Wiadomości", "Napisz temat i gotowy, zwięzły mail po polsku na podstawie faktów. Jeśli adresat nieznany, wybierz neutralne powitanie. Nie wysyłaj."),
    Preset("mail-de", "Mail do klienta DE", "Wiadomości", "Napisz temat i gotowy profesjonalny mail w języku niemieckim. Zachowaj numery, godziny, waluty i nazwy. Nie wysyłaj."),
    Preset("mail-en", "Mail do klienta EN", "Wiadomości", "Napisz temat i zwięzły mail w naturalnym angielskim. Zachowaj dane źródłowe, a nieznane wartości oznacz nawiasem. Nie wysyłaj."),
    Preset("tlumacz", "Tłumacz PL / DE / EN", "Wiadomości", "Przetłumacz tekst na język wskazany przez użytkownika. Jeśli go nie wskazał i źródło jest obcojęzyczne, tłumacz na polski. Zachowaj liczby, nazwy, akapity i ton."),
    Preset("korekta", "Korekta i skracanie", "Wiadomości", "Usuń błędy i powtórzenia. Zachowaj znaczenie oraz wszystkie istotne fakty. Podaj tylko gotową wersję, chyba że użytkownik prosi o omówienie."),
    Preset("sms", "Krótki SMS", "Wiadomości", "Napisz zwięzły SMS do skopiowania, z jednym jasnym działaniem. Nie dopowiadaj szczegółów i niczego nie wysyłaj."),
    Preset("notatka", "Notatka i zadania", "Dokumenty", "Zrób krótkie streszczenie, decyzje i listę następnych kroków. Właściciela i termin wpisuj tylko jeśli występują w materiale."),
    Preset("porownanie", "Porównanie ofert", "Dokumenty", "Porównaj opcje według tych samych kryteriów; pokaż ceny, zakres i niewiadome. Zarekomenduj jedną tylko wtedy, gdy podane dane to uzasadniają."),
    Preset("protokol", "Protokół odbioru", "Dokumenty", "Ułóż czytelny protokół: strony, przedmiot, data, stan, zastrzeżenia, załączniki oraz miejsca na podpisy. Nie wpisuj fikcyjnych danych ani podpisów."),
    Preset("checklista", "Checklista i plan", "Dokumenty", "Zamień cel na krótką listę czynności do odhaczenia, we właściwej kolejności. Dodaj tylko istotne warunki kontroli i wyjaśnij braki."),
    Preset("faktura", "Dane z faktury", "Dokumenty", "Wyciągnij numer, daty, strony, NIP jeśli obecny, pozycje, kwoty netto i brutto, walutę oraz termin płatności. Nie wyliczaj przy niepełnych podstawach. Oznacz pozycje do sprawdzenia."),
    Preset("anonimizacja", "Anonimizacja tekstu", "Dokumenty", "Podmień dane osobowe, adresy, e-maile, telefony, numery identyfikacyjne i numery rachunków na konsekwentne etykiety, np. [OSOBA_1]. Zwróć sam wynik. Ostrzeż, że po automatycznej anonimizacji potrzeba ręcznej kontroli."),
    Preset("opis-yt", "Opis i tytuł YouTube", "Twórczość", "Podaj 3 krótkie tytuły, opis i trafne słowa kluczowe bez niepotwierdzonych claimów. Nie wymyślaj nazwy artysty ani daty."),
    Preset("rolka", "TikTok / Reels", "Twórczość", "Zaproponuj 3 otwarcia w pierwszych dwóch sekundach, krótki opis i konkretne ujęcia do rolki. Użyj podanego stylu i tematu."),
    Preset("suno", "Prompt muzyczny", "Twórczość", "Przygotuj prompt produkcyjny z gatunkiem, tempem jeśli podane, instrumentami, charakterem miksu i układem. Bez wymyślania brakujących danych; zalecone ustawienia oznacz jako propozycję."),
    Preset("debug", "Analiza kodu", "Nauka i technika", "Wyjaśnij błąd w podanym kodzie, wskaż minimalną poprawkę i bezpieczny test regresji. Nie deklaruj, że kod został wykonany. Nie pomagaj w opracowywaniu exploitów."),
    Preset("powtorka", "Powtórka i quiz", "Nauka i technika", "Najpierw wyjaśnij zagadnienie z przykładem, potem zadaj od 3 do 5 krótkich pytań o różnej trudności. Klucz podaj po próbie użytkownika, jeśli o niego nie poprosił wcześniej."),
    Preset("prompt", "Ulepsz prompt", "Nauka i technika", "Przepisz prompt: cel, dane, ograniczenia i wymagany format wyniku. Dodaj niezbędne przykłady tylko gdy mają wartość. Zwróć gotową wersję i wskaż najważniejszą zmianę."),
    Preset("forge-lite", "Fabryka skilli", "Nauka i technika", "Zaprojektuj krótki skill tekstowy. Podaj nazwę folderu (małe litery ASCII, myślniki), w bloku Markdown kompletny SKILL.md z frontmatter name i description oraz testowe polecenie. Nie twierdź, że skill zainstalowano. Nie wymyślaj narzędzi."),
    Preset("krok-po-kroku", "Instrukcja krok po kroku", "Nauka i technika", "Zrób listę warunków wstępnych, potem małe kroki i sposób sprawdzenia wyniku. Wskaż, na którym kroku zatrzymać się, jeśli danych brakuje lub czynność może coś uszkodzić.")
)

// Keep old saved selections from reactivating the retired preset, without deleting local files.
private val retiredChatSkillIds = setOf("cmr")

internal fun canImportChatSkill(name: String): Boolean =
    name !in retiredChatSkillIds && presets.none { it.name == name }

internal fun availableChatSkills(imported: List<LocalSkill>): List<LocalSkill> =
    (imported + presets.map(Preset::asSkill)).filterNot { it.name in retiredChatSkillIds }.distinctBy { it.name }

internal data class ChatSkillSelection(val active: String?, val favorites: Set<String>)

internal fun restoreChatSkillSelection(
    available: List<LocalSkill>, active: String?, favorites: Set<String>,
): ChatSkillSelection {
    val allowed = available.mapTo(mutableSetOf()) { it.name } - retiredChatSkillIds
    return ChatSkillSelection(active?.takeIf { it in allowed }, favorites.intersect(allowed))
}
