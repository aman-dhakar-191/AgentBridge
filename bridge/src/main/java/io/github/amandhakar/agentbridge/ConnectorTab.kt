package io.github.amandhakar.agentbridge

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

/** The Connector tab: whether Claude can reach the phone, the address, and one row for each of the other pages. */
@Composable
internal fun ConnectorTab(page: String, open: (String) -> Unit) {
    val back = { open("") }
    when (page) {
        "activity" -> ActivityPage(back)
        "address" -> FixedAddressPage(back)
        "battery" -> {
            val ctx = LocalContext.current
            PageTitle("Battery", back)
            BatterySettings(remember { Prefs(ctx) })
        }
        "popups" -> {
            val serverOn by BridgeState.serverOn.collectAsStateWithLifecycle()
            PageTitle("Pop-ups", back)
            PopupSettings(serverOn)
        }
        "help" -> HelpPage(back)
        else -> ConnectorHome(open)
    }
}

@Composable
private fun ConnectorHome(open: (String) -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    val connection = connectionNow()
    val base by BridgeState.publicBase.collectAsStateWithLifecycle()
    val calls by BridgeState.activity.collectAsStateWithLifecycle()
    val runEvents by RunLog.events.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { RunLog.load(ctx); ActivityLog.load(ctx) } }
    var secretVersion by remember { mutableIntStateOf(0) }
    var secretChanged by remember { mutableStateOf(prefs.secretChanged) }
    var askNewSecret by rememberSaveable { mutableStateOf(false) }
    var showSteps by rememberSaveable { mutableStateOf(false) }

    Text("Connector for Claude", style = MaterialTheme.typography.titleLarge)
    StatusCard(connection, runEvents.firstOrNull { it.what == "Stopped" })

    // A fixed address is known even while paused, when there is no tunnel to ask.
    val address = base ?: prefs.tunnelHost.takeIf { it.isNotEmpty() && prefs.tunnelToken.isNotEmpty() }?.let { "https://$it" }
    val url = remember(address, secretVersion) { BridgeService.connectorUrl(ctx, address) }
    if (url != null) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Connector URL", fontWeight = FontWeight.Medium)
                if (secretChanged) {
                    Text(
                        "This is a new address. In Claude, open Settings, then Connectors, and replace the old one.",
                        color = MaterialTheme.colorScheme.tertiary, fontWeight = FontWeight.Medium,
                    )
                }
                SelectionContainer { Text(url, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
                val onCopy = {
                    copyAddress(ctx, url)
                    prefs.secretChanged = false
                    secretChanged = false
                }
                // One filled button on the screen: "Try again" takes it when something is wrong.
                if (connection.canRetry) OutlinedButton(onClick = onCopy) { Text("Copy") }
                else Button(onClick = onCopy) { Text("Copy") }
                Text(
                    "Keep it private: anyone with this URL can use the tools you allowed." +
                        if (prefs.tunnelToken.isEmpty()) " Without your own tunnel, the address changes each time the connector starts." else "",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }

    TextButton(onClick = { showSteps = !showSteps }) { Text(if (showSteps) "Hide how to add it to Claude" else "How to add it to Claude") }
    if (showSteps) {
        Text(
            "1. In Claude, open Settings, then Connectors.\n" +
                "2. Choose Add custom connector, name it Agent Bridge and paste the URL.\n" +
                "3. Ask Claude something like \"find my contact Ravi\".",
        )
    }

    Card(Modifier.fillMaxWidth()) {
        PageRow("Activity", if (calls.isEmpty()) "No calls yet" else if (calls.size == 1) "1 call" else "${calls.size} calls") { open("activity") }
        HorizontalDivider()
        PageRow(
            "Fixed address",
            if (prefs.tunnelToken.isEmpty()) "Off: the address changes on each start" else prefs.tunnelHost.ifEmpty { "On" },
        ) { open("address") }
        HorizontalDivider()
        val minutes = prefs.pauseAfterScreenOffMin
        PageRow("Battery", if (minutes == 0) "Stays on with the screen off" else "Pauses after $minutes min of screen off") { open("battery") }
        HorizontalDivider()
        PageRow("Pop-ups", "What shows while an agent uses an app") { open("popups") }
        HorizontalDivider()
        PageRow("Help and logs", "Recent stops and the tunnel log") { open("help") }
    }

    val pm = ctx.getSystemService(PowerManager::class.java)
    if (!pm.isIgnoringBatteryOptimizations(ctx.packageName)) {
        OutlinedButton(onClick = {
            ctx.startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}")),
            )
        }) { Text("Leave out of battery saving") }
    }
    TextButton(onClick = { askNewSecret = true }) { Text("Make a new URL secret", color = MaterialTheme.colorScheme.error) }

    if (askNewSecret) {
        AlertDialog(
            onDismissRequest = { askNewSecret = false },
            title = { Text("Make a new URL secret?") },
            text = {
                Text(
                    "The old address stops working at once. Claude can't reach your phone until you paste the new one " +
                        "into its connector settings.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    askNewSecret = false
                    prefs.newSecret()
                    prefs.secretChanged = true
                    secretChanged = true
                    secretVersion++
                }) { Text("Make new secret", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { askNewSecret = false }) { Text("Cancel") } },
        )
    }
}

