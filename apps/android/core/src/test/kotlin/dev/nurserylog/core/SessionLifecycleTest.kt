package dev.nurserylog.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.util.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** Sign-ins that start, end and overlap while storage or the server is slow or broken. */
@OptIn(ExperimentalCoroutinesApi::class)
class SessionLifecycleTest {
    private val home = ServerAddress.parse("https://family.example")!!
    private val other = ServerAddress.parse("https://other.example")!!
    private val old = Credential(home, "nl-local=old")
    private val new = Credential(other, "nl-local=new")
    private val server = FakeServer()
    private val offline = RequestError("Offline", 0)
    private val expired = RequestError("Expired", 401)

    private fun TestScope.session(store: CredentialStore) = Session(server, store, backgroundScope)

    private suspend fun TestScope.live(store: CredentialStore) = session(store).also {
        it.enterForeground()
        it.boot()
        runCurrent()
        assertEquals(Phase.live, it.snapshot.value.phase)
    }

    private fun Session.assertEnded(problem: StorageProblem? = null) =
        assertEquals(SessionSnapshot(Phase.welcome, storageProblem = problem), snapshot.value)

    private suspend fun assertNotPaired(work: suspend () -> Unit) =
        assertEquals(401, assertFailsWith<RequestError> { work() }.status)

    // ---- storage that is slow ------------------------------------------------------------

    @Test
    fun `leaving while the sign-in is being saved does not sign back in`() = runTest {
        val store = FakeStore()
        val session = session(store)
        session.boot()
        store.saveGate = CompletableDeferred()
        val join = async { runCatching { session.join(other, "ABCD") } }
        runCurrent()
        val forget = launch { session.forget() }
        runCurrent()
        session.assertEnded()
        store.saveGate!!.complete(Unit)
        forget.join()
        assertTrue(join.await().isFailure)
        session.assertEnded()
        assertNull(store.load())
        assertEquals(listOf("POST join"), server.calls)
    }

    @Test
    fun `cleaning up after an expired sign-in never removes the next one`() = runTest {
        val store = FakeStore(old)
        val session = session(store)
        session.boot()
        store.clearGate = CompletableDeferred()
        server.fail = expired
        session.refresh()
        session.assertEnded()
        server.fail = null
        val join = async { session.join(other, "ABCD") }
        runCurrent()
        store.clearGate!!.complete(Unit)
        join.await()
        assertEquals(Phase.live, session.snapshot.value.phase)
        assertEquals(new, store.load())
    }

    @Test
    fun `two sessions that share storage do not remove each other's sign-in`() = runTest {
        val store = FakeStore(old)
        val first = session(store)
        first.boot()
        store.clearGate = CompletableDeferred()
        val forget = launch { first.forget() }
        runCurrent()
        val second = session(store)
        second.join(other, "ABCD")
        store.clearGate!!.complete(Unit)
        forget.join()
        assertEquals(new, store.load())
    }

    @Test
    fun `memory storage clears only the sign-in it is asked to`() = runTest {
        val store = MemoryCredentialStore(new)
        store.clear(old)
        assertEquals(new, store.load())
        store.clear(new.copy())
        assertNull(store.load())
    }

    // ---- storage that fails ----------------------------------------------------------------

    @Test
    fun `a sign-in that cannot be saved stays open and is saved later without the code`() = runTest {
        val store = FakeStore().apply { broken = true }
        val session = session(store)
        session.boot()
        session.join(other, "ABCD")
        assertEquals(Phase.live, session.snapshot.value.phase)
        assertEquals(StorageProblem.notSaved, session.snapshot.value.storageProblem)
        session.retryStorage()
        assertEquals(StorageProblem.notSaved, session.snapshot.value.storageProblem)
        store.broken = false
        session.retryStorage()
        assertNull(session.snapshot.value.storageProblem)
        assertEquals(new, store.load())
        assertEquals(1, server.calls.count { it == "POST join" })
    }

    @Test
    fun `an unsaved sign-in survives a lost connection`() = runTest {
        val store = FakeStore().apply { broken = true }
        val session = session(store)
        session.boot()
        server.gate = CompletableDeferred()
        val join = async { session.join(other, "ABCD") }
        runCurrent()
        server.fail = offline
        server.gate!!.complete(Unit)
        join.await()
        assertEquals(
            SessionSnapshot(Phase.boot, error = "Offline", address = other, storageProblem = StorageProblem.notSaved), session.snapshot.value,
        )
        server.fail = null
        session.boot()
        assertEquals(Phase.live, session.snapshot.value.phase)
    }

