package dev.nurserylog.app.alerts

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import dev.nurserylog.core.Alert
import dev.nurserylog.core.JournalMark
import dev.nurserylog.core.Phase
import dev.nurserylog.core.Preferences
import dev.nurserylog.core.Reminder
import dev.nurserylog.core.Session
import dev.nurserylog.core.State
import dev.nurserylog.core.isReminderDue
import dev.nurserylog.core.journalMark
import dev.nurserylog.core.reminderPlan
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val MINUTE = 60_000L
private val reminders = listOf(Alert.feed, Alert.diaper)

/**
 * When to set an inexact alarm for something due [at] that time. Android may hold one back by three quarters
 * of the time that was left when it was set, up to an hour. So a reminder that is far away starts with an
 * earlier alarm, which sets the next one from closer by, until the last is well within the grace period.
 */
internal fun wakeUp(at: Long, now: Long): Long {
    val left = at - now
    return if (left <= 16 * MINUTE) at else now + (left - 5 * MINUTE) * 4 / 7
}

/**
 * Care reminders and update alerts, scheduled and posted on this phone without a push service. They
 * belong to one sign-in, so the next one starts with them off. Create one per process and [start] it.
 */
class Alerts(
    context: Context, private val session: Session,
    private val platform: AlertPlatform = AndroidAlertPlatform(context), private val clock: () -> Long = System::currentTimeMillis,
) {
    private val stored = context.getSharedPreferences("alerts", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** This phone's switch and choices. */
    var preferences by mutableStateOf(
        Preferences(
            stored.getBoolean("enabled", false), stored.getBoolean("updates", true),
            stored.getInt("feedMinutes", 0), stored.getInt("diaperMinutes", 0),
        ),
    )
        private set

    /** Android's permission to show notifications. */
    var allowed by mutableStateOf(platform.isAllowed)
        private set

    /** What is turned off in Android's Settings, although notifications are allowed. */
    var off by mutableStateOf(channelsOff())
        private set

    /** Reminders come on time. Otherwise Android may hold them back to save battery. */
    var punctual by mutableStateOf(platform.isExact)
        private set

    /** Android refused to schedule a reminder. */
    var failed by mutableStateOf(false)
        private set

    val isActive get() = preferences.enabled && allowed

    /** The journal is on screen, so its changes are seen and need no alert. */
    @Volatile private var visible = false

    fun start() {
        scope.launch {
            session.snapshot.distinctUntilChanged { old, new -> old.phase == new.phase && old.state === new.state }.collect { update() }
        }
    }

    fun enterForeground() {
        visible = true
        scope.launch { check() }
    }

    fun enterBackground() {
        visible = false
    }

    /** Reads again what people change in Android's Settings, and brings the reminders in line with it. */
    suspend fun check() = withContext(Dispatchers.Default) {
        readSettings()
        update()
    }

    fun change(next: Preferences) {
        preferences = next
        stored.edit {
            putBoolean("enabled", next.enabled)
            putBoolean("updates", next.updates)
            putInt("feedMinutes", next.feed)
            putInt("diaperMinutes", next.diaper)
        }
        scope.launch { update() }
    }

    /** True once the test is among the phone's notifications. */
    suspend fun sendTest(): Boolean {
        val now = clock()
        return platform.post(Alert.test) && withTimeoutOrNull(3_000) {
            while (!platform.isShown(Alert.test, since = now)) delay(50)
        } != null
    }

    private fun readSettings() {
        allowed = platform.isAllowed
        off = channelsOff()
        punctual = platform.isExact
    }

    private fun channelsOff() = AlertChannel.entries.filterNot(platform::isOn).toSet()

    /** Brings the alarms, the background refresh and the journal mark in line with the sign-in, the switch and the permission. */
    @Synchronized
    private fun update() {
        val (phase, state) = session.snapshot.value
        if (phase == Phase.welcome || phase == Phase.demo) return reset()
        claim()
        platform.refresh(isActive)
        failed = false
        if (!isActive) {
            reminders.forEach(::cancel)
            mark = null
        } else if (state != null) {
            remind(state)
            if (visible) mark?.let { mark = journalMark(state).newest(it) }
        }
    }

    /** A sign-out may have failed to store that alerts are off. Whatever belongs to another sign-in is dropped, never used. */
    private fun claim() {
        val signIn = session.signIn ?: return
        val owner = stored.getString("owner", null)
        if (owner == signIn) return
        if (owner != null) reset()
        stored.edit { putString("owner", signIn) }
    }

    private fun reset() {
        platform.refresh(false)
        reminders.forEach(::cancel)
        stored.edit { clear() }
        preferences = Preferences()
        failed = false
        platform.clear()
    }

    // Background refresh

    internal suspend fun refresh() {
        readSettings()
        if (isActive) session.refreshInBackground(::refreshed)
        // The sign-in may have ended meanwhile, and Android may freeze the app as soon as this returns.
        update()
    }

    /** The first refresh after alerts were turned on has nothing to compare with and only sets the mark. */
    @Synchronized
    private fun refreshed(state: State) {
        claim()
        if (!isActive) return
        val next = journalMark(state)
        val news = preferences.updates && !visible && next.hasNewsSince(mark)
        // Without its alert the news stays news, for the next refresh.
        if (!news || platform.post(Alert.update)) mark = next.newest(mark)
    }

    private var mark: JournalMark?
        get() = stored.getStringSet("hashes", null)?.let { JournalMark(stored.getInt("revision", 0), it) }
        set(value) = stored.edit {
            if (value == null) remove("hashes").remove("revision")
            else putStringSet("hashes", value.hashes).putInt("revision", value.revision)
        }

    // Reminders. Android forgets alarms when the phone restarts, so the deadlines are stored too, under the
    // name of the alert and until it was shown.

    private fun remind(state: State) {
        val now = clock()
        val plan = reminderPlan(state, preferences, now)
        for (alert in reminders) {
            val next = plan.find { it.alert == alert }
            when {
                next != null -> schedule(alert, next.at, now)
                isWaiting(alert, state, now) -> deliver(alert)
                else -> cancel(alert)
            }
        }
    }

    /** Whether the stored deadline of [alert] has passed, and neither newer care nor a changed choice replaces it. */
    private fun isWaiting(alert: Alert, state: State, now: Long): Boolean {
        val at = stored.getLong(alert.name, Long.MAX_VALUE)
        return at <= now && Reminder(alert, at) in reminderPlan(state, preferences, at - 1) &&
            state.entries.none { it.kind.name == alert.name && it.start in at..now }
    }

    private fun schedule(alert: Alert, at: Long, now: Long) {
        stored.edit { putLong(alert.name, at) }
        try {
            platform.wake(alert, if (platform.isExact) at else wakeUp(at, now))
        } catch (_: RuntimeException) {
            failed = true
        }
    }

    private fun cancel(alert: Alert) {
        stored.edit { remove(alert.name) }
        platform.cancel(alert)
    }

    /** Shows the reminder if its deadline has arrived. An alarm for [alert] went off, or it may have been missed. */
    @Synchronized
    internal fun deliver(alert: Alert) {
        if (alert.name !in stored) return
        val at = stored.getLong(alert.name, 0)
        val now = clock()
        when {
            !mayRemind() -> cancel(alert)
            // This was an early alarm, or one for a deadline that has moved since.
            at > now -> schedule(alert, at, now)
            // While its channel is off it stays, in case someone turns that on in time.
            !isReminderDue(at, sentAt = 0, now) || platform.post(alert) -> cancel(alert)
        }
    }

    /** Sets the alarms again after a restart or an update, which end them all. */
    @Synchronized
    internal fun restore() = reminders.forEach(::deliver)

    /** Nothing changes here while the saved family is still opening. */
    private fun mayRemind(): Boolean {
        allowed = platform.isAllowed
        return isActive && session.snapshot.value.phase.let { it == Phase.boot || it == Phase.live }
    }
}
