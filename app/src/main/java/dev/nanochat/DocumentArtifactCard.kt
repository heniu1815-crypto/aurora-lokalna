package dev.nanochat

import android.content.ClipData
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Actions operate on a recorded project artifact, not on model-written paths or raw URIs. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DocumentArtifactCard(ui: ChatUi, name: String) {
    val context = LocalContext.current
    val workspace = ui.currentWorkspace
    val file = ui.files.firstOrNull { it.name == name }
    val extension = name.substringAfterLast('.').lowercase()
    val format = ExportFormat.fromName(extension)
    val label = when (format) {
        ExportFormat.PDF -> "PDF"
        ExportFormat.DOCX -> "Dokument Word"
        ExportFormat.XLSX -> "Arkusz Excel"
        ExportFormat.CSV -> "Tabela CSV"
        ExportFormat.HTML -> "Artefakt HTML"
        ExportFormat.MD -> "Markdown"
        ExportFormat.TXT -> "Dokument tekstowy"
        null -> if (extension == "png") "Obraz PNG" else "Plik projektu"
    }
    val mime = format?.mime ?: if (extension == "png") "image/png" else "application/octet-stream"
    var more by remember(ui.projectId, name) { mutableStateOf(false) }
    var requested by rememberSaveable(ui.projectId, name) { mutableStateOf<String?>(null) }
    var pdfPreview by rememberSaveable(ui.projectId, name) { mutableStateOf(false) }
    var textPreview by rememberSaveable(ui.projectId, name) { mutableStateOf(false) }
    var error by remember(ui.projectId, name) { mutableStateOf<String?>(null) }
    var exportProject by rememberSaveable(name) { mutableStateOf<String?>(null) }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(mime)) { target ->
        if (target != null && exportProject == ui.projectId) ui.exportFile(name, target)
        else if (target != null) error = "Projekt zmienił się. Otwórz właściwy projekt i ponów zapis."
        exportProject = null
    }
    val canAct = file != null && !ui.busy
    Surface(color = MaterialTheme.colorScheme.surface, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp)) {
            Text(name, style = MaterialTheme.typography.titleSmall)
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (file == null) Text("Tego pliku nie ma już w bieżącym projekcie.", style = MaterialTheme.typography.bodySmall)
            else Row(horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                FilledTonalButton(onClick = {
                    error = null
                    when (format) {
                        ExportFormat.PDF -> if (workspace != null) pdfPreview = true else error = "Nie można otworzyć projektu."
                        ExportFormat.HTML -> ui.previewArtifact(name)
                        ExportFormat.MD, ExportFormat.TXT, ExportFormat.CSV ->
                            if (workspace != null) textPreview = true else error = "Nie można otworzyć projektu."
                        else -> requested = "open"
                    }
                }, enabled = canAct, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Otwórz")
                }
                Box {
                    IconButton(onClick = { more = true }, enabled = canAct, modifier = Modifier.size(48.dp)) {
                        Box(Modifier.semantics {
                            contentDescription = "Więcej działań pliku $name"
                        }) { dev.nanochat.ui.MoreDots() }
                    }
                    DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                        DropdownMenuItem(text = { Text("Zapisz kopię") }, onClick = {
                            more = false
                            error = null
                            exportProject = ui.projectId
                            try { exporter.launch(name) } catch (_: Exception) {
                                exportProject = null
                                error = "Nie można otworzyć wyboru miejsca zapisu."
                            }
                        })
                        DropdownMenuItem(text = { Text("Udostępnij") }, onClick = {
                            more = false; error = null; requested = "share"
                        })
                    }
                }
            }
            error?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        }
    }
    if (pdfPreview && workspace != null && file != null) WorkspacePdfPreview(workspace, name) { pdfPreview = false }
    if (textPreview && workspace != null && file != null) WorkspaceTextPreview(workspace, name) { textPreview = false }
    requested?.let { action ->
        val open = action == "open"
        AlertDialog(
            onDismissRequest = { requested = null },
            title = { Text(if (open) "Otworzyć w innej aplikacji?" else "Udostępnić plik?") },
            text = { Text(if (open) "Wybrana aplikacja dostanie dostęp do pliku $name."
                else "Wybrany odbiorca albo aplikacja otrzyma dostęp do pliku $name.") },
            confirmButton = {
                TextButton(enabled = canAct, onClick = {
                    requested = null
                    val uri = ui.shareFile(name)
                    if (uri == null) error = "Nie można udostępnić tego pliku z projektu."
                    else try {
                        val intent = if (open) Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
                        else Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
                        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        intent.clipData = ClipData.newRawUri(name, uri)
                        context.startActivity(if (open) intent else Intent.createChooser(intent, "Udostępnij plik"))
                    } catch (_: Exception) { error = "Brak aplikacji do tej operacji. Możesz zapisać kopię." }
                }) { Text(if (open) "Otwórz" else "Wybierz odbiorcę") }
            },
            dismissButton = { TextButton(onClick = { requested = null }) { Text("Anuluj") } },
        )
    }
}
