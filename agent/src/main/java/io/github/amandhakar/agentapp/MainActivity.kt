package io.github.amandhakar.agentapp

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    private val voice: VoiceViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                Surface(Modifier.fillMaxSize()) { VoiceScreen(voice, ::keepScreenOn) }
            }
        }
    }

    /** The microphone is never left on behind the user's back. */
    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) voice.stop()
    }

    private fun keepScreenOn(on: Boolean) {
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
}

@Composable
private fun VoiceScreen(voice: VoiceViewModel, keepScreenOn: (Boolean) -> Unit) {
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
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (language in VoiceLanguage.entries) {
                FilterChip(
                    selected = voice.language == language,
                    onClick = { voice.choose(language) },
                    enabled = idle,
                    label = { Text(language.label) },
                )
            }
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
                            if (download) "Download voice model (${(voice.bytesNeeded + 999_999) / 1_000_000} MB)"
                            else "Speak"
                    },
                )
            }
        }
        if (stage == VoiceViewModel.Stage.DOWNLOADING) {
            LinearProgressIndicator(progress = { voice.progress }, Modifier.fillMaxWidth())
        }
        voice.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Text(
            "Speech stays on this phone. The model is downloaded once per language. " +
                "Uses TinyASR (Apache 2.0) and Silero VAD (MIT); trained mainly on YODAS v3 (CC BY 3.0).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
