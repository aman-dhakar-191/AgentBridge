package io.github.amandhakar.agenttools

import android.app.Activity
import android.os.Bundle
import android.text.format.DateFormat
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Lists the agent apps the user allowed or refused, each with Remove. A removed app is asked again next time. */
class AgentAccessActivity : Activity() {
    private lateinit var list: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Agent access"
        val pad = (16 * resources.displayMetrics.density).toInt()
        list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        setContentView(ScrollView(this).apply { addView(list) })
        render()
    }

    private fun render() {
        list.removeAllViews()
        val pad = (8 * resources.displayMetrics.density).toInt()
        list.addView(TextView(this).apply {
            text = "AI agent apps that asked to use this app's tools. Remove one and it has to ask you again."
            setPadding(0, 0, 0, pad * 2)
        })
        val entries = Access.all(this)
        if (entries.isEmpty()) {
            list.addView(TextView(this).apply { text = "No agent app has asked yet." })
            return
        }
        for (e in entries) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, pad, 0, pad)
            }
            row.addView(TextView(this).apply {
                val state = if (e.allowed) "Allowed" else "Not allowed"
                text = "${e.label}\n$state since ${DateFormat.getMediumDateFormat(context).format(e.at)}\n${e.packageName}"
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            row.addView(Button(this).apply {
                text = "Remove"
                setOnClickListener {
                    Access.remove(this@AgentAccessActivity, e.key)
                    render()
                }
            })
            list.addView(row)
        }
    }
}
