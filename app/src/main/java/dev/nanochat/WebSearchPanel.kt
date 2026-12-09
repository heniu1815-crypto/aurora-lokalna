package dev.nanochat

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
internal fun WebSearchPanel(
    onReadUrl: (String) -> Unit,
    onDismiss: () -> Unit,
    initialQuery: String = "",
    onSettingsChanged: () -> Unit = {},
) {
    val context = LocalContext.current
    val service = remember(context) { WebSearch(context) }
    val scope = rememberCoroutineScope()
    var query by remember(initialQuery) { mutableStateOf(initialQuery.take(280)) }
    var site by remember { mutableStateOf("") }
    var recency by remember { mutableStateOf(WebSearchRecency.ANY) }
    var provider by remember { mutableStateOf(WebSearchProvider.WIKIPEDIA) }
    var config by remember { mutableStateOf(WebSearchConfig()) }
    var configLoaded by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var settings by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf<Job?>(null) }
    var outcome by remember { mutableStateOf<WebSearchOutcome?>(null) }
    var selectedForCompare by remember { mutableStateOf<Set<String>>(emptySet()) }
    var resultQuery by remember { mutableStateOf("") }
    var resultSite by remember { mutableStateOf("") }
    var resultRecency by remember { mutableStateOf(WebSearchRecency.ANY) }
    var error by remember { mutableStateOf<String?>(null) }
    val busy = loading != null

    LaunchedEffect(service) { config = service.configuration(); provider = config.default; configLoaded = true }

    fun openBrowser(raw: String) {
        try {
            val (url) = WebSearchLogic.resultTarget(raw) ?: error("To nie jest obsługiwany adres HTTPS.")
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE))
        } catch (_: ActivityNotFoundException) {
            error = "Telefon nie ma aplikacji do otwierania adresów HTTPS."
        } catch (_: Exception) {
            error = "Nie można otworzyć tego adresu w przeglądarce."
        }
    }

    fun searchNow() {
        if (busy) return
        val term = query
        val onlySite = site
        val window = recency
        val chosen = provider
        error = null
        outcome = null
        selectedForCompare = emptySet()
        loading = scope.launch {
            try {
                val result = service.search(term, chosen, onlySite, window)
                resultQuery = term
                resultSite = if (chosen == WebSearchProvider.WIKIPEDIA) "" else onlySite
                resultRecency = if (chosen == WebSearchProvider.WIKIPEDIA) WebSearchRecency.ANY else window
                outcome = result
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.message ?: "Nie udało się wyszukać." }
            finally { loading = null }
        }
    }

    fun broadBrowser() {
        error = null
        val target = try {
            val filtersVisible = provider != WebSearchProvider.WIKIPEDIA
            WebSearchLogic.browserUrl(query, if (filtersVisible) site else "",
                if (filtersVisible) recency else WebSearchRecency.ANY)
        }
        catch (e: IllegalArgumentException) { error = e.message; return }
        openBrowser(target)
    }

    Dialog(onDismissRequest = { if (!busy) onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().safeDrawingPadding(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().padding(16.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Szukaj w sieci", style = MaterialTheme.typography.headlineSmall)
                    TextButton(onClick = onDismiss, enabled = !busy) { Text("Zamknij") }
                }
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    Text("Tryb internetowy jest ręczny. Wpisane zapytanie nie trafia do sieci do chwili wybrania przycisku.",
                        style = MaterialTheme.typography.bodyMedium)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        WebSearchProvider.entries.forEach { choice ->
                            FilterChip(selected = provider == choice, onClick = {
                                if (provider != choice) {
                                    provider = choice; error = null; outcome = null; selectedForCompare = emptySet()
                                }
                            }, label = { Text(choice.title) }, enabled = !busy)
                        }
                    }
                    val providerAddress = config.address(provider)
                    val providerReady = configLoaded && config.ready(provider)
                    Text(when {
                        provider == WebSearchProvider.WIKIPEDIA -> "Tylko artykuły polskiej Wikipedii. Bez klucza."
                        provider == WebSearchProvider.DUCKDUCKGO -> "Wyniki DuckDuckGo przez Twój SearXNG z włączonym DuckDuckGo i formatem JSON."
                        provider.viaSear -> "Twoja instancja może przekazywać zapytanie do skonfigurowanych silników."
                        else -> "Własny klucz API. Wyszukanie może wykorzystać limit Twojego konta."
                    }, style=MaterialTheme.typography.bodySmall, color=MaterialTheme.colorScheme.onSurfaceVariant)
                    if (providerAddress.isNotBlank())
                        Text("„Szukaj” wyśle frazę i filtry do $providerAddress. Nie wpisuj prywatnych danych.",
                            style=MaterialTheme.typography.labelLarge)
                    if (configLoaded && !providerReady) Text(
                        if (provider.needsKey) "Zapisz klucz API w ustawieniach dostawcy." else "Skonfiguruj adres instancji SearXNG.",
                        color=MaterialTheme.colorScheme.primary)
                    OutlinedTextField(
                        query, { query = it.take(280) }, modifier = Modifier.fillMaxWidth(),
                        label = { Text("Zapytanie") }, singleLine = true, enabled = !busy,
                    )
                    if (provider != WebSearchProvider.WIKIPEDIA) {
                        OutlinedTextField(
                            site, { site = it.take(253) }, modifier = Modifier.fillMaxWidth(),
                            label = { Text("Domena (opcjonalnie, np. gov.pl)") }, singleLine = true, enabled = !busy,
                        )
                        Box {
                            OutlinedButton(onClick = { menu = true }, enabled = !busy) { Text("Data: ${recency.title}") }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                WebSearchRecency.entries.forEach { option ->
                                    DropdownMenuItem(text = { Text(option.title) }, onClick = { recency = option; menu = false })
                                }
                            }
                        }
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(onClick = ::searchNow, enabled = !busy && query.isNotBlank() && providerReady) { Text("Szukaj") }
                        TextButton(onClick = { settings = true }, enabled = !busy && configLoaded) { Text("Dostawcy i klucze") }
                    }
                    if (busy) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        CircularProgressIndicator(Modifier.size(21.dp), strokeWidth = 2.dp)
                        Text("Pobieram wyniki…")
                        TextButton(onClick = { loading?.cancel() }) { Text("Przerwij") }
                    }
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    outcome?.let { result ->
                        HorizontalDivider()
                        Text("Wyniki · ${result.provider.title}", style = MaterialTheme.typography.titleMedium)
                        Text(buildString {
                            append("Zapytanie: ").append(resultQuery)
                            if (resultSite.isNotBlank()) append("  ·  Domena: ").append(resultSite)
                            if (resultRecency != WebSearchRecency.ANY) append("  ·  ").append(resultRecency.title)
                        }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        result.warning?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                        if (result.hits.isEmpty()) Text("Brak wyników dla tego zapytania.")
                        if (result.hits.isNotEmpty())
                            Text("Opisy pochodzą z wyszukiwarki. Aurora nie otworzyła stron ani nie sprawdziła treści.",
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (result.hits.size >= 2) {
                            Text("Zaznacz 2 lub 3 wyniki. Porównanie sprawdza strony dopiero w następnym ekranie.",
                                style = MaterialTheme.typography.bodySmall)
                            OutlinedButton(onClick = {
                                val addresses = result.hits.filter { it.url in selectedForCompare }.map { it.url }
                                if (addresses.size in 2..3) onReadUrl(addresses.joinToString("\n"))
                            }, enabled = selectedForCompare.size in 2..3) {
                                Text("Porównaj wybrane (${selectedForCompare.size}/3)")
                            }
                        }
                        result.hits.forEach { hit ->
                            val marked = hit.url in selectedForCompare
                            WebSearchResultCard(hit, result.provider, onRead = { onReadUrl(hit.url) }, onOpen = { openBrowser(hit.url) },
                                selected = marked, canSelect = marked || selectedForCompare.size < 3,
                                onSelect = if (result.hits.size < 2) null else ({
                                    selectedForCompare = if (marked) selectedForCompare - hit.url else
                                        if (selectedForCompare.size < 3) selectedForCompare + hit.url else selectedForCompare
                                })
                            )
                        }
                    }
                    HorizontalDivider()
                    Text("Alternatywa: otwórz zwykłe wyszukiwanie w Google. To wyśle bieżącą frazę do Google w przeglądarce, a nie do Aurory.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton(onClick = ::broadBrowser, enabled = !busy && query.isNotBlank()) {
                        Text("Szukaj w Google w przeglądarce")
                    }
                    OutlinedButton(onClick = {
                        runCatching { WebSearchLogic.duckBrowserUrl(query,site) }
                            .onSuccess(::openBrowser).onFailure { error=it.message }
                    }, enabled=!busy && query.isNotBlank()) { Text("DuckDuckGo w przeglądarce") }
                    Spacer(Modifier.height(6.dp))
                }
            }
        }
    }

    if (settings) WebSearchSettingsPanel(service,config,provider,onChanged = {
        val old = config.default
        config = it
        if (old != it.default) { provider=it.default; outcome=null; selectedForCompare=emptySet() }
        onSettingsChanged()
    }, onDismiss = { settings = false })
}

