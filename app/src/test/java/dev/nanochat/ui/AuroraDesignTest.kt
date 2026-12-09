package dev.nanochat.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.nanochat.R
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AuroraDesignTest {
    @get:Rule val compose = createComposeRule()

    @Test fun starterInsertsPromptAsDraft() {
        var draft = ""
        compose.setContent {
            NanoTheme(dark = false) {
                Surface { AuroraHome(Modifier.fillMaxSize()) { draft = it } }
            }
        }
        compose.onNodeWithText("Przygotuj dokument").assertHasClickAction().performClick()
        compose.runOnIdle { assertEquals("/pdf Napisz jednostronicowy dokument o ", draft) }
    }

    @Test fun toolsButtonExposesPolishLabelAndClick() {
        var clicks = 0
        compose.setContent {
            NanoTheme(dark = true) {
                Surface { AuroraNavButton(R.drawable.ic_nav_tools, "Narzędzia", { ++clicks }) }
            }
        }
        compose.onNodeWithText("Narzędzia").assertHasClickAction().performClick()
        compose.runOnIdle { assertEquals(1, clicks) }
    }
}
