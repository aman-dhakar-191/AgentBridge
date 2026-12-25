package io.github.amandhakar.agentbridge

import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** The Connector tab and the pages that open from it. */
@Composable
fun ConnectorTab(page: String, open: (String) -> Unit, focus: Long, onFocused: () -> Unit) {
    val back = { open("") }
    when (page) {
        "url" -> AddressPage(back)
        "setup" -> SetUpPage(back)
        "address" -> FixedAddressPage(back)
        "battery" -> BatteryPage(back)
        "popups" -> PopupsPage(back)
        "history" -> HelpPage(back)
        else -> ConnectorHome(open, focus, onFocused)
    }
}

/** The connection as it is now, read from the same state as the notification and the tile. */
@Composable
fun connectionNow(): Connection {
    val wantOn by BridgeState.wantOn.collectAsStateWithLifecycle()
    val serverOn by BridgeState.serverOn.collectAsStateWithLifecycle()
    val paused by BridgeState.paused.collectAsStateWithLifecycle()
    val online by BridgeState.online.collectAsStateWithLifecycle()
    val problem by BridgeState.problem.collectAsStateWithLifecycle()
    val base by BridgeState.publicBase.collectAsStateWithLifecycle()
    val live by BridgeState.addressLive.collectAsStateWithLifecycle()
    val down by BridgeState.addressDown.collectAsStateWithLifecycle()
    return Connection.of(wantOn, serverOn, paused, online, problem, base != null, live, down)
}

/** Counts up each time the screen comes back, so phone settings changed elsewhere are read again. */
@Composable
fun resumeCount(): Int {
    var count by remember { mutableIntStateOf(0) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) count++ }
        owner.lifecycle.addObserver(o)
        onDispose { owner.lifecycle.removeObserver(o) }
    }
    return count
}

@Composable
fun toneColor(tone: Connection.Tone) = when (tone) {
    Connection.Tone.GOOD -> LocalStateColors.current.ok
    Connection.Tone.WARN -> LocalStateColors.current.warn
    Connection.Tone.BAD -> MaterialTheme.colorScheme.error
    Connection.Tone.PLAIN -> MaterialTheme.colorScheme.outline
}