@Composable
private fun WebSearchResultCard(
    hit: WebSearchHit,
    provider: WebSearchProvider,
    onRead: () -> Unit,
    onOpen: () -> Unit,
    selected: Boolean,
    canSelect: Boolean,
    onSelect: (() -> Unit)?,
) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(hit.title, style = MaterialTheme.typography.titleSmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Text(hit.host + (hit.date?.let { if (provider == WebSearchProvider.WIKIPEDIA) " · edycja $it" else " · data w indeksie: $it" }.orEmpty()),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            if (hit.excerpt.isNotBlank()) Text(hit.excerpt, style = MaterialTheme.typography.bodySmall)
            if (onSelect != null) FilterChip(selected = selected, enabled = canSelect, onClick = onSelect,
                label = { Text(if (selected) "Wybrany do porównania" else "Do porównania") })
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                TextButton(onClick = onRead) { Text("Odczytaj w Aurorze") }
                TextButton(onClick = onOpen) { Text("Otwórz w przeglądarce") }
            }
        }
    }
}

@Composable
private fun WebSearchSettingsPanel(
    service: WebSearch,
    config: WebSearchConfig,
    initialProvider: WebSearchProvider,
    onChanged: (WebSearchConfig) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    // Never use rememberSaveable for the credential. The stored key cannot be shown.
    var selected by remember { mutableStateOf(initialProvider) }
    var choose by remember { mutableStateOf(false) }
    var secret by remember { mutableStateOf("") }
    var endpoint by remember { mutableStateOf(config.searEndpoint.orEmpty()) }
    var saving by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    fun action(ok: String, work: suspend () -> Unit) {
        if (saving) return
        error = null
        notice = null
        saving = true
        scope.launch {
            try {
                work()
                onChanged(service.configuration())
                notice = ok
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = "Nie udało się zapisać ustawienia. Sprawdź format wpisanych danych i spróbuj ponownie." }
            finally { saving = false }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text("Dostawcy wyszukiwania") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text("Domyślna w Trybie zadania: " + config.default.title, style=MaterialTheme.typography.titleSmall)
                Box {
                    OutlinedButton(enabled = !saving,onClick = { choose=true }) { Text(selected.title + " ▾") }
                    DropdownMenu(expanded=choose,onDismissRequest={ choose=false }) {
                        WebSearchProvider.entries.forEach { p -> DropdownMenuItem(text={ Text(p.title) },onClick={
                            selected=p; secret=""; error=null; notice=null; choose=false
                        }) }
                    }
                }
                if (config.ready(selected)) {
                    TextButton(onClick={
                        val p=selected
                        action("Ustawiono: " + p.title) { service.setDefault(p) }
                    }, enabled=!saving) { Text("Ustaw jako domyślną") }
                }
                if (selected.needsKey) {
                    Text(if (config.ready(selected)) "Klucz zapisany i zaszyfrowany na telefonie."
                        else "Wklej własny klucz API. Zapisanie nie wysyła zapytania.",
                        style=MaterialTheme.typography.bodySmall)
                    OutlinedTextField(secret, { secret=it.take(256) }, Modifier.fillMaxWidth(),
                        label={ Text("Klucz API · " + selected.title) },singleLine=true,enabled=!saving,
                        visualTransformation=PasswordVisualTransformation(),
                        keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password))
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        TextButton(onClick={
                            val value=secret.trim()
                            val p=selected
                            if(value.length !in 8..256 || value.any { it !in '!'..'~' }) error="Podaj pełny klucz bez spacji."
                            else action("Klucz zapisany lokalnie.") { service.saveKey(p,value); secret="" }
                        },enabled=!saving && secret.isNotBlank()) { Text("Zapisz klucz") }
                        TextButton(onClick={
                            val p=selected
                            action("Usunięto klucz z telefonu, nie z konta dostawcy.") { service.forgetKey(p); secret="" }
                        },enabled=!saving && config.ready(selected)) { Text("Usuń klucz") }
                    }
                }
                HorizontalDivider()
                Text("Moja instancja SearXNG", style = MaterialTheme.typography.titleSmall)
                Text("Publiczny adres HTTPS instancji z formatem JSON na /search. Dla DuckDuckGo włącz też silnik duckduckgo.",
                    style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(endpoint, { endpoint = it.take(400) }, Modifier.fillMaxWidth(),
                    label = { Text("Adres HTTPS lub adres /search") },
                    singleLine = true, enabled = !saving, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    TextButton(onClick = {
                        val target = try { WebSearchLogic.searEndpoint(endpoint) }
                        catch (_: Exception) { error = "Podaj publiczny adres HTTPS instancji lub jej zwykłą ścieżkę /search."; return@TextButton }
                        action("Zapisano adres instancji. Aurora nie wysłała żądania.") { service.saveSearEndpoint(target); endpoint = target }
                    }, enabled = !saving && endpoint.isNotBlank()) { Text("Zapisz adres") }
                    TextButton(onClick = {
                        action("Usunięto adres instancji z Aurory.") { service.forgetSearEndpoint(); endpoint = "" }
                    }, enabled = !saving && config.searEndpoint != null) { Text("Usuń adres") }
                }
                if (saving) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                notice?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss, enabled = !saving) { Text("Gotowe") } },
    )
}

@Composable
internal fun SearchProviderSettings(onChanged:()->Unit,onClose:()->Unit) {
    val context=LocalContext.current
    val service=remember(context) { WebSearch(context) }
    var config by remember { mutableStateOf<WebSearchConfig?>(null) }
    LaunchedEffect(service) { config=service.configuration() }
    val snapshot=config
    if(snapshot != null) WebSearchSettingsPanel(service,snapshot,snapshot.default,
        onChanged={ config=it;onChanged() },onDismiss=onClose)
    else AlertDialog(onDismissRequest=onClose,title={ Text("Dostawcy wyszukiwania") },
        text={ Text("Wczytuję ustawienia…") },confirmButton={ TextButton(onClick=onClose) { Text("Wstecz") } })
}
