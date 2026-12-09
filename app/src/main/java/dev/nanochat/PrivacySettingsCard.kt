package dev.nanochat

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun PrivacySettingsCard() {
    val blocked by PrivacyMode.blocked.collectAsState()
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var detail by remember { mutableStateOf(false) }
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Blokuj internet Aurory", Modifier.weight(1f).padding(end = 8.dp),
                    style = MaterialTheme.typography.titleSmall)
                Switch(
                    checked = blocked,
                    enabled = !saving,
                    modifier = Modifier.semantics { contentDescription = "Blokuj internet Aurory" },
                    onCheckedChange = { restrict ->
                        saving = true
                        problem = null
                        scope.launch {
                            try {
                                if (!withContext(Dispatchers.IO) { PrivacyMode.change(restrict) }) {
                                    problem = if (restrict) "Ruch zablokowano, ale nie udało się zapisać ustawienia na następne uruchomienie."
                                    else "Nie udało się zapisać ustawienia. Blokada pozostaje włączona."
                                }
                            } finally { saving = false }
                        }
                    },
                )
            }
            Text("Blokuje NanoGPT, OpenRouter, wyszukiwarki, strony WWW, RSS i pobieranie modelu obrazów. Pobrane modele nadal działają.",
                style = MaterialTheme.typography.bodySmall)
            problem?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            TextButton(onClick = { detail = !detail }) { Text(if (detail) "Zwiń zakres" else "Co obejmuje i gdzie są dane?") }
            if (detail) {
                Text("Ustawienie działa w całej Aurorze, we wszystkich projektach i po ponownym uruchomieniu. Nie wyłącza sieci Androida, transportu bibliotek SDK, AICore, systemowych usług głosu, przeglądarki ani aplikacji wybranych do otwierania, zapisu czy udostępniania plików.",
                    style = MaterialTheme.typography.bodySmall)
                Text("Rozmowy, pliki, własna pamięć i indeksy folderów są rozdzielone według projektów. Ogólne ustawienia wyszukiwania i klucze nie są przypisane do projektu; klucze nie wchodzą do kopii zapasowej.",
                    style = MaterialTheme.typography.bodySmall)
                Text("Treść odczytanych źródeł może zostać w historii zadania lub w zapisanym raporcie. Blokada nie usuwa już zapisanych danych ani nie cofa zapytań, które już wysłano.",
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