/** The connector URL, marked private so Android's clipboard preview hides it. */
private fun copyAddress(ctx: Context, url: String) {
    val clip = ClipData.newPlainText("Connector URL", url)
    // ClipDescription.EXTRA_IS_SENSITIVE, by its value; older Android ignores it.
    clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
    ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
}

/** The connection as it is now, read from the same state as the notification and the tile. */
@Composable
private fun connectionNow(): Connection {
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

/** The switch, and in words and colour whether Claude can reach the phone. */
@Composable
private fun StatusCard(c: Connection, lastStop: RunLog.Event?) {
    val ctx = LocalContext.current
    val on = c.phase != Connection.Phase.OFF
    val colour = when (c.tone) {
        Connection.Tone.GOOD -> MaterialTheme.colorScheme.primary
        Connection.Tone.WARN -> MaterialTheme.colorScheme.tertiary
        Connection.Tone.BAD -> MaterialTheme.colorScheme.error
        Connection.Tone.PLAIN -> MaterialTheme.colorScheme.onSurface
    }
    Card(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth()
                .toggleable(on, role = Role.Switch) { if (it) BridgeService.start(ctx) else BridgeService.stop(ctx) }
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text(c.title, color = colour, style = MaterialTheme.typography.titleMedium)
                Text(c.detail, style = MaterialTheme.typography.bodyMedium)
            }
            Switch(checked = on, onCheckedChange = null)
        }
        if (lastStop != null && c.phase != Connection.Phase.PAUSED) {
            Text(
                "Last stopped at ${RunLog.time(lastStop.at)}: ${lastStop.why}.",
                Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (c.canRetry) {
            Button(
                onClick = { BridgeService.retry(ctx) },
                Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
            ) { Text("Try again") }
        }
    }
}

/** A row that opens a page, showing what it is set to now. */
@Composable
private fun PageRow(title: String, value: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 56.dp)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(value, style = MaterialTheme.typography.bodySmall)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
    }
}

