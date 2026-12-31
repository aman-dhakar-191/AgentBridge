package io.github.amandhakar.agentapp

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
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
        compose.onNodeWithText("Let agents use your recordings").assertExists()
        compose.onNodeWithText("Agent access").assertDoesNotExist()
        compose.onNode(isToggleable()).performScrollTo().performClick()
        compose.onNodeWithText("Agent access").assertExists()
        compose.onNodeWithText("English").performScrollTo().performClick()
        compose.onNodeWithText("Download voice model", substring = true).assertExists()
    }

    @Test
    fun anyLanguageCanBeFoundAndPicked() {
        compose.onNodeWithText("More languages").performClick()
        compose.onNodeWithText("Search languages").performTextInput("Tamil")
        compose.onNode(hasText("Tamil") and hasClickAction() and hasText("MB", substring = true)).performClick()
        compose.onNodeWithText("Search languages").assertDoesNotExist()
        compose.onNodeWithText("Tamil").assertExists()
    }

    @Test
    fun theRecordingsScreenOpens() {
        compose.onNodeWithText("Recordings").performScrollTo().performClick()
        compose.onNodeWithText("Search name or words").assertExists()
        compose.onNodeWithText("Nothing recorded yet", substring = true).assertExists()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Voice input test").assertExists()
    }

    @Test
    fun aSavedRecordingIsListedAndOpens() {
        // The view model's own store: in these tests it can hold the application of an earlier one.
        val voice = ViewModelProvider(compose.activity)[VoiceViewModel::class.java]
        val live = voice.recordings.start(VoiceLanguage.ENGLISH)
        live.audio(FloatArray(32_000), 32_000)
        live.text("Call the plumber about the tap")
        live.finish()
        compose.onNodeWithText("Recordings").performScrollTo().performClick()
        compose.onNodeWithText("Today").assertExists()
        compose.onNodeWithText("0:02 · English").assertExists()
        compose.onNodeWithText("Call the plumber about the tap").performClick()
        compose.onNodeWithText("Delete").performClick()
        compose.onNodeWithText("The sound and the transcript are removed for good.").assertExists()
        compose.onNodeWithText("Delete").performClick()
        compose.onNodeWithText("Nothing recorded yet", substring = true).assertExists()
    }

    @Test
    fun autoDetectCanBePickedAndLeftAgain() {
        compose.onNodeWithText("Auto detect").performClick()
        compose.onNodeWithText("Picks among Hindi, English", substring = true).assertExists()
        compose.onNodeWithText("Download voice model", substring = true).assertExists()
        compose.onNodeWithText("English").performClick()
        compose.onNodeWithText("Picks among Hindi, English", substring = true).assertDoesNotExist()
    }
}
