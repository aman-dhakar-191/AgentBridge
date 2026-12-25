package io.github.amandhakar.agentbridge

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource

class MainActivity : ComponentActivity() {
    companion object {
        const val EXTRA_START = "start_connector"
        /** When the activity entry to open started (ms), for the "last action failed" notification. */
        const val EXTRA_ENTRY = "activity_entry"
    }

    /** The entry a notification asked for, until it has been shown. */
    private val focus = mutableLongStateOf(0L)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        focus.longValue = intent.getLongExtra(EXTRA_ENTRY, 0L)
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
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        // Opened from the Quick Settings tile on a phone that wouldn't let the tile start the connector itself.
        if (intent?.getBooleanExtra(EXTRA_START, false) == true) BridgeService.start(this)
        if (savedInstanceState == null) focus.longValue = intent?.getLongExtra(EXTRA_ENTRY, 0L) ?: 0L
        val registry = (application as BridgeApp).registry
        setContent { BridgeTheme { BridgeScreen(registry, focus.longValue) { focus.longValue = 0L } } }
    }
}

private class Tab(val label: String, val icon: Int, val selected: Int)

private val TABS = listOf(
    Tab("Connector", R.drawable.nav_link, R.drawable.nav_link_filled),
    Tab("Apps", R.drawable.nav_apps, R.drawable.nav_apps_filled),
    Tab("Console", R.drawable.nav_console, R.drawable.nav_console_filled),
)

/** Where you are: a tab, and the page opened from it ("" for the tab itself). */
private data class Place(val tab: Int, val page: String)

@Composable
private fun BridgeScreen(registry: Registry, focus: Long, onFocused: () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var page by rememberSaveable { mutableStateOf("") }
    val saved = rememberSaveableStateHolder()
    BackHandler(enabled = page.isNotEmpty()) { page = "" }
    LaunchedEffect(focus) {
        if (focus != 0L) { tab = 0; page = "" }
    }
    Scaffold(
        bottomBar = {
            NavigationBar {
                TABS.forEachIndexed { i, t ->
                    NavigationBarItem(
                        selected = tab == i,
                        onClick = { tab = i; page = "" },
                        icon = { Icon(painterResource(if (tab == i) t.selected else t.icon), contentDescription = null) },
                        label = { Text(t.label) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedTextColor = MaterialTheme.colorScheme.onSurface,
                        ),
                    )
                }
            }
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(bottom = pad.calculateBottomPadding()).consumeWindowInsets(pad)) {
            AnimatedContent(
                targetState = Place(tab, page),
                modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
                transitionSpec = {
                    // Tabs fade; a page opened from a tab slides a quarter width in, and back out.
                    if (initialState.tab != targetState.tab) {
                        fadeIn(tween(250, delayMillis = 100)) togetherWith fadeOut(tween(100))
                    } else {
                        val way = if (targetState.page.isNotEmpty()) 1 else -1
                        (slideInHorizontally(moveSpring()) { way * it / 4 } + fadeIn(tween(250))) togetherWith
                            (slideOutHorizontally(moveSpring()) { -way * it / 4 } + fadeOut(tween(150)))
                    }
                },
                label = "place",
            ) { place ->
                saved.SaveableStateProvider("${place.tab}/${place.page}") {
                    when (place.tab) {
                        0 -> ConnectorTab(place.page, open = { page = it }, focus = focus, onFocused = onFocused)
                        1 -> AppsTab(registry, place.page, onOpen = { page = it })
                        else -> ConsoleTab(registry)
                    }
                }
            }
        }
    }
}
