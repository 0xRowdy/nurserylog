package dev.nurserylog.app.alerts

import android.content.Context
import android.content.ContextWrapper
import androidx.core.content.edit
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.nurserylog.core.Alert
import dev.nurserylog.core.ApiClient
import dev.nurserylog.core.ApiRequest
import dev.nurserylog.core.ApiResponse
import dev.nurserylog.core.Baby
import dev.nurserylog.core.CountFrom
import dev.nurserylog.core.Credential
import dev.nurserylog.core.Entry
import dev.nurserylog.core.FeedMethod
import dev.nurserylog.core.Kind
import dev.nurserylog.core.Member
import dev.nurserylog.core.MemoryCredentialStore
import dev.nurserylog.core.NewbornMode
import dev.nurserylog.core.Phase
import dev.nurserylog.core.Preferences
import dev.nurserylog.core.RequestError
import dev.nurserylog.core.ServerAddress
import dev.nurserylog.core.Session
import dev.nurserylog.core.State
import dev.nurserylog.core.Units
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

private const val MINUTE = 60_000L

/** Alarms that go off when the test says so, and notifications that nobody sees. */
private class FakePlatform : AlertPlatform {
    override var isAllowed = true
    override var isExact = true
    val off = mutableSetOf<AlertChannel>()
    val alarms = ConcurrentHashMap<Alert, Long>()
    val shown = CopyOnWriteArrayList<Alert>()
    var refusesAlarms = false
    var refreshes = false

    override fun isOn(channel: AlertChannel) = channel !in off
    override fun post(alert: Alert) = (isAllowed && isOn(alert.channel)).also { if (it) shown += alert }
    override fun isShown(alert: Alert, since: Long) = alert in shown
    override fun clear() = shown.clear()
    override fun wake(alert: Alert, at: Long) {
        check(!refusesAlarms)
        alarms[alert] = at
    }
    override fun cancel(alert: Alert) {
        alarms -= alert
    }
    override fun refresh(on: Boolean) {
        refreshes = on
    }
}

private class FakeServer(var state: State) : ApiClient {
    var failure: RequestError? = null

    override suspend fun send(request: ApiRequest): ApiResponse {
        failure?.let { throw it }
        return ApiResponse(Json.encodeToString(State.serializer(), state).toByteArray())
    }
    override fun stream(credential: Credential): Flow<Int> = flow { awaitCancellation() }
}

