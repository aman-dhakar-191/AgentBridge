package io.github.amandhakar.agenttools

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration

/** Runs the Agent access screen with made-up calls and saves what it draws to build/screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h851dp-xhdpi")
class AccessScreenTest {
    private val context get() = RuntimeEnvironment.getApplication()

    private fun seed() {
        Access.set(context, Caller("com.example.bridge", "Agent Bridge", "c", false), true)
        val now = System.currentTimeMillis()
        fun add(ago: Long, tool: String, reason: String, outcome: String, message: String, sent: String, reply: String) =
            AgentActivityLog.record(
                context,
                AgentActivityLog.Entry(now - ago, "com.example.bridge", "Agent Bridge", tool, reason, sent, outcome, message, 412),
                AgentActivityLog.Details(sent, reply),
            )
        add(90_000_000, "list_albums", "", AgentActivityLog.DECLINED, "The user cancelled this on the phone.", "{}", "Cancelled")
        add(60_000, "share_photos", "Sending two pictures to a friend", AgentActivityLog.ERROR, "That photo is no longer on the phone",
            """{"ids":["p-104","p-221"]}""", "That photo is no longer on the phone")
        add(1_000, "find_photos", "Looking for the hill trip pictures", AgentActivityLog.DONE, "",
            """{"query":"hill trip","limit":20}""", "{\n  \"photos\": [\"p-104\", \"p-221\"]\n}")
    }

    private fun idle() = shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))

    private fun views(v: View): Sequence<View> = sequence {
        yield(v)
        if (v is ViewGroup) for (i in 0 until v.childCount) yieldAll(views(v.getChildAt(i)))
    }

    private fun find(a: Activity, text: String): TextView? = views(a.window.decorView)
        .filterIsInstance<TextView>().firstOrNull { it.text.toString() == text && it.isShown }

    private fun tap(a: Activity, text: String) {
        var v: View = find(a, text)!!
        while (!v.hasOnClickListeners()) v = v.parent as View
        v.performClick()
        idle()
    }

    private fun draw(a: Activity, name: String) {
        val scroll = views(a.window.decorView).filterIsInstance<ScrollView>().first()
        val page = scroll.getChildAt(0)
        page.measure(
            View.MeasureSpec.makeMeasureSpec(page.width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        page.layout(0, 0, page.measuredWidth, page.measuredHeight)
        val bitmap = Bitmap.createBitmap(page.width, maxOf(page.height, scroll.height), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(a.getColor(R.color.agent_tools_bg))
        page.draw(canvas)
        val dir = File("build/screens").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun screen() = Robolectric.buildActivity(AgentAccessActivity::class.java).setup().get().also { idle() }

    @Test
    fun showsCallsAndOpensOne() {
        seed()
        val a = screen()
        assertNotNull(find(a, "Looking for the hill trip pictures"))
        assertNotNull(find(a, "List albums"))
        assertNull(find(a, "What came back"))
        draw(a, "light")
        tap(a, "Looking for the hill trip pictures")
        assertNotNull(find(a, "What came back"))
        assertNotNull(find(a, "{\n  \"photos\": [\"p-104\", \"p-221\"]\n}"))
        draw(a, "light-open")
    }

    @Test
    @Config(qualifiers = "w393dp-h851dp-night-xhdpi")
    fun dark() {
        seed()
        val a = screen()
        tap(a, "Sending two pictures to a friend")
        draw(a, "dark-open")
    }

    @Test
    fun emptyScreenHasNothingToExport() {
        val a = screen()
        assertNull(find(a, "Export"))
        assertNotNull(find(a, "No agent app has asked yet."))
        draw(a, "empty")
    }

    @Test
    fun exportWritesEveryCallAndClearErasesIt() {
        seed()
        val file = ActivityExport.write(context, "Sample app")
        assertEquals("sample-app-agent-activity.csv", file.name)
        assertTrue(file.readText().contains("hill trip"))
        assertNotNull(ActivityExport.share(context, file))
        AgentActivityLog.clear(context)
        assertTrue(AgentActivityLog.all(context).isEmpty())
        assertTrue(!file.exists())
    }
}
