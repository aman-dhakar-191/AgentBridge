package io.github.amandhakar.agentbridge

import android.app.NotificationManager
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch

/** The secret address: hidden until you ask, copied without showing, and replaced only after a yes. */
@Composable
fun AddressPage(back: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    val connection = connectionNow()
    var version by remember { mutableIntStateOf(0) }
    var shown by rememberSaveable { mutableStateOf(false) }
    var ask by rememberSaveable { mutableStateOf(false) }
    var changed by remember { mutableStateOf(prefs.secretChanged) }
    val url = connectorUrlNow(version)
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    Page("Connector URL", onBack = back, snackbar = snackbar) {
        if (changed) {
            Text(
                "This is a new address. In Claude, open Settings, then Connectors, and replace the old one.",
                color = LocalStateColors.current.warn, style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (url == null) {
            Text("There is no address until the connector connects.", style = MaterialTheme.typography.bodyMedium)
        } else {
            BridgeCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SelectionContainer {
                        Text(if (shown) url else masked(url), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = { shown = !shown }) { Text(if (shown) "Hide" else "Show") }
                }
            }
            Button(
                onClick = {
                    copy(ctx, "Connector URL", url, secret = true)
                    prefs.secretChanged = false
                    changed = false
                    scope.launch { snackbar.showSnackbar("Address copied") }
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) { Text("Copy address") }
            if (connection.phase != Connection.Phase.LIVE) {
                Text("Add it to Claude only once the connector says Claude can reach your apps.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text(
            "Keep it private: anyone with this URL can use the tools you allowed." +
                if (prefs.tunnelToken.isEmpty()) " Without a fixed address, it changes each time the connector starts." else "",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onClick = { ask = true }, Modifier.heightIn(min = 48.dp)) {
            Text("Make a new URL", color = MaterialTheme.colorScheme.error)
        }
    }

    if (ask) {
        ConfirmDialog(
            "Make a new URL?",
            "Claude stops reaching your phone until you paste the new address into its connector settings.",
            "Make new URL",
            onDismiss = { ask = false },
        ) {
            prefs.newSecret()
            prefs.secretChanged = true
            changed = true
            version++
        }
    }
}

/** The address now. A fixed one is known even while there is no tunnel to ask. */
@Composable
fun connectorUrlNow(version: Int = 0): String? {
    val ctx = LocalContext.current
    val base by BridgeState.publicBase.collectAsStateWithLifecycle()
    val prefs = remember { Prefs(ctx) }
    val address = base ?: prefs.tunnelHost.takeIf { it.isNotEmpty() && prefs.tunnelToken.isNotEmpty() }?.let { "https://$it" }
    return remember(address, version) { BridgeService.connectorUrl(ctx, address) }
}

/** The address without its secret, such as "bridge.example.dev/mcp/••••••". */
internal fun masked(url: String): String = url.removePrefix("https://").substringBeforeLast('/') + "/••••••"

@Composable
fun SetUpPage(back: () -> Unit) {
    val ctx = LocalContext.current
    val url = connectorUrlNow()
    Page("Set up in Claude", onBack = back) {
        Text(
            "1. In Claude, open Settings, then Connectors.\n" +
                "2. Choose Add custom connector, name it Agent Bridge and paste the address.\n" +
                "3. Ask Claude something like \"find my contact Ravi\".",
            style = MaterialTheme.typography.bodyLarge,
        )
        Button(
            onClick = { url?.let { copy(ctx, "Connector URL", it, secret = true); Prefs(ctx).secretChanged = false } },
            enabled = url != null,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) { Text("Copy address") }
    }
}

@Composable
fun FixedAddressPage(back: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    var token by rememberSaveable { mutableStateOf(prefs.tunnelToken) }
    var host by rememberSaveable { mutableStateOf(prefs.tunnelHost) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    Page("Fixed address", onBack = back, snackbar = snackbar) {
        Text(
            "With a free Cloudflare account and a domain on it: in Cloudflare's Zero Trust dashboard, create a tunnel, " +
                "add a public hostname (for example phone.yourdomain.com) with service http://127.0.0.1:${BridgeService.PORT}, " +
                "then paste the tunnel's token (or the whole install command) and the hostname here. The address then stays the same.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            token, { token = it }, label = { Text("Tunnel token") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            host, { host = it }, label = { Text("Hostname, e.g. phone.example.com") }, singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = {
                prefs.tunnelToken = token
                prefs.tunnelHost = host
                token = prefs.tunnelToken
                host = prefs.tunnelHost
                val on = prefs.wantOn
                if (on) {
                    BridgeService.stop(ctx, "Restarted to use your new tunnel settings")
                    BridgeService.start(ctx)
                }
                scope.launch { snackbar.showSnackbar(if (on) "Saved. The connector restarted." else "Saved") }
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) { Text("Save") }
    }
}

@Composable
fun BatteryPage(back: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    val paused by BridgeState.paused.collectAsStateWithLifecycle()
    var screenMin by remember { mutableIntStateOf(prefs.pauseAfterScreenOffMin) }
    var batteryPct by remember { mutableIntStateOf(prefs.pauseBelowBatteryPct) }
    var awake by remember { mutableStateOf(prefs.keepAwakeAlways) }

    Page("Battery", onBack = back) {
        Text(
            "While paused, Claude can't reach your apps. Agent Bridge keeps the phone awake only while it answers a request." +
                (paused?.let { " Paused now ($it)." } ?: ""),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        BridgeCard {
            Choice(
                "Pause after the screen is off for",
                listOf(0 to "Never", 15 to "15 min", 30 to "30 min", 60 to "1 hour", 120 to "2 hours"),
                screenMin,
            ) { screenMin = it; prefs.pauseAfterScreenOffMin = it }
            HorizontalDivider()
            Choice(
                "Pause when battery is at or below",
                listOf(0 to "Never", 10 to "10%", 15 to "15%", 20 to "20%", 30 to "30%"),
                batteryPct,
            ) { batteryPct = it; prefs.pauseBelowBatteryPct = it }
            HorizontalDivider()
            SwitchRow("Keep phone awake while on", "Uses more battery. Only if requests stop reaching the phone while it sleeps.", awake) {
                awake = it
                prefs.keepAwakeAlways = it
            }
        }
        Text("Tip: add the Agent Bridge tile in Quick Settings to turn it on or off with one tap.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Choice(label: String, options: List<Pair<Int, String>>, value: Int, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        Column {
            TextButton(onClick = { open = true }, Modifier.heightIn(min = 48.dp)) {
                Text(options.firstOrNull { it.first == value }?.second ?: "$value")
            }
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
fun PopupsPage(back: () -> Unit) {
    val ctx = LocalContext.current
    val nm = ctx.getSystemService(NotificationManager::class.java)
    val check = resumeCount()
    val serverOn by BridgeState.serverOn.collectAsStateWithLifecycle()
    val allowed = remember(check) { nm.areNotificationsEnabled() }
    val popUp = remember(check) {
        (nm.getNotificationChannel(BridgeService.ACTIONS_CHANNEL)?.importance ?: 0) >= NotificationManager.IMPORTANCE_HIGH
    }
    val live = remember(check) { if (Build.VERSION.SDK_INT >= 36) nm.canPostPromotedNotifications() else null }
    val alerts = remember(check) {
        (nm.getNotificationChannel(Alerts.CHANNEL)?.importance ?: 0) >= NotificationManager.IMPORTANCE_HIGH
    }
    fun appSettings() = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
    fun go(intent: Intent) {
        try { ctx.startActivity(intent) } catch (_: Exception) { ctx.startActivity(appSettings()) }
    }

    Page("Pop-ups", onBack = back) {
        BridgeCard {
            NavRow("Notifications", if (allowed) "On" else "Off") { go(appSettings()) }
            HorizontalDivider()
            NavRow("Agent actions pop-up", if (popUp) "On" else "Off") {
                go(
                    Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                        .putExtra(Settings.EXTRA_CHANNEL_ID, BridgeService.ACTIONS_CHANNEL),
                )
            }
            HorizontalDivider()
            NavRow("Pause and stop alerts", if (alerts) "On" else "Off") {
                go(
                    Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                        .putExtra(Settings.EXTRA_CHANNEL_ID, Alerts.CHANNEL),
                )
            }
            HorizontalDivider()
            NavRow("Live Updates", when (live) { null -> "Needs Android 16"; true -> "On"; false -> "Off" }) {
                go(Intent("android.settings.MANAGE_APP_PROMOTED_NOTIFICATIONS").putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName))
            }
        }
        Text(
            "If an action doesn't pop up, open Agent actions pop-up and turn on Floating notifications (HyperOS) or " +
                "Pop on screen. For the status bar chip and island, also turn on Live Updates. Pause and stop alerts " +
                "(low battery, or the phone closed Agent Bridge) have the same pop-up switch.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(
            onClick = {
                LiveActivity.test((ctx.applicationContext as BridgeApp).registry)
                Toast.makeText(ctx, "Starting in 8 s. Switch to another app now to watch 3 test actions.", Toast.LENGTH_LONG).show()
            },
            enabled = serverOn,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) { Text(if (serverOn) "Test pop-up" else "Turn the connector on to test") }
        TextButton(onClick = {
            PopupProbe.run(ctx)
            Toast.makeText(ctx, "Starting in 8 s. Switch to another app now.", Toast.LENGTH_LONG).show()
        }) { Text("Test like Island Lab") }
        Text(
            "Test pop-up waits 8 s, then runs 3 sample actions 5 s apart. Test like Island Lab runs a copy of " +
                "Island Lab test I straight from this app.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun HelpPage(back: () -> Unit) {
    val ctx = LocalContext.current
    val serverOn by BridgeState.serverOn.collectAsStateWithLifecycle()
    val tunnel by BridgeState.tunnelStatus.collectAsStateWithLifecycle()
    val runEvents by RunLog.events.collectAsStateWithLifecycle()
    val log by BridgeState.tunnelLog.collectAsStateWithLifecycle()
    val mcp by BridgeState.mcpLog.collectAsStateWithLifecycle()

    Page("History", onBack = back) {
        SectionLabel("Right now")
        BridgeCard {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Server on this phone: " + if (serverOn) "on (127.0.0.1:${BridgeService.PORT})" else "off",
                    style = MaterialTheme.typography.bodyMedium)
                Text("Tunnel: $tunnel", style = MaterialTheme.typography.bodyMedium)
            }
        }
        SectionLabel("Recent stops and pauses")
        BridgeCard {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (runEvents.isEmpty()) Text("None yet.", style = MaterialTheme.typography.bodyMedium)
                for (e in runEvents) Text("${RunLog.time(e.at)}  ${e.what}: ${e.why}", style = MaterialTheme.typography.bodySmall)
            }
        }
        LogCard("Tunnel log", log.takeLast(60)) { copy(ctx, "Tunnel log", log.joinToString("\n")) }
        LogCard("Sessions and subscriptions", mcp.asReversed().take(60)) { copy(ctx, "Events", mcp.joinToString("\n")) }
    }
}

@Composable
private fun LogCard(title: String, lines: List<String>, onCopy: () -> Unit) {
    var open by rememberSaveable(title) { mutableStateOf(false) }
    BridgeCard {
        NavRow(title, if (open) "Tap to hide" else if (lines.isEmpty()) "Nothing yet" else "Tap to show") { open = !open }
        Column(Modifier.padding(horizontal = 16.dp)) {
            Fold(open && lines.isNotEmpty()) {
                SelectionContainer {
                    Text(lines.joinToString("\n"), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                }
                TextButton(onClick = onCopy) { Text("Copy") }
            }
        }
    }
}