    @Test
    fun `storage that never answers is given up on`() = runTest {
        val store = FakeStore().apply { saveGate = CompletableDeferred() }
        val session = session(store)
        session.boot()
        val join = async { session.join(other, "ABCD") }
        advanceTimeBy(11.seconds)
        assertTrue(join.isCompleted)
        assertEquals(Phase.live, session.snapshot.value.phase)
        assertEquals(StorageProblem.notSaved, session.snapshot.value.storageProblem)
    }

    @Test
    fun `a caller that goes away does not waste the code`() = runTest {
        for (whileSaving in listOf(false, true)) {
            val store = FakeStore()
            val session = session(store)
            session.boot()
            val gate = CompletableDeferred<Unit>()
            if (whileSaving) store.saveGate = gate else server.gate = gate
            val join = launch { session.join(other, "ABCD") }
            runCurrent()
            join.cancel()
            runCurrent()
            server.gate = null
            gate.complete(Unit)
            runCurrent()
            assertEquals(Phase.live, session.snapshot.value.phase)
            assertEquals(new, store.load())
        }
    }

    @Test
    fun `the journal leaves at once even when the sign-in cannot be removed`() = runTest {
        for (byServer in listOf(true, false)) {
            val store = FakeStore(old).apply { broken = true }
            store.clearGate = CompletableDeferred()
            val session = session(store)
            session.boot()
            if (byServer) server.fail = expired
            val ending = launch { if (byServer) session.refresh() else session.forget() }
            runCurrent()
            server.fail = null
            session.assertEnded()
            store.clearGate!!.complete(Unit)
            ending.join()
            runCurrent()
            session.assertEnded(StorageProblem.notRemoved)

            // It must not come back while the app runs, even though storage still has it.
            session.boot()
            session.assertEnded(StorageProblem.notRemoved)
            store.broken = false
            session.retryStorage()
            session.assertEnded()
            assertNull(store.load())
        }
    }

    @Test
    fun `ending an unsaved sign-in does not bring back the family it replaced`() = runTest {
        for (byServer in listOf(true, false)) for (stillBroken in listOf(true, false)) {
            val store = FakeStore(old)
            val session = session(store)
            session.boot()
            store.broken = true
            session.join(other, "ABCD")
            assertEquals(StorageProblem.notReplaced, session.snapshot.value.storageProblem)
            store.broken = stillBroken
            if (byServer) {
                server.fail = expired
                session.refresh()
                server.fail = null
                runCurrent()
            } else session.forget()
            if (stillBroken) {
                session.assertEnded(StorageProblem.notRemoved)
                session.boot()
                session.assertEnded(StorageProblem.notRemoved)
                store.broken = false
                session.retryStorage()
            }
            session.assertEnded()
            assertNull(store.load())
            session.boot()
            session.assertEnded()
        }
    }

    @Test
    fun `removing again never takes a newer sign-in along`() = runTest {
        for (wasReadable in listOf(true, false)) for (retry in listOf(Session::retryStorage, Session::boot, Session::forget)) {
            val store = FakeStore(old)
            val session = session(store)
            store.unreadable = !wasReadable
            session.boot()
            store.broken = true
            session.forget()
            session.assertEnded(StorageProblem.notRemoved)

            store.broken = false
            store.unreadable = false
            val newest = Credential(home, "nl-local=newest")
            store.save(newest)
            retry(session)
            assertEquals(newest, store.load())
            // A stored sign-in that was never seen may be the forgotten one, so it is neither removed nor opened.
            if (!wasReadable) session.assertEnded(StorageProblem.notRemoved)
            else if (retry != Session::boot) session.assertEnded()
        }
    }

