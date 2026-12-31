package io.github.amandhakar.agentapp

import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Opens the screen, so one that would crash on the phone fails the build instead. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h851dp-xhdpi")
class ScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun theScreenOpensAndAsksForTheModelFirst() {
        compose.onNodeWithText("Voice input test").assertExists()
        compose.onNodeWithText("Download voice model", substring = true).assertExists()
        compose.onNodeWithText("Let agents transcribe audio").assertExists()
        compose.onNodeWithText("Agent access").assertDoesNotExist()
        compose.onNode(isToggleable()).performScrollTo().performClick()
        compose.onNodeWithText("Agent access").assertExists()
        compose.onNodeWithText("English").performScrollTo().performClick()
        compose.onNodeWithText("Download voice model", substring = true).assertExists()
    }
}
