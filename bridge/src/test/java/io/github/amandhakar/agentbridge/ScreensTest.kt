package io.github.amandhakar.agentbridge

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Opens and draws every screen, so one that would crash on the phone fails the build instead. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h851dp-xhdpi")
class ScreensTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private fun draw() = compose.runOnUiThread {
        val view = compose.activity.window.decorView
        view.draw(Canvas(Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)))
    }

    private fun tap(text: String, scroll: Boolean = true) {
        val node = compose.onAllNodesWithText(text).onFirst()
        if (scroll) node.performScrollTo()
        node.performClick()
        compose.waitForIdle()
        draw()
    }

    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    @Test
    fun everyScreenOpens() {
        draw()
        for (row in listOf("Connector URL", "Set up in Claude", "Battery", "Pop-ups", "Fixed address", "History")) {
            tap(row)
            back()
        }
        tap("Apps", scroll = false)
        tap("Console", scroll = false)
        tap("Connector", scroll = false)
    }

    @Test
    fun theButtonAndAnActivityEntryDraw() {
        ActivityLog.record(
            compose.activity,
            ToolCallRecord(
                "contacts__search_contacts", org.json.JSONObject("""{"query":"Ravi","reason":"Looking up Ravi"}"""),
                McpHandler.errorResult("Contacts isn't allowed to read your contacts."), System.currentTimeMillis(), 412, "Claude",
            ),
        )
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Looking up Ravi")).fetchSemanticsNodes().isNotEmpty() }
        tap("Looking up Ravi")

        // The start animation waits for the connector, so the test moves the clock by hand while it runs.
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread {
            BridgeState.wantOn.value = true
            BridgeState.serverOn.value = true
        }
        compose.mainClock.advanceTimeBy(2_000)
        draw()
        compose.runOnUiThread {
            BridgeState.publicBase.value = "https://bridge.example.dev"
            BridgeState.addressLive.value = true
        }
        // The stream plays out its tick and gives the button back.
        compose.mainClock.advanceTimeBy(15_000)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onAllNodesWithText("Claude can reach your apps").onFirst().assertExists()
        draw()
        compose.runOnUiThread {
            BridgeState.wantOn.value = false
            BridgeState.serverOn.value = false
            BridgeState.publicBase.value = null
            BridgeState.addressLive.value = false
        }
    }
}
