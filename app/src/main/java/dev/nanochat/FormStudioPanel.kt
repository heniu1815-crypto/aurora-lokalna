package dev.nanochat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private enum class StudioView { HOME, TEMPLATE, DRAFT }
private enum class StudioQuestion { DELETE_TEMPLATE, DELETE_DRAFT, DISCARD_TEMPLATE }
private fun cleanInput(raw: String, max: Int, multiline: Boolean = false): String =
    FormStudioLogic.sanitizeTyping(FormStudioLogic.sanitizeTyping(raw)
        .let { if (multiline) it else it.replace('\n', ' ').replace('\t', ' ') }.take(max))

@Composable
fun FormStudioPanel(workspace: Workspace?, onFileSaved: (String) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val space = remember(context, workspace?.root) { workspace ?: Workspace(File(context.filesDir, "workspace")) }
    val store = remember(space.root) { FormStudioStore(space) }
    val scope = rememberCoroutineScope()
    var state by remember(store) { mutableStateOf<FormStudioState?>(null) }
    var view by remember(store) { mutableStateOf(StudioView.HOME) }
    var editing by remember(store) { mutableStateOf<FormTemplate?>(null) }
    var originalTemplate by remember(store) { mutableStateOf<FormTemplate?>(null) }
    var draft by remember(store) { mutableStateOf<FormDraft?>(null) }
    var lastSaved by remember(store) { mutableStateOf<FormDraft?>(null) }
    var status by remember(store) { mutableStateOf("") }
    var busy by remember(store) { mutableStateOf(false) }
    var question by remember(store) { mutableStateOf<StudioQuestion?>(null) }
    var preview by remember(store) { mutableStateOf(false) }

    fun runAction(
        work: suspend () -> FormStudioState,
        success: () -> Unit = {}
    ) {
        if (busy) return
        busy = true
        status = ""
        scope.launch {
            try {
                state = withContext(Dispatchers.IO) { work() }
                success()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { status = e.message ?: "Nie udało się wykonać operacji." }
            finally { busy = false }
        }
    }

    fun persistDraft(working: FormDraft, after: () -> Unit = {}) {
        val updated = working.copy(touchedAt = System.currentTimeMillis())
        runAction(work = { store.saveDraft(updated) }, success = {
            lastSaved = updated
            draft = updated
            after()
        })
    }

    fun openDraft(working: FormDraft) {
        draft = working
        lastSaved = working
        preview = false
        status = ""
        view = StudioView.DRAFT
    }

    fun leave() {
        if (busy) return
        when (view) {
            StudioView.HOME -> onDismiss()
            StudioView.TEMPLATE -> {
                if (editing != originalTemplate) question = StudioQuestion.DISCARD_TEMPLATE
                else { editing = null; view = StudioView.HOME; status = "" }
            }
            StudioView.DRAFT -> {
                val current = draft ?: return
                fun finish() { draft = null; lastSaved = null; status = ""; view = StudioView.HOME }
                if (current != lastSaved) persistDraft(current, ::finish) else finish()
            }
        }
    }

    LaunchedEffect(store) {
        try {
            state = withContext(Dispatchers.IO) { store.load() }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { status = "Nie można odczytać danych studia w tym projekcie. Nie nadpisano pliku." }
    }

    LaunchedEffect(store, draft, busy, lastSaved) {
        val editing = draft ?: return@LaunchedEffect
        if (busy || editing == lastSaved || FormStudioLogic.draftShapeError(editing) != null) return@LaunchedEffect
        val prior = lastSaved
        val pending = editing.copy(touchedAt = System.currentTimeMillis())
        try {
            val current = withContext(Dispatchers.IO) { store.autosaveDraft(pending, prior) }
            // New keystrokes cancel this effect; do not overwrite newer on-screen edits.
            state = current
            val persisted = current.drafts.firstOrNull { it.id == pending.id }
            if (persisted == pending) {
                lastSaved = pending
                draft = pending
            } else if (persisted != null) {
                lastSaved = persisted
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { status = e.message ?: "Nie udało się automatycznie zapisać szkicu." }
    }

    Dialog(onDismissRequest = ::leave) {
        Surface(shape = MaterialTheme.shapes.extraLarge) {
            LazyColumn(
                Modifier.fillMaxWidth().fillMaxHeight(.90f),
                contentPadding = PaddingValues(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item {
                    Text("Studio formularzy", style = MaterialTheme.typography.titleLarge)
                    if (view == StudioView.HOME) Text(
                        "Szablony i szkice są zapisywane lokalnie w bieżącym projekcie.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.bodySmall)
                    if (view == StudioView.DRAFT && draft != lastSaved && status.isBlank())
                        Text("Zapisuję ostatnie zmiany lokalnie…", style = MaterialTheme.typography.bodySmall)
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                when (view) {
                    StudioView.HOME -> studioHome(state, busy,
                        onNew = {
                            val ref = FormTemplate(formId(), "", "", listOf(FormField(formId(), "", FormFieldType.TEXT, true)))
                            originalTemplate = ref; editing = ref; status = ""; view = StudioView.TEMPLATE
                        },
                        onTemplate = { ref -> originalTemplate = ref; editing = ref; status = ""; view = StudioView.TEMPLATE },
                        onStart = { ref ->
                            val now = System.currentTimeMillis()
                            val generated = FormDraft(formId(), ref.title, ref, emptyMap(), now)
                            runAction(work = { store.saveDraft(generated) }, success = { openDraft(generated) })
                        },
                        onDraft = ::openDraft
                    )
                    StudioView.TEMPLATE -> editing?.let { form ->
                        studioTemplate(form, busy, onChange = { editing = it }, onSave = {
                            val trimmed = form.copy(title = form.title.trim(), subtitle = form.subtitle.trim(),
                                fields = form.fields.map { it.copy(label = it.label.trim()) })
                            runAction(work = { store.saveTemplate(trimmed) }, success = {
                                status = "Zapisano szablon. Wcześniejsze szkice zachowują poprzedni układ."
                                view = StudioView.HOME; editing = null
                            })
                        }, onDelete = if (state?.templates?.any { it.id == form.id } == true) {
                            { question = StudioQuestion.DELETE_TEMPLATE }
                        } else null)
                    }
                    StudioView.DRAFT -> draft?.let { working ->
                        studioDraft(working, busy, isPreview = preview, setPreview = { preview = it }, onChange = { draft = it },
                            onSave = { persistDraft(working) { status = "Szkic zapisany." } },
                            onExport = { format ->
                                if (busy) return@studioDraft
                                val saved = working.copy(touchedAt = System.currentTimeMillis())
                                var artifact: String? = null
                                runAction(work = {
                                    val newState = store.saveDraft(saved)
                                    artifact = FormStudioExport.export(space, saved, format)
                                    newState
                                }, success = {
                                    draft = saved; lastSaved = saved
                                    artifact?.let { filename -> status = "Zapisano $filename"; onFileSaved(filename) }
                                })
                            },
                            onDelete = { question = StudioQuestion.DELETE_DRAFT })
                    }
                }
                item {
                    TextButton(onClick = ::leave, enabled = !busy) {
                        Text(if (view == StudioView.HOME) "Zamknij" else "Wróć do studia")
                    }
                }
            }
        }
    }

    question?.let { confirmation ->
        AlertDialog(onDismissRequest = { question = null },
            title = { Text(when (confirmation) {
                StudioQuestion.DELETE_TEMPLATE -> "Usunąć szablon?"
                StudioQuestion.DELETE_DRAFT -> "Usunąć szkic?"
                StudioQuestion.DISCARD_TEMPLATE -> "Odrzucić niezapisane zmiany?"
            }) },
            text = { Text(when (confirmation) {
                StudioQuestion.DELETE_TEMPLATE -> "Zapisane wcześniej szkice i wyeksportowane pliki zostaną."
                StudioQuestion.DELETE_DRAFT -> "Zmiany w szkicu zostaną usunięte. Wyeksportowane pliki zostaną."
                StudioQuestion.DISCARD_TEMPLATE -> "Zapisanie szablonu nie zmienia wcześniejszych szkiców."
            }) },
            confirmButton = { TextButton(onClick = {
                question = null
                when (confirmation) {
                    StudioQuestion.DELETE_TEMPLATE -> editing?.let { form ->
                        runAction(work = { store.deleteTemplate(form.id) }, success = {
                            editing = null; view = StudioView.HOME; status = "Usunięto szablon."
                        })
                    }
                    StudioQuestion.DELETE_DRAFT -> draft?.let { working ->
                        runAction(work = { store.deleteDraft(working.id) }, success = {
                            draft = null; lastSaved = null; view = StudioView.HOME; status = "Usunięto szkic."
                        })
                    }
                    StudioQuestion.DISCARD_TEMPLATE -> { editing = null; view = StudioView.HOME; status = "" }
                }
            }) { Text("Potwierdź") } },
            dismissButton = { TextButton(onClick = { question = null }) { Text("Anuluj") } }
        )
    }
}

private fun LazyListScope.studioHome(
    state: FormStudioState?, busy: Boolean, onNew: () -> Unit, onTemplate: (FormTemplate) -> Unit,
    onStart: (FormTemplate) -> Unit, onDraft: (FormDraft) -> Unit
) {
    if (state == null) return
    item {
        HorizontalDivider()
        Text("Szablony", style = MaterialTheme.typography.titleMedium)
        Button(onClick = onNew, enabled = !busy && state.templates.size < FORM_MAX_TEMPLATES) { Text("Nowy szablon") }
        if (state.templates.isEmpty()) Text("Brak szablonów.")
    }
    itemsIndexed(state.templates, key = { _, template -> "template:${template.id}" }) { _, template ->
        ElevatedCard {
            Column(Modifier.fillMaxWidth().padding(12.dp)) {
                Text(template.title, style = MaterialTheme.typography.titleMedium)
                if (template.subtitle.isNotBlank()) Text(template.subtitle, style = MaterialTheme.typography.bodySmall)
                Row {
                    TextButton(onClick = { onStart(template) }, enabled = !busy && state.drafts.size < FORM_MAX_DRAFTS) { Text("Wypełnij") }
                    TextButton(onClick = { onTemplate(template) }, enabled = !busy) { Text("Edytuj szablon") }
                }
            }
        }
    }
    item {
        HorizontalDivider()
        Text("Szkice", style = MaterialTheme.typography.titleMedium)
        if (state.drafts.isEmpty()) Text("Brak szkiców.")
        if (state.drafts.size >= FORM_MAX_DRAFTS) Text("Osiągnięto limit szkiców w projekcie. Usuń niepotrzebny szkic.")
    }
    itemsIndexed(state.drafts.sortedByDescending { it.touchedAt }, key = { _, saved -> "draft:${saved.id}" }) { _, saved ->
        OutlinedCard(onClick = { onDraft(saved) }, enabled = !busy) {
            Column(Modifier.fillMaxWidth().padding(12.dp)) {
                Text(saved.name, style = MaterialTheme.typography.titleMedium)
                val missing = FormStudioLogic.incomplete(saved).size
                Text(saved.form.title + if (missing > 0) " · do poprawy: $missing" else " · gotowy do eksportu",
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

private fun LazyListScope.studioTemplate(
    form: FormTemplate, busy: Boolean, onChange: (FormTemplate) -> Unit, onSave: () -> Unit, onDelete: (() -> Unit)?
) {
    item {
        Text("Edytuj szablon", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(form.title, { onChange(form.copy(title = cleanInput(it, 100))) }, label = { Text("Tytuł dokumentu") },
            modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !busy)
        OutlinedTextField(form.subtitle, { onChange(form.copy(subtitle = cleanInput(it, 240, true))) }, label = { Text("Opis (opcjonalny)") },
            modifier = Modifier.fillMaxWidth(), maxLines = 4, enabled = !busy)
    }
    itemsIndexed(form.fields, key = { _, f -> f.id }) { index, field ->
        fun update(next: FormField) = onChange(form.copy(fields = form.fields.map { if (it.id == field.id) next else it }))
        fun move(to: Int) = onChange(form.copy(fields = form.fields.toMutableList().apply { add(to, removeAt(index)) }))
        OutlinedCard {
            Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Pole ${index + 1}", style = MaterialTheme.typography.labelLarge)
                OutlinedTextField(field.label, { update(field.copy(label = cleanInput(it, 80))) }, label = { Text("Etykieta pola") },
                    modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !busy)
                FormTypeSelector(field.type, !busy) { update(field.copy(type = it)) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(field.required, onCheckedChange = { update(field.copy(required = it)) }, enabled = !busy)
                    Text("Wymagane")
                }
                Row {
                    TextButton(onClick = { move(index - 1) }, enabled = !busy && index > 0) { Text("Wyżej") }
                    TextButton(onClick = { move(index + 1) }, enabled = !busy && index < form.fields.lastIndex) { Text("Niżej") }
                    TextButton(onClick = { onChange(form.copy(fields = form.fields.filterNot { it.id == field.id })) }, enabled = !busy) { Text("Usuń pole") }
                }
            }
        }
    }
    item {
        TextButton(onClick = {
            onChange(form.copy(fields = form.fields + FormField(formId(), "", FormFieldType.TEXT, true)))
        }, enabled = !busy && form.fields.size < FORM_MAX_FIELDS) { Text("＋ Dodaj pole") }
        val invalid = FormStudioLogic.templateError(form)
        invalid?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        Button(onClick = onSave, enabled = !busy && invalid == null) { Text("Zapisz szablon") }
        if (onDelete != null) TextButton(onClick = onDelete, enabled = !busy) { Text("Usuń szablon") }
    }
}

@Composable
private fun FormTypeSelector(selected: FormFieldType, enabled: Boolean, onSelect: (FormFieldType) -> Unit) {
    var visible by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { visible = true }, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text(selected.label + " ▾") }
        DropdownMenu(expanded = visible, onDismissRequest = { visible = false }) {
            FormFieldType.entries.forEach { type ->
                DropdownMenuItem(text = { Text(type.label) }, onClick = { visible = false; onSelect(type) })
            }
        }
    }
}

private fun LazyListScope.studioDraft(
    working: FormDraft, busy: Boolean, isPreview: Boolean, setPreview: (Boolean) -> Unit, onChange: (FormDraft) -> Unit,
    onSave: () -> Unit, onExport: (ExportFormat) -> Unit, onDelete: () -> Unit
) {
    val invalid = FormStudioLogic.incomplete(working)
    val canPersist = FormStudioLogic.draftShapeError(working) == null
    val canExport = canPersist && invalid.isEmpty() && !busy
    item {
        Text(working.form.title, style = MaterialTheme.typography.titleMedium)
        if (working.form.subtitle.isNotBlank()) Text(working.form.subtitle, style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(working.name, { onChange(working.copy(name = cleanInput(it, 100))) }, label = { Text("Nazwa szkicu i pliku") },
            modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !busy, isError = working.name.isBlank())
        if (!canPersist) Text("Uzupełnij nazwę szkicu, aby dało się go zapisać.", style = MaterialTheme.typography.bodySmall)
    }
    itemsIndexed(working.form.fields, key = { _, field -> field.id }) { _, field ->
        val raw = working.values[field.id].orEmpty()
        val error = FormStudioLogic.fieldError(field, raw)
        val label = field.label + if (field.required) " *" else ""
        fun setValue(s: String) = onChange(working.copy(values = if (s.isEmpty()) working.values - field.id else working.values + (field.id to s)))
        if (field.type == FormFieldType.BOOLEAN) {
            Text(label, style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf("Tak", "Nie", "").forEach { value ->
                    FilterChip(selected = raw == value, onClick = { setValue(value) }, enabled = !busy,
                        label = { Text(value.ifBlank { "Brak" }) })
                }
            }
            error?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        } else {
            val multiline = field.type == FormFieldType.MULTILINE
            val note = error ?: field.type.hint
            OutlinedTextField(raw, { setValue(cleanInput(it, field.type.max, multiline)) }, label = { Text(label) },
                modifier = Modifier.fillMaxWidth(), singleLine = !multiline, minLines = if (multiline) 3 else 1,
                maxLines = if (multiline) 7 else 1, isError = error != null,
                supportingText = note?.let { { Text(it) } },
                // A regular keyboard lets every user type comma, minus and dots.
                keyboardOptions = KeyboardOptions(keyboardType = if (field.type == FormFieldType.NUMBER) KeyboardType.Decimal else KeyboardType.Text),
                enabled = !busy)
        }
    }
    item {
        HorizontalDivider()
        TextButton(onClick = onSave, enabled = !busy && canPersist) { Text("Zapisz szkic") }
        if (invalid.isNotEmpty()) Text("Uzupełnij lub popraw ${invalid.size} pól: " +
            invalid.joinToString(", ") { it.first }, style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(onClick = { setPreview(!isPreview) }, enabled = canExport) { Text(if (isPreview) "Ukryj podgląd" else "Podgląd") }
            TextButton(onClick = { onExport(ExportFormat.PDF) }, enabled = canExport) { Text("PDF") }
            TextButton(onClick = { onExport(ExportFormat.DOCX) }, enabled = canExport) { Text("Word") }
        }
        TextButton(onClick = onDelete, enabled = !busy) { Text("Usuń szkic") }
    }
    if (isPreview && invalid.isEmpty() && canPersist) item {
        OutlinedCard {
            SelectionContainer {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(working.form.title, style = MaterialTheme.typography.headlineSmall)
                    if (working.form.subtitle.isNotBlank()) Text(working.form.subtitle, style = MaterialTheme.typography.bodySmall)
                    FormStudioLogic.displayFields(working).forEach { (label, value) ->
                        Text(label, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                        Text(value, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}
