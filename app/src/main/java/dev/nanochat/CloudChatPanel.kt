package dev.nanochat

import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class CloudSubmission(val provider: CloudTextProvider, val config: CloudChatConfig.Public, val prompt: String, val cap: Int, val english: Boolean)

@Composable
internal fun CloudChatPanel(onClose: () -> Unit) {
    val context = LocalContext.current
    val english = LocalAuroraLanguage.current.selected == AuroraLanguage.ENGLISH
    val storage = remember(context) { CloudChatConfig(context) }
    val scope = rememberCoroutineScope()
    val blocked by PrivacyMode.blocked.collectAsState()
    var provider by remember { mutableStateOf(CloudTextProvider.NANOGPT) }
    var config by remember(provider) { mutableStateOf(storage.status(provider)) }
    var model by remember(provider) { mutableStateOf(config.model) }
    var key by remember(provider) { mutableStateOf("") }
    var zdr by remember(provider) { mutableStateOf(config.zdr) }
    var editing by remember(provider) { mutableStateOf(!config.hasKey) }
    var remove by remember { mutableStateOf(false) }
    var prompt by remember { mutableStateOf("") }
    var cap by remember { mutableIntStateOf(512) }
    var job by remember { mutableStateOf<Job?>(null) }
    var pending by remember { mutableStateOf<CloudSubmission?>(null) }
    var answer by remember { mutableStateOf<Pair<CloudSubmission, CloudChatProtocol.Result>?>(null) }
    var status by remember { mutableStateOf<String?>(null) }

    Panel(stringResource(R.string.settings_api), onClose) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.cloud_isolated))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CloudTextProvider.entries.forEach { p ->
                    FilterChip(provider == p, { provider = p; status = null }, enabled = job == null, label = { Text(p.label) })
                }
            }
            if (editing) {
                OutlinedTextField(model, { model = it.take(160) }, Modifier.fillMaxWidth(), singleLine = true,
                    enabled = job == null, label = { Text(stringResource(R.string.cloud_model_id)) })
                OutlinedTextField(key, { key = it.take(512) }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(if (config.hasKey) "Nowy klucz (opcjonalnie)" else "Klucz API") },
                    enabled = job == null, keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Password), visualTransformation = PasswordVisualTransformation())
                if (provider == CloudTextProvider.OPENROUTER) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Checkbox(zdr, { zdr = it }, enabled = job == null)
                        Column {
                            Text("Żądaj trasy ZDR")
                            Text("Ogranicza wybór tras; nie oznacza pracy offline ani gwarancji braku retencji.", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                Button(onClick = {
                    val p = provider; val id = model.trim(); val secret = key.trim(); val privacy = zdr
                    key = ""
                    job = scope.launch {
                        try {
                            withContext(Dispatchers.IO) { storage.save(p, id, secret, privacy) }
                            config = storage.status(p); model = config.model; editing = false
                            status = "Zapisano konfigurację. Bez połączenia z dostawcą."
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { status = when {
                            !CloudChatProtocol.validModel(id) -> "Wpisz dokładne ID modelu, bez opcji auto i :online."
                            secret.isNotEmpty() && !CloudChatProtocol.validKey(secret) -> "Sprawdź format klucza."
                            else -> "Nie udało się bezpiecznie zapisać ustawień. Wpisz klucz ponownie."
                        } }
                        finally { job = null }
                    }
                }, enabled = job == null && model.isNotBlank() && (key.isNotBlank() || config.hasKey)) { Text(stringResource(R.string.cloud_save)) }
            } else {
                Text(config.model, style = MaterialTheme.typography.titleSmall)
                Row {
                    TextButton(onClick = { editing = true }, enabled = job == null) { Text(stringResource(R.string.cloud_change)) }
                    TextButton(onClick = { remove = true }, enabled = job == null && config.hasKey) { Text(stringResource(R.string.cloud_remove_key)) }
                }
            }

            OutlinedTextField(prompt, { prompt = it.take(CloudChatProtocol.MAX_CHARS) }, Modifier.fillMaxWidth(),
                enabled = job == null, minLines = 4, maxLines = 7, label = { Text(stringResource(R.string.cloud_prompt)) })
            Text(stringResource(R.string.cloud_token_cap), style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(512, 1024, 2048).forEach { n ->
                    FilterChip(cap == n, { cap = n }, enabled = job == null, label = { Text(n.toString()) })
                }
            }
            if (blocked) Text(stringResource(R.string.cloud_blocked), color = MaterialTheme.colorScheme.error)
            if (job != null) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                TextButton(onClick = { job?.cancel() }) { Text(stringResource(R.string.cloud_stop)) }
            } else Button(onClick = { pending = CloudSubmission(provider, config, prompt, cap, english) },
                enabled = !blocked && !editing && config.hasKey && prompt.isNotBlank()) { Text(stringResource(R.string.cloud_check)) }
            status?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            answer?.let { (sent, result) ->
                HorizontalDivider()
                Text(sent.provider.label + " · " + sent.config.model, style = MaterialTheme.typography.titleSmall)
                if (result.truncated) Text(stringResource(R.string.cloud_truncated))
                result.tokens?.let { Text("Zużycie podane przez API: $it tokenów", style = MaterialTheme.typography.labelSmall) }
                SelectionContainer { Text(result.text) }
            }
        }
    }
    pending?.let { sent ->
        AlertDialog(onDismissRequest = { pending = null }, title = { Text("Wysłać do " + sent.provider.label + "?") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("${sent.provider.host} · ${sent.config.model} · maks. ${sent.cap} tokenów odpowiedzi")
                    Text(stringResource(R.string.cloud_language_receipt))
                    SelectionContainer { Text(sent.prompt) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    pending = null
                    answer = null
                    status = null
                    job = scope.launch {
                        try { answer = sent to storage.ask(sent.provider, sent.config, sent.prompt, sent.cap, sent.english) }
                        catch (_: TimeoutCancellationException) { status = "Przekroczono czas oczekiwania. Żądanie mogło zostać rozliczone." }
                        catch (e: CancellationException) {
                            status = "Przerwano oczekiwanie. Żądanie mogło zostać rozliczone."; throw e
                        } catch (e: Exception) { status = e.message ?: "Dostawca nie odpowiedział." }
                        finally { job = null }
                    }
                }, enabled = !blocked && job == null) { Text(stringResource(R.string.cloud_submit)) }
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text(stringResource(R.string.release_cancel)) } })
    }
    if (remove) AlertDialog(onDismissRequest = { remove = false }, title = { Text(stringResource(R.string.cloud_remove_confirm)) },
        text = { Text(stringResource(R.string.cloud_remove_provider)) },
        confirmButton = { TextButton(onClick = {
            remove = false
            val p = provider
            job = scope.launch {
                try {
                    withContext(Dispatchers.IO) { storage.remove(p) }
                    config = storage.status(p); editing = true; status = "Usunięto zapisany klucz."
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { status = "Nie udało się potwierdzić usunięcia klucza." }
                finally { job = null }
            }
        }) { Text("Usuń") } },
        dismissButton = { TextButton(onClick = { remove = false }) { Text(stringResource(R.string.release_cancel)) } })
}
