package dev.nanochat

import android.util.AtomicFile
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.net.URI
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal class WebFeedStore(workspace: Workspace) {
    private val dir = File(workspace.root.parentFile, "web_feeds")
    private val file = AtomicFile(File(dir, "subscriptions.json"))

    fun load(): List<WebFeedSubscription> = synchronized(lock) {
        try {
            file.openRead().use {
                val out = ByteArrayOutputStream()
                val chunk = ByteArray(8192)
                while (true) {
                    val count = it.read(chunk)
                    if (count < 0) break
                    require(out.size() + count <= WEB_FEED_CACHE_MAX) { "Pamięć kanałów przekracza limit rozmiaru." }
                    out.write(chunk, 0, count)
                }
                WebFeedCodec.decode(out.toByteArray())
            }
        } catch (_: FileNotFoundException) {
            require(!file.baseFile.exists()) { "Nie udało się odczytać pamięci kanałów." }
            emptyList()
        }
    }

    private fun save(all: List<WebFeedSubscription>): List<WebFeedSubscription> {
        val bytes = WebFeedCodec.encode(all)
        require(dir.isDirectory || dir.mkdirs()) { "Nie udało się utworzyć folderu kanałów." }
        val s = file.startWrite()
        try {
            s.write(bytes)
            file.finishWrite(s)
        } catch (e: Exception) { file.failWrite(s); throw e }
        return all
    }

    /** Save only, never contacts a network, including for URL validation. */
    fun add(raw: String): Pair<String, List<WebFeedSubscription>> = synchronized(lock) {
        val url = WebFeedUrls.subscription(raw.trim()) ?: error("Podaj publiczny adres kanału RSS/Atom zaczynający się od https://.")
        PublicWeb.safeUri(url)
        val current = load()
        current.firstOrNull { it.url == url }?.let { return@synchronized it.id to current }
        val sub = WebFeedCodec.new(url)
        sub.id to save(current + sub)
    }

    fun editRead(id: String, link: String, read: Boolean): List<WebFeedSubscription> = synchronized(lock) {
        val current = load()
        if (current.none { it.id == id && it.entries.any { a -> a.url == link && a.read != read } }) return@synchronized current
        save(current.map { feed ->
            if (feed.id == id) feed.copy(entries = feed.entries.map { if (it.url == link) it.copy(read = read) else it }) else feed
        })
    }

    fun readAll(id: String): List<WebFeedSubscription> = synchronized(lock) {
        val current = load()
        save(current.map { feed ->
            if (feed.id == id) feed.copy(entries = feed.entries.map { it.copy(read = true) }) else feed
        })
    }

    fun remove(id: String): List<WebFeedSubscription> = synchronized(lock) { save(load().filter { it.id != id }) }

    suspend fun refresh(id: String): List<WebFeedSubscription> {
        val sub = withContext(Dispatchers.IO) { load().firstOrNull { it.id == id } } ?: return load()
        val remote = PublicWeb.get(sub.url, accept = "application/atom+xml, application/rss+xml, application/xml, text/xml;q=0.9, */*;q=0.1",
            maxBytes = WEB_FEED_SOURCE_MAX)
        val parsed = withContext(Dispatchers.Default) { WebFeedParser.parse(remote.bytes, remote.url) }
        return withContext(Dispatchers.IO) {
            synchronized(lock) {
                val current = load()
                if (current.none { it.id == id && it.url == sub.url }) return@synchronized current
                save(current.map {
                    if (it.id == id && it.url == sub.url) WebFeedHistory.merge(it, parsed, System.currentTimeMillis()) else it
                })
            }
        }
    }

    companion object { private val lock = Any() }
}

private data class FeedChange(
    val rows: List<WebFeedSubscription>, val selected: String? = null, val open: String? = null, val note: String = ""
)
private const val WEB_FEED_ALL = "__feed_all__"
private val feedDisplayTime = DateTimeFormatter.ofPattern("dd.MM.uuuu HH:mm", java.util.Locale.forLanguageTag("pl-PL"))
private fun feedTime(date: Long): String = runCatching { feedDisplayTime.format(Instant.ofEpochMilli(date).atZone(ZoneId.systemDefault())) }
    .getOrDefault("nieznana data")

