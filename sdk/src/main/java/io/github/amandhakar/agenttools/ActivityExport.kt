package io.github.amandhakar.agenttools

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Hands the exported log to the app the user picks in the share sheet. Not exported: only that app may read it. */
class AgentExportProvider : FileProvider()

/** The activity log as a CSV file, made only when the user taps Export. */
internal object ActivityExport {
    private const val DIR = "agent_tools_export"
    private val COLUMNS = listOf("Time", "Agent app", "Tool", "Reason", "Sent", "Result", "Reply", "Error", "Took (ms)")

    /** The words the screen and the file use for an outcome. */
    fun resultWord(outcome: String): String = when (outcome) {
        AgentActivityLog.DONE -> "Done"
        AgentActivityLog.ERROR -> "Failed"
        AgentActivityLog.DECLINED -> "Declined"
        AgentActivityLog.NO_ANSWER -> "No answer"
        AgentActivityLog.NOT_ALLOWED -> "Not allowed"
        else -> outcome
    }

    fun csv(rows: List<Pair<AgentActivityLog.Entry, AgentActivityLog.Details?>>): String {
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val out = StringBuilder()
        fun line(cells: List<String>) {
            cells.joinTo(out, ",") { cell(it) }
            out.append("\r\n")
        }
        line(COLUMNS)
        for ((e, d) in rows) {
            line(listOf(
                time.format(Date(e.time)), e.agentLabel.ifEmpty { e.agentPackage }, e.tool, e.reason,
                d?.sent ?: e.arguments, resultWord(e.outcome), d?.reply.orEmpty(), e.message, e.durationMs.toString(),
            ))
        }
        return out.toString()
    }

    /**
     * Quoted as CSV asks. Replies can hold other people's words (a contact's name, a message), so a cell that a
     * spreadsheet would run as a formula is made plain text with a leading apostrophe.
     */
    fun cell(s: String): String {
        val safe = if (s.isNotEmpty() && s[0] in "=+-@\t\r") "'$s" else s
        return if (safe.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"${safe.replace("\"", "\"\"")}\"" else safe
    }

    fun fileName(appLabel: String): String {
        val slug = appLabel.lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { "app" }
        return "$slug-agent-activity.csv"
    }

    /** Writes the file; reads every call's details, so run it off the main thread. */
    fun write(context: Context, appLabel: String): File {
        val rows = AgentActivityLog.all(context).map { it to AgentActivityLog.details(context, it) }
        clear(context)
        val dir = File(context.cacheDir, DIR).apply { mkdirs() }
        // The mark at the start tells Excel the file is UTF-8.
        return File(dir, fileName(appLabel)).apply { writeText("\uFEFF" + csv(rows)) }
    }

    /** The share sheet for a file made by [write]. */
    fun share(context: Context, file: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.agenttools.export", file)
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/csv")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(file.name, uri)
        return Intent.createChooser(send, "Export activity").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    fun clear(context: Context) {
        File(context.cacheDir, DIR).deleteRecursively()
    }
}
