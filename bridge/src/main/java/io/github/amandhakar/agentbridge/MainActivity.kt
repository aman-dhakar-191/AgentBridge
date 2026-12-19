package io.github.amandhakar.agentbridge

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.graphics.drawable.toBitmap
import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date

class MainActivity : ComponentActivity() {
    companion object {
        const val EXTRA_START = "start_connector"
    }

    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onResume() {
        super.onResume()
        // The switch says on but the phone closed the connector: start it again, so the two agree. Its start
        // records why it had stopped (see RunLog.noteStart).
        if (Prefs(this).wantOn && !BridgeState.serverOn.value) {
            try { BridgeService.start(this) } catch (_: Exception) {}
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        // Opened from the Quick Settings tile on a phone that wouldn't let the tile start the connector itself.
        if (intent?.getBooleanExtra(EXTRA_START, false) == true) BridgeService.start(this)
        val registry = (application as BridgeApp).registry
        setContent {
            val dark = isSystemInDarkTheme()
            val colors = when {
                Build.VERSION.SDK_INT >= 31 && dark -> dynamicDarkColorScheme(this)
                Build.VERSION.SDK_INT >= 31 -> dynamicLightColorScheme(this)
                dark -> darkColorScheme()
                else -> lightColorScheme()
            }
            MaterialTheme(colorScheme = colors) { BridgeScreen(registry) }
        }
    }
}

@Composable
private fun BridgeScreen(registry: Registry) {
    var tab by remember { mutableIntStateOf(0) }
    Scaffold(
        bottomBar = {
            NavigationBar {
                NavigationBarItem(tab == 0, { tab = 0 }, { Icon(Icons.Default.Home, null) }, label = { Text("Apps") })
                NavigationBarItem(tab == 1, { tab = 1 }, { Icon(Icons.Default.PlayArrow, null) }, label = { Text("Console") })
                NavigationBarItem(tab == 2, { tab = 2 }, { Icon(Icons.Default.Share, null) }, label = { Text("Connector") })
            }
        },
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (tab) {
                0 -> AppsTab(registry)
                1 -> ConsoleTab(registry)
                else -> ConnectorTab()
            }
        }
    }
}

@Composable
private fun AppsTab(registry: Registry) {
    val status by registry.status.collectAsStateWithLifecycle()
    var loading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun refresh() {
        loading = true
        scope.launch {
            withContext(Dispatchers.IO) { registry.refresh() }
            loading = false
        }
    }
    LaunchedEffect(Unit) { refresh() }

    Text("Apps that offer tools", style = MaterialTheme.typography.titleLarge)
    Text(
        "The first time, each app asks you in a notification whether Agent Bridge may use it.",
        style = MaterialTheme.typography.bodyMedium,
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Button(onClick = { refresh() }, enabled = !loading) { Text("Refresh") }
        if (loading) {
            Spacer(Modifier.width(12.dp))
            CircularProgressIndicator(Modifier.height(24.dp).width(24.dp))
            Spacer(Modifier.width(8.dp))
            Text("Waiting for the apps…")
        }
    }
    if (status.isEmpty() && !loading) {
        Text("No app on this phone offers tools yet. Apps add them with the Agent Tools SDK.")
    }
    for (s in status) AppCard(s)
}

