package dev.nanochat

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertIsDisplayed
import com.github.takahirom.roborazzi.captureRoboImage
import com.google.mlkit.genai.common.FeatureStatus
import dev.nanochat.ui.NanoTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private class FakeUi(
    override val state: ModelState = ModelState.Ready,
    override val messages: List<Msg> = emptyList(),
    override val variant: Variant = Variant.FULL,
    override val variantStatus: Map<Variant, Int> =
        mapOf(Variant.FULL to FeatureStatus.AVAILABLE, Variant.FAST to FeatureStatus.AVAILABLE),
    override val busy: Boolean = false,
    override val sessions: List<SessionInfo> = emptyList(),
    override val files: List<WorkspaceFile> = emptyList(),
    override val runStatus: String = "",
    override val queuedCount: Int = 0,
    override val modelName: String? = "nano-v4",
    override val featureStatus: String? = "available",
    val onExport: (Long, String, String, ExportFormat) -> Unit = { _, _, _, _ -> },
) : ChatUi {
    override fun saveReply(messageId: Long, conversationId: String, project: String, format: ExportFormat) =
        onExport(messageId, conversationId, project, format)
    override fun send(text: String) {}
    override fun stop() {}
    override fun retry() {}
    override fun newChat() {}
    override fun prepare() {}
    override fun onResume() {}
    override fun select(v: Variant) {}
    override fun actionResult(id: Long, state: ActionState) {}
}

private fun reply(id: Long, raw: String, state: ActionState = ActionState.Pending) =
    Msg(id, false, raw, action = parseAction(raw), actionState = state)

private val chat = listOf(
    Msg(0, true, "Set a 10 minute timer for tea"),
    reply(1, "<action>{\"type\":\"timer\",\"seconds\":600,\"label\":\"Tea\"}</action>\nYour tea timer is ready to start."),
    Msg(2, true, "Add dentist tomorrow at 10:00 to my calendar"),
    reply(3, "<action>{\"type\":\"event\",\"title\":\"Dentist\",\"start\":\"2026-09-29T10:00\",\"minutes\":45}</action>", ActionState.Done),
    Msg(4, true, "How does a heat pump work, briefly?"),
    reply(5, "A heat pump **moves heat** instead of making it:\n* It pulls heat from outside air, even when it's cold.\n* A compressor concentrates that heat.\n* It releases it indoors. Reversed, it cools.\nThat's why it can deliver 3 to 4 units of heat per unit of electricity."),
    Msg(6, true, "What's the weather in Bucharest right now?"),
    Msg(7, false, "", error = "The model is busy. Try again in a moment."),
)

private val downloading = FakeUi(
    state = ModelState.Downloading(0, 0, 0), featureStatus = "downloading",
    variantStatus = mapOf(Variant.FULL to FeatureStatus.DOWNLOADING, Variant.FAST to FeatureStatus.AVAILABLE),
)

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "pl-rPL-w411dp-h900dp-xxhdpi")
class ScreensTest {
    @get:Rule val rule = createComposeRule()

    private fun shot(name: String, dark: Boolean, ui: ChatUi) {
        rule.mainClock.autoAdvance = false
        rule.setContent { NanoTheme(dark = dark) { ChatScreen(ui) } }
        repeat(3) { rule.mainClock.advanceTimeByFrame() }
        rule.onRoot().captureRoboImage("build/shots/$name.png")
    }

    @Test fun emptyLight() = shot("1-empty-light", false, FakeUi())
    @Test fun emptyDark() = shot("2-empty-dark", true, FakeUi())
    @Test fun chatLight() = shot("3-chat-light", false, FakeUi(messages = chat))
    @Test fun chatDark() = shot("4-chat-dark", true, FakeUi(messages = chat))
    @Test fun downloadingLight() = shot("5-downloading-light", false, downloading)
    @Test fun historyOpensWithSavedConversations() {
        shot("8-history", false, FakeUi(sessions = listOf(SessionInfo("test", "Packing plan", 1))))
        rule.mainClock.autoAdvance = true
        rule.onNodeWithContentDescription("Więcej opcji").performClick()
        rule.onNodeWithText("Historia rozmów").performClick()
        rule.onNodeWithText("Packing plan").assertIsDisplayed()
        rule.onRoot().captureRoboImage("build/shots/8-history.png")
    }

    @Test fun workspaceListsGeneratedDocuments() {
        shot("9-workspace", true, FakeUi(files = listOf(WorkspaceFile("packing.md", 100), WorkspaceFile("packing.pdf", 200))))
        rule.mainClock.autoAdvance = true
        rule.onNodeWithText("Pliki").performClick()
        rule.onNodeWithText("packing.pdf").assertIsDisplayed()
        rule.onNodeWithText("Nowy dokument").assertIsDisplayed()
        rule.onRoot().captureRoboImage("build/shots/9-workspace.png")
    }

