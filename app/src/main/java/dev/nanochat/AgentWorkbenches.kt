package dev.nanochat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private enum class DataOperation(val id: String, val title: String, val description: String) {
    PROFILE("profile", "Profil CSV", "Pokaż wymiary tabeli, puste wartości i podsumowanie liczb."),
    GROUP("group", "Grupowanie", "Podziel wiersze według jednej kolumny i podsumuj wartości z drugiej."),
    RECONCILE("reconcile", "Uzgodnienie", "Porównaj dwa pliki według niepowtarzającego się klucza. Sprawdź braki i różnice."),
}

private const val CHECKLIST_FILE_LIMIT = 6

private fun eligibleWorkbenchFile(file: WorkspaceFile, extensions: Set<String>) =
    file.name.substringAfterLast('.').lowercase() in extensions && file.bytes in 1..MAX_DOCUMENT_BYTES.toLong()

@Composable
private fun WorkbenchIntro(ui: ChatUi, description: String) {
    val project = ui.projects.firstOrNull { it.id == ui.projectId }?.name ?: "Ogólny"
    Text("Projekt: $project", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    Text(description, style = MaterialTheme.typography.bodyMedium)
    Text("Działa bez internetu i bez modelu. Pliki źródłowe pozostaną bez zmian.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ColumnScope.DataWorkbenchContent(ui: ChatUi, onSubmitted: () -> Unit) {
    var operationId by rememberSaveable(ui.projectId) { mutableStateOf(DataOperation.PROFILE.id) }
    var first by rememberSaveable(ui.projectId) { mutableStateOf<String?>(null) }
    var second by rememberSaveable(ui.projectId) { mutableStateOf<String?>(null) }
    var key by rememberSaveable(ui.projectId) { mutableStateOf("") }
    var value by rememberSaveable(ui.projectId) { mutableStateOf("") }
    var picker by rememberSaveable(ui.projectId) { mutableIntStateOf(0) }
    val op = DataOperation.entries.firstOrNull { it.id == operationId } ?: DataOperation.PROFILE
    val files = ui.files.filter { eligibleWorkbenchFile(it,setOf("csv")) }.map { it.name }
    val workspace = ui.currentWorkspace
    val firstName = first
    val secondName = second
    val needsHeaders = op != DataOperation.PROFILE && firstName in files &&
        (op != DataOperation.RECONCILE || secondName in files && firstName != secondName)
    val headerRequest = Triple(op,firstName,if (op == DataOperation.RECONCILE) secondName else null)
    val headerResult by produceState<Pair<Triple<DataOperation,String?,String?>,Result<List<String>>>?>(
        null,workspace?.root,headerRequest,needsHeaders,
    ) {
        this.value = null
        if (needsHeaders && workspace != null && firstName != null) {
            val columns = withContext(Dispatchers.IO) {
                try {
                    val a = DataAgentTool.columns(workspace.read(firstName))
                    val common = if (op == DataOperation.RECONCILE && secondName != null) {
                        val b = DataAgentTool.columns(workspace.read(secondName)).toSet()
                        a.filter { it in b }
                    } else a
                    Result.success(common)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Result.failure(e)
                }
            }
            this.value = headerRequest to columns
        }
    }
    val currentHeaders = headerResult?.takeIf { it.first == headerRequest }?.second
    val headers = currentHeaders?.getOrNull().orEmpty()
    val columnsReady = when (op) {
        DataOperation.PROFILE -> true
        DataOperation.GROUP -> key in headers && value in headers && key != value
        DataOperation.RECONCILE -> key in headers
    }
    val ready = !ui.busy && first in files && columnsReady &&
        (op != DataOperation.RECONCILE || second in files && first != second)

    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item("intro") {
            WorkbenchIntro(ui,"Wybierz plik z nagłówkiem w pierwszym wierszu. Obsługiwane separatory: średnik, przecinek i tabulator.")
        }
        item("operation") {
            HubSection("Co chcesz zrobić?")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                DataOperation.entries.forEach { option ->
                    FilterChip(op == option, {
                        if (op != option) {
                            operationId = option.id
                            key = ""; value = ""
                        }
                    }, label = { Text(option.title) }, enabled = !ui.busy)
                }
            }
            Text(op.description, style = MaterialTheme.typography.bodyMedium)
        }
        item("files") {
            HubItem(if (op == DataOperation.RECONCILE) "Plik pierwszy" else "Plik CSV",
                first ?: "Wybierz plik z projektu", { picker = 1 }, enabled = !ui.busy && files.isNotEmpty(),
                first = true, last = op != DataOperation.RECONCILE)
            if (op == DataOperation.RECONCILE) HubItem("Plik drugi", second ?: "Wybierz inny plik z projektu",
                { picker = 2 }, enabled = !ui.busy && files.size >= 2, last = true)
            if (files.isEmpty() || op == DataOperation.RECONCILE && files.size < 2)
                WorkbenchHint("Dodaj pliki CSV (do 128 KiB każdy) w Bibliotece → Pliki projektu.")
        }
        if (op != DataOperation.PROFILE) item("columns") {
            HubSection("Nagłówki kolumn")
            HubItem(if (op == DataOperation.GROUP) "Kolumna do grupowania" else "Wspólny klucz obu tabel",
                key.ifBlank { "Wybierz dokładny nagłówek" }, { picker = 3 }, enabled = !ui.busy && headers.any { it != value },
                first = true, last = op != DataOperation.GROUP)
            if (op == DataOperation.GROUP) HubItem("Kolumna z liczbami", value.ifBlank { "Wybierz inną kolumnę" },
                { picker = 4 }, enabled = !ui.busy && headers.any { it != key }, last = true)
            if (needsHeaders && currentHeaders == null) WorkbenchHint("Wczytuję nagłówki z projektu…")
            currentHeaders?.exceptionOrNull()?.let { WorkbenchHint(it.message ?: "Nie udało się odczytać nagłówków.") }
            if (op == DataOperation.RECONCILE && currentHeaders?.isSuccess == true && headers.isEmpty())
                WorkbenchHint("Te pliki nie mają wspólnego nagłówka o takiej samej nazwie.")
            WorkbenchHint(if (op == DataOperation.RECONCILE)
                "W obu plikach wartości klucza muszą być niepuste i niepowtarzalne."
                else "Pierwsza kolumna wyznacza grupy. Z drugiej Aurora podsumuje wartości liczbowe.")
        }
        item("submit") {
            fun submit(plan: Boolean) {
                if (!ready) return
                val prefix = if (plan) "/plan " else ""
                val source = first ?: return
                val request = JSONObject().put("op",op.id).put("source",source)
                if (op != DataOperation.PROFILE) request.put("key",key)
                if (op == DataOperation.GROUP) request.put("value",value)
                if (op == DataOperation.RECONCILE) request.put("other",second ?: return)
                if (ui.submit(prefix + "/analiza-danych " + request)) onSubmitted()
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(onClick = { submit(false) }, enabled = ready, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Przeanalizuj dane")
                }
                OutlinedButton(onClick = { submit(true) }, enabled = ready, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Zaplanuj raport PDF")
                }
            }
            WorkbenchHint("Do 128 KiB, 1000 rekordów i 60 kolumn na plik. Wynik pojawi się w czacie.")
        }
    }

    if (picker == 1 || picker == 2) {
        val excluded = if (op != DataOperation.RECONCILE) null else if (picker == 1) second else first
        WorkbenchPicker(
            title = if (op == DataOperation.RECONCILE && picker == 2) "Wybierz drugi plik CSV" else "Wybierz plik CSV",
            choices = files.filterNot { it == excluded },
            close = { picker = 0 },
        ) { name ->
            if (picker == 1) {
                if (first != name) { key = ""; value = "" }
                first = name
                if (second == first) second = null
            } else {
                if (second != name) key = ""
                second = name
            }
            picker = 0
        }
    }
    if (picker == 3 || picker == 4) WorkbenchPicker(
        title = if (picker == 4) "Kolumna z liczbami" else "Wybierz nagłówek",
        choices = headers.filterNot { it == if (picker == 4) key else value },
        close = { picker = 0 },
        searchLabel = "Szukaj nagłówka",
        emptyLabel = "Brak pasujących nagłówków.",
    ) { column ->
        if (picker == 4) value = column else key = column
        picker = 0
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ColumnScope.RequirementsWorkbenchContent(ui: ChatUi, onSubmitted: () -> Unit) {
    var requirements by rememberSaveable(ui.projectId) { mutableStateOf<String?>(null) }
    var selected by rememberSaveable(ui.projectId) { mutableStateOf(arrayListOf<String>()) }
    var picker by rememberSaveable(ui.projectId) { mutableIntStateOf(0) }
    val requirementsFiles = ui.files.filter { eligibleWorkbenchFile(it,setOf("txt","md")) }.map { it.name }
    val evidenceFiles = ui.files.filter { eligibleWorkbenchFile(it,setOf("txt","md","csv")) }.map { it.name }
    val ready = !ui.busy && requirements in requirementsFiles && selected.size in 1..CHECKLIST_FILE_LIMIT &&
        selected.all { it in evidenceFiles && it != requirements }

    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item("intro") {
            WorkbenchIntro(ui, "Aurora szuka dokładnego sformułowania w jednym wierszu źródła i pokazuje cytat z nazwą pliku. To nie jest ocena zgodności. Brak cytatu nie dowodzi niespełnienia wymagania.")
        }
        item("requirement-picker") {
            HubSection("1. Lista wymagań")
            HubItem("Plik TXT lub Markdown",requirements ?: "Wybierz plik z projektu",{ picker = 1 },
                enabled = !ui.busy && requirementsFiles.isNotEmpty(), first = true, last = true)
            WorkbenchHint("Maks. 30 wymagań, jedno w każdym wierszu. Możesz nadać etykietę: [Nazwa] :: dokładna fraza.")
        }
        item("evidence-picker") {
            HubSection("2. Dokumenty do sprawdzenia")
            HubItem("Dodaj dokument", "TXT, Markdown lub CSV · dodano: ${selected.size}/$CHECKLIST_FILE_LIMIT",
                { picker = 2 },
                enabled = !ui.busy && selected.size < CHECKLIST_FILE_LIMIT &&
                    evidenceFiles.any { it !in selected && it != requirements }, first = true, last = true)
            if (requirementsFiles.isEmpty() || evidenceFiles.size < 2)
                WorkbenchHint("Potrzebujesz listy wymagań i co najmniej jednego innego dokumentu w Plikach projektu.")
        }
        items(selected,key={it}) { name ->
            Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.medium) {
                Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(name,Modifier.weight(1f),style=MaterialTheme.typography.bodyMedium)
                    TextButton(onClick={ selected=ArrayList(selected.filterNot { it==name }) }, enabled=!ui.busy,
                        modifier=Modifier.heightIn(min=48.dp)) { Text("Usuń z listy") }
                }
            }
        }
        item("submit") {
            fun submit(plan: Boolean) {
                if (!ready) return
                val prefix = if (plan) "/plan " else ""
                val list = requirements ?: return
                val request = JSONObject().put("requirements",list).put("documents",JSONArray(selected))
                if (ui.submit(prefix + "/kontrola-wymagan " + request)) onSubmitted()
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(onClick = { submit(false) }, enabled = ready, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Sprawdź wymagania")
                }
                OutlinedButton(onClick = { submit(true) }, enabled = ready, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Zaplanuj raport PDF")
                }
            }
            WorkbenchHint("Wielkość liter i odstępy nie zmieniają dopasowania. Narzędzie nie zgaduje synonimów ani znaczenia cytatu.")
        }
    }

    if (picker != 0) WorkbenchPicker(
        title = if (picker == 1) "Wybierz listę wymagań" else "Wybierz dokument źródłowy",
        choices = if (picker == 1) requirementsFiles else evidenceFiles.filterNot { it == requirements || it in selected },
        close = { picker = 0 },
    ) { name ->
        if (picker == 1) {
            requirements = name
            selected = ArrayList(selected.filterNot { it == name })
        } else if (selected.size < CHECKLIST_FILE_LIMIT && name !in selected) {
            selected = ArrayList(selected + name)
        }
        picker = 0
    }
}

