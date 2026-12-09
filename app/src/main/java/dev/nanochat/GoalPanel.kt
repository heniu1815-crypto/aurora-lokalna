package dev.nanochat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GoalReviewCard(
    mission: Mission, allowReview: Boolean, onReview: (String, Boolean) -> Unit,
) {
    val spec = mission.goalSpec ?: return
    var pending by rememberSaveable(mission.id) { mutableStateOf<Boolean?>(null) }
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Kryterium odbioru", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
            SelectionContainer { Text(spec.criterion, style = MaterialTheme.typography.bodyMedium) }
            Text("Zakres: ${spec.scope.label}.", style = MaterialTheme.typography.bodySmall)
            Text(GoalWorkflow.status(mission).orEmpty(), style = MaterialTheme.typography.labelLarge)
            if (mission.complete && spec.decision == GoalDecision.PENDING) {
                if (!GoalWorkflow.canAccept(mission))
                    Text("Pominięte lub niepełne kroki nie wystarczą do akceptacji. Możesz odnotować niespełnienie celu i przygotować nowe zadanie.",
                        style = MaterialTheme.typography.bodySmall)
                else Text("Sprawdź wynik według kryterium. Wykonanie kroków nie oznacza jeszcze spełnienia celu.",
                    style = MaterialTheme.typography.bodySmall)
                if (allowReview) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (GoalWorkflow.canAccept(mission))
                        Button(onClick = { pending = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Akceptuj wynik") }
                    TextButton(onClick = { pending = false }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("Cel niespełniony")
                    }
                }
            }
        }
    }
    val decision = pending
    if (decision != null && allowReview && mission.complete && spec.decision == GoalDecision.PENDING) AlertDialog(
        onDismissRequest = { pending = null },
        title = { Text(if (decision) "Zaakceptować wynik?" else "Oznaczyć cel jako niespełniony?") },
        text = { Text(if (decision) "Potwierdzasz, że wynik odpowiada zapisanemu kryterium. Aurora nie ocenia go zamiast Ciebie."
            else "Wyniki i pliki pozostaną dostępne. Żaden krok nie uruchomi się ponownie.") },
        confirmButton = { TextButton(onClick = { pending = null; onReview(mission.id, decision) }) {
            Text(if (decision) "Potwierdź akceptację" else "Zapisz ocenę")
        } },
        dismissButton = { TextButton(onClick = { pending = null }) { Text("Anuluj") } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GoalSetupPanel(ui: ChatUi, opened: () -> Unit) {
    var objective by rememberSaveable(ui.projectId) { mutableStateOf("") }
    var criterion by rememberSaveable(ui.projectId) { mutableStateOf("") }
    var scopeKey by rememberSaveable(ui.projectId) { mutableStateOf(GoalScope.LOCAL.key) }
    var problem by rememberSaveable(ui.projectId) { mutableStateOf<String?>(null) }
    val scope = GoalScope.entries.firstOrNull { it.key == scopeKey } ?: GoalScope.LOCAL
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Cel ma własne kryterium odbioru. Aurora zapisuje wykonane kroki, a Ty oceniasz wynik.",
            style = MaterialTheme.typography.bodyMedium)
        OutlinedTextField(objective,{ objective = it.take(900) },Modifier.fillMaxWidth(),
            label = { Text("Co chcesz osiągnąć?") },minLines = 2,maxLines = 4)
        OutlinedTextField(criterion,{ criterion = it.take(360) },Modifier.fillMaxWidth(),
            label = { Text("Po czym poznasz, że cel został osiągnięty?") },minLines = 2,maxLines = 4)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GoalScope.entries.forEach { option ->
                FilterChip(selected = scope == option, onClick = { scopeKey = option.key },
                    label = { Text(option.label) },modifier = Modifier.heightIn(min = 48.dp))
            }
        }
        if (scope == GoalScope.PUBLIC_WEB)
            Text("Na każde wyszukiwanie i odczyt publicznej strony nadal potrzebna jest osobna zgoda.",
                style = MaterialTheme.typography.bodySmall)
        if (ui.mission?.replaceable == false)
            Text("Ta rozmowa ma otwarte zadanie albo cel do oceny. Zamknij je albo przejdź do nowej rozmowy.",
                style = MaterialTheme.typography.bodySmall)
        problem?.let { Text(it,color = MaterialTheme.colorScheme.error,style = MaterialTheme.typography.bodySmall) }
        Button(onClick = {
            problem = null
            val command = runCatching { GoalRequest(objective.trim(),GoalSpec(criterion.trim(),scope)).command() }
                .getOrElse { problem = it.message ?: "Sprawdź cel i kryterium odbioru."; return@Button }
            if (ui.submit(command)) opened()
            else problem = "Nie rozpoczęto celu. Sprawdź trwające zadanie lub przejdź do nowej rozmowy."
        }, enabled = !ui.busy && ui.mission?.replaceable != false,
            modifier = Modifier.heightIn(min = 48.dp)) { Text("Rozpisz cel") }
    }
}
