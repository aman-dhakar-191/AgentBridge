package io.github.amandhakar.agentbridge

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Quick Settings tile: turns the connector on or off with one tap, and shows when it is paused. */
class BridgeTile : TileService() {
    companion object {
        /** Asks Android to redraw the tile after the connector turns on, off or pauses. */
        fun refresh(ctx: Context) {
            try {
                requestListeningState(ctx, ComponentName(ctx, BridgeTile::class.java))
            } catch (_: Exception) {
                // No tile added, or the system said no: nothing to redraw.
            }
        }
    }

    override fun onStartListening() {
        super.onStartListening()
        draw()
    }

    override fun onClick() {
        super.onClick()
        if (Prefs(this).wantOn && BridgeState.paused.value != null) {
            // A tap on a paused tile asks about the pause, so it opens the app and leaves the connector on.
            openApp(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } else if (Prefs(this).wantOn) {
            BridgeService.stop(this, "You turned it off from the Quick Settings tile")
        } else {
            try {
                BridgeService.start(this)
            } catch (_: Exception) {
                // Some phones don't let a tile start a background service: open the app, which starts it.
                Prefs(this).wantOn = false
                val open = Intent(this, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_START, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                openApp(open)
            }
        }
        draw()
    }

    private fun openApp(open: Intent) {
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 2, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
            startActivityAndCollapse(open)
        }
    }

    private fun draw() {
        val tile = qsTile ?: return
        val on = Prefs(this).wantOn
        // Not lit while Claude can't get through.
        val phase = if (on) Connection.now(this).phase else Connection.Phase.OFF
        val stuck = phase == Connection.Phase.PROBLEM || phase == Connection.Phase.NOT_ANSWERING
        tile.state = if (on && !stuck) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "Agent Bridge"
        if (Build.VERSION.SDK_INT >= 29) {
            tile.subtitle = if (on) Connection.now(this).short else "Off"
        }
        tile.updateTile()
    }
}
