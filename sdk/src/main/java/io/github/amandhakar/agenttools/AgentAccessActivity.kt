package io.github.amandhakar.agenttools

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.text.TextUtils
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.Window
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.WindowCompat
import java.util.Date
import kotlin.math.roundToInt

/**
 * The Agent access screen every tool app shares: the agent apps the user allowed or refused, each with Remove, and
 * what they did, on a timeline with the agent's reason first. A tap opens a call's full details. Export shares the
 * whole log as a CSV file, and Clear erases it.
 */
class AgentAccessActivity : Activity() {
    private lateinit var scroll: ScrollView
    private lateinit var agentsBox: LinearLayout
    private lateinit var activityHeader: LinearLayout
    private lateinit var logBox: LinearLayout

    private var log: List<AgentActivityLog.Entry> = emptyList()
    private var shown = 0
    private var wanted = PAGE
    private var lastDay: String? = null
    private var lastGroup: Timeline? = null
    /** Calls the user has opened, by [keyOf]. */
    private val open = HashSet<String>()
    private var exporting = false

    override fun attachBaseContext(base: Context) {
        if (!base.resources.getBoolean(R.bool.agent_tools_dark_only)) return super.attachBaseContext(base)
        val dark = Configuration(base.resources.configuration)
        dark.uiMode = (dark.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_YES
        super.attachBaseContext(base.createConfigurationContext(dark))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (resources.getBoolean(R.bool.agent_tools_secure)) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        savedInstanceState?.getStringArrayList(STATE_OPEN)?.let { open.addAll(it) }
        wanted = savedInstanceState?.getInt(STATE_SHOWN, PAGE) ?: PAGE

        val column = column().apply {
            setPadding(px(14), px(8), px(14), px(24))
        }
        column.addView(topBar())
        val app = applicationInfo.loadLabel(packageManager)
        column.addView(text("Agent apps that asked to use $app. Remove one and it has to ask you again.", 14f, dim()).apply {
            setPadding(px(4), px(4), px(4), 0)
        })
        column.addView(sectionRow(section("Agent apps")), params(top = 14))
        agentsBox = column()
        column.addView(agentsBox)
        activityHeader = sectionRow(section("Activity"))
        column.addView(activityHeader, params(top = 14))
        logBox = column()
        column.addView(logBox)

        scroll = ScrollView(this).apply {
            addView(column)
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            // Apps on Android 15 draw edge to edge, so keep clear of the status and navigation bars ourselves.
            setOnApplyWindowInsetsListener { v, insets ->
                if (Build.VERSION.SDK_INT >= 30) {
                    val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                    v.setPadding(b.left, b.top, b.right, b.bottom)
                } else {
                    @Suppress("DEPRECATION")
                    v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                        insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
                }
                insets
            }
            setOnScrollChangeListener { _, _, y, _, _ ->
                if (shown < log.size && y + height > column.height - px(600)) showMore(shown + PAGE)
            }
        }
        setContentView(scroll)
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }
    }

    /** Calls may have arrived while the screen was away. */
    override fun onResume() {
        super.onResume()
        renderAgents()
        renderLog()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList(STATE_OPEN, ArrayList(open))
        outState.putInt(STATE_SHOWN, shown)
    }

    // The agent apps

    private fun renderAgents() {
        agentsBox.removeAllViews()
        val entries = Access.all(this)
        if (entries.isEmpty()) {
            agentsBox.addView(empty(R.drawable.agent_tools_bot, "No agent app has asked yet."))
            return
        }
        val card = column().apply {
            background = rounded(color(R.color.agent_tools_surface), 16)
            clipToOutline = true
        }
        entries.forEachIndexed { i, e ->
            val row = column()
            if (i > 0) row.addView(divider())
            val line = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = px(64)
                setPadding(px(16), px(10), px(6), px(10))
            }
            line.addView(ImageView(this).apply { setImageDrawable(appIcon(e.packageName)) },
                LinearLayout.LayoutParams(px(40), px(40)).apply { marginEnd = px(12) })
            val names = column()
            names.addView(text(appLabel(e.packageName, e.label), 15f, font = bold()))
            val since = DateUtils.formatDateTime(this, e.at, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH)
            names.addView(text("${if (e.allowed) "Allowed" else "Not allowed"} since $since", 12f, dim()))
            line.addView(names, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            line.addView(textButton("Remove", color(R.color.agent_tools_error)) { button ->
                button.isEnabled = false
                Access.remove(this, e.key)
                collapse(row) { renderAgents() }
            }.apply { contentDescription = "Remove ${appLabel(e.packageName, e.label)}" })
            row.addView(line)
            card.addView(row)
        }
        agentsBox.addView(card)
    }

