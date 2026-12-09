package dev.nanochat

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import dev.nanochat.ChatEvidence.Artifact
import dev.nanochat.ChatEvidence.Completion
import dev.nanochat.ChatEvidence.Label
import dev.nanochat.ChatEvidence.Origin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun ChatEvidenceLabels(
    completion: Completion,
    origin: Origin = Origin.OTHER,
    artifact: Artifact = Artifact.NOT_RECORDED,
) {
    ChatEvidence.labels(completion, origin, artifact).forEach { label ->
        Text(
            label.text, style = MaterialTheme.typography.labelSmall,
            color = if (label == Label.MISSING) MaterialTheme.colorScheme.error
            else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Check only an exact already recorded name in the current project. Presence is weaker than a
 * valid preview (the format/reader may still reject it); a confirmed open is never inferred.
 */
@Composable
internal fun recordedArtifact(ui: ChatUi, name: String?): Artifact {
    if (name == null) return Artifact.NOT_RECORDED
    val workspace = ui.currentWorkspace ?: return Artifact.UNAVAILABLE
    val entry = ui.files.firstOrNull { it.name == name && it.bytes > 0 } ?: return Artifact.UNAVAILABLE
    return key(ui.projectId, workspace, entry) {
        val state by produceState(Artifact.CHECKING, workspace, entry) {
            value = withContext(Dispatchers.IO) {
                val accessible = try {
                    val file = workspace.file(entry.name)
                    file.isFile && file.length() == entry.bytes && file.inputStream().use { it.read() >= 0 }
                } catch (_: Exception) { false }
                if (accessible) Artifact.READABLE else Artifact.UNAVAILABLE
            }
        }
        state
    }
}