@Composable
private fun PageTitle(title: String, back: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
        Text(title, style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
private fun FixedAddressPage(back: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    var token by rememberSaveable { mutableStateOf(prefs.tunnelToken) }
    var host by rememberSaveable { mutableStateOf(prefs.tunnelHost) }
    var saved by remember { mutableStateOf("") }

    PageTitle("Fixed address", back)
    Text(
        "With a free Cloudflare account and a domain on it: in Cloudflare's Zero Trust dashboard, create a tunnel, " +
            "add a public hostname (for example phone.yourdomain.com) with service http://127.0.0.1:${BridgeService.PORT}, " +
            "then paste the tunnel's token (or the whole install command) and the hostname here. The URL then stays the same.",
        style = MaterialTheme.typography.bodySmall,
    )
    OutlinedTextField(
        token, { token = it; saved = "" }, label = { Text("Tunnel token") }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        host, { host = it; saved = "" }, label = { Text("Hostname, e.g. phone.example.com") }, singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    Button(onClick = {
        prefs.tunnelToken = token
        prefs.tunnelHost = host
        val on = prefs.wantOn
        if (on) {
            BridgeService.stop(ctx, "Restarted to use your new tunnel settings")
            BridgeService.start(ctx)
        }
        saved = if (on) "Saved. The connector restarted." else "Saved."
    }) { Text("Save") }
    if (saved.isNotEmpty()) Text(saved, style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun ActivityPage(back: () -> Unit) {
    val ctx = LocalContext.current
    val calls by BridgeState.activity.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { ActivityLog.load(ctx) } }

    PageTitle("Activity", back)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            "Every tool call an agent made through the connector: which tool, when and why. Kept on this phone.",
            Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
        )
        if (calls.isNotEmpty()) TextButton(onClick = { ActivityLog.clear(ctx) }) { Text("Clear") }
    }
    if (calls.isEmpty()) Text("None yet.")
    val fmt = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
    for (c in calls.take(50)) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("${c.tool} · ${c.outcome}", fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodyMedium)
                if (c.reason.isNotEmpty()) Text("\u201c${c.reason}\u201d", style = MaterialTheme.typography.bodyMedium)
                Text("${c.agentLabel} · ${fmt.format(Date(c.time))} · ${c.durationMs} ms", style = MaterialTheme.typography.bodySmall)
                if (c.arguments.length > 2) Text(c.arguments, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                if (c.message.isNotEmpty()) Text(c.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun HelpPage(back: () -> Unit) {
    val ctx = LocalContext.current
    val serverOn by BridgeState.serverOn.collectAsStateWithLifecycle()
    val tunnel by BridgeState.tunnelStatus.collectAsStateWithLifecycle()
    val runEvents by RunLog.events.collectAsStateWithLifecycle()
    val log by BridgeState.tunnelLog.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { RunLog.load(ctx) } }

    PageTitle("Help and logs", back)
    Text("Local server: " + if (serverOn) "on (127.0.0.1:${BridgeService.PORT})" else "off", style = MaterialTheme.typography.bodySmall)
    Text("Tunnel: $tunnel", style = MaterialTheme.typography.bodySmall)
    Text("Recent stops and pauses", style = MaterialTheme.typography.titleMedium)
    if (runEvents.isEmpty()) Text("None yet.", style = MaterialTheme.typography.bodySmall)
    for (e in runEvents) Text("${RunLog.time(e.at)}  ${e.what}: ${e.why}", style = MaterialTheme.typography.bodySmall)
    Text("Tunnel log", style = MaterialTheme.typography.titleMedium)
    if (log.isEmpty()) Text("Nothing yet.", style = MaterialTheme.typography.bodySmall)
    SelectionContainer {
        Text(log.takeLast(60).joinToString("\n"), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun BatterySettings(prefs: Prefs) {
    val paused by BridgeState.paused.collectAsStateWithLifecycle()
    var screenMin by remember { mutableIntStateOf(prefs.pauseAfterScreenOffMin) }
    var batteryPct by remember { mutableIntStateOf(prefs.pauseBelowBatteryPct) }
    var awake by remember { mutableStateOf(prefs.keepAwakeAlways) }
    Text(
        "While paused, Claude can't reach your apps. Agent Bridge keeps the phone awake only while it answers a request." +
            (paused?.let { " Paused now ($it)." } ?: ""),
        style = MaterialTheme.typography.bodySmall,
    )
    Choice(
        "Pause after the screen is off for",
        listOf(0 to "Never", 15 to "15 min", 30 to "30 min", 60 to "1 hour", 120 to "2 hours"),
        screenMin,
    ) { screenMin = it; prefs.pauseAfterScreenOffMin = it }
    Choice(
        "Pause when battery is at or below",
        listOf(0 to "Never", 10 to "10%", 15 to "15%", 20 to "20%", 30 to "30%"),
        batteryPct,
    ) { batteryPct = it; prefs.pauseBelowBatteryPct = it }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Keep phone awake while on")
            Text("Uses more battery. Only if requests stop reaching the phone while it sleeps.", style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = awake, onCheckedChange = { awake = it; prefs.keepAwakeAlways = it })
    }
    Text("Tip: add the Agent Bridge tile in Quick Settings to turn it on or off with one tap.", style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun Choice(label: String, options: List<Pair<Int, String>>, value: Int, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Column {
            OutlinedButton(onClick = { open = true }) { Text(options.firstOrNull { it.first == value }?.second ?: "$value") }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                for ((v, name) in options) {
                    DropdownMenuItem(text = { Text(name) }, onClick = { open = false; onPick(v) })
                }
            }
        }
    }
}

/**
 * Whether agent actions can pop up, with the three phone settings that can stop them (all notifications, the
 * Agent actions category's pop-up, Live Updates) and a test. HyperOS can keep pop-ups off for a new category.
 */
@Composable
private fun PopupSettings(serverOn: Boolean) {
    val ctx = LocalContext.current
    val nm = ctx.getSystemService(android.app.NotificationManager::class.java)
    var check by remember { mutableIntStateOf(0) }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycle) {
        val o = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) check++ }
        lifecycle.lifecycle.addObserver(o)
        onDispose { lifecycle.lifecycle.removeObserver(o) }
    }
    val allowed = remember(check) { nm.areNotificationsEnabled() }
    val popUp = remember(check) {
        (nm.getNotificationChannel(BridgeService.ACTIONS_CHANNEL)?.importance ?: 0) >= android.app.NotificationManager.IMPORTANCE_HIGH
    }
    val live = remember(check) { if (Build.VERSION.SDK_INT >= 36) nm.canPostPromotedNotifications() else null }
    Text(
        "Notifications: ${if (allowed) "on" else "off"}\n" +
            "Agent actions pop-up: ${if (popUp) "on" else "off"}\n" +
            "Live Updates: ${when (live) { null -> "needs Android 16"; true -> "on"; false -> "off" }}",
        style = MaterialTheme.typography.bodyMedium,
    )
    Text(
        "If an action doesn't pop up, open Agent actions and turn on Floating notifications (HyperOS) or Pop on screen. " +
            "For the status bar chip and island, also turn on Live notifications.",
        style = MaterialTheme.typography.bodySmall,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = {
            val channel = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                .putExtra(Settings.EXTRA_CHANNEL_ID, BridgeService.ACTIONS_CHANNEL)
            try { ctx.startActivity(channel) } catch (_: Exception) {
                ctx.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName))
            }
        }) { Text("Agent actions") }
        OutlinedButton(onClick = {
            val promoted = Intent("android.settings.MANAGE_APP_PROMOTED_NOTIFICATIONS").putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
            try { ctx.startActivity(promoted) } catch (_: Exception) {
                ctx.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName))
            }
        }) { Text("Live notifications") }
    }
    val testContext = androidx.compose.ui.platform.LocalContext.current
    Button(onClick = {
        LiveActivity.test((testContext.applicationContext as BridgeApp).registry)
        android.widget.Toast.makeText(testContext, "Starting in 8 s. Switch to another app now to watch 3 test actions.", android.widget.Toast.LENGTH_LONG).show()
    }, enabled = serverOn) {
        Text(if (serverOn) "Test pop-up" else "Turn the connector on to test")
    }
    OutlinedButton(onClick = {
        PopupProbe.run(testContext)
        android.widget.Toast.makeText(testContext, "Starting in 8 s. Switch to another app now.", android.widget.Toast.LENGTH_LONG).show()
    }) { Text("Test like Island Lab") }
    Text("Test pop-up waits 8 s, then runs 3 sample actions 5 s apart, so you can go to another app or lock the screen to see them. Test like Island Lab runs a copy of Island Lab test I straight from this app.", style = MaterialTheme.typography.bodySmall)
}