    @Test
    fun `saving again over an unknown sign-in needs empty storage`() = runTest {
        for (stored in listOf(Credential(home, "nl-local=newest"), null)) {
            val store = FakeStore(old).apply {
                broken = true
                unreadable = true
            }
            val session = session(store)
            session.boot()
            session.forget()
            session.join(other, "ABCD")
            assertEquals(Phase.live, session.snapshot.value.phase)
            assertEquals(StorageProblem.notReplaced, session.snapshot.value.storageProblem)

            store.broken = false
            store.unreadable = false
            if (stored != null) store.save(stored) else store.clear(old)
            session.retryStorage()
            assertEquals(stored ?: new, store.load())
            assertEquals(StorageProblem.notReplaced.takeIf { stored != null }, session.snapshot.value.storageProblem)
            session.forget()
            assertEquals(stored, store.load())
            session.assertEnded(StorageProblem.notRemoved.takeIf { stored != null })
        }
    }

    @Test
    fun `saving again never replaces a newer sign-in`() = runTest {
        val store = FakeStore(old)
        val session = session(store)
        session.boot()
        store.broken = true
        session.join(other, "ABCD")
        store.broken = false
        val newest = Credential(home, "nl-local=newest")
        store.save(newest)
        repeat(2) {
            session.retryStorage()
            assertEquals(newest, store.load())
            assertEquals(StorageProblem.notReplaced, session.snapshot.value.storageProblem)
        }
        session.forget()
        session.assertEnded()
        assertEquals(newest, store.load())
    }

    @Test
    fun `a save that arrives after it was given up on counts`() = runTest {
        val store = FakeStore(old)
        val session = session(store)
        session.boot()
        store.broken = true
        session.join(other, "ABCD")
        store.broken = false
        store.save(new)
        session.retryStorage()
        assertNull(session.snapshot.value.storageProblem)
    }

    @Test
    fun `memory storage replaces only what is expected`() = runTest {
        val store = MemoryCredentialStore()
        assertFalse(store.replace(old, new))
        assertNull(store.load())
        assertTrue(store.replace(null, old))
        assertFalse(store.replace(null, new))
        assertTrue(store.replace(old.copy(), new))
        assertEquals(new, store.load())
    }

    @Test
    fun `storage that cannot be read is not taken for an empty one`() = runTest {
        val store = FakeStore(old).apply { loadGate = CompletableDeferred() }
        val session = session(store)
        val boot = async { session.boot() }
        advanceTimeBy(11.seconds)
        assertTrue(boot.isCompleted)
        assertEquals(
            SessionSnapshot(Phase.boot, error = "This phone couldn’t read the saved connection. Try again."), session.snapshot.value,
        )
        store.loadGate = null
        session.boot()
        assertEquals(Phase.live, session.snapshot.value.phase)
    }

    @Test
    fun `forgetting while storage cannot be read is reported until storage is empty`() = runTest {
        val store = FakeStore(old).apply { loadGate = CompletableDeferred() }
        val session = session(store)
        val forget = async { session.forget() }
        advanceTimeBy(21.seconds)
        assertTrue(forget.isCompleted)
        session.assertEnded(StorageProblem.notRemoved)
        store.loadGate = null
        session.boot()
        session.assertEnded(StorageProblem.notRemoved)
        store.clear(old)
        session.retryStorage()
        session.assertEnded()
    }

    @Test
    fun `a new sign-in is saved although reading hangs`() = runTest {
        val store = FakeStore(old).apply { loadGate = CompletableDeferred() }
        val session = session(store)
        val boot = async { session.boot() }
        runCurrent()
        val join = async { session.join(other, "ABCD") }
        advanceTimeBy(11.seconds)
        assertTrue(boot.isCompleted && join.isCompleted)
        assertEquals(Phase.live, session.snapshot.value.phase)
        assertNull(session.snapshot.value.storageProblem)
        store.loadGate = null
        assertEquals(new, store.load())
    }

    // ---- attempts that overlap -----------------------------------------------------------------

    @Test
    fun `the latest pairing wins over one that answers first`() = runTest {
        val store = FakeStore()
        val session = session(store)
        session.boot()
        val gates = List(2) { CompletableDeferred<Unit>() }
        val attempts = listOf(home, other).mapIndexed { index, address ->
            server.gate = gates[index]
            async { runCatching { session.join(address, "ABCD") } }.also { runCurrent() }
        }
        server.gate = null
        gates[0].complete(Unit)
        assertTrue(attempts[0].await().isFailure)
        gates[1].complete(Unit)
        assertTrue(attempts[1].await().isSuccess)
        assertEquals(other, session.snapshot.value.address)
        assertEquals(new, store.load())
    }

