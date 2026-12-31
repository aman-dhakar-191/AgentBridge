package io.github.amandhakar.agentbridge

import android.app.NotificationManager
import android.content.Context
import io.github.amandhakar.agentbridge.RunLog.End
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AlertsTest {
    private val ctx: Context = RuntimeEnvironment.getApplication()
    private val shown get() = shadowOf(ctx.getSystemService(NotificationManager::class.java))

    @Test
    fun theLowBatteryAlertShowsOncePerPauseAndGoesWithIt() {
        Alerts.lowBattery(ctx, true)
        assertNotNull(shown.getNotification(Alerts.LOW_BATTERY_ID))
        // Swiped away, then the app restarts while still low: it stays away.
        ctx.getSystemService(NotificationManager::class.java).cancel(Alerts.LOW_BATTERY_ID)
        Alerts.lowBattery(ctx, true)
        assertNull(shown.getNotification(Alerts.LOW_BATTERY_ID))
        // Charged, then low again: a new pause, a new alert.
        Alerts.lowBattery(ctx, false)
        Alerts.lowBattery(ctx, true)
        assertNotNull(shown.getNotification(Alerts.LOW_BATTERY_ID))
        Alerts.lowBattery(ctx, false)
        assertNull(shown.getNotification(Alerts.LOW_BATTERY_ID))
    }

    @Test
    fun turningTheConnectorOffClearsBothAlerts() {
        Alerts.lowBattery(ctx, true)
        Alerts.stopped(ctx, RunLog.UnexpectedStop("Agent Bridge crashed", System.currentTimeMillis(), true))
        assertNotNull(shown.getNotification(Alerts.STOPPED_ID))
        Alerts.clearAll(ctx)
        assertNull(shown.getNotification(Alerts.LOW_BATTERY_ID))
        assertNull(shown.getNotification(Alerts.STOPPED_ID))
    }

    @Test
    fun onlyAStopNobodyAskedForIsReportedAtTheNextStart() {
        // Turned off by the user: nothing to tell.
        RunLog.noteStart(ctx)
        RunLog.noteCleanStop(ctx, "Stopped", "You turned it off")
        assertNull(RunLog.noteStart(ctx))
        // Ended by Android itself: told at the next start, once.
        RunLog.noteCleanStop(ctx, "Stopped", null)
        assertNotNull(RunLog.noteStart(ctx))
        // The same process starting the server again is not a new stop.
        assertNull(RunLog.noteStart(ctx))
    }

    @Test
    fun updatesAndPhoneRestartsAreNotUnexpected() {
        val start = 1_000_000L
        val later = start + 3_600_000L
        fun ended(exitAt: Long?, updatedAt: Long = 0, bootedAt: Long = 0, saidUpdated: Boolean = false) =
            RunLog.howItEnded(saidUpdated, exitAt, start, updatedAt, bootedAt)
        assertEquals(End.UNEXPECTED, ended(later))
        assertEquals(End.UNEXPECTED, ended(null))
        assertEquals(End.APP_UPDATED, ended(later, saidUpdated = true))
        // Android 13 and older give an update no reason of its own.
        assertEquals(End.APP_UPDATED, ended(later, updatedAt = later + 1_000))
        assertEquals(End.APP_UPDATED, ended(null, updatedAt = later))
        // Closed by the phone, and updated an hour later: still a stop worth telling.
        assertEquals(End.UNEXPECTED, ended(later, updatedAt = later + 3_600_000))
        assertEquals(End.PHONE_RESTARTED, ended(null, bootedAt = later))
        assertEquals(End.PHONE_RESTARTED, ended(later, bootedAt = later + 30_000))
        assertEquals(End.UNEXPECTED, ended(later, bootedAt = later + 3_600_000))
    }
}
