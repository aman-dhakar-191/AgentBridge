package io.github.amandhakar.agentbridge

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Typeface
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.snapshotFlow
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin
import io.github.amandhakar.agenttools.R as SdkR

// "Light stream", the start animation picked in the previews: a ribbon of particles gathers into a phone, then a lock,
// then a tick. The steps follow the real start: it holds on the lock until Claude can reach the phone, and turns red
// if the start fails. Drawn in a 340 x 360 box.

private const val W = 340f
private const val H = 360f
private const val CY = 150f
private const val PARTICLES = 1300
private const val TAU = (2 * PI).toFloat()
/** Where in the lock step the picture waits for the connector. */
private const val HOLD = 1.9f
/** Seconds in each step: phone, lock, tick. */
private val STEP_SECONDS = floatArrayOf(2.8f, 2.8f, 3.6f)
private const val TICK_SHOWN = 2.9f
private const val BACKGROUND = 0xFF0B0D14.toInt()

/**
 * The words and step of the start, apart from the drawing, so the timing can be tested. [advance] takes the time since
 * the stream began and whether the connector has started or failed.
 */
internal class StreamSteps {
    var step = 0
        private set
    /** Seconds into the step, held on the lock while the connector is still starting. */
    var local = 0f
        private set
    var words = WORDS[0]
        private set
    /** 0 to 1: how far into the failed look. */
    var bad = 0f
        private set
    var finished = false
        private set

    private var stepAt = 0f
    private var releaseAt = -1f
    private var failAt = -1f

    fun advance(t: Float, connected: Boolean, failed: Boolean) {
        var l = t - stepAt
        words = WORDS[step]
        if (failAt >= 0f || failed && step < 2) {
            if (failAt < 0f) failAt = t
            bad = maxOf(0.01f, ease((t - failAt) / 0.6f))
            l = minOf(l, HOLD)
            words = FAIL
            finished = t - failAt > 1.6f
        } else if (step == 0 && l >= STEP_SECONDS[0]) {
            step = 1
            stepAt = t
            l = 0f
            words = WORDS[1]
        } else if (step == 1) {
            if (connected && releaseAt < 0f && l >= HOLD) releaseAt = t
            if (releaseAt >= 0f) {
                l = HOLD + (t - releaseAt)
            } else {
                if (l > 15f) words = SLOW
                l = minOf(l, HOLD)
            }
            if (l >= STEP_SECONDS[1]) {
                step = 2
                stepAt = t
                l = 0f
                words = WORDS[2]
            }
        }
        if (step == 2 && l >= TICK_SHOWN) finished = true
        local = if (step == 2) minOf(l, TICK_SHOWN) else l
    }

    companion object {
        val WORDS = listOf("Waking your phone", "Sealing the tunnel", "Claude is connected")
        const val FAIL = "Claude can\u2019t reach your phone"
        const val SLOW = "Still connecting. This can take minutes."
    }
}

private fun clamp(v: Float) = v.coerceIn(0f, 1f)

private fun ease(value: Float): Float {
    val v = clamp(value)
    return v * v * v * (v * (v * 6 - 15) + 10)
}

private fun noise(i: Int, k: Int): Float {
    val v = sin(i * 127.1 + k * 311.7) * 43758.5453
    return (v - floor(v)).toFloat()
}

/** 600 points evenly spaced along the outlines of one picture. */
private fun points(vararg paths: Path): FloatArray {
    val lengths = paths.map { PathMeasure(it, false).length }
    val total = lengths.sum()
    val out = FloatArray(1200)
    val at = FloatArray(2)
    for (i in 0 until 600) {
        var s = total * i / 600
        var k = 0
        while (k < paths.lastIndex && s > lengths[k]) { s -= lengths[k]; k++ }
        PathMeasure(paths[k], false).getPosTan(s, at, null)
        out[i * 2] = at[0]
        out[i * 2 + 1] = at[1]
    }
    return out
}

private fun line(x1: Float, y1: Float, x2: Float, y2: Float) = Path().apply { moveTo(x1, y1); lineTo(x2, y2) }