@RunWith(AndroidJUnit4::class)
class AlertsTest {
    /** Keeps the settings of the real service out of it. */
    private val context = object : ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext) {
        override fun getSharedPreferences(name: String, mode: Int) = super.getSharedPreferences("test-$name", mode)
    }
    private val stored = context.getSharedPreferences("alerts", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(Dispatchers.Default)

    private val start = 1_798_000_000_000
    private val due = start + 120 * MINUTE
    private var now = start
    private val sam = Member("1", "Sam", owner = true)
    private val server = FakeServer(
        State(
            Baby("Riley", "2026-11-18", Units.us), NewbornMode(enabled = true, CountFrom.start, 120), sam,
            listOf(sam, Member("2", "Alex", owner = false)), listOf(feed("first", start)), revision = 1,
        ),
    )
    private val platform = FakePlatform()
    private val session = session()
    private val alerts = Alerts(context, session, platform) { now }

    private fun session(cookie: String = "test") = Session(
        server, MemoryCredentialStore(Credential(ServerAddress.parse("https://nursery.example")!!, "__Secure-nl=$cookie")), scope,
    )

    private fun feed(id: String, start: Long, by: String = "1", version: Int = 1) =
        Entry(id, Kind.feed, start, method = FeedMethod.bottle, amountMl = 60.0, author = by, updatedBy = by, version = version)

    /** Another device changed the journal, and this one has fetched it. */
    private suspend fun sync(change: State.() -> State) {
        server.state = server.state.change().let { it.copy(revision = it.revision + 1) }
        session.refresh()
        alerts.check()
    }

    @Before
    fun turnOn() = runBlocking {
        session.boot()
        alerts.change(Preferences(enabled = true))
        alerts.check()
    }

    @After
    fun cleanUp() {
        scope.cancel()
        stored.edit { clear() }
    }

    @Test
    fun keepsOneAlarmForTheLatestDeadline() = runBlocking {
        assertEquals(mapOf(Alert.feed to due), platform.alarms.toMap())

        sync { copy(entries = listOf(feed("second", start + 60 * MINUTE)) + entries) }
        assertEquals(mapOf(Alert.feed to due + 60 * MINUTE), platform.alarms.toMap())

        sync { copy(newborn = newborn.copy(enabled = false)) }
        assertTrue(platform.alarms.isEmpty() && Alert.feed.name !in stored)
    }

    @Test
    fun anAlarmForAnEarlierDeadlineShowsNothing() = runBlocking {
        sync { copy(entries = listOf(feed("first", start + MINUTE / 2, version = 2))) }
        now = due
        alerts.deliver(Alert.feed)
        assertTrue(platform.shown.isEmpty())
        assertEquals("The later alarm stays", due + MINUTE / 2, platform.alarms[Alert.feed])

        now = due + MINUTE / 2
        repeat(2) { alerts.deliver(Alert.feed) }
        assertEquals(listOf(Alert.feed), platform.shown)
        assertTrue(platform.alarms.isEmpty())
    }

    @Test
    fun comesWithinTheGracePeriodHoweverLateAndroidIs() = runBlocking {
        platform.isExact = false
        for (minutes in 1..720) {
            platform.shown.clear()
            now = start
            sync { copy(newborn = newborn.copy(minutes = minutes)) }
            var alarms = 0
            while (platform.shown.isEmpty()) {
                val at = platform.alarms.remove(Alert.feed)!!
                now = at + minOf((at - now) * 3 / 4, 60 * MINUTE)
                alerts.deliver(Alert.feed)
                alarms++
            }
            assertTrue("$minutes minutes: ${now - start} ms", now - start - minutes * MINUTE in 0..<15 * MINUTE)
            assertTrue("$minutes minutes took $alarms alarms", alarms <= if (minutes <= 16) 1 else 3 + minutes / 100)
        }
    }

    @Test
    fun showsNothingAfterTheGracePeriod() = runBlocking {
        now = due + 15 * MINUTE + 1
        for (wake in listOf<suspend () -> Unit>({ alerts.deliver(Alert.feed) }, { alerts.restore() }, { alerts.check() })) {
            stored.edit { putLong(Alert.feed.name, due) }
            wake()
            assertTrue(platform.shown.isEmpty() && Alert.feed.name !in stored)
        }
    }

    @Test
    fun showsWhatAndroidHeldBackAsSoonAsTheAppIsAwake() = runBlocking {
        now = due + 5 * MINUTE
        alerts.check()
        assertEquals(listOf(Alert.feed), platform.shown)
        assertTrue(platform.alarms.isEmpty())
    }

    @Test
    fun aFeedInTheMeantimeReplacesTheReminder() = runBlocking {
        now = due + 5 * MINUTE
        sync { copy(entries = listOf(feed("second", due + MINUTE)) + entries) }
        assertTrue(platform.shown.isEmpty())
        assertEquals(due + 121 * MINUTE, platform.alarms[Alert.feed])
    }

    @Test
    fun setsAlarmsAgainWhileTheFamilyIsStillOpening() {
        platform.alarms.clear()
        val restarted = Alerts(context, session(), platform) { now }
        restarted.restore()
        assertEquals(due, platform.alarms[Alert.feed])

        now = due
        restarted.deliver(Alert.feed)
        assertEquals(listOf(Alert.feed), platform.shown)
    }

    @Test fun showsNothingAfterSignOut() = showsNothingAfter { session.logout() }

    @Test fun showsNothingInTheDemo() = showsNothingAfter { session.startDemo() }

    @Test
    fun startsOffForAnotherSignInWhenTheSignOutWasNotStored() = runBlocking {
        val next = session("next")
        next.boot()
        val alerts = Alerts(context, next, platform) { now }
        assertTrue(alerts.preferences.enabled)
        alerts.check()
        assertEquals(Preferences(), alerts.preferences)
        assertTrue(platform.alarms.isEmpty())

        alerts.change(Preferences(enabled = true, feed = 60))
        val restarted = Alerts(context, next, platform) { now }
        restarted.check()
        assertEquals(Preferences(enabled = true, feed = 60), restarted.preferences)
    }

    @Test
    fun showsNothingAfterTheSignInExpired() = showsNothingAfter {
        server.failure = RequestError("Pair this device.", 401)
        session.refresh()
        assertEquals(Phase.welcome, session.snapshot.value.phase)
    }

    /** The alarm can be faster than the cleanup, so [alerts] hasn't heard of the end yet. */
    private fun showsNothingAfter(end: suspend () -> Unit) = runBlocking {
        end()
        now = due
        alerts.deliver(Alert.feed)
        stored.edit { putLong(Alert.feed.name, due) }
        alerts.restore()
        assertTrue(platform.shown.isEmpty() && platform.alarms.isEmpty() && Alert.feed.name !in stored)

        alerts.check()
        assertTrue(stored.all.isEmpty())
        assertFalse(alerts.preferences.enabled || platform.refreshes)
    }

    @Test
    fun showsNothingOnceItIsTurnedOffOrForbidden() = runBlocking {
        platform.isAllowed = false
        now = due
        alerts.deliver(Alert.feed)
        assertTrue(Alert.feed.name !in stored)

        platform.isAllowed = true
        now = start
        alerts.check()
        assertEquals(due, platform.alarms[Alert.feed])
        alerts.change(alerts.preferences.copy(enabled = false))
        alerts.check()
        assertTrue(platform.alarms.isEmpty())
        assertFalse(platform.refreshes)
    }

    @Test
    fun keepsAReminderUntilItsChannelIsOnAgain() = runBlocking {
        platform.off += AlertChannel.feed
        alerts.check()
        assertEquals(setOf(AlertChannel.feed), alerts.off)
        now = due
        alerts.deliver(Alert.feed)
        alerts.check()
        assertTrue(platform.shown.isEmpty() && Alert.feed.name in stored)

        platform.off.clear()
        now = due + 10 * MINUTE
        alerts.check()
        assertEquals(listOf(Alert.feed), platform.shown)
        assertTrue(Alert.feed.name !in stored)
    }

    @Test
    fun saysWhenAndroidRefusesAnAlarm() = runBlocking {
        platform.refusesAlarms = true
        alerts.check()
        assertTrue(alerts.failed)

        platform.refusesAlarms = false
        platform.alarms.clear()
        alerts.check()
        assertFalse(alerts.failed)
        assertEquals(due, platform.alarms[Alert.feed])
    }

    @Test
    fun announcesWhatOthersChangedSinceTheFirstRefresh() = runBlocking {
        fun change(by: String) {
            server.state = server.state.run {
                copy(entries = entries + feed("note-$revision", start - MINUTE, by), revision = revision + 1)
            }
        }
        change(by = "2")
        alerts.refresh()
        assertTrue("Changes from before are no news", platform.shown.isEmpty())

        change(by = "1")
        alerts.refresh()
        assertTrue("Own changes are no news", platform.shown.isEmpty())

        platform.off += AlertChannel.family
        change(by = "2")
        alerts.refresh()
        platform.off.clear()
        alerts.refresh()
        assertEquals("News waits until it could be shown", listOf(Alert.update), platform.shown)
        alerts.refresh()
        assertEquals("And comes once", listOf(Alert.update), platform.shown)
    }
}
