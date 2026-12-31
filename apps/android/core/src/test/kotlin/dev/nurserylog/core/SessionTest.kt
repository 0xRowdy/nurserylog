package dev.nurserylog.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class SessionTest {
    private val home = ServerAddress.parse("https://family.example")!!
    private val other = ServerAddress.parse("https://other.example")!!
    private val now = Instant.parse("2026-03-10T12:00:00Z").toEpochMilli()
    private val server = FakeServer()
    private val credentials = MemoryCredentialStore(Credential(home, "nl-local=old"))
    private val offline = RequestError("Offline", 0)
    private val expired = RequestError("Expired", 401)

    private fun TestScope.session(store: CredentialStore = credentials) =
        Session(server, store, backgroundScope, { now }, { zone })

    private suspend fun TestScope.liveSession() = session().also {
        it.enterForeground()
        runCurrent()
        it.boot()
        runCurrent()
        assertEquals(Phase.live, it.snapshot.value.phase)
    }

    // ---- tests/session.test.ts ---------------------------------------------------

    @Test
    fun `live session boots, ignores stale revisions, refreshes on stream updates and handles expiry`() = runTest {
        val session = liveSession()
        val snapshot = session.snapshot
        assertTrue(snapshot.value.connected)
        assertEquals(2, snapshot.value.state?.revision)
        assertEquals(1, server.streams.size)

        // A stale revision from a slow response must never regress state.
        server.revision = 1
        session.refresh()
        assertEquals(2, snapshot.value.state?.revision)

        // A stream message with a newer revision triggers a refresh.
        server.revision = 3
        server.streams[0].revisions.send(3)
        runCurrent()
        assertEquals(3, snapshot.value.state?.revision)

        // A lost connection marks disconnected. Returning to the foreground recovers.
        server.fail = offline
        session.refresh()
        assertFalse(snapshot.value.connected)
        assertEquals("Offline", snapshot.value.error)
        assertNotNull(snapshot.value.state)
        server.fail = null
        session.enterForeground()
        runCurrent()
        assertTrue(snapshot.value.connected)
        assertEquals("", snapshot.value.error)

        // A 401 clears state, closes the stream, forgets the sign-in and returns to welcome.
        server.fail = expired
        assertFailsWith<RequestError> { session.invite(device = true) }
        runCurrent()
        assertEquals(SessionSnapshot(Phase.welcome), snapshot.value)
        assertTrue(server.streams.all { it.closed })
        assertNull(credentials.load())
    }

    @Test
    fun `demo session shares newborn schedule backfill, active-timer uniqueness and photo lifecycle`() = runTest {
        val session = session()
        val seen = mutableListOf<SessionSnapshot>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { session.snapshot.collect(seen::add) }
        session.startDemo()
        assertTrue(seen.none { it.phase == Phase.demo && it.state == null })
        fun state() = session.snapshot.value.state!!
        fun saved(id: String) = state().entries.single { it.id == id }
        assertEquals(Phase.demo, session.snapshot.value.phase)

        session.saveEntry(LogEntryInput("s1", Kind.sleep, now - 60_000, running = true))
        val twice = assertFailsWith<UserError> { session.saveEntry(LogEntryInput("s2", Kind.sleep, now, running = true)) }
        assertEquals("This timer is already running.", twice.message)

        val jpeg = byteArrayOf(1, 2, 3)
        session.saveEntry(LogEntryInput("n1", Kind.note, now, note = "Smile", photo = PhotoEdit.Replace(jpeg)))
        val note = saved("n1")
        assertTrue(note.hasPhoto)
        assertContentEquals(jpeg, session.photo(note))
        session.saveEntry(LogEntryInput("n1", Kind.note, now, note = "Big smile"), note)
        assertEquals(2, saved("n1").version)
        assertTrue(saved("n1").hasPhoto)
        session.saveEntry(LogEntryInput("n1", Kind.note, now, note = "Smile", photo = PhotoEdit.Remove), saved("n1"))
        assertFalse(saved("n1").hasPhoto)
        session.deleteEntry(saved("n1"))
        assertFailsWith<UserError> { session.photo(note) }

        // Deleting the newer feed restores the deadline from before newborn mode.
        session.setNewborn(true)
        val original = state().newborn
        assertTrue(original.enabled)
        session.saveEntry(LogEntryInput(
            "f-new", Kind.feed, now + 1000, method = FeedMethod.bottle, amountMl = 90.0, nextFeed = FeedTiming(CountFrom.end, 45),
        ))
        assertEquals(NewbornMode(true, CountFrom.end, 45), state().newborn)
        session.deleteEntry(saved("f-new"))
        assertEquals(original, state().newborn)

        assertTrue(server.requests.isEmpty())
        session.logout()
        assertEquals(Phase.live, session.snapshot.value.phase)
    }

    // ---- sign-in ---------------------------------------------------------------------

    @Test
    fun `without a sign-in the app shows welcome`() = runTest {
        val session = session(MemoryCredentialStore())
        session.boot()
        assertEquals(SessionSnapshot(Phase.welcome), session.snapshot.value)
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun `an unreachable server keeps the sign-in until it is forgotten`() = runTest {
        val session = session()
        server.fail = offline
        session.boot()
        assertEquals(SessionSnapshot(Phase.boot, error = "Offline", address = home), session.snapshot.value)
        assertNotNull(credentials.load())
        server.fail = null
        session.boot()
        assertEquals(Phase.live, session.snapshot.value.phase)
        server.requests.clear()
        session.forget()
        assertEquals(SessionSnapshot(Phase.welcome), session.snapshot.value)
        assertNull(credentials.load())
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun `an expired sign-in is dropped at boot`() = runTest {
        server.fail = expired
        val session = session()
        session.boot()
        assertEquals(SessionSnapshot(Phase.welcome), session.snapshot.value)
        assertNull(credentials.load())
    }

    @Test
    fun `checking and joining a server never sends a cookie, and the new one goes only to its origin`() = runTest {
        val session = session()
        session.boot()
        server.requests.clear()
        assertFalse(session.needsSetup(other))
        session.join(other, " ABCD ", " Pat ")
        assertEquals(listOf("GET status", "POST join", "GET state"), server.calls)
        assertEquals(listOf(null, null, "nl-local=new"), server.requests.map { it.cookie })
        assertTrue(server.requests.all { it.address == other })
        assertEquals("""{"code":"ABCD","name":"Pat"}""", server.requests[1].body.toString())
        assertEquals(other, session.snapshot.value.address)
        assertEquals("nl-local=new", credentials.load()?.cookie)
    }

    @Test
    fun `setup sends the baby`() = runTest {
        val session = session(MemoryCredentialStore())
        session.boot()
        session.setup(home, "ABCD", "Sam", Baby(" Riley ", "2026-01-01", Units.metric))
        assertEquals(
            """{"code":"ABCD","name":"Sam","baby":{"name":"Riley","birthDate":"2026-01-01","units":"metric"}}""",
            server.requests.first().body.toString(),
        )
        assertEquals(Phase.live, session.snapshot.value.phase)
    }

    @Test
    fun `a sign-in interrupted after the code was spent resumes from boot`() = runTest {
        val store = MemoryCredentialStore()
        val session = session(store)
        session.boot()
        server.gate = CompletableDeferred()
        val join = async { session.join(home, "ABCD") }
        runCurrent()
        server.fail = offline
        server.gate!!.complete(Unit)
        join.await()
        assertEquals("Offline", session.snapshot.value.error)
        server.fail = null
        session.boot()
        assertEquals(Phase.live, session.snapshot.value.phase)
    }

    @Test
    fun `signing out needs the server and clears everything`() = runTest {
        val session = liveSession()
        server.fail = offline
        assertFailsWith<RequestError> { session.logout() }
        assertEquals(Phase.live, session.snapshot.value.phase)
        server.fail = null
        session.logout()
        runCurrent()
        assertEquals(SessionSnapshot(Phase.welcome), session.snapshot.value)
        assertNull(credentials.load())
        assertTrue(server.streams.all { it.closed })
        assertEquals(401, assertFailsWith<RequestError> { session.setNewborn(true) }.status)
    }

    @Test
    fun `each sign-in has its own id`() = runTest {
        val session = liveSession()
        val first = assertNotNull(session.signIn)
        assertFalse("nl=" in first)
        session.logout()
        assertNull(session.signIn)
        credentials.save(Credential(home, "nl=another"))
        session.boot()
        assertNotEquals(first, assertNotNull(session.signIn))
        session.startDemo()
        assertNull(session.signIn)
    }

    // ---- late work -------------------------------------------------------------------

    @Test
    fun `work that finishes after sign-out changes nothing`() = runTest {
        for (failure in listOf(null, expired, offline)) {
            credentials.save(Credential(home, "nl-local=old"))
            server.fail = null
            val session = session()
            session.boot()
            server.fail = failure
            server.gate = CompletableDeferred()
            var applied = false
            val background = async { session.refreshInBackground { applied = true } }
            val foreground = launch { session.refresh() }
            runCurrent()
            session.forget()
            server.gate!!.complete(Unit)
            server.gate = null
            assertFalse(background.await())
            foreground.join()
            assertFalse(applied)
            assertEquals(SessionSnapshot(Phase.welcome), session.snapshot.value)
        }
    }

    @Test
    fun `a late answer from the previous family does not touch the next one`() = runTest {
        for (failure in listOf(null, expired)) {
            credentials.save(Credential(home, "nl-local=old"))
            val session = session()
            session.boot()
            val gate = CompletableDeferred<Unit>()
            server.gate = gate
            server.fail = failure
            server.name = "Old"
            var applied = false
            val late = async { session.refreshInBackground { applied = true } }
            runCurrent()
            server.gate = null
            server.fail = null
            server.name = "New"
            session.forget()
            session.join(other, "ABCD")
            gate.complete(Unit)
            assertFalse(late.await())
            assertFalse(applied)
            assertEquals("New", session.snapshot.value.state?.baby?.name)
            assertEquals(other, session.snapshot.value.address)
            assertEquals("nl-local=new", credentials.load()?.cookie)
        }
    }

    @Test
    fun `a late sign-out does not end the next sign-in`() = runTest {
        val session = session()
        session.boot()
        val gate = CompletableDeferred<Unit>()
        server.gate = gate
        val late = async { session.logout() }
        runCurrent()
        server.gate = null
        session.forget()
        session.join(other, "ABCD")
        gate.complete(Unit)
        late.await()
        assertEquals(Phase.live, session.snapshot.value.phase)
        assertEquals("nl-local=new", credentials.load()?.cookie)
    }

    @Test
    fun `a sign-in that finishes after the demo started is ignored`() = runTest {
        val store = MemoryCredentialStore()
        val session = session(store)
        session.boot()
        server.gate = CompletableDeferred()
        val join = async { runCatching { session.join(home, "ABCD") } }
        runCurrent()
        session.startDemo()
        server.gate!!.complete(Unit)
        assertTrue(join.await().isFailure)
        assertEquals(Phase.demo, session.snapshot.value.phase)
        assertNull(store.load())
    }

    @Test
    fun `background refresh boots a new process without opening the stream`() = runTest {
        val session = session()
        val revisions = mutableListOf<Int>()
        assertTrue(session.refreshInBackground { revisions += it.revision })
        server.revision = 5
        assertTrue(session.refreshInBackground { revisions += it.revision })
        server.fail = offline
        assertFalse(session.refreshInBackground { revisions += it.revision })
        assertEquals(listOf(2, 5), revisions)
        assertTrue(server.streams.isEmpty())
        session.startDemo()
        assertFalse(session.refreshInBackground { revisions += it.revision })
    }

    // ---- live connection -------------------------------------------------------------

    @Test
    fun `the stream reconnects with a growing pause and closes in the background`() = runTest {
        val session = liveSession()
        server.streams[0].revisions.close()
        runCurrent()
        assertEquals(1, server.streams.size)
        advanceTimeBy(1.seconds + 1.milliseconds)
        assertEquals(2, server.streams.size)
        server.streams[1].revisions.close()
        advanceTimeBy(1.seconds)
        assertEquals(2, server.streams.size)
        advanceTimeBy(1.seconds + 1.milliseconds)
        assertEquals(3, server.streams.size)

        session.enterBackground()
        runCurrent()
        assertTrue(server.streams.all { it.closed })
        server.requests.clear()
        advanceTimeBy(120.seconds)
        assertTrue(server.requests.isEmpty())
        assertEquals(3, server.streams.size)
        assertEquals(Phase.live, session.snapshot.value.phase)

        session.enterForeground()
        runCurrent()
        assertEquals(listOf("GET state"), server.calls)
        assertEquals(4, server.streams.size)
    }

    @Test
    fun `without stream messages the journal is still refreshed`() = runTest {
        val session = liveSession()
        server.revision = 7
        advanceTimeBy(20.seconds + 1.milliseconds)
        assertEquals(7, session.snapshot.value.state?.revision)

        server.streams[0].revisions.send(7)
        runCurrent()
        server.requests.clear()
        advanceTimeBy(60.seconds)
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun `an expired sign-in found by the stream returns to welcome once`() = runTest {
        val session = liveSession()
        server.fail = expired
        server.streams[0].revisions.close()
        runCurrent()
        assertEquals(SessionSnapshot(Phase.welcome), session.snapshot.value)
        server.requests.clear()
        advanceTimeBy(60.seconds)
        assertTrue(server.requests.isEmpty())
    }

    // ---- writes ----------------------------------------------------------------------

    @Test
    fun `writes use the version the form opened with`() = runTest {
        val session = session()
        session.boot()
        server.requests.clear()
        val previous = entry(Kind.note, now, id = "n1", version = 4)
        val input = LogEntryInput("n1", Kind.note, now, note = "Smile", photo = PhotoEdit.Remove)
        session.saveEntry(input)
        session.saveEntry(input, previous)
        session.deleteEntry(previous)
        assertEquals(
            listOf("POST entries", "GET state", "PUT entries/n1", "GET state", "DELETE entries/n1", "GET state"), server.calls,
        )
        val (post, put, delete) = server.requests.filter { it.method != "GET" }.map { it.body!!.jsonObject }
        assertNull(post["version"])
        assertEquals(JsonNull, put["photo"])
        assertEquals(JsonPrimitive(4), put["version"])
        assertEquals("""{"version":4}""", delete.toString())
    }

    @Test
    fun `family changes use their routes`() = runTest {
        val session = session()
        session.boot()
        server.requests.clear()
        session.updateBaby(Baby("Riley", "2026-01-01", Units.us))
        session.setNewborn(true)
        session.revokeMember("m2")
        assertEquals(listOf("PUT baby", "PUT newborn", "DELETE members/m2"), server.calls.filter { it != "GET state" })
        val device = session.invite(device = true)
        assertEquals("https://family.example/#join=ABCD-EFGH-JKLM-NP23&as=device", device.link)
        assertEquals("https://family.example/#join=ABCD-EFGH-JKLM-NP23&as=caregiver", session.invite(device = false).link)
        assertEquals(9, device.expiresAt)
    }

    @Test
    fun `the demo checks the baby profile like a server`() = runTest {
        val session = session()
        session.startDemo()
        val baby = Baby("Robin", "2026-01-01", Units.metric)
        for ((wrong, text) in mapOf(
            baby.copy(name = " ") to "Enter a baby name.",
            baby.copy(name = "x".repeat(61)) to "Use up to 60 characters for a baby name.",
            baby.copy(name = "a\u0000") to "Use up to 60 characters for a baby name.",
            baby.copy(birthDate = "2026-03-11") to "Enter a valid birth date.",
            baby.copy(birthDate = "1899-12-31") to "Enter a valid birth date.",
            baby.copy(birthDate = "2025-02-30") to "Enter a valid birth date.",
        )) assertEquals(text, assertFailsWith<UserError> { session.updateBaby(wrong) }.message)
        session.updateBaby(baby)
        assertEquals(baby, session.snapshot.value.state?.baby)
        assertFailsWith<UserError> { session.invite(device = true) }
    }

    @Test
    fun `photos come from memory until the entry changes or the session ends`() = runTest {
        val session = session()
        session.boot()
        server.requests.clear()
        val entry = entry(Kind.note, now, id = "n1").copy(hasPhoto = true)
        fun fetched() = server.calls.count { it == "GET entries/n1/photo" }
        repeat(2) { assertEquals("entries/n1/photo", session.photo(entry).decodeToString()) }
        assertEquals(1, fetched())
        session.photo(entry.copy(version = 2))
        assertEquals(2, fetched())
        session.boot()
        session.photo(entry)
        assertEquals(3, fetched())
    }
}
