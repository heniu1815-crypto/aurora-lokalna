<p align="center">
  <img src="docs/media/aurora-banner.pl-en.webp" width="100%" alt="Aurora Lokalna — polski asystent AI na Androida">
</p>

**Polski** · [English](README.en.md)

# Aurora Lokalna: Local AI Assistant for Android [PL/EN]

**[Aktualny APK: Aurora Lokalna 0.20.5 beta](downloads/Aurora-Lokalna.apk)** · [SHA-256](downloads/Aurora-Lokalna.apk.sha256)

**Od polecenia po polsku do gotowego pliku.** Aurora to asystent AI na Androida z lokalnymi modelami GGUF, pamięcią projektów oraz narzędziami do pracy z plikami. Pisz naturalnie: „Porównaj te oferty i zapisz wynik w PDF” zamiast uczyć się komend. Asystent dobiera dostępne narzędzia do zadania, a wynik możesz otworzyć albo wyeksportować z aplikacji.

[Instalacja](#instalacja) · [Modele i zgodność](#modele-i-zgodność) · [Prywatność](#prywatność-i-tryb-offline) · [English](README.en.md)

## Co zrobisz z Aurorą

| Napisz w czacie | Co możesz dostać |
| --- | --- |
| „Utwórz PDF z planem szkolenia. Zachowaj podane kwoty.” | Dokument zapisany na telefonie, gotowy do otwarcia. |
| „Rozłóż to zadanie na etapy i zaznacz, co już zrobione.” | Plan z postępem widocznym w czacie. |
| „Zrób porównywarkę ofert, która dolicza dostawę raz na sklep.” | Regułę Fabryki Narzędzi, którą można przetestować na własnych danych. |
| „Zapisz to porównanie jako tabelę i pokaż mi podgląd.” | Tabelę do ponownego użycia, eksport CSV lub podgląd obsługiwanego artefaktu HTML. |

<p align="center">
  <img src="docs/media/aurora-workflow.pl-en.png" width="100%" alt="Aurora realizuje zadanie w trzech krokach: polecenie w czacie, narzędzia i kontrola, wynik w pliku">
</p>

- **Fabryka Narzędzi i Studio Artefaktów:** twórz reguły na podstawie opisu, testuj je na przykładach, aktualizuj dane i eksportuj wynik. Nie trzeba pisać od nowa prośby przy każdej zmianie.
- **Pliki, pamięć i projekty:** pracuj z plikami w projekcie. Możesz wyłączyć pamięć, jeśli nie chcesz używać zapisanych wspomnień w bieżącym zadaniu.
- **Kontrola wyników:** gdy format zadania na to pozwala, aplikacja sprawdza mierzalne wymagania przed zapisem. To nie jest gwarancja prawdziwości wszystkich twierdzeń modelu.
- **Wyszukiwanie na żądanie:** możesz pracować ze źródłami internetowymi, gdy chcesz. Web search i modele przez API nie są wymagane do lokalnego czatu.

## Modele i zgodność

| Jak chcesz pracować? | Co jest potrzebne |
| --- | --- |
| **GGUF lokalnie przez llama.cpp** | Android na ARM64 i plik tekstowego modelu Instruct w formacie GGUF. Wybierz rozmiar i kwantyzację odpowiednie dla pamięci telefonu. Nie wymaga Pixela ani TPU; szybkość zależy od urządzenia i modelu. |
| **Gemini Nano przez AICore** | Zgodny telefon oraz dostępna usługa i wariant Gemini Nano. Obsługa nie jest jednakowa na wszystkich urządzeniach. |
| **Własny model TPU** | Zgodny pakiet modelu i urządzenie obsługujące dany backend. Zwykły plik GGUF nie przełącza się na TPU. |
| **OpenRouter lub NanoGPT** | Internet, konto u dostawcy i własny klucz API. To opcja, nie wymóg. Zapytanie trafia do wybranego dostawcy. |

Pixel 11 był urządzeniem testowym dla funkcji lokalnych. **Nie jest wymagany do używania Aurory.** Szczególnie przy GGUF pamięć RAM i wybrana kwantyzacja mają znaczenie; sam fakt, że model można zaimportować, nie gwarantuje płynnej pracy.

## Instalacja

1. Otwórz [plik APK w repozytorium](downloads/Aurora-Lokalna.apk) i wybierz **Download raw file**.
2. Uruchom Aurorę. Wybierz obsługiwany silnik lokalny albo skonfiguruj opcjonalnego dostawcę API. Wagi modeli czatu nie są dołączone do APK.
3. Zacznij od „Utwórz PDF z trzydniowym planem nauki”. Aby sprawdzić tryb lokalny, odłącz sieć po pobraniu modelu i powtórz zadanie.

Android ARM64, minimum API 26 dla instalacji. Wymagania poszczególnych silników są wyższe lub zależą od telefonu. W przypadku aktualizacji użyj APK podpisanego tym samym kluczem; nie odinstalowuj istniejącej wersji tylko z powodu różnicy podpisu.

## Prywatność i tryb offline

Z gotowym modelem lokalnym można korzystać z czatu i obsługiwanych lokalnych narzędzi bez internetu. Pobranie modelu, web search lub jawne wywołanie zewnętrznego API wymagają sieci. Aurora nie przełącza po cichu lokalnej rozmowy na chmurę. Przed wysłaniem wrażliwej treści do dostawcy sprawdź jego zasady i wybierz lokalny silnik, jeśli dane nie mogą opuścić urządzenia.

## Budowa ze źródeł i zgłoszenia

JDK 21, Android SDK Platform 37 i dołączony Gradle Wrapper:

```bash
./gradlew :app:assembleRelease :app:testDebugUnitTest :app:lintVitalRelease
```

W zgłoszeniu podaj wersję Aurory, model telefonu, aktywny silnik, kroki i oczekiwany wynik. Dołącz syntetyczne dane zamiast prywatnych plików i nie wklejaj kluczy API. Kod: [Apache-2.0](LICENSE). Zewnętrzne składniki i dane zachowują własne licencje.