private fun pictures(): List<FloatArray> = listOf(
    points(
        Path().apply { addRoundRect(RectF(136f, 75f, 204f, 225f), 14f, 14f, Path.Direction.CW) },
        line(158f, 206f, 182f, 206f),
    ),
    points(
        Path().apply { addRect(126f, 138f, 214f, 212f, Path.Direction.CW) },
        Path().apply { moveTo(144f, 138f); lineTo(144f, 112f); cubicTo(144f, 78f, 196f, 78f, 196f, 112f); lineTo(196f, 138f) },
        line(170f, 164f, 170f, 186f),
    ),
    points(
        Path().apply { addCircle(170f, CY, 72f, Path.Direction.CW) },
        Path().apply { moveTo(136f, 152f); lineTo(160f, 177f); lineTo(208f, 124f) },
    ),
)

/** Draws the stream into a bitmap that keeps the last frames, faded, as trails. */
private class StreamPainter(scale: Float, typeface: Typeface?) {
    val bitmap: Bitmap = Bitmap.createBitmap((W * scale).toInt(), (H * scale).toInt(), Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(bitmap).apply { scale(scale, scale) }
    private val pictures = pictures()
    private val seeds = Array(PARTICLES) { floatArrayOf(noise(it, 1), noise(it, 2), noise(it, 3)) }
    private val flat = Paint()
    private val light = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD) }
    private val ring = Paint(light).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 16f
        textAlign = Paint.Align.CENTER
        this.typeface = typeface
    }
    private val hsl = FloatArray(3)

    private fun colour(hue: Float, saturation: Float, lightness: Float, alpha: Float): Int {
        hsl[0] = hue; hsl[1] = saturation; hsl[2] = lightness
        return ColorUtils.setAlphaComponent(ColorUtils.HSLToColor(hsl), (clamp(alpha) * 255).toInt())
    }

    fun draw(t: Float, step: Int, l: Float, fade: Float, bad: Float, words: String) {
        flat.color = ColorUtils.setAlphaComponent(BACKGROUND, (fade * 255).toInt())
        canvas.drawRect(0f, 0f, W, H, flat)
        val length = STEP_SECONDS[step]
        val picture = pictures[step]
        val count = picture.size / 2
        val done = step == 2
        for (i in 0 until PARTICLES) {
            val (a, b, c) = seeds[i]
            // Where it flows in the ribbon.
            val flowX = ((a + t * (0.16f + b * 0.08f)) % 1f) * 420 - 40
            val strand = if (c < 0.33f) 0 else if (c < 0.66f) 1 else 2
            val swell = sin(clamp((flowX + 40) / 420) * PI.toFloat())
            val flowY = CY + sin(flowX * 0.022f - t * 2.6f + strand * 2.1f) * 30 * swell + (b - 0.5f) * 7
            // Where it belongs in the picture.
            val s = i.toFloat() / PARTICLES
            val at = floor(((s * count + t * 38) % count + count) % count).toInt().coerceIn(0, count - 1)
            val tx = picture[at * 2] + (b - 0.5f) * 3.5f
            val ty = picture[at * 2 + 1] + (c - 0.5f) * 3.5f
            val across = clamp((tx - 90) / 160)
            val inwards = ease((l - (across * 0.55f + a * 0.2f)) / 0.9f)
            val outwards = if (done) ease((l - (length - 0.6f)) / 0.55f) else ease((l - (length - 0.75f) - across * 0.3f) / 0.55f)
            val w = if (c < 0.14f) 0f else inwards * (1 - outwards) * (1 - bad)
            val swirl = sin(w * PI.toFloat())
            val x = flowX + (tx - flowX) * w + cos(a * TAU + t * 3) * swirl * 16
            val y = flowY + (ty - flowY) * w + sin(a * TAU + t * 3) * swirl * 16
            val hue = if (bad > 0.3f) 2f else if (done && w > 0.5f) 150f else 190 + clamp(x / W) * 95
            val alpha = (if (c < 0.14f) 0.25f else 0.35f + w * 0.45f) * (0.5f + b * 0.5f)
            light.color = colour(hue, 0.95f, 0.62f + w * 0.08f, alpha)
            val z = 0.6f + a * 1.1f
            canvas.drawRect(x - z / 2, y - z / 2, x + z / 2, y + z / 2, light)
            if (i % 37 == 0) {
                light.color = ColorUtils.setAlphaComponent(light.color, 26)
                canvas.drawCircle(x, y, z * 4, light)
            }
        }
        if (done && l > 1.1f && l < 2.3f) {
            val g = (l - 1.1f) / 1.2f
            ring.color = colour(150f, 0.9f, 0.65f, (1 - g) * 0.6f)
            canvas.drawCircle(170f, CY, 74 + 90 * (1 - (1 - g).pow(3)), ring)
        }
        flat.color = BACKGROUND
        canvas.drawRect(0f, 270f, W, H, flat)
        val shown = if (bad > 0) clamp(bad * 2) else ease((l - 0.35f) / 0.45f)
        val words0 = if (bad > 0) 0xFFFF9B9B.toInt() else if (done) 0xFF8FF0BD.toInt() else 0xFFEEF1FF.toInt()
        text.color = ColorUtils.setAlphaComponent(words0, (shown * 255).toInt())
        canvas.drawText(words, 170f, 296 + (1 - shown) * 10, text)
        for (j in 0..2) {
            val on = if (j < step) 1f else if (j == step) (if (bad > 0) 1f else ease(l / (STEP_SECONDS[step] * 0.7f))) else 0f
            val left = 96f + j * 52
            flat.color = 0xFF252A3A.toInt()
            canvas.drawRect(left, 320f, left + 44, 323f, flat)
            flat.color = if (j == step && bad > 0) 0xFFFF6B6B.toInt() else if (done) 0xFF8FF0BD.toInt() else 0xFF7FD7FF.toInt()
            canvas.drawRect(left, 320f, left + 44 * on, 323f, flat)
        }
    }

    /** One picture that doesn't move, for a phone with animations turned off. */
    fun still(step: Int, failed: Boolean) {
        canvas.drawColor(BACKGROUND)
        draw(8f, step, 1.6f, 1f, if (failed) 1f else 0f, if (failed) StreamSteps.FAIL else StreamSteps.WORDS[step])
    }
}

