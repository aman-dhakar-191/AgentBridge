package io.github.amandhakar.agentbridge

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Where an app stands with Agent Bridge, for its row. */
internal enum class AppState { ALLOWED, NOT_ALLOWED, NO_ANSWER, TROUBLE }

/** Read from the words the app (or the registry) gave when the bridge asked for its tools. */
internal fun appState(error: String?): AppState = when {
    error == null -> AppState.ALLOWED
    error.startsWith("Didn't answer") -> AppState.NO_ANSWER
    "may use it" in error || "didn't allow" in error || "to allow" in error -> AppState.NOT_ALLOWED
    else -> AppState.TROUBLE
}

private fun appLine(s: ProviderStatus): String = when (appState(s.error)) {
    AppState.ALLOWED -> "Allowed · " + (if (s.tools.size == 1) "1 tool" else "${s.tools.size} tools") + if (s.events) " · events on" else ""
    AppState.NOT_ALLOWED -> "Not allowed yet"
    AppState.NO_ANSWER -> "Didn't answer in time"
    AppState.TROUBLE -> "Needs attention"
}

/** The apps list, or one app's page when [open] names it. */
@Composable
fun AppsTab(registry: Registry, open: String, onOpen: (String) -> Unit) {
    val status by registry.status.collectAsStateWithLifecycle()
    var loading by remember { mutableStateOf(true) }
    var slow by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun refresh() {
        loading = true
        scope.launch {
            withContext(Dispatchers.IO) { registry.refresh() }
            loading = false
        }
    }
    LaunchedEffect(Unit) { if (open.isEmpty() || status.isEmpty()) refresh() else loading = false }
    // Nothing for a load that takes under 0.3 s, then placeholders.
    LaunchedEffect(loading) {
        slow = false
        if (loading) { delay(300); slow = true }
    }

    val picked = status.firstOrNull { it.provider.packageName == open }
    if (picked != null) {
        AppPage(picked, back = { onOpen("") })
        return
    }

    Page(
        "Apps",
        actions = {
            IconButton(onClick = { refresh() }, enabled = !loading) { Icon(Icons.Default.Refresh, contentDescription = "Refresh") }
        },
    ) {
        Text(
            "Apps on this phone that offer tools. The first time, each one asks in a notification whether Agent Bridge may use it.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (slow && loading) {
            if (status.isEmpty()) repeat(3) { SkeletonRow() } else LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if (status.isEmpty() && !loading) {
            EmptyState(
                Icons.Outlined.Info, "No apps yet", "Apps add tools with the Agent Tools SDK.",
                action = "Look again", onAction = { refresh() },
            )
        }
        if (status.isNotEmpty()) {
            BridgeCard {
                status.forEachIndexed { i, s ->
                    if (i > 0) HorizontalDivider()
                    AppRow(s, onOpen = { onOpen(s.provider.packageName) }, onRetry = { refresh() })
                }
            }
        }
    }
}

@Composable
private fun AppIcon(pkg: String) {
    val ctx = LocalContext.current
    val icon = remember(pkg) {
        runCatching {
            val size = (40 * ctx.resources.displayMetrics.density).toInt()
            ctx.packageManager.getApplicationIcon(pkg).toBitmap(size, size).asImageBitmap()
        }.getOrNull()
    }
    if (icon != null) {
        Image(icon, contentDescription = null, modifier = Modifier.size(40.dp))
        Spacer(Modifier.width(12.dp))
    }
}

private fun openApp(ctx: Context, pkg: String) {
    val launch = ctx.packageManager.getLaunchIntentForPackage(pkg) ?: return
    ctx.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

@Composable
private fun AppRow(s: ProviderStatus, onOpen: () -> Unit, onRetry: () -> Unit) {
    val ctx = LocalContext.current
    val state = appState(s.error)
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onOpen).heightIn(min = 64.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(s.provider.packageName)
        Column(Modifier.weight(1f)) {
            Text(s.provider.label, style = MaterialTheme.typography.titleSmall)
            Text(
                appLine(s), style = MaterialTheme.typography.bodySmall,
                color = if (state == AppState.NO_ANSWER || state == AppState.TROUBLE) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        when (state) {
            AppState.ALLOWED -> Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.outline)
            AppState.NOT_ALLOWED -> TextButton(onClick = { openApp(ctx, s.provider.packageName) }) { Text("Open") }
            else -> TextButton(onClick = onRetry) { Text("Try again") }
        }
    }
}

/** One app: what it is, what is wrong if something is, its Ask Claude switch and its tools. */
@Composable
private fun AppPage(s: ProviderStatus, back: () -> Unit) {
    val ctx = LocalContext.current
    Page(s.provider.label, onBack = back) {
        Text(appLine(s), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        s.provider.description?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        s.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
        TextButton(onClick = { openApp(ctx, s.provider.packageName) }) { Text("Open ${s.provider.label}") }
        if (s.events) BridgeCard { AskClaudeSwitch(s.provider.packageName) }
        if (s.tools.isNotEmpty()) SectionLabel("Tools")
        for (t in s.tools) {
            BridgeCard {
                Column(Modifier.padding(16.dp)) {
                    Text(t.title(), style = MaterialTheme.typography.titleSmall)
                    Text(t.description, style = MaterialTheme.typography.bodySmall)
                    Text(t.publicName, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun AskClaudeSwitch(pkg: String) {
    val ctx = LocalContext.current
    var on by remember(pkg) { mutableStateOf(AskClaude.enabled(ctx, pkg)) }
    SwitchRow(
        "Ask Claude notifications",
        "Shows each new event with a button that opens Claude with it typed in. You still press Send.",
        on,
    ) { on = it; AskClaude.setEnabled(ctx, pkg, it) }
}
