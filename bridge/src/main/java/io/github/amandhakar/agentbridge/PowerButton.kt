package io.github.amandhakar.agentbridge

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The connector's one big button. While the connector is starting it fills like water and rocks, as the guide's Fill
 * download does for an unknown size; when Claude can reach the phone a tick pops in, and when it can't the button
 * turns red and shakes. The animation only runs while this is on screen.
 */
@Composable
fun PowerButton(c: Connection, colour: Color, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val press = remember { Animatable(1f) }
    LaunchedEffect(pressed) { press.animateTo(if (pressed) 0.96f else 1f, pressSpring()) }

    // A pop or a shake only when the state changes while you watch, not each time the screen opens.
    var last by remember { mutableStateOf(c.phase) }
    val pop = remember { Animatable(1f) }
    val shake = remember { Animatable(0f) }
    LaunchedEffect(c.phase) {
        val changed = c.phase != last
        last = c.phase
        if (!changed) return@LaunchedEffect
        if (c.phase == Connection.Phase.LIVE) {
            pop.snapTo(0.92f)
            pop.animateTo(1f, pressSpring())
        }
        if (c.phase == Connection.Phase.PROBLEM) {
            for (x in listOf(-7f, 7f, -7f, 7f, 0f)) shake.animateTo(x, tween(60))
        }
    }

    val action = when {
        c.phase == Connection.Phase.OFF -> "Turn the connector on"
        c.phase == Connection.Phase.PROBLEM -> "Try again"
        else -> "Turn the connector off"
    }
    Box(
        Modifier.offset { IntOffset(shake.value.dp.toPx().roundToInt(), 0) }
            .size(148.dp)
            .scale(press.value * pop.value)
            .clip(CircleShape)
            .border(3.dp, colour, CircleShape)
            .clickable(source, ripple(), role = Role.Button, onClickLabel = action, onClick = onClick)
            .semantics { contentDescription = "$action. ${c.title}" },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) { drawCircle(colour.copy(alpha = 0.16f)) }
        if (c.starting) Water(colour)
        Canvas(Modifier.size(56.dp)) {
            val stroke = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            val u = size.width / 24f
            when (c.phase) {
                Connection.Phase.LIVE -> drawPath(
                    Path().apply { moveTo(5 * u, 13 * u); lineTo(10 * u, 18 * u); lineTo(19 * u, 7 * u) }, colour, style = stroke,
                )
                Connection.Phase.PAUSED -> {
                    drawLine(colour, Offset(9 * u, 6 * u), Offset(9 * u, 18 * u), stroke.width, StrokeCap.Round)
                    drawLine(colour, Offset(15 * u, 6 * u), Offset(15 * u, 18 * u), stroke.width, StrokeCap.Round)
                }
                else -> {
                    drawLine(colour, Offset(12 * u, 3 * u), Offset(12 * u, 12 * u), stroke.width, StrokeCap.Round)
                    drawArc(
                        colour, startAngle = -50f, sweepAngle = 280f, useCenter = false,
                        topLeft = Offset(4 * u, 4.5f * u), size = androidx.compose.ui.geometry.Size(16 * u, 16 * u), style = stroke,
                    )
                }
            }
        }
    }
}

@Composable
private fun Water(colour: Color) {
    val loop = rememberInfiniteTransition(label = "water")
    val level by loop.animateFloat(0.37f, 0.57f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "level")
    val wave by loop.animateFloat(0f, 1f, infiniteRepeatable(tween(1_400, easing = LinearEasing)), label = "wave")
    Canvas(Modifier.fillMaxSize()) {
        val top = size.height * (1f - level)
        val amp = size.height * 0.04f
        val path = Path().apply {
            moveTo(0f, size.height)
            var x = 0f
            while (x <= size.width + 4f) {
                lineTo(x, top + amp * sin((x / size.width * 2f + wave) * 2f * PI.toFloat()))
                x += 4f
            }
            lineTo(size.width, size.height)
            close()
        }
        drawPath(path, colour.copy(alpha = 0.38f))
    }
}
