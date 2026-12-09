package dev.nanochat

import dev.nanochat.ChatEvidence.Artifact
import dev.nanochat.ChatEvidence.Completion
import dev.nanochat.ChatEvidence.Label
import dev.nanochat.ChatEvidence.Origin
import org.junit.Assert.*
import org.junit.Test

class ChatEvidenceTest {
    @Test fun resultWithoutReceiptNeverSaysSaved() {
        for (c in Completion.entries) for (o in Origin.entries) {
            assertFalse(Label.SAVED in ChatEvidence.labels(c, o, Artifact.NOT_RECORDED))
            assertFalse(Label.SAVED in ChatEvidence.labels(c, o, Artifact.CHECKING))
        }
    }

    @Test fun aRecordedButUnreadableFileDoesNotBecomeSuccess() {
        assertEquals(listOf(Label.MISSING), ChatEvidence.labels(Completion.COMPLETE, Origin.OTHER, Artifact.UNAVAILABLE))
    }

    @Test fun aReadableDraftIsStillANonVerifiedDraft() {
        assertEquals(listOf(Label.DRAFT, Label.SAVED), ChatEvidence.labels(Completion.COMPLETE, Origin.MODEL_DRAFT, Artifact.READABLE))
    }

    @Test fun partialResultCanProduceAFileButNeverACompleteCalculationLabel() {
        assertEquals(listOf(Label.PARTIAL, Label.SAVED), ChatEvidence.labels(Completion.PARTIAL, Origin.CALCULATION, Artifact.READABLE))
    }

    @Test fun pendingFailureAndSkippedNeverAwardLabels() {
        for (c in listOf(Completion.PENDING, Completion.NO_RESULT))
            for (o in Origin.entries) for (f in Artifact.entries)
                assertTrue(ChatEvidence.labels(c, o, f).isEmpty())
    }

    @Test fun completedCalculationDoesNotImplyAFile() {
        assertEquals(listOf(Label.CALCULATION), ChatEvidence.labels(Completion.COMPLETE, Origin.CALCULATION))
        assertEquals("Policzono lokalnie", Label.CALCULATION.text)
    }

    @Test fun calculatingAnOperandCannotMarkACreativeReplyVerified() {
        assertEquals(listOf(Label.DRAFT), ChatEvidence.labels(Completion.COMPLETE, Origin.MODEL_DRAFT))
        assertTrue(ChatEvidence.labels(Completion.COMPLETE, Origin.OTHER).isEmpty())
    }
}