/** The sole network initiating control here is the explicit refresh of one selected feed. */
@Composable
fun WebFeedPanel(workspace: Workspace?, onReadUrl: (String) -> Unit, onDismiss: () -> Unit, initialUrl: String = "") {
    val context = LocalContext.current
    val space = remember(context, workspace?.root) { workspace ?: Workspace(File(context.filesDir, "workspace")) }
    val store = remember(space.root) { WebFeedStore(space) }
    val scope = rememberCoroutineScope()
    var subscriptions by remember(store) { mutableStateOf<List<WebFeedSubscription>?>(null) }
    var selected by rememberSaveable(store) { mutableStateOf(WEB_FEED_ALL) }
    var unreadOnly by rememberSaveable(store) { mutableStateOf(false) }
    var addUrl by remember(store, initialUrl) { mutableStateOf(initialUrl.take(2048)) }
    var busy by remember(store) { mutableStateOf(false) }
    var refreshBusy by remember(store) { mutableStateOf(false) }
    var message by remember(store) { mutableStateOf("") }
    var delete by remember(store) { mutableStateOf<WebFeedSubscription?>(null) }

    fun mutate(task: suspend () -> FeedChange) {
        if (busy) return
        busy = true
        message = ""
        scope.launch {
            try {
                val result = task()
                subscriptions = result.rows
                result.selected?.let { selected = it }
                message = result.note
                result.open?.let(onReadUrl)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                message = e.message?.take(240) ?: "Operacja nie powiodła się."
                if (refreshBusy) message += " Zachowano dotychczasowe artykuły."
            } finally { busy = false; refreshBusy = false }
        }
    }

    LaunchedEffect(store) {
        try {
            subscriptions = withContext(Dispatchers.IO) { store.load() }
            if (subscriptions.orEmpty().none { it.id == selected }) selected = WEB_FEED_ALL
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { message = "Nie można odczytać lokalnych kanałów. Dane nie zostały nadpisane." }
    }

    val list = subscriptions.orEmpty()
    val current = list.firstOrNull { it.id == selected }
    val actualShown = (current?.let { listOf(it) } ?: list).flatMap { feed -> feed.entries.map { e -> feed to e } }
        .filter { (_, e) -> !unreadOnly || !e.read }
        .sortedByDescending { (_, e) -> e.date ?: Long.MIN_VALUE }
    fun dismiss() { if (!busy) onDismiss() }
    Dialog(onDismissRequest = ::dismiss) {
        Surface(shape = MaterialTheme.shapes.extraLarge) {
            LazyColumn(Modifier.fillMaxWidth().fillMaxHeight(.90f), contentPadding = PaddingValues(18.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp)) {
                item {
                    Text("Kanały RSS i Atom", style = MaterialTheme.typography.titleLarge)
                    Text("Dodanie adresu nie pobiera danych. Odświeżasz każdy kanał samodzielnie. Pobrana lista działa również offline.",
                        style = MaterialTheme.typography.bodySmall)
                    if (subscriptions != null) {
                        OutlinedTextField(addUrl, { addUrl = it.take(2048) }, label = { Text("Adres kanału HTTPS") },
                            modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !busy,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                        TextButton(enabled = !busy && addUrl.isNotBlank() && list.size < WEB_FEED_LIMIT, onClick = {
                            val raw = addUrl
                            mutate {
                                val (id, all) = withContext(Dispatchers.IO) { store.add(raw) }
                                addUrl = ""
                                FeedChange(all, selected = id, note = "Kanał zapisano. Wybierz Odśwież kanał, aby pobrać artykuły.")
                            }
                        }) { Text("Dodaj kanał") }
                        if (list.size >= WEB_FEED_LIMIT) Text("Limit: $WEB_FEED_LIMIT kanałów w projekcie.", style = MaterialTheme.typography.bodySmall)
                    }
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (refreshBusy) Text("Pobieranie wybranego kanału…", style = MaterialTheme.typography.bodySmall)
                    if (message.isNotBlank()) Text(message, style = MaterialTheme.typography.bodySmall)
                }
                if (list.isNotEmpty()) item {
                    HorizontalDivider()
                    FeedSelector(list, current, !busy) { selected = it; message = "" }
                    if (current != null) {
                        val host = URI(current.url).host
                        Text(host + (current.fetchedAt?.let { " · odświeżono ${feedTime(it)}" } ?: " · jeszcze nie pobrano"),
                            style = MaterialTheme.typography.bodySmall)
                        Button(enabled = !busy, onClick = {
                            if (!busy) refreshBusy = true
                            mutate {
                                val updated = store.refresh(current.id)
                                val total = updated.firstOrNull { it.id == current.id }?.entries?.size ?: 0
                                FeedChange(updated, note = "Zapisano listę offline. Artykuły w historii: $total.")
                            }
                        }) { Text("Odśwież kanał") }
                        if (current.entries.any { !it.read }) TextButton(enabled = !busy, onClick = {
                            mutate { FeedChange(withContext(Dispatchers.IO) { store.readAll(current.id) }, note = "Oznaczono jako przeczytane.") }
                        }) { Text("Oznacz wszystkie jako przeczytane") }
                        TextButton(enabled = !busy, onClick = { delete = current }) { Text("Usuń kanał") }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = unreadOnly, onCheckedChange = { unreadOnly = it }, enabled = !busy)
                        Text("Tylko nieprzeczytane")
                    }
                    if (actualShown.isEmpty()) Text(if (unreadOnly) "Brak nieprzeczytanych artykułów." else "Brak artykułów zapisanych offline.",
                        style = MaterialTheme.typography.bodySmall)
                }
                items(actualShown, key = { (feed, e) -> "${feed.id}:${e.url}" }) { (feed, entry) ->
                    OutlinedCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.fillMaxWidth().padding(11.dp)) {
                            val date = entry.date?.let(::feedTime).orEmpty().ifBlank { "bez daty" }
                            Text(if (entry.read) entry.title else "● ${entry.title}", style = MaterialTheme.typography.titleSmall)
                            Text("${feed.title} · $date", style = MaterialTheme.typography.labelSmall,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (entry.summary.isNotBlank()) Text(entry.summary, style = MaterialTheme.typography.bodySmall, maxLines = 4,
                                overflow = TextOverflow.Ellipsis)
                            Row {
                                TextButton(enabled = !busy, onClick = {
                                    mutate {
                                        val u = PublicWeb.safeUri(entry.url).toASCIIString()
                                        FeedChange(withContext(Dispatchers.IO) { store.editRead(feed.id, entry.url, true) }, open = u)
                                    }
                                }) { Text("Otwórz artykuł") }
                                TextButton(enabled = !busy, onClick = {
                                    mutate { FeedChange(withContext(Dispatchers.IO) { store.editRead(feed.id, entry.url, !entry.read) }) }
                                }) { Text(if (entry.read) "Nieprzeczytany" else "Przeczytany") }
                            }
                        }
                    }
                }
                item { TextButton(enabled = !busy, onClick = ::dismiss) { Text("Zamknij") } }
            }
        }
    }
    delete?.let { feed ->
        AlertDialog(onDismissRequest = { delete = null }, title = { Text("Usunąć kanał RSS/Atom?") },
            text = { Text("Kanał „${feed.title}” i jego lokalna historia zostaną usunięte z tego projektu.") },
            confirmButton = { TextButton(onClick = {
                delete = null
                mutate { FeedChange(withContext(Dispatchers.IO) { store.remove(feed.id) }, selected = WEB_FEED_ALL, note = "Kanał usunięto.") }
            }) { Text("Usuń") } },
            dismissButton = { TextButton(onClick = { delete = null }) { Text("Anuluj") } })
    }
}

@Composable
private fun FeedSelector(list: List<WebFeedSubscription>, current: WebFeedSubscription?, enabled: Boolean, onSelect: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
            val name = current?.title ?: "Wszystkie kanały"
            Text("$name ▾", overflow = TextOverflow.Ellipsis, maxLines = 1)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text("Wszystkie kanały (${list.sumOf { it.entries.count { e -> !e.read } }})") },
                onClick = { open = false; onSelect(WEB_FEED_ALL) })
            list.forEach { feed ->
                DropdownMenuItem(text = { Text("${feed.title} (${feed.entries.count { !it.read }})", overflow = TextOverflow.Ellipsis, maxLines = 2) },
                    onClick = { open = false; onSelect(feed.id) })
            }
        }
    }
}