/** One app: a short row (icon, name, description, tool count) that opens on tap to show its settings and tools. */
@Composable
private fun AppCard(s: ProviderStatus) {
    val ctx = LocalContext.current
    var open by rememberSaveable(s.provider.packageName) { mutableStateOf(false) }
    val turn by androidx.compose.animation.core.animateFloatAsState(if (open) 180f else 0f, label = "chevron")
    val icon = remember(s.provider.packageName) {
        runCatching {
            val size = (40 * ctx.resources.displayMetrics.density).toInt()
            ctx.packageManager.getApplicationIcon(s.provider.packageName).toBitmap(size, size).asImageBitmap()
        }.getOrNull()
    }
    Card(Modifier.fillMaxWidth().animateContentSize()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                Modifier.fillMaxWidth().clickable { open = !open },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (icon != null) {
                    Image(icon, contentDescription = null, modifier = Modifier.size(40.dp))
                    Spacer(Modifier.width(12.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(s.provider.label, style = MaterialTheme.typography.titleMedium)
                    val count = s.tools.size
                    val bits = buildList {
                        add(if (count == 1) "1 tool" else "$count tools")
                        if (s.events) add("events on")
                        if (s.error != null) add("needs attention")
                    }
                    Text(bits.joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                        color = if (s.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(
                    Icons.Filled.KeyboardArrowDown,
                    contentDescription = if (open) "Hide tools" else "Show tools",
                    modifier = Modifier.rotate(turn),
                )
            }
            if (!open) {
                s.provider.description?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            androidx.compose.animation.AnimatedVisibility(
                visible = open,
                enter = androidx.compose.animation.expandVertically() + androidx.compose.animation.fadeIn(),
                exit = androidx.compose.animation.shrinkVertically() + androidx.compose.animation.fadeOut(),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    s.provider.description?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    if (s.events) AskClaudeSwitch(s.provider.packageName)
                    if (s.error != null) {
                        Text(s.error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                    }
                    for (t in s.tools) {
                        HorizontalDivider()
                        val title = t.json.optString("title").takeIf { it.isNotBlank() }
                            ?: t.name.replace('_', ' ').replaceFirstChar { it.uppercase() }
                        Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        Text(t.description, style = MaterialTheme.typography.bodySmall)
                        Text(t.publicName, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun AskClaudeSwitch(pkg: String) {
    val ctx = LocalContext.current
    var on by remember(pkg) { mutableStateOf(AskClaude.enabled(ctx, pkg)) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Ask Claude notifications", style = MaterialTheme.typography.bodyMedium)
            Text(
                "Shows each new event with a button that opens Claude with it typed in. You still press Send.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Switch(checked = on, onCheckedChange = { on = it; AskClaude.setEnabled(ctx, pkg, it) })
    }
}

@Composable
private fun McpLog() {
    val log by BridgeState.mcpLog.collectAsStateWithLifecycle()
    Spacer(Modifier.height(8.dp))
    Text("Sessions and subscriptions", style = MaterialTheme.typography.titleMedium)
    Text(
        "What agents did with event subscriptions and streams, newest first.",
        style = MaterialTheme.typography.bodySmall,
    )
    if (log.isEmpty()) Text("Nothing yet.", style = MaterialTheme.typography.bodySmall)
    SelectionContainer {
        Text(
            log.asReversed().take(60).joinToString("\n"),
            fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

/** A JSON skeleton of a tool's arguments, so the console starts with something to edit. */
internal fun argsSkeleton(schema: JSONObject): String {
    val props = schema.optJSONObject("properties") ?: return "{}"
    val out = JSONObject()
    for (k in props.keys()) {
        val p = props.optJSONObject(k) ?: continue
        out.put(k, when (p.optString("type")) {
            "integer", "number" -> p.optInt("minimum", 1)
            "boolean" -> false
            else -> ""
        })
    }
    return out.toString(2)
}

@Composable
private fun ConsoleTab(registry: Registry) {
    val status by registry.status.collectAsStateWithLifecycle()
    val tools = status.flatMap { it.tools }
    var selected by remember { mutableStateOf<RemoteTool?>(null) }
    var menu by remember { mutableStateOf(false) }
    var args by remember { mutableStateOf("{}") }
    var result by remember { mutableStateOf("") }
    var running by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { if (status.isEmpty()) withContext(Dispatchers.IO) { registry.refresh() } }

    Text("Test console", style = MaterialTheme.typography.titleLarge)
    Text("Call any tool by hand, the same way an agent would.", style = MaterialTheme.typography.bodyMedium)
    Column {
        OutlinedButton(onClick = { menu = true }, modifier = Modifier.fillMaxWidth()) {
            Text(selected?.publicName ?: if (tools.isEmpty()) "No tools found (see Apps)" else "Pick a tool")
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            for (t in tools) {
                DropdownMenuItem(
                    text = { Text(t.publicName, fontFamily = FontFamily.Monospace) },
                    onClick = {
                        selected = t
                        args = argsSkeleton(t.inputSchema)
                        result = ""
                        menu = false
                    },
                )
            }
        }
    }
    selected?.let { Text(it.description, style = MaterialTheme.typography.bodySmall) }
    OutlinedTextField(
        value = args,
        onValueChange = { args = it },
        label = { Text("Arguments (JSON)") },
        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
        modifier = Modifier.fillMaxWidth(),
        minLines = 4,
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Button(
            enabled = selected != null && !running,
            onClick = {
                val tool = selected ?: return@Button
                val parsed = try { JSONObject(args.ifBlank { "{}" }) } catch (e: Exception) {
                    result = "Arguments aren't valid JSON: ${e.message}"
                    return@Button
                }
                running = true
                result = ""
                scope.launch {
                    val started = System.currentTimeMillis()
                    val r = withContext(Dispatchers.IO) { registry.call(tool, parsed) }
                    val ms = System.currentTimeMillis() - started
                    result = (if (r.optBoolean("isError")) "Error" else "OK") + " in $ms ms\n\n" + r.toString(2)
                    running = false
                }
            },
        ) { Text("Run") }
        if (running) {
            Spacer(Modifier.width(12.dp))
            Text("Running. If the app asks in a notification, answer it.")
        }
    }
    if (result.isNotEmpty()) {
        Card(Modifier.fillMaxWidth()) {
            SelectionContainer {
                Text(result, Modifier.padding(12.dp), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    McpLog()
}

@Composable
private fun ConnectorTab() {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    val serverOn by BridgeState.serverOn.collectAsStateWithLifecycle()
    val tunnel by BridgeState.tunnelStatus.collectAsStateWithLifecycle()
    val base by BridgeState.publicBase.collectAsStateWithLifecycle()
    val live by BridgeState.addressLive.collectAsStateWithLifecycle()
    val down by BridgeState.addressDown.collectAsStateWithLifecycle()
    val paused by BridgeState.paused.collectAsStateWithLifecycle()
    val runEvents by RunLog.events.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { RunLog.load(ctx) } }
    val calls by BridgeState.activity.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { ActivityLog.load(ctx) } }
    val log by BridgeState.tunnelLog.collectAsStateWithLifecycle()
    var on by remember { mutableStateOf(prefs.wantOn) }
    var secretVersion by remember { mutableIntStateOf(0) }
    var token by remember { mutableStateOf(prefs.tunnelToken) }
    var host by remember { mutableStateOf(prefs.tunnelHost) }
    var showLog by remember { mutableStateOf(false) }

    Text("Connector for Claude", style = MaterialTheme.typography.titleLarge)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Connector on", Modifier.weight(1f))
        Switch(checked = on, onCheckedChange = {
            on = it
            if (it) BridgeService.start(ctx) else BridgeService.stop(ctx)
        })
    }
    ConnectorState(on, serverOn, paused, live, down, runEvents.firstOrNull())
    Text("Local server: " + if (serverOn) "on (127.0.0.1:${BridgeService.PORT})" else "off", style = MaterialTheme.typography.bodySmall)
    Text("Tunnel: $tunnel", style = MaterialTheme.typography.bodySmall)
    if (runEvents.isNotEmpty()) RecentStops(runEvents)

    val url = remember(base, secretVersion) { BridgeService.connectorUrl(ctx, base) }
    if (url != null) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Connector URL", fontWeight = FontWeight.Medium)
                Text(
                    when {
                        live -> "Live: Claude can reach it now."
                        paused != null -> "Paused: Claude can't reach it until the connector resumes."
                        down -> "Not answering right now: Claude gets an error until it comes back. Checking again every 30 s."
                        else -> "Not live yet: Cloudflare hasn't published this address. Wait until it says live before adding it to Claude, or Claude may remember it as not found for a while."
                    },
                    color = if (live) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
                SelectionContainer { Text(url, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
                Button(onClick = {
                    ctx.getSystemService(ClipboardManager::class.java)
                        .setPrimaryClip(ClipData.newPlainText("Connector URL", url))
                }) { Text("Copy") }
                Text(
                    "Keep it private: anyone with this URL can use the tools you allowed. " +
                        if (prefs.tunnelToken.isEmpty()) "Without your own tunnel, the address changes each time the connector starts." else "",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
    Text("Add it to Claude", style = MaterialTheme.typography.titleMedium)
    Text(
        "1. In Claude, open Settings, then Connectors.\n" +
            "2. Choose Add custom connector, name it Agent Bridge and paste the URL.\n" +
            "3. Ask Claude something like \"find my contact Ravi\".",
    )
    OutlinedButton(onClick = {
        prefs.newSecret()
        secretVersion++
    }) { Text("Make a new URL secret") }

    val pm = ctx.getSystemService(PowerManager::class.java)
    if (!pm.isIgnoringBatteryOptimizations(ctx.packageName)) {
        OutlinedButton(onClick = {
            ctx.startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}")),
            )
        }) { Text("Keep running with the screen off") }
    }

    HorizontalDivider()
    PopupSettings(serverOn)

    HorizontalDivider()
    BatterySettings(prefs)

    HorizontalDivider()
    Text("Fixed address (optional)", style = MaterialTheme.typography.titleMedium)
    Text(
        "With a free Cloudflare account and a domain on it: in Cloudflare's Zero Trust dashboard, create a tunnel, " +
            "add a public hostname (for example phone.yourdomain.com) with service http://127.0.0.1:${BridgeService.PORT}, " +
            "then paste the tunnel's token (or the whole install command) and the hostname here. The URL then stays the same.",
        style = MaterialTheme.typography.bodySmall,
    )
    OutlinedTextField(
        token, { token = it }, label = { Text("Tunnel token") }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(host, { host = it }, label = { Text("Hostname, e.g. phone.example.com") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    Button(onClick = {
        prefs.tunnelToken = token
        prefs.tunnelHost = host
        if (on) {
            BridgeService.stop(ctx, "Restarted to use your new tunnel settings")
            BridgeService.start(ctx)
        }
    }) { Text("Save") }

    HorizontalDivider()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Activity", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        if (calls.isNotEmpty()) TextButton(onClick = { ActivityLog.clear(ctx) }) { Text("Clear") }
    }
    Text(
        "Every tool call an agent made through the connector: which tool, when and why. Kept on this phone.",
        style = MaterialTheme.typography.bodySmall,
    )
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
    TextButton(onClick = { showLog = !showLog }) { Text(if (showLog) "Hide tunnel log" else "Show tunnel log") }
    if (showLog) {
        SelectionContainer {
            Text(log.takeLast(60).joinToString("\n"), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** One plain line on what the connector is doing now, and why when it isn't running. */
@Composable
private fun ConnectorState(on: Boolean, serverOn: Boolean, paused: String?, live: Boolean, down: Boolean, last: RunLog.Event?) {
    val why = last?.let { "${it.what} at ${RunLog.time(it.at)}: ${it.why}" }
    val (text, bad) = when {
        !on -> (if (last?.what == "Stopped") "Off. $why" else "Off.") to false
        !serverOn -> ("Starting…" + (last?.takeIf { it.what == "Stopped" }?.let { " It had stopped at ${RunLog.time(it.at)}: ${it.why}." } ?: "")) to true
        paused != null -> (if (last?.what == "Paused") why!! else "Paused ($paused).") to true
        live -> "Running. Claude can reach your apps." to false
        down -> "Running, but the address isn't answering right now." to true
        else -> "Running. Waiting for the address to go live." to false
    }.let { (t, b) ->
        // While running again, still say why it last stopped, so a stop overnight is visible the next morning.
        val lastStop = last?.takeIf { on && serverOn && paused == null && it.what == "Stopped" }
        (if (lastStop != null) "$t Last stopped at ${RunLog.time(lastStop.at)}: ${lastStop.why}." else t) to b
    }
    Card(Modifier.fillMaxWidth()) {
        Text(
            text,
            Modifier.padding(12.dp),
            color = if (bad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.Medium,
        )
    }
}

/** The latest stops, pauses and resumes, with when and why, so a stop overnight can be traced the next day. */
@Composable
private fun RecentStops(events: List<RunLog.Event>) {
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = !open }) {
        Text(if (open) "Hide recent stops and pauses" else "Recent stops and pauses (${events.size})")
    }
    androidx.compose.animation.AnimatedVisibility(open) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (e in events) {
                Text("${RunLog.time(e.at)}  ${e.what}: ${e.why}", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun BatterySettings(prefs: Prefs) {
    val paused by BridgeState.paused.collectAsStateWithLifecycle()
    var screenMin by remember { mutableIntStateOf(prefs.pauseAfterScreenOffMin) }
    var batteryPct by remember { mutableIntStateOf(prefs.pauseBelowBatteryPct) }
    var awake by remember { mutableStateOf(prefs.keepAwakeAlways) }
    Text("Battery", style = MaterialTheme.typography.titleMedium)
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
    Text("Agent action pop-ups", style = MaterialTheme.typography.titleMedium)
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
