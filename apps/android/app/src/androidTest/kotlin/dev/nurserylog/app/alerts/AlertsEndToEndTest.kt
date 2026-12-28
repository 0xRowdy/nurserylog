package dev.nurserylog.app.alerts

import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import dev.nurserylog.app.AppTest
import dev.nurserylog.app.TestServer
import dev.nurserylog.app.newEntry
import dev.nurserylog.core.Alert
import dev.nurserylog.core.CountFrom
import dev.nurserylog.core.DiaperType
import dev.nurserylog.core.FeedMethod
import dev.nurserylog.core.FeedTiming
import dev.nurserylog.core.Kind
import dev.nurserylog.core.Phase
import dev.nurserylog.core.Preferences
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The real service with a real server, real alarms and real notifications, but without a window. */
@RunWith(AndroidJUnit4::class)
class AlertsEndToEndTest : AppTest() {
    private val notifications = process.getSystemService(NotificationManager::class.java)
    private val stored = process.getSharedPreferences("alerts", Context.MODE_PRIVATE)
    private val alerts = process.alerts
    private val session = process.session

    @Before
    fun signIn() = runBlocking {
        // Another test may have left the window open, and what is on screen needs no alert.
        device.pressHome()
        device.wait(Until.gone(By.pkg(process.packageName)), TIMEOUT)
        if (Build.VERSION.SDK_INT >= 33) {
            instrumentation.uiAutomation.grantRuntimePermission(process.packageName, "android.permission.POST_NOTIFICATIONS")
        }
        session.join(TestServer.address, TestServer.load("newborn", "owner"))
        waitFor("the family") { session.snapshot.value.phase == Phase.live }
        alerts.check()
        alerts.change(Preferences(enabled = true))
        waitFor("the first refresh") { "hashes" in stored }
    }

    @Test
    fun anAlarmBringsTheReminderAndSignOutCancelsTheNext() = runBlocking {
        waitFor("an alarm") { hasAlarm() }
        TestServer.partnerSaves(
            newEntry(Kind.feed, start = System.currentTimeMillis() - 50_000)
                .copy(method = FeedMethod.bottle, amountMl = 60.0, nextFeed = FeedTiming(CountFrom.start, 1)),
        )
        alerts.change(Preferences(enabled = true, updates = false))
        alerts.refresh()
        waitFor("the reminder", 60_000) { shown() == listOf(Alert.feed.name) }
        assertTrue("It is done", !hasAlarm() && Alert.feed.name !in stored)

        session.saveEntry(
            newEntry(Kind.feed).copy(method = FeedMethod.bottle, amountMl = 60.0, nextFeed = FeedTiming(CountFrom.start, 120)),
        )
        waitFor("the next alarm") { hasAlarm() }
        assertTrue(alerts.sendTest())

        session.logout()
        waitFor("the cleanup") { stored.all.isEmpty() && shown().isEmpty() && !hasAlarm() && !alerts.preferences.enabled }
    }

    @Test
    fun announcesWhatAnotherCaregiverChanged() = runBlocking {
        TestServer.partnerSaves(newEntry(Kind.diaper).copy(diaper = DiaperType.wet))
        alerts.refresh()
        waitFor("the update") { shown() == listOf(Alert.update.name) }
    }

    private fun shown() = notifications.activeNotifications.map { it.tag }

    private fun hasAlarm() =
        Regex("""dev\.nurserylog\.app\}\s+tag=\S+:(feed|diaper)\s""").containsMatchIn(device.executeShellCommand("dumpsys alarm"))

    private fun waitFor(what: String, timeout: Long = TIMEOUT, condition: () -> Boolean) =
        assertTrue("Should see $what", device.wait({ condition() }, timeout))
}