    @Test
    fun `background work leaves a boot under way alone`() = runTest {
        for (cancelled in listOf(true, false)) {
            server.requests.clear()
            val session = session(FakeStore(old))
            val gate = CompletableDeferred<Unit>()
            server.gate = gate
            val boot = launch { session.boot() }
            runCurrent()
            var applied = 0
            val background = async { session.refreshInBackground { applied++ } }
            runCurrent()
            if (cancelled) background.cancel()
            runCurrent()
            server.gate = null
            gate.complete(Unit)
            boot.join()
            assertEquals(Phase.live, session.snapshot.value.phase)
            assertEquals(listOf("GET state"), server.calls)
            if (!cancelled) assertTrue(background.await())
            assertEquals(if (cancelled) 0 else 1, applied)
        }
    }

    @Test
    fun `a boot whose caller goes away still finishes`() = runTest {
        val session = session(FakeStore(old))
        server.gate = CompletableDeferred()
        val boot = launch { session.boot() }
        runCurrent()
        boot.cancel()
        server.gate!!.complete(Unit)
        runCurrent()
        assertEquals(Phase.live, session.snapshot.value.phase)
    }

    // ---- the stream --------------------------------------------------------------------------

    @Test
    fun `a stream that is refused ends the sign-in`() = runTest {
        val store = FakeStore(old)
        server.failStream = expired
        val session = session(store)
        session.enterForeground()
        session.boot()
        runCurrent()
        session.assertEnded()
        assertNull(store.load())
    }

    @Test
    fun `an announced revision is fetched again until it arrives`() = runTest {
        val session = live(FakeStore(old))
        server.fail = offline
        server.revision = 3
        server.streams.single().revisions.send(3)
        advanceTimeBy(5.seconds)
        assertEquals(2, session.snapshot.value.state?.revision)
        assertFalse(session.snapshot.value.connected)
        server.fail = null
        advanceTimeBy(20.seconds)
        assertEquals(3, session.snapshot.value.state?.revision)
        assertTrue(session.snapshot.value.connected)
        server.requests.clear()
        advanceTimeBy(5.minutes)
        assertTrue(server.requests.isEmpty())
        assertEquals(1, server.streams.size)
    }

    @Test
    fun `a stream that ends while a revision is missing is opened again`() = runTest {
        server.onStream = { it.revisions.trySend(server.revision) }
        val session = live(FakeStore(old))
        server.fail = offline
        server.revision = 3
        server.streams.single().revisions.trySend(3)
        advanceTimeBy(10.seconds)
        server.streams.single().revisions.close()
        // Only the state cannot be fetched now.
        server.failState = offline
        server.fail = null
        advanceTimeBy(2.seconds)
        assertEquals(2, server.streams.size)

        // Fetching goes on at its own pace meanwhile, neither forgotten nor started over by each connection.
        server.onStream = {
            it.revisions.trySend(3)
            it.revisions.close()
        }
        server.streams.last().revisions.close()
        server.requests.clear()
        advanceTimeBy(60.seconds)
        assertTrue(server.streams.size in 5..8, "${server.streams.size} connections")
        assertTrue(server.requests.size in 3..14, "${server.requests.size} fetches")
        server.failState = null
        advanceTimeBy(21.seconds)
        assertEquals(3, session.snapshot.value.state?.revision)
    }

    @Test
    fun `a stream that connects and closes is retried less and less often`() = runTest {
        server.onStream = {
            it.revisions.trySend(2)
            it.revisions.close()
        }
        live(FakeStore(old))
        advanceTimeBy(30.seconds)
        assertTrue(server.streams.size <= 6, "${server.streams.size} connections")

        // After a connection that lasted, the next one follows quickly again.
        server.onStream = { it.revisions.trySend(2) }
        advanceTimeBy(60.seconds)
        val lasting = server.streams.size
        server.streams.last().revisions.close()
        advanceTimeBy(1.seconds + 1.milliseconds)
        assertEquals(lasting + 1, server.streams.size)
    }

