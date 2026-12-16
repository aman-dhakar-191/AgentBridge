package io.github.amandhakar.agenttools

import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * The SDK's own screen for apps that don't draw one: agent apps the user allowed or refused, each with Remove,
 * and the activity log of their calls with Clear.
 */
class AgentAccessActivity : Activity() {
    private lateinit var list: LinearLayout
    private val dp get() = resources.displayMetrics.density

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        actionBar?.hide()
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply {
            addView(list)
            clipToPadding = false
            // Apps on Android 15 draw edge to edge, so keep clear of the status and navigation bars ourselves.
            setOnApplyWindowInsetsListener { v, insets ->
                val pad = (20 * dp).toInt()
                if (Build.VERSION.SDK_INT >= 30) {
                    val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                    v.setPadding(b.left + pad, b.top + pad, b.right + pad, b.bottom + pad)
                } else {
                    @Suppress("DEPRECATION")
                    v.setPadding(insets.systemWindowInsetLeft + pad, insets.systemWindowInsetTop + pad,
                        insets.systemWindowInsetRight + pad, insets.systemWindowInsetBottom + pad)
                }
                insets
            }
        }
        setContentView(scroll)
        render()
    }

    private fun attr(id: Int): Int {
        val tv = TypedValue()
        theme.resolveAttribute(id, tv, true)
        return if (tv.resourceId != 0) getColor(tv.resourceId) else tv.data
    }

    private fun text(s: CharSequence, sizeSp: Float, bold: Boolean = false, secondary: Boolean = false) = TextView(this).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        if (bold) typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        setTextColor(attr(if (secondary) android.R.attr.textColorSecondary else android.R.attr.textColorPrimary))
    }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val p = (16 * dp).toInt()
        setPadding(p, (8 * dp).toInt(), p, (8 * dp).toInt())
        background = GradientDrawable().apply {
            cornerRadius = 20 * dp
            setColor(attr(android.R.attr.colorBackgroundFloating))
        }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { bottomMargin = (16 * dp).toInt() }
    }

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setTextColor(attr(android.R.attr.colorAccent))
        background = GradientDrawable().apply {
            cornerRadius = 20 * dp
            setStroke((1 * dp).toInt(), attr(android.R.attr.colorAccent))
            setColor(0)
        }
        backgroundTintList = null
        minHeight = 0
        minimumHeight = 0
        val h = (14 * dp).toInt()
        setPadding(h, (6 * dp).toInt(), h, (6 * dp).toInt())
        setOnClickListener { onClick() }
    }

    private fun section(label: String) = text(label, 14f, bold = true).apply {
        setTextColor(attr(android.R.attr.colorAccent))
        setPadding((4 * dp).toInt(), (8 * dp).toInt(), 0, (8 * dp).toInt())
    }

    private fun render() {
        list.removeAllViews()
        list.addView(text("Agent access", 28f).apply { setPadding(0, 0, 0, (8 * dp).toInt()) })
        list.addView(text(
            "AI agent apps that asked to use ${applicationInfo.loadLabel(packageManager)}'s tools. Remove one and it has to ask you again.",
            14f, secondary = true,
        ).apply { setPadding(0, 0, 0, (16 * dp).toInt()) })

        list.addView(section("Agent apps"))
        val entries = Access.all(this)
        val agents = card()
        if (entries.isEmpty()) agents.addView(text("No agent app has asked yet.", 15f, secondary = true).apply {
            setPadding(0, (8 * dp).toInt(), 0, (8 * dp).toInt())
        })
        for (e in entries) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, (10 * dp).toInt(), 0, (10 * dp).toInt())
            }
            val size = (40 * dp).toInt()
            row.addView(ImageView(this).apply {
                setImageDrawable(icon(e.packageName))
                layoutParams = LinearLayout.LayoutParams(size, size).apply { marginEnd = (16 * dp).toInt() }
            })
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            col.addView(text(label(e.packageName, e.label), 16f))
            val state = if (e.allowed) "Allowed" else "Not allowed"
            col.addView(text("$state since ${DateFormat.getMediumDateFormat(this).format(e.at)}", 13f, secondary = true))
            row.addView(col)
            row.addView(button("Remove") {
                Access.remove(this, e.key)
                render()
            })
            agents.addView(row)
        }
        list.addView(agents)

        val log = AgentActivityLog.all(this)
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(section("Activity").apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        if (log.isNotEmpty()) header.addView(button("Clear") {
            AgentActivityLog.clear(this)
            render()
        })
        list.addView(header)
        val activity = card()
        if (log.isEmpty()) activity.addView(text("No calls yet. Each call an agent app makes shows here: which tool, when and why.", 15f, secondary = true).apply {
            setPadding(0, (8 * dp).toInt(), 0, (8 * dp).toInt())
        })
        for (a in log.take(100)) {
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, (10 * dp).toInt(), 0, (10 * dp).toInt())
            }
            col.addView(text("${a.tool} · ${a.outcome}", 15f))
            if (a.reason.isNotEmpty()) col.addView(text("“${a.reason}”", 14f))
            val time = DateUtils.getRelativeDateTimeString(this, a.time, DateUtils.MINUTE_IN_MILLIS, DateUtils.WEEK_IN_MILLIS, 0)
            col.addView(text("${label(a.agentPackage, a.agentLabel)} · $time · ${a.durationMs} ms", 13f, secondary = true))
            if (a.arguments.length > 2) col.addView(text(a.arguments, 12f, secondary = true).apply { typeface = Typeface.MONOSPACE })
            if (a.message.isNotEmpty()) col.addView(text(a.message, 13f, secondary = true))
            activity.addView(col)
        }
        list.addView(activity)
    }

    private fun label(pkg: String, saved: String): String = try {
        packageManager.getApplicationInfo(pkg, 0).loadLabel(packageManager).toString()
    } catch (_: PackageManager.NameNotFoundException) {
        saved.ifEmpty { pkg }
    }

    private fun icon(pkg: String) = try {
        packageManager.getApplicationIcon(pkg)
    } catch (_: PackageManager.NameNotFoundException) {
        packageManager.defaultActivityIcon
    }
}