/**
 * The stream while the connector starts. [connected] and [failed] are what really happened; [onDone] runs after the
 * tick or the red look has been seen. It draws frames only while it is on screen, and only until then.
 */
@Composable
fun LightStream(connected: Boolean, failed: Boolean, onClick: () -> Unit, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val painter = remember {
        val scale = minOf(ctx.resources.displayMetrics.density, 2f)
        val font = runCatching { ResourcesCompat.getFont(ctx, SdkR.font.agent_tools_manrope_semibold) }.getOrNull()
        StreamPainter(scale, font)
    }
    val image = remember(painter) { painter.bitmap.asImageBitmap() }
    var frame by remember { mutableIntStateOf(0) }
    var words by remember { mutableStateOf(StreamSteps.WORDS[0]) }
    val isConnected by rememberUpdatedState(connected)
    val hasFailed by rememberUpdatedState(failed)
    val done by rememberUpdatedState(onDone)

    LaunchedEffect(painter) {
        val animations = Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f
        if (!animations) {
            fun show(step: Int, failed: Boolean) {
                painter.still(step, failed)
                words = if (failed) StreamSteps.FAIL else StreamSteps.WORDS[step]
                frame++
            }
            show(0, false)
            delay(1_000)
            if (!hasFailed) show(1, false)
            snapshotFlow { isConnected || hasFailed }.first { it }
            if (hasFailed) show(1, true) else show(2, false)
            delay(1_500)
            done()
            return@LaunchedEffect
        }
        val steps = StreamSteps()
        painter.draw(0f, 0, 0f, 1f, 0f, StreamSteps.WORDS[0])
        var start = -1L
        while (!steps.finished) {
            withFrameNanos { now ->
                if (start < 0) start = now
                val t = (now - start) / 1e9f
                steps.advance(t, isConnected, hasFailed)
                painter.draw(t, steps.step, steps.local, 0.42f, steps.bad, steps.words)
                words = steps.words
                frame++
            }
        }
        done()
    }

    Box(
        Modifier.widthIn(max = 340.dp).fillMaxWidth().aspectRatio(W / H).clip(RoundedCornerShape(28.dp))
            .clickable(role = Role.Button, onClickLabel = "Turn the connector off", onClick = onClick)
            .semantics {
                contentDescription = words
                liveRegion = LiveRegionMode.Polite
            },
    ) {
        // Reading the frame number redraws the picture each time it changes.
        val tick = frame
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            if (tick >= 0) {
                drawImage(image, dstSize = androidx.compose.ui.unit.IntSize(size.width.toInt(), size.height.toInt()))
            }
        }
    }
}
