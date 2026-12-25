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
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.key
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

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
    var tab by rememberSaveable { mutableIntStateOf(0) }
    // The page opened from the Connector tab, or "" for the tab itself.
    var page by rememberSaveable { mutableStateOf("") }
    BackHandler(enabled = tab == 2 && page.isNotEmpty()) { page = "" }
    Scaffold(
        bottomBar = {
            NavigationBar {
                NavigationBarItem(tab == 0, { tab = 0; page = "" }, { Icon(Icons.Default.Home, null) }, label = { Text("Apps") })
                NavigationBarItem(tab == 1, { tab = 1; page = "" }, { Icon(Icons.Default.PlayArrow, null) }, label = { Text("Console") })
                NavigationBarItem(tab == 2, { tab = 2; page = "" }, { Icon(Icons.Default.Share, null) }, label = { Text("Connector") })
            }
        },
    ) { pad ->
        // Each tab and page has its own scroll position, so none opens halfway down.
        key(tab, page) {
            Column(
                Modifier.fillMaxSize().padding(pad).padding(16.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (tab) {
                    0 -> AppsTab(registry)
                    1 -> ConsoleTab(registry)
                    else -> ConnectorTab(page) { page = it }
                }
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