    private fun collapse(view: View, then: () -> Unit) {
        val from = view.height
        view.animate().alpha(0f).setDuration(100).setInterpolator(Motion.exit).withEndAction {
            ValueAnimator.ofInt(from, 0).apply {
                duration = 350
                interpolator = Motion.standard
                addUpdateListener {
                    view.layoutParams = view.layoutParams.apply { height = it.animatedValue as Int }
                    if (it.animatedFraction == 1f) view.post(then)
                }
                start()
            }
        }.start()
    }

    // The activity log

    private fun renderLog() {
        log = AgentActivityLog.all(this)
        // Export and Clear, only when there is something to export or clear.
        while (activityHeader.childCount > 1) activityHeader.removeViewAt(1)
        if (log.isNotEmpty()) {
            activityHeader.addView(textButton("Export", accent()) { export() })
            activityHeader.addView(textButton("Clear", accent()) { confirmClear() })
        }
        logBox.removeAllViews()
        lastDay = null
        lastGroup = null
        shown = 0
        if (log.isEmpty()) {
            logBox.addView(empty(R.drawable.agent_tools_history,
                "No calls yet. Each call an agent app makes shows here: which tool, when and why."))
        } else {
            showMore(maxOf(wanted, PAGE))
        }
    }

    /** Adds calls until [upTo] are on screen, so a long log doesn't build hundreds of views at once. */
    private fun showMore(upTo: Int) {
        for (entry in log.subList(shown, minOf(upTo, log.size))) {
            val day = dayName(entry.time)
            if (day != lastDay) {
                lastDay = day
                logBox.addView(text(day, 12f, dim(), bold()).apply { setPadding(px(4), px(8), px(4), px(4)) })
                lastGroup = Timeline(this, color(R.color.agent_tools_divider), color(R.color.agent_tools_bg))
                logBox.addView(lastGroup)
            }
            lastGroup?.addView(call(entry))
        }
        shown = minOf(upTo, log.size)
        wanted = shown
    }

