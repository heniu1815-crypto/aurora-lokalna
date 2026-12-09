package dev.nanochat

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role as AccessibilityRole
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ColumnScope.OfferMissionPanel(ui: ChatUi, openChat: () -> Unit) {
    var picked by rememberSaveable(ui.projectId) { mutableStateOf(arrayListOf<String>()) }
    var query by rememberSaveable(ui.projectId) { mutableStateOf("") }
    var startFailed by rememberSaveable(ui.projectId) { mutableStateOf(false) }
    var pendingPdfProject by rememberSaveable { mutableStateOf<String?>(null) }
    var pdfImportRequested by rememberSaveable(ui.projectId) { mutableStateOf(false) }
    var pdfPickerError by rememberSaveable(ui.projectId) { mutableStateOf<String?>(null) }
    val pdfPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && pendingPdfProject == ui.projectId && !ui.busy) {
            pdfImportRequested = true
            ui.importOfferPdf(uri)
        } else if (uri != null) {
            pdfPickerError = "Nie dodano PDF-u. Wróć do właściwego projektu, poczekaj na zakończenie pracy i spróbuj ponownie."
        }
        pendingPdfProject = null
    }
    val focusManager = LocalFocusManager.current
    val files = ui.files.filter { OfferMission.accepts(it.name) }.distinctBy { it.name }
    val available = files.mapTo(hashSetOf()) { it.name }
    val hasMissing = picked.any { it !in available }
    val blockingMission = ui.mission?.replaceable == false
    val canStart = !hasMissing && picked.size in OfferMission.MIN..OfferMission.MAX && !ui.busy && !blockingMission
    val matches = files.filter { NavigationCatalog.matches(query, it.name) }

    fun select(name: String, checked: Boolean) {
        startFailed = false
        if (checked && name in available && name !in picked && picked.size < OfferMission.MAX) {
            picked = ArrayList(picked + name)
        } else if (!checked) picked = ArrayList(picked.filterNot { it == name })
    }

    fun start(mode: MissionMode) {
        if (!canStart) return
        focusManager.clearFocus()
        startFailed = !ui.startOfferMission(picked.toList(), mode)
        if (!startFailed) openChat()
    }

    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item("how") {
            Text("Aurora odczyta oznaczone ceny i warunki, zestawi je i zapisze PDF ze wskazaniem stron lub wierszy. " +
                "Nie potrzebuje internetu ani lokalnego modelu.",
                style = MaterialTheme.typography.bodyMedium)
            OfferPickerNote("PDF: odczyt osadzonego tekstu na Androidzie 15 lub nowszym, bez OCR. " +
                "Brak tekstu lub niejednoznaczne wartości zostaną oznaczone. Cen w różnych walutach ani netto z brutto nie porównujemy.")
            TextButton(
                enabled = !ui.busy && pendingPdfProject == null,
                modifier = Modifier.heightIn(min = 48.dp),
                onClick = {
                    pdfPickerError = null
                    pdfImportRequested = false
                    pendingPdfProject = ui.projectId
                    try {
                        pdfPicker.launch(arrayOf("application/pdf"))
                    } catch (_: Exception) {
                        pendingPdfProject = null
                        pdfPickerError = "Nie udało się otworzyć wyboru PDF-u."
                    }
                },
            ) { Text("Dodaj oryginalny PDF") }
            OfferPickerNote("Ten import zachowuje dokument PDF i numery stron. Zwykły import może zapisać tylko odczytany tekst.")
            pdfPickerError?.let { OfferPickerNote(it, error = true) }
            if (pdfImportRequested && pdfPickerError == null && !startFailed) ui.notice?.let { OfferPickerNote(it) }
        }
        if (picked.isNotEmpty()) item("selected") {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Wybrane pliki", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
                picked.forEach { name ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(name + if (name !in available) " (niedostępny)" else "",
                            Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = { select(name, false) },
                            modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Odznacz plik $name" }) {
                            Text("Odznacz")
                        }
                    }
                }
            }
        }
        item("query") {
            OutlinedTextField(query, { query = it.take(100) }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("Szukaj w plikach projektu") })
        }
        if (matches.isEmpty()) item("no-files") {
            OfferPickerNote(if (files.isEmpty())
                "Dodaj oryginalny PDF tutaj albo zaimportuj pliki TXT, Markdown lub CSV w Biblioteka → Pliki projektu."
            else "Żadna nazwa pliku nie pasuje do wyszukiwania.")
        }
        items(matches, key = { "file:" + it.name }) { item ->
            val selected = item.name in picked
            Surface(shape = MaterialTheme.shapes.medium, color = if (selected)
                MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow) {
                Row(
                    Modifier.fillMaxWidth()
                        .toggleable(value = selected, enabled = selected || picked.size < OfferMission.MAX,
                            role = AccessibilityRole.Checkbox, onValueChange = { select(item.name, it) })
                        .heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = selected, onCheckedChange = null,
                        enabled = selected || picked.size < OfferMission.MAX)
                    Text(item.name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                }
            }
        }
    }

    HorizontalDivider()
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Wybrano: ${picked.size} z ${OfferMission.MAX} (minimum ${OfferMission.MIN})",
            Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.labelLarge)
        when {
            ui.busy -> OfferPickerNote("Aurora wykonuje inną operację.")
            blockingMission -> OfferPickerNote("Ta rozmowa ma otwarte zadanie. Wróć do niego lub rozpocznij nową rozmowę.")
            hasMissing -> OfferPickerNote("Odznacz pliki, które nie są już dostępne.", error = true)
            startFailed -> OfferPickerNote(ui.notice ?: "Nie udało się rozpocząć porównania. Sprawdź zaznaczone pliki.", error = true)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { start(MissionMode.TASK) }, enabled = canStart,
                modifier = Modifier.heightIn(min = 48.dp)) { Text("Porównaj i zapisz PDF") }
            OutlinedButton(onClick = { start(MissionMode.PLAN) }, enabled = canStart,
                modifier = Modifier.heightIn(min = 48.dp)) { Text("Tylko pokaż plan") }
        }
    }
}

@Composable
private fun OfferPickerNote(text: String, error: Boolean = false) {
    Text(text, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
}
