package dev.nanochat.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.nanochat.R

internal enum class WorkspaceDestination(val label: Int, val route: String?) {
    CHAT(R.string.nav_chat, null),
    LIBRARY(R.string.nav_files, "files"),
    TASKS(R.string.nav_tasks, "tasks"),
}

@Composable
internal fun WorkspaceNavigation(
    currentRoute: String?,
    onNavigate: (String?) -> Unit,
) {
    val c = MaterialTheme.colorScheme
    HorizontalDivider(color = c.outlineVariant)
    BoxWithConstraints(Modifier.fillMaxWidth().background(c.surfaceContainerLow), contentAlignment = Alignment.Center) {
        // At large system text sizes use shorter *visible* labels rather than breaking
        // Polish words mid-letter. TalkBack still announces full destination names.
        Row(
            Modifier.widthIn(max = 680.dp).fillMaxWidth().padding(horizontal = 4.dp)
                .selectableGroup(),
        ) {
            WorkspaceDestination.entries.forEach { destination ->
                val destinationLabel = stringResource(destination.label)
                val selected = destination.route == currentRoute ||
                    destination == WorkspaceDestination.CHAT && currentRoute == "history"
                Column(
                    Modifier.weight(1f)
                        .heightIn(min = 60.dp)
                        .selectable(selected = selected, role = Role.Tab) { onNavigate(destination.route) }
                        .padding(vertical = 5.dp, horizontal = 1.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    val indicatorShape = RoundedCornerShape(8.dp)
                    Box(
                        Modifier.size(width = 48.dp, height = 25.dp)
                            .then(
                                if (selected) Modifier.background(c.primaryContainer, indicatorShape)
                                    .border(1.dp, c.primary, indicatorShape)
                                else Modifier
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        WorkspaceSymbol(destination, if (selected) c.onPrimaryContainer else c.onSurfaceVariant)
                    }
                    Spacer(Modifier.height(3.dp))
                    Text(
                        destinationLabel,
                        modifier = Modifier.clearAndSetSemantics { text = AnnotatedString(destinationLabel) },
                        style = MaterialTheme.typography.labelMedium,
                        color = if (selected) c.primary else c.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

@Composable
private fun WorkspaceSymbol(destination: WorkspaceDestination, tint: Color) {
    when (destination) {
        WorkspaceDestination.LIBRARY -> Icon(painterResource(R.drawable.ic_nav_files), null, Modifier.size(19.dp), tint)
        WorkspaceDestination.TASKS -> Icon(painterResource(R.drawable.ic_nav_tools), null, Modifier.size(19.dp), tint)
        WorkspaceDestination.CHAT -> Canvas(Modifier.size(19.dp)) {
            val s = size.width / 24f
            val stroke = Stroke(width = 1.65f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
            if (destination == WorkspaceDestination.CHAT) {
                val shape = Path().apply {
                    moveTo(7f*s, 4f*s); lineTo(17f*s, 4f*s); quadraticTo(20.5f*s, 4f*s, 20.5f*s, 7.5f*s)
                    lineTo(20.5f*s, 14f*s); quadraticTo(20.5f*s, 17.5f*s, 17f*s, 17.5f*s)
                    lineTo(10f*s, 17.5f*s); lineTo(4f*s, 21f*s); lineTo(4f*s, 8f*s)
                    quadraticTo(4f*s, 4f*s, 7f*s, 4f*s); close()
                }
                drawPath(shape, tint, style = stroke)
                drawLine(tint, Offset(8f*s, 9.5f*s), Offset(16.5f*s, 9.5f*s), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(8f*s, 13f*s), Offset(13.5f*s, 13f*s), stroke.width, StrokeCap.Round)
            } else {
                val outline = Path().apply {
                    moveTo(10f*s, 3f*s); lineTo(14f*s, 3f*s); lineTo(15f*s, 6f*s); lineTo(18f*s, 6.5f*s)
                    lineTo(21f*s, 10f*s); lineTo(19.5f*s, 12f*s); lineTo(21f*s, 14f*s); lineTo(18f*s, 17.5f*s)
                    lineTo(15f*s, 18f*s); lineTo(14f*s, 21f*s); lineTo(10f*s, 21f*s); lineTo(9f*s, 18f*s)
                    lineTo(6f*s, 17.5f*s); lineTo(3f*s, 14f*s); lineTo(4.5f*s, 12f*s); lineTo(3f*s, 10f*s)
                    lineTo(6f*s, 6.5f*s); lineTo(9f*s, 6f*s); close()
                }
                drawPath(outline, tint, style = stroke)
                drawCircle(tint, radius = 3.2f*s, center = Offset(12f*s, 12f*s), style = stroke)
            }
        }
    }
}

@Composable
internal fun MoreDots(modifier: Modifier = Modifier) {
    val tint = MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(modifier.size(20.dp)) {
        val x = size.width / 2f
        listOf(.24f, .5f, .76f).forEach { y -> drawCircle(tint, size.width * .075f, Offset(x, size.height * y)) }
    }
}

@Composable
internal fun CopySymbol(modifier: Modifier = Modifier) {
    val tint = MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(modifier.size(19.dp)) {
        val s = size.width / 24f
        val stroke = Stroke(width = 1.65f*s, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val rear = Path().apply {
            moveTo(6f*s, 16f*s); lineTo(5.5f*s, 16f*s); quadraticTo(3.5f*s, 16f*s, 3.5f*s, 14f*s)
            lineTo(3.5f*s, 5f*s); quadraticTo(3.5f*s, 3f*s, 5.5f*s, 3f*s)
            lineTo(15.5f*s, 3f*s); quadraticTo(17.5f*s, 3f*s, 17.5f*s, 5f*s)
        }
        drawPath(rear, tint, style = stroke)
        drawRoundRect(tint, Offset(8f*s, 7f*s), Size(12.5f*s, 14f*s), CornerRadius(1.7f*s), style = stroke)
    }
}
