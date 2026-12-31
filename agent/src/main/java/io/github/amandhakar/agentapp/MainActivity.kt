package io.github.amandhakar.agentapp

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import io.github.amandhakar.agenttools.AgentTools

private enum class Screen { HOME, RECORDINGS, LANGUAGES }

class MainActivity : ComponentActivity() {
    private val voice: VoiceViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Opening it again from the recent apps list must not add the shared file a second time.
        val again = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (savedInstanceState == null && !again) takeShared(intent)
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                Surface(Modifier.fillMaxSize()) {
                    var screen by rememberSaveable { mutableStateOf(Screen.HOME) }
                    val home = { screen = Screen.HOME }
                    BackHandler(enabled = screen != Screen.HOME, onBack = home)
                    when (screen) {
                        Screen.HOME -> VoiceScreen(
                            voice, ::keepScreenOn,
                            openRecordings = {
                                // An agent may have changed the list since it was last read.
                                voice.refresh()
                                screen = Screen.RECORDINGS
                            },
                            openLanguages = { screen = Screen.LANGUAGES },
                        )
                        Screen.RECORDINGS -> RecordingsScreen(voice, home)
                        Screen.LANGUAGES -> LanguagePicker(voice, home)
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeShared(intent)
    }

    override fun onStart() {
        super.onStart()
        // An agent may have changed the list while the app was out of sight.
        voice.refresh()
    }

    private fun takeShared(intent: Intent) {
        if (intent.action != Intent.ACTION_SEND) return
        val uri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java) ?: return
        voice.addShared(uri)
    }

    /** The microphone is never left on behind the user's back. */
    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            voice.stop()
            voice.player.stop()
        }
    }

    private fun keepScreenOn(on: Boolean) {
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VoiceScreen(
    voice: VoiceViewModel,
    keepScreenOn: (Boolean) -> Unit,
    openRecordings: () -> Unit,
    openLanguages: () -> Unit,
) {
    val context = LocalContext.current
    val stage = voice.stage
    val idle = stage == VoiceViewModel.Stage.IDLE
    val listening = stage == VoiceViewModel.Stage.LISTENING
    val askMicrophone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) voice.listen()
        else voice.error = "Voice input needs the microphone. You can allow it in the app's settings."
    }
    LaunchedEffect(idle) { keepScreenOn(!idle) }

    Column(
        Modifier.safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Voice input test", style = MaterialTheme.typography.headlineSmall)
        val common = listOf(VoiceLanguage.HINDI, VoiceLanguage.ENGLISH)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = voice.auto,
                onClick = { voice.chooseAuto() },
                enabled = idle,
                label = { Text("Auto detect") },
            )
            for (language in common) {
                FilterChip(
                    selected = !voice.auto && voice.language == language,
                    onClick = { voice.choose(language) },
                    enabled = idle,
                    label = { Text(language.label) },
                )
            }
            FilterChip(
                selected = !voice.auto && voice.language !in common,
                onClick = openLanguages,
                enabled = idle,
                label = { Text(if (voice.auto || voice.language in common) "More languages" else voice.language.label) },
            )
        }
        if (voice.auto) {
            Text(
                when {
                    voice.detected != null -> "Detected: ${voice.detected?.label}"
                    listening -> "Listening. Working out the language…"
                    else -> "Picks among Hindi, English and other languages you've recorded in by hand. " +
                        "One language per recording."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        OutlinedTextField(
            value = voice.text,
            onValueChange = { voice.text = it },
            readOnly = !idle,
            placeholder = { Text("What you say appears here. You can edit it.") },
            modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp),
        )
        TextButton(onClick = { voice.text = "" }, enabled = idle && voice.text.isNotEmpty()) { Text("Clear") }

        val download = voice.bytesNeeded > 0
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Button(
                onClick = {
                    when {
                        listening -> voice.stop()
                        download -> voice.download()
                        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
                            PackageManager.PERMISSION_GRANTED -> voice.listen()
                        else -> askMicrophone.launch(Manifest.permission.RECORD_AUDIO)
                    }
                },
                enabled = idle || listening,
                colors = if (listening) {
                    ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                } else {
                    ButtonDefaults.buttonColors()
                },
                modifier = Modifier.heightIn(min = 56.dp),
            ) {
                if (!download) Icon(painterResource(R.drawable.ic_mic), null, Modifier.padding(end = 8.dp).size(24.dp))
                Text(
                    when (stage) {
                        VoiceViewModel.Stage.LISTENING -> "Stop"
                        VoiceViewModel.Stage.FINISHING -> "Finishing…"
                        VoiceViewModel.Stage.DOWNLOADING -> "Downloading…"
                        VoiceViewModel.Stage.IDLE ->
                            if (download) "Download voice model (${megabytes(voice.bytesNeeded)})"
                            else "Speak"
                    },
                )
            }
        }
        if (stage == VoiceViewModel.Stage.DOWNLOADING) {
            LinearProgressIndicator(progress = { voice.progress }, Modifier.fillMaxWidth())
        }
        voice.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        OutlinedButton(onClick = openRecordings, enabled = idle, modifier = Modifier.fillMaxWidth()) {
            Text(if (voice.saved.isEmpty()) "Recordings" else "Recordings (${voice.saved.size})")
        }
        AgentSection(voice)
        Text(
            "Speech stays on this phone. The model is downloaded once per language. " +
                "Uses TinyASR (Apache 2.0) and Silero VAD (MIT); trained mainly on YODAS v3 (CC BY 3.0).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Whether agents may ask for audio as text. Off until switched on here. */
@Composable
private fun AgentSection(voice: VoiceViewModel) {
    val context = LocalContext.current
    var on by remember { mutableStateOf(VoiceToolService.enabled(context)) }
    val library = remember { AudioLibrary(context) }
    var seesPhoneAudio by remember { mutableStateOf(library.canSeePhoneAudio()) }
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    val askAudio = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { seesPhoneAudio = it }

    HorizontalDivider()
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text("Let agents use your recordings", style = MaterialTheme.typography.titleMedium)
            Text(
                "Claude can turn voice notes into text, and search and read the transcripts of your saved " +
                    "recordings. It can delete recordings only when you approve it on this phone. The sound stays " +
                    "here; the text is sent. Each agent app still has to ask you once.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = on,
            onCheckedChange = {
                on = it
                VoiceToolService.setEnabled(context, it)
                // The "may this agent use the app?" question is a notification.
                if (it && Build.VERSION.SDK_INT >= 33) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            },
        )
    }
    if (on) {
        Text(
            "To add a voice note, share it to this app.",
            style = MaterialTheme.typography.bodyMedium,
        )
        voice.shared?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        if (!seesPhoneAudio) {
            TextButton(onClick = { askAudio.launch(library.phonePermission) }) { Text("Also allow audio files on this phone") }
        }
        TextButton(onClick = { AgentTools.openAccessSettings(context) }) { Text("Agent access") }
    } else {
        voice.shared?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
    }
}