    @Test
    fun `the same revision keeps the same state object`() = runTest {
        val session = live(FakeStore(old))
        val state = session.snapshot.value.state
        server.name = "Changed without a revision"
        server.fail = offline
        session.refresh()
        assertSame(state, session.snapshot.value.state)
        server.fail = null
        session.refresh()
        assertSame(state, session.snapshot.value.state)
        assertTrue(session.snapshot.value.connected)
        assertEquals("", session.snapshot.value.error)
    }

    // ---- late answers --------------------------------------------------------------------------

    @Test
    fun `a cold background refresh belongs to the family it started with`() = runTest {
        val store = FakeStore(old)
        val session = session(store)
        val gate = CompletableDeferred<Unit>()
        server.gate = gate
        var applied: State? = null
        val background = async { session.refreshInBackground { applied = it } }
        runCurrent()
        server.gate = null
        session.forget()
        session.join(other, "ABCD")
        gate.complete(Unit)
        assertFalse(background.await())
        assertNull(applied)
        assertEquals(Phase.live, session.snapshot.value.phase)
    }

    @Test
    fun `late answers never reach the caller or start more work`() = runTest {
        val note = entry(Kind.note, 1, id = "n1").copy(hasPhoto = true)
        val work = mapOf<String, suspend (Session) -> Unit>(
            "GET entries/n1/photo" to { it.photo(note) },
            "POST invites" to { it.invite(device = true) },
            "GET backups" to { it.backupStatus() },
            "POST entries" to { it.saveEntry(LogEntryInput("n1", Kind.note, 1, note = "Smile")) },
            "DELETE entries/n1" to { it.deleteEntry(note) },
            "PUT newborn" to { it.setNewborn(true) },
        )
        for ((call, start) in work) {
            val session = session(FakeStore(old))
            session.boot()
            server.requests.clear()
            val gate = CompletableDeferred<Unit>()
            server.gate = gate
            val late = async { runCatching { start(session) } }
            runCurrent()
            server.gate = null
            session.forget()
            gate.complete(Unit)
            assertEquals(401, (late.await().exceptionOrNull() as? RequestError)?.status, call)
            assertEquals(listOf(call), server.calls)
        }
    }

    @Test
    fun `a save whose refresh outlives the sign-in is not reported as saved`() = runTest {
        val session = session(FakeStore(old))
        session.boot()
        server.requests.clear()
        val gates = List(2) { CompletableDeferred<Unit>() }
        server.gate = gates[0]
        val save = async { runCatching { session.saveEntry(LogEntryInput("n1", Kind.note, 1, note = "Smile")) } }
        runCurrent()
        server.gate = gates[1]
        gates[0].complete(Unit)
        runCurrent()
        assertEquals(listOf("POST entries", "GET state"), server.calls)
        session.forget()
        gates[1].complete(Unit)
        assertTrue(save.await().isFailure)
        session.assertEnded()
    }

    @Test
    fun `signing out twice or after expiry is not an error`() = runTest {
        val session = session(FakeStore(old))
        session.boot()
        server.fail = expired
        session.logout()
        runCurrent()
        session.assertEnded()
        server.fail = null
        session.logout()
        session.assertEnded()
        assertNotPaired { session.revokeMember("m2") }
    }

    @Test
    fun `pairing ends the family that was open`() = runTest {
        val session = live(FakeStore(old))
        server.gate = CompletableDeferred()
        val join = async { session.join(other, "ABCD") }
        runCurrent()
        session.assertEnded()
        assertTrue(server.streams.all { it.closed })
        server.gate!!.complete(Unit)
        join.await()
        assertNotNull(session.snapshot.value.state)
        assertEquals(other, session.snapshot.value.address)
    }

    @Test
    fun `the demo follows the phone's zone when it changes`() = runTest {
        val before = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
            val session = Session(server, FakeStore(), backgroundScope, now = { 1_773_144_000_000 }) // Noon UTC.
            session.startDemo()
            assertEquals("2026-02-01", session.snapshot.value.state?.baby?.birthDate)
            TimeZone.setDefault(TimeZone.getTimeZone("Pacific/Kiritimati"))
            session.startDemo()
            assertEquals("2026-02-02", session.snapshot.value.state?.baby?.birthDate)
        } finally {
            TimeZone.setDefault(before)
        }
    }
}