    private fun call(e: AgentActivityLog.Entry): View {
        val statusColor = color(
            when (e.outcome) {
                AgentActivityLog.DONE -> R.color.agent_tools_ok
                AgentActivityLog.ERROR -> R.color.agent_tools_error
                else -> R.color.agent_tools_warn
            },
        )
        val box = column().apply { tag = statusColor }
        val key = keyOf(e)
        val fold = Fold(this)

        val head = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = px(60)
            setPadding(0, px(8), px(4), px(8))
            background = ripple(null, 12)
            isClickable = true
            isFocusable = true
        }
        val main = column()
        val title = plainName(e.tool)
        main.addView(text(e.reason.ifEmpty { title }, 16f, font = semibold()))
        if (e.outcome == AgentActivityLog.ERROR && e.message.isNotEmpty()) {
            main.addView(text(e.message, 13f, color(R.color.agent_tools_error)).apply {
                maxLines = 3
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, px(2), 0, 0)
            })
        }
        val meta = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, px(4), 0, 0)
        }
        meta.addView(tinted(statusIcon(e.outcome), statusColor), LinearLayout.LayoutParams(px(14), px(14)).apply { marginEnd = px(5) })
        meta.addView(text(ActivityExport.resultWord(e.outcome), 12f, statusColor, bold()))
        val time = DateFormat.getTimeFormat(this).format(Date(e.time))
        meta.addView(text(if (e.reason.isEmpty()) time else "$title · $time", 12f, dim()).apply { setPadding(px(8), 0, 0, 0) })
        main.addView(meta)
        head.addView(main, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        val chevron = tinted(R.drawable.agent_tools_chevron, color(R.color.agent_tools_outline))
        head.addView(chevron, LinearLayout.LayoutParams(px(16), px(16)).apply { marginStart = px(10) })

        fun show(isOpen: Boolean, animate: Boolean) {
            // Details are read and built the first time the call is opened.
            if (isOpen && fold.childCount == 0) fold.addView(details(e, statusColor))
            fold.set(isOpen, animate)
            if (animate) {
                chevron.animate().rotation(if (isOpen) 180f else 0f).setDuration(Spring.MS).setInterpolator(Motion.move).start()
            } else {
                chevron.rotation = if (isOpen) 180f else 0f
            }
            if (Build.VERSION.SDK_INT >= 30) head.stateDescription = if (isOpen) "Open" else "Closed"
        }
        head.setOnClickListener {
            val isOpen = key !in open
            if (isOpen) open.add(key) else open.remove(key)
            show(isOpen, true)
        }
        Motion.pressable(head)
        box.addView(head)
        box.addView(fold)
        if (key in open) show(true, false)
        return box
    }

    private fun details(e: AgentActivityLog.Entry, statusColor: Int): View {
        val kept = AgentActivityLog.details(this, e)
        val card = column().apply {
            background = rounded(color(R.color.agent_tools_surface), 16)
            setPadding(px(14), px(6), px(14), px(14))
        }
        fun row(name: String, value: String, valueColor: Int = color(R.color.agent_tools_text)) {
            val line = LinearLayout(this).apply { setPadding(0, px(6), 0, px(6)) }
            line.addView(text(name, 13f, dim()), LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = px(14) })
            line.addView(text(value, 13f, valueColor).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            card.addView(line)
            card.addView(divider())
        }
        row("Tool", plainName(e.tool))
        row("Agent app", appLabel(e.agentPackage, e.agentLabel))
        row("When", "${dayName(e.time)}, ${DateFormat.getTimeFormat(this).format(Date(e.time))}")
        row("Took", "${e.durationMs} ms")
        row("Result", ActivityExport.resultWord(e.outcome), statusColor)

        fun label(s: String) = card.addView(text(s, 12f, dim()).apply { setPadding(0, px(10), 0, px(4)) })
        fun block(s: String) = card.addView(text(s, 12f, dim()).apply {
            typeface = Typeface.MONOSPACE
            background = rounded(color(R.color.agent_tools_container), 12)
            setPadding(px(10), px(8), px(10), px(8))
            setTextIsSelectable(true)
        })
        if (e.message.isNotEmpty()) {
            label(if (e.outcome == AgentActivityLog.ERROR) "Error" else "Why it didn't run")
            card.addView(text(e.message, 13f, statusColor))
        }
        label("What was sent")
        block(kept?.sent ?: e.arguments)
        label("What came back")
        if (kept == null) card.addView(text("Not kept for this call.", 13f, dim())) else block(kept.reply)

        return FrameLayout(this).apply {
            setPadding(0, px(2), 0, px(10))
            addView(card)
        }
    }

    private fun export() {
        if (exporting) return
        exporting = true
        val context = applicationContext
        val label = applicationInfo.loadLabel(packageManager).toString()
        Thread {
            val file = runCatching { ActivityExport.write(context, label) }.getOrNull()
            runOnUiThread {
                exporting = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                val shared = file != null && runCatching { startActivity(ActivityExport.share(this, file)) }.isSuccess
                if (!shared) Toast.makeText(this, "Couldn't export the activity.", Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    private fun confirmClear() {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val content = column().apply {
            background = rounded(color(R.color.agent_tools_container_high), 28)
            setPadding(px(22), px(22), px(22), px(16))
        }
        content.addView(text("Clear activity?", 20f, font = title()).apply { setPadding(0, 0, 0, px(6)) })
        content.addView(text("The list of what agent apps did is erased for good.", 14f, dim()))
        val buttons = LinearLayout(this).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setPadding(0, px(14), 0, 0)
        }
        buttons.addView(textButton("Cancel", accent()) { dialog.dismiss() })
        buttons.addView(textButton("Clear activity", color(R.color.agent_tools_bg)) {
            AgentActivityLog.clear(this)
            open.clear()
            wanted = PAGE
            dialog.dismiss()
            renderLog()
            appear(logBox)
        }.apply {
            background = ripple(rounded(color(R.color.agent_tools_error), 22), 22)
            setPadding(px(18), 0, px(18), 0)
        }, LinearLayout.LayoutParams(WRAP_CONTENT, px(44)).apply { marginStart = px(6) })
        content.addView(buttons)
        dialog.setContentView(content)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(0))
            setDimAmount(0.5f)
        }
        dialog.show()
        dialog.window?.setLayout(resources.displayMetrics.widthPixels - px(48), WRAP_CONTENT)
        content.alpha = 0f
        content.scaleX = 0.9f
        content.scaleY = 0.9f
        content.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(250).setInterpolator(Motion.enter).start()
    }

    private fun appear(view: View) {
        view.alpha = 0f
        view.animate().alpha(1f).setDuration(250).setInterpolator(Motion.standard).start()
    }

    // Parts

    private fun topBar(): View = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = px(48)
        val back = tinted(R.drawable.agent_tools_back, color(R.color.agent_tools_text)).apply {
            setPadding(px(12), px(12), px(12), px(12))
            background = ripple(null, 24)
            contentDescription = "Back"
            isClickable = true
            isFocusable = true
            setOnClickListener { finish() }
        }
        Motion.pressable(back)
        addView(back, LinearLayout.LayoutParams(px(48), px(48)).apply { marginStart = -px(8); marginEnd = px(4) })
        addView(text("Agent access", 24f, font = title()).apply {
            if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
        })
    }

    private fun section(label: String) = text(label, 12f, accent(), bold()).apply {
        if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
    }

    private fun sectionRow(label: TextView) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = px(48)
        setPadding(px(4), 0, 0, 0)
        addView(label, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
    }

    private fun textButton(label: String, textColor: Int, onClick: (View) -> Unit) = text(label, 14f, textColor, bold()).apply {
        gravity = Gravity.CENTER
        minHeight = px(48)
        minWidth = px(48)
        setPadding(px(10), 0, px(10), 0)
        background = ripple(null, 24)
        isClickable = true
        isFocusable = true
        setOnClickListener(onClick)
        Motion.pressable(this)
    }

    private fun empty(icon: Int, message: String): View = column().apply {
        gravity = Gravity.CENTER_HORIZONTAL
        background = rounded(color(R.color.agent_tools_surface), 16)
        setPadding(px(24), px(26), px(24), px(26))
        val picture = tinted(icon, accent()).apply {
            setPadding(px(14), px(14), px(14), px(14))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor((accent() and 0x00FFFFFF) or (0x29 shl 24))
            }
        }
        addView(picture, LinearLayout.LayoutParams(px(56), px(56)).apply { bottomMargin = px(12) })
        addView(text(message, 14f, dim()).apply { gravity = Gravity.CENTER })
    }

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun params(top: Int) = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(top) }

    private fun divider() = View(this).apply {
        setBackgroundColor(color(R.color.agent_tools_divider))
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, maxOf(1, px(1)))
    }

    private fun text(s: CharSequence, sizeSp: Float, textColor: Int = color(R.color.agent_tools_text), font: Typeface = regular()) =
        TextView(this).apply {
            text = s
            typeface = font
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
            setTextColor(textColor)
        }

    private fun tinted(icon: Int, tint: Int) = ImageView(this).apply {
        setImageResource(icon)
        imageTintList = ColorStateList.valueOf(tint)
    }

    private fun rounded(fill: Int, radius: Int) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = px(radius).toFloat()
    }

    private fun ripple(content: Drawable?, radius: Int) = RippleDrawable(
        ColorStateList.valueOf((color(R.color.agent_tools_text) and 0x00FFFFFF) or (0x1A shl 24)),
        content, rounded(-1, radius),
    )

    private fun color(id: Int) = getColor(id)
    private fun accent() = color(R.color.agent_tools_accent)
    private fun dim() = color(R.color.agent_tools_text_dim)

    private fun regular() = resources.getFont(R.font.agent_tools_manrope_regular)
    private fun semibold() = resources.getFont(R.font.agent_tools_manrope_semibold)
    private fun bold() = resources.getFont(R.font.agent_tools_manrope_bold)
    private fun title() = resources.getFont(R.font.agent_tools_outfit_bold)

    private fun px(dp: Int) = (dp * resources.displayMetrics.density).roundToInt()

    private fun statusIcon(outcome: String) = when (outcome) {
        AgentActivityLog.DONE -> R.drawable.agent_tools_tick
        AgentActivityLog.ERROR -> R.drawable.agent_tools_cross
        AgentActivityLog.NO_ANSWER -> R.drawable.agent_tools_clock
        else -> R.drawable.agent_tools_dash
    }

    private fun dayName(time: Long): String = when {
        DateUtils.isToday(time) -> "Today"
        DateUtils.isToday(time + DateUtils.DAY_IN_MILLIS) -> "Yesterday"
        else -> DateUtils.formatDateTime(this, time,
            DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_ALL)
    }

    /** "find_photos" as "Find photos". */
    private fun plainName(tool: String): String =
        tool.replace(Regex("[_-]+"), " ").trim().replaceFirstChar { it.uppercase() }

    private fun keyOf(e: AgentActivityLog.Entry) = e.id.ifEmpty { "${e.time} ${e.tool}" }

    private fun appLabel(pkg: String, saved: String): String = try {
        packageManager.getApplicationInfo(pkg, 0).loadLabel(packageManager).toString()
    } catch (_: PackageManager.NameNotFoundException) {
        saved.ifEmpty { pkg }
    }

    private fun appIcon(pkg: String): Drawable = try {
        packageManager.getApplicationIcon(pkg)
    } catch (_: PackageManager.NameNotFoundException) {
        packageManager.defaultActivityIcon
    }

    private companion object {
        const val PAGE = 40
        const val STATE_OPEN = "open"
        const val STATE_SHOWN = "shown"
    }
}
