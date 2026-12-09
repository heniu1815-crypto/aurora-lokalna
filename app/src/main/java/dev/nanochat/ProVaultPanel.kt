package dev.nanochat

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class VaultAction { Export, Restore }

@Composable
internal fun ProVaultPanel(
    projects: List<LocalProject>,
    current: String,
    onSwitch: (String) -> Unit,
    onCreate: (String) -> Unit,
    onRestored: () -> Unit,
    close: () -> Unit
) {
    val context = LocalContext.current.applicationContext
    val vault = remember(context) { ProVault(context) }
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var mode by remember { mutableStateOf<VaultAction?>(null) }
    var password by remember { mutableStateOf("") }
    var repeatPassword by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }

    fun runAction(uri: Uri?, action: VaultAction) {
        val secret = password.toCharArray()
        password = ""; repeatPassword = ""; mode = null
        if (uri == null) { secret.fill('\u0000'); return }
        if (secret.size < 8) {
            secret.fill('\u0000')
            status = "Hasło nie było już dostępne. Wybierz operację i podaj je ponownie."
            return
        }
        working = true
        status = ""
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    if (action == VaultAction.Export) {
                        val output = requireNotNull(context.contentResolver.openOutputStream(uri, "wt")) {
                            "Nie udało się otworzyć pliku kopii."
                        }
                        output.use { vault.exportDetailed(it, secret) }
                    } else {
                        val input = requireNotNull(context.contentResolver.openInputStream(uri)) {
                            "Nie udało się odczytać kopii."
                        }
                        input.use { ProVault.ExportResult(vault.restore(it, secret), 0) }
                    }
                }
                if (action == VaultAction.Restore) onRestored()
                status = if (action == VaultAction.Export) {
                    "Zapisano zaszyfrowaną kopię: ${result.files} plików." +
                        if (result.omittedTaskRecords == 0) "" else
                            " Pominięte zapisy zadań i schematów: ${result.omittedTaskRecords}. Mogły być aktywne, niepełne lub zmienione."
                } else "Dodano ${result.files} plików z kopii. Obecne dane pozostały bez zmian."
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                status = e.message ?: "Operacja nie powiodła się."
                if (action == VaultAction.Export) status += " Nie używaj utworzonego pliku jako kopii."
            } finally { secret.fill('\u0000'); working = false }
        }
    }

    val exportPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) {
        runAction(it, VaultAction.Export)
    }
    val restorePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        runAction(it, VaultAction.Restore)
    }

    AlertDialog(
        onDismissRequest = { if (!working && mode == null) close() },
        title = { Text("Projekty i kopia zapasowa") },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 500.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Każdy projekt ma własne rozmowy, pliki i pamięć. Dotychczasowe dane są w projekcie Ogólny.")
                projects.forEach { project ->
                    OutlinedButton(
                        onClick = { onSwitch(project.id); close() },
                        enabled = !working && mode == null && current != project.id,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(project.name + if (current == project.id) " (aktywny)" else "") }
                }
                OutlinedTextField(name, { name = it.take(60) }, label = { Text("Nazwa nowego projektu") },
                    singleLine = true, enabled = !working && mode == null, modifier = Modifier.fillMaxWidth())
                Button(onClick = {
                    try { onCreate(name.trim()); name = ""; status = "Utworzono projekt." }
                    catch (e: Exception) { status = e.message ?: "Nie udało się utworzyć projektu." }
                }, enabled = !working && mode == null && name.isNotBlank()) { Text("Utwórz i przełącz") }
                HorizontalDivider()
                Text("Kopia obejmuje rozmowy, widoczne pliki projektu, skille i pamięć. Obejmuje też cele, misje i zapisane narzędzia Fabryki z danymi i wersjami zasad. Nie przenosi trwających operacji, kopii cofania, skrzynki udostępnień, modeli AI ani kluczy API. Starsze kopie nadal można przywrócić. Wybierz folder na urządzeniu, aby kopia pozostała lokalna.")
                OutlinedButton(onClick = { mode = VaultAction.Export }, enabled = !working && mode == null) { Text("Zapisz kopię z hasłem") }
                OutlinedButton(onClick = { mode = VaultAction.Restore }, enabled = !working && mode == null) { Text("Przywróć z kopii") }
                if (working) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = close, enabled = !working && mode == null) { Text("Zamknij") } }
    )
    mode?.let { action ->
        val exporting = action == VaultAction.Export
        fun cancel() { mode = null; password = ""; repeatPassword = "" }
        AlertDialog(
            onDismissRequest = ::cancel,
            title = { Text(if (exporting) "Zabezpiecz kopię hasłem" else "Podaj hasło do kopii") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (exporting) "Ustaw hasło o długości co najmniej 8 znaków. Aurora go nie zapisze."
                        else "Dane zostaną dodane. Jeśli istnieje inna wersja tego samego pliku, nic nie zostanie zastąpione.")
                    OutlinedTextField(password, { password = it.take(128) }, label = { Text("Hasło") },
                        singleLine = true, visualTransformation = PasswordVisualTransformation())
                    if (exporting) OutlinedTextField(repeatPassword, { repeatPassword = it.take(128) },
                        label = { Text("Powtórz hasło") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                }
            },
            confirmButton = {
                TextButton(enabled = password.length >= 8 && (!exporting || password == repeatPassword), onClick = {
                    if (exporting) {
                        exportPicker.launch("Aurora-" + java.time.LocalDate.now() + ".aurora")
                    } else restorePicker.launch(arrayOf("*/*"))
                }) { Text("Wybierz plik") }
            },
            dismissButton = { TextButton(onClick = ::cancel) { Text("Anuluj") } }
        )
    }
}
