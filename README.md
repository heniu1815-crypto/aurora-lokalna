<p align="center">
  <img src="docs/media/aurora-banner.pl-en.webp" width="100%" alt="Aurora Lokalna — local-first AI assistant for Android">
</p>

# Aurora Lokalna: Local AI Assistant for Android [PL/EN]

[English](#english) · [Polski](#polski)

## English

**[Current APK: Aurora Lokalna 0.20.5-ram-recheck](downloads/Aurora-Lokalna.apk)** · [SHA-256](downloads/Aurora-Lokalna.apk.sha256)

**Latest update:** safer switching between local engines. Aurora waits briefly for Android to reclaim RAM when switching from Tensor TPU to GGUF. The memory threshold is unchanged. The signed APK passed 590 automated tests and two direct Bolt → Qwen GGUF checks on a Pixel 11. Other ARM64 phones can still use GGUF or compatible APIs.

**From a chat request to a file you can open.** Aurora runs compatible AI models on your Android phone and gives them tools for documents, project files and multi-step tasks. Try a plain-language request instead of a slash command. Aurora can select available tools, show task progress and save an artifact you can inspect or export.

[Install](#install) · [Models and compatibility](#models-and-compatibility) · [Privacy and offline use](#privacy-and-offline-use)

### What you can do

| Ask for | What you can get |
| --- | --- |
| A PDF with a training plan and your exact figures | A locally saved document, ready to open. |
| A multi-step task with progress updates | A plan with its progress visible in chat. |
| An offer comparison that adds shipping once per shop | A reusable rule in Tool Factory that you can test with your own input. |
| A structured comparison you can revisit | A table, CSV export or a supported HTML artifact preview. |

<p align="center">
  <img src="docs/media/aurora-workflow.pl-en.png" width="100%" alt="Aurora workflow: request, tools and result">
</p>

- **Tool Factory and Artifact Studio:** create a rule from a description, test it on sample data, change the input and export another result.
- **Project files and memory:** keep relevant files and memory together within a project. You can turn memory off when you do not want saved information used.
- **Result checks:** Aurora checks measurable requirements when the format supports it. A check does not guarantee every factual claim made by a language model.
- **Web research on request:** search and use sources when needed. Web search and hosted APIs are optional for local chat.

### Models and compatibility

| Option | Requirements |
| --- | --- |
| **Local GGUF through llama.cpp** | ARM64 Android and a supported text Instruct GGUF file. Choose a model size and quantization that fit your phone. Neither a Pixel nor a TPU is required. |
| **Gemini Nano through AICore** | A supported phone with AICore and a compatible Gemini Nano variant. Availability varies by device. |
| **Custom TPU model** | A compatible package and device backend. A standard GGUF file does not run on the TPU automatically. |
| **OpenRouter or NanoGPT** | Internet access and your own provider API key. Requests you submit go to the selected provider. |

Some local workflows were tested on a Pixel 11. **Pixel 11 is not a requirement for Aurora.** GGUF speed depends on the phone, available memory and model quantization.

### Install

1. Open the [APK in the repository](downloads/Aurora-Lokalna.apk) and choose **Download raw file**.
2. Choose a supported local model or configure an API provider. Chat model weights are not bundled.
3. Try a document or chat request. To check offline operation, download the model first and then repeat your test without a network connection.

The app installs on ARM64 Android from API 26; individual model backends have their own requirements. Update with an APK signed using the same key. Do not uninstall a working version just to get around a signature mismatch.

### Privacy and offline use

Once a compatible local model is installed, supported chat and file workflows can work without a network connection. Downloading models, web search and explicit provider requests need internet access. Aurora does not silently send a local conversation to an external model. Review the provider's rules before submitting sensitive information.

### Build and report issues

Use JDK 21, Android SDK Platform 37 and the included Gradle Wrapper:

```bash
./gradlew :app:assembleRelease :app:testDebugUnitTest :app:lintVitalRelease
```

Include the Aurora version, phone, active backend, steps and expected result in bug reports. Use synthetic examples instead of private files and do not post API keys. Code: [Apache-2.0](LICENSE). Third-party components and data retain their own licenses.

---

## Polski

**[Aktualny APK: Aurora Lokalna 0.20.5-ram-recheck](downloads/Aurora-Lokalna.apk)** · [SHA-256](downloads/Aurora-Lokalna.apk.sha256)

**Ostatnia aktualizacja:** bezpieczniejsze przełączanie lokalnych silników. Przy zmianie z Tensor TPU na GGUF Aurora daje Androidowi chwilę na odzyskanie RAM-u, bez obniżania progu bezpieczeństwa. Podpisane APK przeszło 590 testów automatycznych i dwie bezpośrednie próby Bolt → Qwen GGUF na Pixelu 11. Inne telefony ARM64 nadal mogą korzystać z GGUF lub zgodnych API.

**Od polecenia po polsku do gotowego pliku.** Aurora to asystent AI na Androida z lokalnymi modelami GGUF, pamięcią projektów oraz narzędziami do pracy z plikami. Pisz naturalnie: „Porównaj te oferty i zapisz wynik w PDF” zamiast uczyć się komend. Asystent dobiera dostępne narzędzia do zadania, a wynik możesz otworzyć albo wyeksportować z aplikacji.

[Instalacja](#instalacja) · [Modele i zgodność](#modele-i-zgodność) · [Prywatność](#prywatność-i-tryb-offline) · [English](#english)

### Co zrobisz z Aurorą

| Napisz w czacie | Co możesz dostać |
| --- | --- |
| „Utwórz PDF z planem szkolenia. Zachowaj podane kwoty.” | Dokument zapisany na telefonie, gotowy do otwarcia. |
| „Rozłóż to zadanie na etapy i zaznacz, co już zrobione.” | Plan z postępem widocznym w czacie. |
| „Zrób porównywarkę ofert, która dolicza dostawę raz na sklep.” | Regułę Fabryki Narzędzi, którą można przetestować na własnych danych. |
| „Zapisz to porównanie jako tabelę i pokaż mi podgląd.” | Tabelę do ponownego użycia, eksport CSV lub podgląd obsługiwanego artefaktu HTML. |


- **Fabryka Narzędzi i Studio Artefaktów:** twórz reguły na podstawie opisu, testuj je na przykładach, aktualizuj dane i eksportuj wynik. Nie trzeba pisać od nowa prośby przy każdej zmianie.
- **Pliki, pamięć i projekty:** pracuj z plikami w projekcie. Możesz wyłączyć pamięć, jeśli nie chcesz używać zapisanych wspomnień w bieżącym zadaniu.
- **Kontrola wyników:** gdy format zadania na to pozwala, aplikacja sprawdza mierzalne wymagania przed zapisem. To nie jest gwarancja prawdziwości wszystkich twierdzeń modelu.
- **Wyszukiwanie na żądanie:** możesz pracować ze źródłami internetowymi, gdy chcesz. Web search i modele przez API nie są wymagane do lokalnego czatu.

### Modele i zgodność

| Jak chcesz pracować? | Co jest potrzebne |
| --- | --- |
| **GGUF lokalnie przez llama.cpp** | Android na ARM64 i plik tekstowego modelu Instruct w formacie GGUF. Wybierz rozmiar i kwantyzację odpowiednie dla pamięci telefonu. Nie wymaga Pixela ani TPU; szybkość zależy od urządzenia i modelu. |
| **Gemini Nano przez AICore** | Zgodny telefon oraz dostępna usługa i wariant Gemini Nano. Obsługa nie jest jednakowa na wszystkich urządzeniach. |
| **Własny model TPU** | Zgodny pakiet modelu i urządzenie obsługujące dany backend. Zwykły plik GGUF nie przełącza się na TPU. |
| **OpenRouter lub NanoGPT** | Internet, konto u dostawcy i własny klucz API. To opcja, nie wymóg. Zapytanie trafia do wybranego dostawcy. |

Pixel 11 był urządzeniem testowym dla funkcji lokalnych. **Nie jest wymagany do używania Aurory.** Szczególnie przy GGUF pamięć RAM i wybrana kwantyzacja mają znaczenie; sam fakt, że model można zaimportować, nie gwarantuje płynnej pracy.

### Instalacja

1. Otwórz [plik APK w repozytorium](downloads/Aurora-Lokalna.apk) i wybierz **Download raw file**.
2. Uruchom Aurorę. Wybierz obsługiwany silnik lokalny albo skonfiguruj opcjonalnego dostawcę API. Wagi modeli czatu nie są dołączone do APK.
3. Zacznij od „Utwórz PDF z trzydniowym planem nauki”. Aby sprawdzić tryb lokalny, odłącz sieć po pobraniu modelu i powtórz zadanie.

Android ARM64, minimum API 26 dla instalacji. Wymagania poszczególnych silników są wyższe lub zależą od telefonu. W przypadku aktualizacji użyj APK podpisanego tym samym kluczem; nie odinstalowuj istniejącej wersji tylko z powodu różnicy podpisu.

### Prywatność i tryb offline

Z gotowym modelem lokalnym można korzystać z czatu i obsługiwanych lokalnych narzędzi bez internetu. Pobranie modelu, web search lub jawne wywołanie zewnętrznego API wymagają sieci. Aurora nie przełącza po cichu lokalnej rozmowy na chmurę. Przed wysłaniem wrażliwej treści do dostawcy sprawdź jego zasady i wybierz lokalny silnik, jeśli dane nie mogą opuścić urządzenia.

### Budowa ze źródeł i zgłoszenia

JDK 21, Android SDK Platform 37 i dołączony Gradle Wrapper:

```bash
./gradlew :app:assembleRelease :app:testDebugUnitTest :app:lintVitalRelease
```

W zgłoszeniu podaj wersję Aurory, model telefonu, aktywny silnik, kroki i oczekiwany wynik. Dołącz syntetyczne dane zamiast prywatnych plików i nie wklejaj kluczy API. Kod: [Apache-2.0](LICENSE). Zewnętrzne składniki i dane zachowują własne licencje.
