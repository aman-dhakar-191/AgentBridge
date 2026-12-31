package io.github.amandhakar.agentapp

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.LocalDate

/** The saved recordings, a list grouped by day with a search field on top. */
@Composable
fun RecordingsScreen(voice: VoiceViewModel, onBack: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteAll by rememberSaveable { mutableStateOf(false) }
    val saved = voice.saved
    val found = remember(saved, query) { if (query.isBlank()) saved else voice.recordings.search(query) }
    val today = LocalDate.now()

    LaunchedEffect(Unit) { voice.refresh() }
    DisposableEffect(Unit) { onDispose { voice.player.stop() } }

    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_back), "Back") }
            Text("Recordings", style = MaterialTheme.typography.headlineSmall)
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            placeholder = { Text("Search name or words") },
            supportingText = { Text("Dates work too: today, 31 dec, thursday") },
            modifier = Modifier.fillMaxWidth(),
        )
        if (found.isEmpty()) {
            Text(
                if (saved.isEmpty()) "Nothing recorded yet. Everything you record is kept here, on this phone."
                else "No recording matches that.",
                Modifier.padding(vertical = 24.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        LazyColumn(Modifier.weight(1f)) {
            for ((date, day) in found.groupBy { it.date() }) {
                item(key = "day $date") {
                    Text(
                        Recordings.dayLabel(date, today),
                        Modifier.padding(top = 16.dp, bottom = 4.dp),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                items(day, key = { it.id }) { recording ->
                    RecordingRow(voice, recording, query) { openId = recording.id }
                    HorizontalDivider()
                }
            }
            if (query.isBlank() && saved.size > 1) {
                item(key = "delete all") {
                    TextButton(onClick = { deleteAll = true }) {
                        Text("Delete all ${saved.size}", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }

    saved.firstOrNull { it.id == openId }?.let { RecordingDetails(voice, it) { openId = null } }
    if (deleteAll) {
        ConfirmDelete("Delete all ${saved.size} recordings?", onCancel = { deleteAll = false }) {
            voice.delete(saved.map { it.id })
            deleteAll = false
        }
    }
}

@Composable
private fun PlayButton(voice: VoiceViewModel, recording: Recording) {
    val playing = voice.player.playing == recording.id
    FilledTonalIconButton(onClick = { voice.togglePlay(recording.id) }) {
        Icon(
            painterResource(if (playing) R.drawable.ic_stop else R.drawable.ic_play),
            if (playing) "Stop ${recording.name}" else "Play ${recording.name}",
        )
    }
}

@Composable
private fun RecordingRow(voice: VoiceViewModel, recording: Recording, query: String, onOpen: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlayButton(voice, recording)
        Column(Modifier.weight(1f)) {
            Text(recording.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                Recordings.snippet(recording.text, query),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${Recordings.length(recording.seconds)} · ${recording.languageLabel}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** The whole transcript, with rename and delete. */
@Composable
private fun RecordingDetails(voice: VoiceViewModel, recording: Recording, onClose: () -> Unit) {
    var renaming by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf(recording.name) }
    when {
        deleting -> ConfirmDelete("Delete “${recording.name}”?", onCancel = { deleting = false }) {
            voice.delete(listOf(recording.id))
            onClose()
        }
        renaming -> AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text("Rename") },
            text = { OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true) },
            confirmButton = {
                TextButton(
                    onClick = {
                        voice.rename(recording.id, name)
                        renaming = false
                    },
                    enabled = name.isNotBlank(),
                ) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text("Cancel") } },
        )
        else -> AlertDialog(
            onDismissRequest = onClose,
            title = { Text(recording.name) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        PlayButton(voice, recording)
                        Text("${Recordings.length(recording.seconds)} · ${recording.languageLabel}")
                    }
                    SelectionContainer {
                        Text(
                            recording.text.ifBlank { "No words heard" },
                            Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                        )
                    }
                    Row {
                        TextButton(onClick = {
                            name = recording.name
                            renaming = true
                        }) { Text("Rename") }
                        TextButton(onClick = { deleting = true }) {
                            Text("Delete", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
        )
    }
}

@Composable
private fun ConfirmDelete(title: String, onCancel: () -> Unit, onDelete: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(title) },
        text = { Text("The sound and the transcript are removed for good.") },
        confirmButton = { TextButton(onClick = onDelete) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}