    @Config(qualifiers = "pl-rPL-w320dp-h640dp-xhdpi")
    @Test fun narrowWithLargeFontKeepsPrimaryActionsVisible() {
        rule.setContent {
            val current = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(current.density, 1.6f)) {
                NanoTheme(dark = false) { ChatScreen(FakeUi()) }
            }
        }
        listOf("Czat", "Pliki", "Zadania").forEach {
            rule.onNodeWithText(it).assertIsDisplayed()
        }
        rule.onNodeWithContentDescription("Więcej opcji").assertIsDisplayed()
        rule.onNodeWithContentDescription("Nowa rozmowa").assertIsDisplayed()
        rule.onNodeWithContentDescription("Wyślij").assertIsDisplayed()
        rule.onRoot().captureRoboImage("build/shots/11-narrow-large-text.png")
    }

    @Test fun toolDirectoryAndModelSettingsRemainReachable() {
        rule.setContent { NanoTheme(dark = false) { ChatScreen(FakeUi()) } }
        rule.onNodeWithContentDescription("Więcej opcji").performClick()
        rule.onNodeWithText("Wszystkie narzędzia").performClick()
        rule.onNodeWithText("Wstecz").performClick()
        rule.onNodeWithContentDescription("Więcej opcji").performClick()
        rule.onNodeWithText("Ustawienia").performClick()
        rule.onNodeWithText("Model i odpowiedzi").assertIsDisplayed()
    }

    @Test fun tasksOpenDirectlyWithoutEnteringToolDirectory() {
        rule.setContent { NanoTheme(dark = false) { ChatScreen(FakeUi()) } }
        rule.onNodeWithText("Zadania").performClick()
        rule.onNodeWithText("Centrum zadań").assertIsDisplayed()
        rule.onNodeWithText("Czat").performClick()
        rule.onNodeWithContentDescription("Wiadomość").assertIsDisplayed()
    }

    @Test fun olderReplyExportsThatMessage() {
        var exported: Pair<Long, ExportFormat>? = null
        rule.setContent { NanoTheme(dark = false) { ChatScreen(FakeUi(
            messages = listOf(Msg(10, false, "Pierwsza treść"), Msg(20, false, "Druga treść")),
            onExport = { id, _, _, format -> exported = id to format },
        )) } }
        rule.onAllNodesWithContentDescription("Działania wiadomości")[1].performClick()
        rule.onNodeWithText("Zapisz jako plik").performClick()
        rule.onNodeWithText("PDF").performClick()
        org.junit.Assert.assertEquals(10L to ExportFormat.PDF, exported)
    }

    @Test fun agentToolResults() = shot("10-agent", false, FakeUi(messages = listOf(
        Msg(0, true, "Write a plan and make a PDF"),
        Msg(1, false, "Created plan.md", role = Role.TOOL, tool = "write_file", artifact = "plan.md"),
        Msg(2, false, "Created plan.pdf", role = Role.TOOL, tool = "create_pdf", artifact = "plan.pdf"),
        Msg(3, false, "Your plan is ready in the workspace."),
    ), runStatus = "Finished"))


    @Config(qualifiers = "en-rUS-w411dp-h900dp-xxhdpi")
    @Test fun englishNavigationAndLanguageChoicesAreReachable() {
        var selected: AuroraLanguage? = null
        rule.setContent {
            CompositionLocalProvider(LocalAuroraLanguage provides AuroraLanguageControl(AuroraLanguage.ENGLISH) { selected = it }) {
                NanoTheme(dark = false) { ChatScreen(FakeUi()) }
            }
        }
        listOf("Files", "Tasks", "Message Aurora").forEach { rule.onNodeWithText(it).assertIsDisplayed() }
        rule.onNodeWithContentDescription("More options").performClick()
        rule.onNodeWithText("Settings").performClick()
        rule.onNodeWithText("App language").assertIsDisplayed()
        rule.onNodeWithText("English").assertIsDisplayed()
        rule.onNodeWithText("Polski").performClick()
        org.junit.Assert.assertEquals(AuroraLanguage.POLISH, selected)
    }

    @Test fun downloadingDark() = shot("6-downloading-dark", true, downloading)

    @Config(qualifiers = "pl-rPL-w840dp-h760dp-xhdpi")
    @Test fun unfoldedChat() = shot("7-unfolded-chat-light", false, FakeUi(messages = chat))
}