@Composable
private fun WorkbenchHint(text: String) {
    Text(text,Modifier.padding(top=6.dp).semantics { liveRegion = LiveRegionMode.Polite },
        style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun WorkbenchPicker(
    title: String, choices: List<String>, close: () -> Unit,
    searchLabel: String = "Szukaj w projekcie", emptyLabel: String = "Brak pasujących plików.",
    choose: (String) -> Unit,
) {
    var query by rememberSaveable(title) { mutableStateOf("") }
    val visible = choices.filter { NavigationCatalog.matches(query,it) }
    AlertDialog(
        onDismissRequest=close,
        title={ Text(title) },
        text={
            Column(verticalArrangement=Arrangement.spacedBy(7.dp)) {
                OutlinedTextField(query,{ query=it.take(100) },Modifier.fillMaxWidth(),label={ Text(searchLabel) },
                    singleLine=true)
                LazyColumn(Modifier.fillMaxWidth().heightIn(max=350.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                    if(visible.isEmpty()) item { Text(emptyLabel) }
                    items(visible,key={it}) { file ->
                        HubItem(file,"",{ choose(file) },first=true,last=true)
                    }
                }
            }
        },
        confirmButton={ TextButton(onClick=close,modifier=Modifier.heightIn(min=48.dp)) { Text("Wróć") } },
    )
}
