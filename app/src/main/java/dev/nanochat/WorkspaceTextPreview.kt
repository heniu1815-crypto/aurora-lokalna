package dev.nanochat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun WorkspaceTextPreview(workspace: Workspace, name: String, onClose: () -> Unit) {
    val result by produceState<Result<String>?>(null, workspace.root, name) {
        value = withContext(Dispatchers.IO) { runCatching { workspace.read(name) } }
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().safeDrawingPadding().semantics { paneTitle = "Podgląd raportu" }) {
            Column {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(name, Modifier.weight(1f).padding(vertical = 12.dp).semantics { heading() },
                        style = MaterialTheme.typography.titleMedium, maxLines = 2)
                    TextButton(onClick = onClose, modifier = Modifier.heightIn(min = 48.dp)) { Text("Zamknij") }
                }
                HorizontalDivider()
                val data = result
                val raw = data?.getOrNull()
                when {
                    data == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                    raw == null -> Text("Nie udało się odczytać tego pliku w projekcie.",
                        Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
                    else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
                        val preview = remember(raw, name) {
                            val normalized = raw.replace("\r\n", "\n").replace('\r', '\n').trimEnd('\n')
                            val excerpt = normalized.take(30_000).lineSequence().take(750).joinToString("\n")
                            val trimmed = excerpt.length < normalized.length
                            val text = if (name.endsWith(".md", true)) markdownLite(excerpt) else AnnotatedString(excerpt)
                            text to trimmed
                        }
                        if (preview.second) Text("Długi dokument. Podgląd skrócony. Zapisz kopię, aby odczytać całość.",
                            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.tertiary)
                        SelectionContainer { Text(preview.first, style = MaterialTheme.typography.bodyMedium) }
                    }
                }
            }
        }
    }
}
