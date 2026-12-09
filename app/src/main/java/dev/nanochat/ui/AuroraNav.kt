package dev.nanochat.ui

import androidx.compose.ui.res.stringResource
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.nanochat.R

@Composable
fun AuroraNavButton(
    @DrawableRes icon: Int,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = MaterialTheme.colorScheme
    Column(
        modifier
            .heightIn(min = 52.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 5.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(painterResource(icon), null, Modifier.size(19.dp), tint = c.onSurface)
        Spacer(Modifier.height(3.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = c.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

private data class Starter(val title: String, val draft: String)
private val starters = listOf(
    Starter("Przygotuj dokument", "/pdf Napisz jednostronicowy dokument o "),
    Starter("Streść notatkę", "Streść poniższą notatkę w punktach:\n\n"),
    Starter("Ustaw przypomnienie", "Przypomnij mi jutro o 18:00 "),
)

@Composable
fun AuroraHome(modifier: Modifier, onDraft: (String) -> Unit) {
    val c = MaterialTheme.colorScheme
    val t = MaterialTheme.typography
    Box(modifier, contentAlignment = Alignment.CenterStart) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 22.dp),
        ) {
            Box(Modifier.width(28.dp).height(3.dp).background(c.primary, Shape.card))
            Spacer(Modifier.height(9.dp))
            Text(stringResource(R.string.home_chat), style = t.headlineSmall, modifier = Modifier.semantics { heading() })
            Spacer(Modifier.height(5.dp))
            Text(stringResource(R.string.home_privacy), style = t.bodyMedium, color = c.onSurfaceVariant)
            Spacer(Modifier.height(24.dp))
            Text(stringResource(R.string.home_start), style = t.labelMedium, color = c.onSurfaceVariant, modifier = Modifier.semantics { heading() })
            Spacer(Modifier.height(8.dp))
            starters.forEach { starter ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(Shape.card)
                        .background(c.surfaceContainerLow)
                        .border(1.dp, c.outlineVariant, Shape.card)
                        .clickable(role = Role.Button) { onDraft(starter.draft) }
                        .padding(vertical = 8.dp, horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(starter.title, Modifier.weight(1f), style = t.bodyLarge)
                    Icon(painterResource(R.drawable.ic_nav_arrow), null, Modifier.size(19.dp), tint = c.primary)
                }
                Spacer(Modifier.height(6.dp))
            }
        }
    }
}

@Composable
fun AuroraMenuHeading(title: String) {
    Text(
        title,
        Modifier.padding(start = 16.dp, end = 16.dp, top = 11.dp, bottom = 3.dp).semantics { heading() },
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
