package io.github.amandhakar.agentbridge

import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** A tool's title: its own, else its name in words. */
internal fun RemoteTool.title(): String = json.optString("title").takeIf { it.isNotBlank() } ?: toolWords(name).first

private fun RemoteTool.readOnly() = json.optJSONObject("annotations")?.optBoolean("readOnlyHint", false) == true

@Composable
fun ConsoleTab(registry: Registry) {
    val ctx = LocalContext.current
    val view = LocalView.current
    val status by registry.status.collectAsStateWithLifecycle()
    val tools = status.flatMap { it.tools }
    var picked by rememberSaveable { mutableStateOf("") }
    val selected = tools.firstOrNull { it.publicName == picked }
    var menu by remember { mutableStateOf(false) }
    // What was typed, by field name, kept as text so it survives leaving the tab.
    var entered by rememberSaveable { mutableStateOf("{}") }
    var result by rememberSaveable { mutableStateOf("") }
    var headline by rememberSaveable { mutableStateOf("") }
    var failed by rememberSaveable { mutableStateOf(false) }
    var raw by rememberSaveable { mutableStateOf("") }
    var showRaw by rememberSaveable { mutableStateOf(false) }
    var running by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { if (status.isEmpty()) withContext(Dispatchers.IO) { registry.refresh() } }

    fun values(): Map<String, String> = JSONObject(entered).let { o -> o.keys().asSequence().associateWith { o.optString(it) } }
    fun set(name: String, value: String) { entered = JSONObject(entered).put(name, value).toString() }
    fun show(title: String, text: String, isError: Boolean, json: String) {
        headline = title
        result = text
        failed = isError
        raw = json
        showRaw = false
    }

    Page("Console") {
        Text("Call any tool by hand, the same way an agent would.", style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Column {
            OutlinedButton(onClick = { menu = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(selected?.let { "${it.title()} · ${it.provider.label}" } ?: if (tools.isEmpty()) "No tools found (see Apps)" else "Pick a tool")
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                for (s in status) {
                    if (s.tools.isEmpty()) continue
                    Text(s.provider.label, Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    for (t in s.tools) {
                        DropdownMenuItem(
                            text = { Text(t.title()) },
                            onClick = {
                                picked = t.publicName
                                entered = "{}"
                                show("", "", false, "")
                                menu = false
                            },
                        )
                    }
                    HorizontalDivider()
                }
            }
        }
        val tool = selected ?: return@Page
        val form = remember(tool.publicName) { fields(tool.inputSchema) }
        val typed = values()
        Text(
            "${tool.provider.label} · " + if (tool.readOnly()) "reads only" else "can change things",
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(tool.description, style = MaterialTheme.typography.bodySmall)
        for (f in form) {
            FormField(f, typed[f.name].orEmpty()) { set(f.name, it) }
        }
        Button(
            enabled = !running,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            onClick = {
                val args = try { arguments(form, values()) } catch (e: IllegalArgumentException) {
                    show("Not run", e.message.orEmpty(), true, "")
                    return@Button
                }
                running = true
                show("", "", false, "")
                scope.launch {
                    val started = System.currentTimeMillis()
                    val r = withContext(Dispatchers.IO) { registry.call(tool, args) }
                    val ms = System.currentTimeMillis() - started
                    val isError = r.optBoolean("isError")
                    val text = r.optJSONArray("content")?.optJSONObject(0)?.optString("text").orEmpty()
                    show(
                        (if (isError) "✕ Failed" else "✓ Done") + " in $ms ms",
                        text.take(1_500), isError, r.toString(2).take(20_000),
                    )
                    running = false
                    if (Build.VERSION.SDK_INT >= 30) {
                        view.performHapticFeedback(if (isError) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.CONFIRM)
                    }
                }
            },
        ) { Text(if (running) "Running…" else "Run") }
        if (running) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text("If the app asks in a notification, answer it.", style = MaterialTheme.typography.bodySmall)
        }
        if (headline.isNotEmpty()) {
            BridgeCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            headline, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                            color = if (failed) MaterialTheme.colorScheme.error else LocalStateColors.current.ok,
                        )
                        TextButton(onClick = { copy(ctx, "Result", raw.ifEmpty { result }) }) { Text("Copy") }
                    }
                    SelectionContainer { Text(result, style = MaterialTheme.typography.bodyMedium) }
                    if (raw.isNotEmpty()) {
                        TextButton(onClick = { showRaw = !showRaw }) { Text(if (showRaw) "Hide raw result" else "Show raw result") }
                        Fold(showRaw) {
                            SelectionContainer {
                                Text(raw, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FormField(f: Field, value: String, onChange: (String) -> Unit) {
    val hint: (@Composable () -> Unit)? =
        if (f.description.isEmpty()) null else { -> Text(f.description) }
    when (f.kind) {
        Field.Kind.YES_NO -> BridgeCard { SwitchRow(f.label, f.description, value == "true") { onChange(it.toString()) } }
        Field.Kind.CHOICE -> {
            var open by remember { mutableStateOf(false) }
            Column {
                OutlinedButton(onClick = { open = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text("${f.label}: " + value.ifEmpty { "not set" })
                }
                DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    for (c in listOf("") + f.choices) {
                        DropdownMenuItem(text = { Text(c.ifEmpty { "Not set" }) }, onClick = { onChange(c); open = false })
                    }
                }
            }
        }
        else -> OutlinedTextField(
            value = value,
            onValueChange = onChange,
            label = { Text(if (f.kind == Field.Kind.JSON) "${f.label}, as JSON" else f.label) },
            supportingText = hint,
            keyboardOptions = KeyboardOptions(
                keyboardType = when (f.kind) {
                    Field.Kind.WHOLE -> KeyboardType.Number
                    Field.Kind.NUMBER -> KeyboardType.Decimal
                    else -> KeyboardType.Text
                },
            ),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
