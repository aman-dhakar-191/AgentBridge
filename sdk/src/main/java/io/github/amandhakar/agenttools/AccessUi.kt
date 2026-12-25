package io.github.amandhakar.agenttools

import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** A spring as a 600 ms curve, with the same damping and stiffness numbers as Compose's spring(). */
internal class Spring(damping: Double, stiffness: Double) : TimeInterpolator {
    private val samples = FloatArray(601).also {
        var x = 0.0
        var v = 0.0
        val c = 2 * damping * sqrt(stiffness)
        for (i in it.indices) {
            it[i] = x.toFloat()
            v += (-stiffness * (x - 1) - c * v) * 0.001
            x += v * 0.001
        }
    }

    override fun getInterpolation(input: Float): Float = if (input >= 1f) 1f else samples[(input * 600).toInt()]

    companion object {
        const val MS = 600L
    }
}

/** The design guide's motion: springs for what moves or answers a touch, timed curves for fades and exits. */
internal object Motion {
    val move = Spring(0.8, 200.0)
    val press = Spring(0.6, 800.0)
    val standard = PathInterpolator(0.2f, 0f, 0f, 1f)
    val enter = PathInterpolator(0.05f, 0.7f, 0.1f, 1f)
    val exit = PathInterpolator(0.3f, 0f, 0.8f, 0.15f)

    /** Shrinks to 0.96 while held and springs back. */
    @SuppressLint("ClickableViewAccessibility")
    fun pressable(view: View) {
        view.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN ->
                    v.animate().scaleX(0.96f).scaleY(0.96f).setDuration(100).setInterpolator(standard).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    v.animate().scaleX(1f).scaleY(1f).setDuration(Spring.MS).setInterpolator(press).start()
            }
            false
        }
    }
}

/** Content that opens and closes by height on the move spring, fading as it goes. */
internal class Fold(context: Context) : FrameLayout(context) {
    private var fraction = 0f
    private var running: ValueAnimator? = null

    init {
        visibility = GONE
    }

    fun set(open: Boolean, animate: Boolean) {
        running?.cancel()
        val to = if (open) 1f else 0f
        if (open) visibility = VISIBLE
        if (!animate) {
            fraction = to
            alpha = to
            visibility = if (open) VISIBLE else GONE
            requestLayout()
            return
        }
        animate().alpha(to).setDuration(250).setInterpolator(Motion.standard).start()
        running = ValueAnimator.ofFloat(fraction, to).apply {
            duration = Spring.MS
            interpolator = Motion.move
            addUpdateListener {
                fraction = it.animatedValue as Float
                if (!open && fraction <= 0.001f) visibility = GONE
                requestLayout()
            }
            start()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        setMeasuredDimension(measuredWidth, (measuredHeight * fraction.coerceAtLeast(0f)).roundToInt())
    }
}

/** One day's calls, with a line down the left and a dot in the result's colour beside each. Children set [tag] to it. */
internal class Timeline(context: Context, private val lineColor: Int, private val ringColor: Int) : LinearLayout(context) {
    private val dp = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        orientation = VERTICAL
        setPadding((26 * dp).roundToInt(), 0, 0, 0)
        setWillNotDraw(false)
        clipToPadding = false
    }

    override fun onDraw(canvas: Canvas) {
        if (childCount == 0) return
        val x = 9 * dp
        // Level with the first line of each entry.
        fun dotY(child: View) = child.top + 20 * dp
        paint.color = lineColor
        canvas.drawRect(x - dp, dotY(getChildAt(0)), x + dp, dotY(getChildAt(childCount - 1)), paint)
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            paint.color = ringColor
            canvas.drawCircle(x, dotY(child), 11 * dp, paint)
            paint.color = child.tag as? Int ?: lineColor
            canvas.drawCircle(x, dotY(child), 7 * dp, paint)
        }
    }
}
