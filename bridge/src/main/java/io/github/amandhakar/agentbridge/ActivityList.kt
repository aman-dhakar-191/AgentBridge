package io.github.amandhakar.agentbridge

import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.amandhakar.agenttools.AgentActivityLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** "contacts__search_contacts" as ("Search contacts", "Contacts"). */
internal fun toolWords(publicName: String): Pair<String, String> {
    val app = publicName.substringBefore("__", "")
    val tool = publicName.substringAfter("__")
    fun words(s: String) = s.replace('_', ' ').replaceFirstChar { it.uppercase() }
    return words(tool) to if (app == "bridge") "Agent Bridge" else words(app)
}

/** "Today", "Yesterday" or the date. */
internal fun dayLabel(at: Long, now: Long = System.currentTimeMillis()): String {
    val day = SimpleDateFormat("yyyyMMdd", Locale.US)
    val yesterday = Calendar.getInstance().apply { timeInMillis = now; add(Calendar.DAY_OF_YEAR, -1) }.timeInMillis
    return when (day.format(Date(at))) {
        day.format(Date(now)) -> "Today"
        day.format(Date(yesterday)) -> "Yesterday"
        else -> SimpleDateFormat("d MMMM", Locale.getDefault()).format(Date(at))
    }
}

/** How a call ended, in one word, for the list. */
internal fun outcomeWord(outcome: String): String = when (outcome) {
    AgentActivityLog.DONE -> "Done"
    AgentActivityLog.DECLINED -> "Declined"
    AgentActivityLog.NO_ANSWER -> "No answer"
    AgentActivityLog.NOT_ALLOWED -> "Not allowed"
    else -> "Failed"
}

/**
 * The bridge's activity log, reason first: why the agent called, then how it went; tap for the rest. The entry that
 * started at [focus] opens and scrolls into view.
 */
@Composable
fun ColumnScope.ActivitySection(focus: Long, onFocused: () -> Unit) {
    val ctx = LocalContext.current
    val calls by BridgeState.activity.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { ActivityLog.load(ctx) } }
    var shown by rememberSaveable { mutableIntStateOf(20) }
    var askClear by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("Activity", Modifier.weight(1f).padding(start = 4.dp), style = MaterialTheme.typography.titleLarge)
        if (calls.isNotEmpty()) {
            TextButton(onClick = {
                scope.launch {
                    try {
                        val share = withContext(Dispatchers.IO) { AgentActivityLog.export(ctx, "Agent Bridge") }
                        ctx.startActivity(share)
                    } catch (e: Exception) {
                        Toast.makeText(ctx, "Couldn't export: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }) { Text("Export") }
            TextButton(onClick = { askClear = true }) { Text("Clear") }
        }
    }
    if (calls.isEmpty()) {
        Text("Every tool call an agent makes through the connector shows here, with its reason.",
            Modifier.padding(start = 4.dp), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    val focused = calls.indexOfFirst { it.time == focus }
    var day = ""
    for (c in calls.take(maxOf(shown, focused + 1))) {
        val d = dayLabel(c.time)
        if (d != day) {
            day = d
            SectionLabel(d)
        }
        CallCard(c, focus = c.time == focus, onFocused = onFocused)
    }
    if (calls.size > shown) TextButton(onClick = { shown += 30 }) { Text("Show more") }

    if (askClear) {
        ConfirmDialog(
            "Clear activity?", "This erases the whole list from this phone. It can't be undone.", "Clear",
            onDismiss = { askClear = false },
        ) { ActivityLog.clear(ctx) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CallCard(c: AgentActivityLog.Entry, focus: Boolean, onFocused: () -> Unit) {
    val ctx = LocalContext.current
    var open by rememberSaveable("${c.time}:${c.tool}") { mutableStateOf(false) }
    val view = remember { BringIntoViewRequester() }
    LaunchedEffect(focus) {
        if (focus) {
            open = true
            delay(400) // let the screen and the card finish growing
            view.bringIntoView()
            onFocused()
        }
    }
    // What was sent and what came back are kept apart from the list, and read only for an open entry.
    val details by produceState<AgentActivityLog.Details?>(null, open, c.id) {
        value = if (open) withContext(Dispatchers.IO) { AgentActivityLog.details(ctx, c) } else value
    }
    val (tool, app) = toolWords(c.tool)
    val (icon, color) = when (c.outcome) {
        AgentActivityLog.DONE -> Icons.Filled.Check to LocalStateColors.current.ok
        AgentActivityLog.DECLINED, AgentActivityLog.NO_ANSWER, AgentActivityLog.NOT_ALLOWED ->
            Icons.Filled.Warning to LocalStateColors.current.warn
        else -> Icons.Filled.Close to MaterialTheme.colorScheme.error
    }
    val time = remember(c.time) { SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(c.time)) }
    BridgeCard(Modifier.bringIntoViewRequester(view), onClick = { open = !open }) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(c.reason.ifEmpty { tool }, style = MaterialTheme.typography.titleSmall)
            if (c.message.isNotEmpty()) Text(c.message, style = MaterialTheme.typography.bodyMedium, color = color)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, Modifier.size(16.dp), tint = color)
                Spacer(Modifier.width(4.dp))
                Text(outcomeWord(c.outcome), style = MaterialTheme.typography.labelMedium, color = color)
                Text(
                    " · $app, ${tool.lowercase()} · $time",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Fold(open) {
                Detail("Agent app", c.agentLabel)
                Detail("When", "${dayLabel(c.time)}, $time")
                Detail("Took", "${c.durationMs} ms")
                Payload("Sent", details?.sent ?: c.arguments)
                Payload("Came back", details?.reply.orEmpty())
            }
        }
    }
}

@Composable
private fun Detail(label: String, value: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun Payload(label: String, text: String) {
    if (text.length <= 2) return
    Text(label, style = MaterialTheme.typography.labelMedium)
    SelectionContainer {
        Text(text.take(4_000), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
    }
}
