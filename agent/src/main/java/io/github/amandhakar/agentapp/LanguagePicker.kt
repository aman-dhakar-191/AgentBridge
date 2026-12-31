package io.github.amandhakar.agentapp

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp

/** Every language, searchable, with what each one still needs downloading. */
@Composable
fun LanguagePicker(voice: VoiceViewModel, onClose: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    // Looked at once, when the list opens: what each language still needs. Downloaded ones come first.
    val needed = remember { VoiceLanguage.ALL.associateWith { voice.bytesFor(it) } }
    val ordered = remember {
        val top = listOf(VoiceLanguage.HINDI, VoiceLanguage.ENGLISH)
        top + (VoiceLanguage.ALL - top.toSet()).sortedBy { needed.getValue(it) != 0L }
    }
    val shown = ordered.filter {
        it.label.contains(query.trim(), ignoreCase = true) || it.code.equals(query.trim(), ignoreCase = true)
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(painterResource(R.drawable.ic_back), "Back") }
            Text("Language", style = MaterialTheme.typography.headlineSmall)
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            placeholder = { Text("Search languages") },
            modifier = Modifier.fillMaxWidth(),
        )
        LazyColumn(Modifier.weight(1f)) {
            items(shown, key = { it.code }) { language ->
                Row(
                    Modifier.fillMaxWidth()
                        .clickable {
                            voice.choose(language)
                            onClose()
                        }
                        .padding(vertical = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        language.label,
                        Modifier.weight(1f),
                        color = if (!voice.auto && language == voice.language) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                    )
                    val bytes = needed.getValue(language)
                    Text(
                        if (bytes == 0L) "On phone" else megabytes(bytes),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                HorizontalDivider()
            }
        }
    }
}

fun megabytes(bytes: Long) = "${(bytes + 999_999) / 1_000_000} MB"