@Composable
private fun ConnectorHome(open: (String) -> Unit, focus: Long, onFocused: () -> Unit) {
    val ctx = LocalContext.current
    val view = LocalView.current
    val prefs = remember { Prefs(ctx) }
    val connection = connectionNow()
    val calls by BridgeState.activity.collectAsStateWithLifecycle()
    val runEvents by RunLog.events.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { RunLog.load(ctx) } }
    val resumed = resumeCount()
    val url = connectorUrlNow()

    // Starting normally takes seconds; a new address can take Cloudflare minutes to publish.
    var slow by remember { mutableStateOf(false) }
    LaunchedEffect(connection.starting) {
        slow = false
        if (connection.starting) { delay(15_000); slow = true }
    }

    // The stream plays from a start until its tick, or its red look, has been seen.
    val failed = connection.phase == Connection.Phase.PROBLEM || connection.phase == Connection.Phase.NOT_ANSWERING
    val stopped = connection.phase == Connection.Phase.OFF || connection.phase == Connection.Phase.PAUSED
    var stream by remember { mutableStateOf(connection.starting) }
    var before by remember { mutableStateOf(connection.phase) }
    // Each new start gets a new stream, also when "Try again" is tapped while the last one still shows red.
    var runs by remember { mutableIntStateOf(0) }
    LaunchedEffect(connection.phase) {
        val fresh = before == Connection.Phase.OFF || before == Connection.Phase.PROBLEM || before == Connection.Phase.PAUSED
        if (connection.starting && fresh) {
            stream = true
            runs++
        }
        if (stopped) stream = false
        before = connection.phase
    }

    Page("Agent Bridge") {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            val colour = if (connection.starting) MaterialTheme.colorScheme.primary else toneColor(connection.tone)
            if (stream && !stopped) {
                key(runs) {
                    LightStream(
                        connected = connection.phase == Connection.Phase.LIVE, failed = failed,
                        onClick = { BridgeService.stop(ctx) }, onDone = { stream = false },
                    )
                }
                Text(
                    "Tap the animation to turn it off", Modifier.padding(top = 12.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                PowerButton(connection, colour) {
                    if (Build.VERSION.SDK_INT >= 30) view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                    when (connection.phase) {
                        Connection.Phase.OFF -> BridgeService.start(ctx)
                        Connection.Phase.PROBLEM -> BridgeService.retry(ctx)
                        else -> BridgeService.stop(ctx)
                    }
                }
                Column(
                    Modifier.padding(top = 16.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(connection.title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                    val today = calls.count { dayLabel(it.time) == "Today" }
                    val lastStop = runEvents.firstOrNull { it.what == "Stopped" }
                    val why = when {
                        connection.starting && slow -> "This can take a few minutes. Claude can't reach you yet."
                        connection.phase == Connection.Phase.LIVE && today > 0 ->
                            "Address is live · " + if (today == 1) "1 action today" else "$today actions today"
                        connection.phase == Connection.Phase.OFF && lastStop != null ->
                            "Stopped at ${RunLog.time(lastStop.at)}: ${lastStop.why}."
                        else -> connection.detail
                    }
                    Text(why, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        when (connection.phase) {
                            Connection.Phase.OFF -> "Tap the button to turn it on"
                            Connection.Phase.PROBLEM -> "Tap the button to try again"
                            else -> "Tap the button to turn it off"
                        },
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            val wide = Modifier.fillMaxWidth().padding(top = 12.dp).heightIn(min = 48.dp)
            if (connection.canRetry) Button(onClick = { BridgeService.retry(ctx) }, wide) { Text("Try again") }
            if (connection.phase == Connection.Phase.PAUSED) OutlinedButton(onClick = { open("battery") }, wide) { Text("Battery settings") }
            // With no retry button and a problem, the big button is the way back; this turns it off.
            if (connection.phase == Connection.Phase.PROBLEM) TextButton(onClick = { BridgeService.stop(ctx) }) { Text("Turn off") }
        }

        if (prefs.secretChanged) {
            BridgeCard(onClick = { open("url") }) {
                Text(
                    "New address made. Copy it and paste it into Claude.", Modifier.padding(16.dp),
                    color = LocalStateColors.current.warn, style = MaterialTheme.typography.titleSmall,
                )
            }
        }

        BridgeCard {
            NavRow("Connector URL", url?.let { masked(it) } ?: "Shows once connected") { open("url") }
            HorizontalDivider()
            NavRow("Set up in Claude", "Three steps") { open("setup") }
            HorizontalDivider()
            val minutes = prefs.pauseAfterScreenOffMin
            val percent = prefs.pauseBelowBatteryPct
            val pauses = listOfNotNull(
                if (minutes > 0) "after $minutes min screen off" else null,
                if (percent > 0) "at $percent% battery" else null,
            )
            NavRow("Battery", if (pauses.isEmpty()) "Never pauses" else "Pauses " + pauses.joinToString(", or ")) { open("battery") }
            HorizontalDivider()
            val popUps = remember(resumed) {
                val nm = ctx.getSystemService(NotificationManager::class.java)
                nm.areNotificationsEnabled() && (nm.getNotificationChannel(BridgeService.ACTIONS_CHANNEL)?.importance ?: 0) >=
                    NotificationManager.IMPORTANCE_HIGH
            }
            NavRow("Pop-ups", if (popUps) "On" else "Off") { open("popups") }
            HorizontalDivider()
            NavRow("Fixed address", if (prefs.tunnelToken.isEmpty()) "Off" else prefs.tunnelHost.ifEmpty { "On" }) { open("address") }
            HorizontalDivider()
            NavRow("History", "Stops, pauses, tunnel log") { open("history") }
            val exempt = remember(resumed) {
                ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)
            }
            if (!exempt) {
                HorizontalDivider()
                NavRow("Leave out of battery saving", "So the phone doesn't close Agent Bridge") {
                    ctx.startActivity(
                        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}")),
                    )
                }
            }
        }

        ActivitySection(focus, onFocused)
    }
}
