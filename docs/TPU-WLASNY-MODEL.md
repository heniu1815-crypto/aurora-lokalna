# Własny model TPU (Tensor G6)

W Ustawienia → Silnik tekstu wybierz **Wybierz plik TPU**, wskaż pakiet i naciśnij **Kopiuj i testuj**.
Do rozmowy wymagany jest kompletny pakiet tekstowy LiteRT-LM (`.litertlm`): grafy LLM dla G6, tokenizer i metadane. Surowe skompilowane `.tflite`, plik z samym dispatch payloadem i GGUF nie zastępują pakietu.
Używaj zaufanego pliku i zapewnij wolne miejsce na prywatną kopię. Limit pliku: 12 GiB; to nie oznacza, że model tej wielkości zmieści się w RAM.

Próba sprawdza metadane, uruchamia backend NPU LiteRT-LM i wymaga zakończonej generacji z tekstem. Aurora nie przełącza całej rozmowy na CPU/GPU w razie błędu. Próba nie ocenia jakości odpowiedzi i nie jest pomiarem wykorzystania TPU przez poszczególne operacje. Pierwszą próbę uruchamiamy w osobnym procesie aplikacji. Błąd lub przerwanie przed zapisem nie zastępuje wcześniejszego wyboru.

Po udanej próbie wybierz **Google Tensor · TPU** jako silnik rozmowy. Plik, próba i chat modelu działają lokalnie. Oryginał w katalogu użytkownika pozostaje bez zmian.

Implementacja korzysta z [API Kotlin LiteRT-LM](https://github.com/google-ai-edge/LiteRT-LM/blob/v0.20.1/docs/api/kotlin/getting_started.md) i Google Tensor NPU Runtime.

W 0.18.1 proces testowy przyjmuje wyłącznie nazwę pliku i sam odnajduje go w prywatnym katalogu. Naprawia to odrzucanie kopii przed startem LiteRT, gdy ścieżka katalogu ma inny zapis. Po udanym teście przycisk **Użyj modelu TPU** przełącza silnik bez przewijania.
