package dev.nurserylog.core

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.ContinuationInterceptor
import kotlin.time.Duration.Companion.seconds

enum class Phase { boot, welcome, live, demo }

/** What went wrong in secure storage. [Session.retryStorage] tries again. */
enum class StorageProblem(val text: String) {
    /** The family is open, but only until the app closes. */
    notSaved("You’re signed in, but this phone couldn’t save it. Try again before you close the app, or you’ll need a new code."),

    /** The same, while the sign-in it should replace is still stored. */
    notReplaced(notSaved.text + " An earlier family on this phone could open instead."),

    /** The connection has ended here, but could come back after a restart. */
    notRemoved("This phone couldn’t remove your saved sign-in. The journal could open again the next time you start the app."),
}

data class SessionSnapshot(
    val phase: Phase = Phase.boot,
    /** Present while [Phase.live] or [Phase.demo]. */
    val state: State? = null,
    val connected: Boolean = false,
    val error: String = "",
    /** The signed-in family's server. */
    val address: ServerAddress? = null,
    val storageProblem: StorageProblem? = null,
)

/** A one-time code for another device or caregiver. */
class Invite(val pairing: Pairing, val expiresAt: Long) {
    val link: String get() = pairingLink(pairing)
}

/**
 * Where the one sign-in survives a restart. Each call must be atomic, because background work may use
 * the same store, and cancellable, because a caller gives up after ten seconds. A failure throws.
 */
interface CredentialStore {
    /** Null when there is none, or one that can never be read again. Throws when a later try may work. */
    suspend fun load(): Credential?

    /** Saves a new sign-in over whatever is stored. */
    suspend fun save(credential: Credential)

    /**
     * Saves [credential] only while [load] would still return [expected]. Otherwise it changes nothing
     * and returns false.
     */
    suspend fun replace(expected: Credential?, credential: Credential): Boolean

    /** Removes [credential], and does nothing when another one has been saved since. */
    suspend fun clear(credential: Credential)
}

class MemoryCredentialStore(credential: Credential? = null) : CredentialStore {
    private val stored = AtomicReference(credential)

    override suspend fun load(): Credential? = stored.get()
    override suspend fun save(credential: Credential) = stored.set(credential)
    override suspend fun replace(expected: Credential?, credential: Credential): Boolean =
        stored.getAndUpdate { if (it == expected) credential else it } == expected
    override suspend fun clear(credential: Credential) {
        stored.updateAndGet { current -> current.takeIf { it != credential } }
    }
}

/**
 * The signed-in family, or the demo one. Create one per process and call [boot].
 *
 * Every function may be called from any thread. The work runs one step at a time on the dispatcher
 * of [scope], which should be a background one because it also parses the journal. Functions that
 * talk to the server throw [UserError]; show it with [message]. They also throw when the sign-in
 * ended while they were waiting, so a normal return always belongs to the family on screen.
 */
class Session(
    private val client: ApiClient,
    private val credentials: CredentialStore,
    scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) {
    private val dispatcher =
        (scope.coroutineContext[ContinuationInterceptor] as? CoroutineDispatcher ?: Dispatchers.Default).limitedParallelism(1)
    private val scope = scope + dispatcher

    private val current = MutableStateFlow(SessionSnapshot())
    val snapshot: StateFlow<SessionSnapshot> = current.asStateFlow()

    // Work that started under an earlier generation must not touch the current sign-in.
    private var generation = 0
    private var revision = -1
    private var foreground = false
    private var backend: Backend? = null

    /** The sign-in being opened or in use, whether or not storage has it. */
    @Volatile private var credential: Credential? = null

    /** Differs for every sign-in. Null without one, and in the demo. */
    val signIn: String? get() = credential?.fingerprint

    /** The latest attempt to open a sign-in. */
    private var opening: Deferred<Int?>? = null

    // Storage is used one step at a time, so the last decision wins.
    private val storage = Mutex()

    /**
     * What storage held when this session last read or changed it. Null while that is not known. What a
     * retry finds must not be entered here, because it may be a newer sign-in of another session.
     */
    private var seen: Stored? = null
    private var unsaved: Credential? = null

    /** Sign-ins that have ended but may still be stored. */
    private var unremoved = emptySet<Credential>()

    /** A sign-in that was never read should go too. It cannot be told from a newer one. */
    private var unreadRemoval = false

    /**
     * Opens the saved sign-in. Without one, or when it has expired, the phase becomes [Phase.welcome].
     * When the server or storage does not answer, it stays [Phase.boot] with an error.
     */
    suspend fun boot() {
        confined { open() }
    }

    /**
     * Returns the generation that went live, or null when this attempt did not get there. It belongs to
     * the session, so a caller that goes away does not leave the screen waiting.
     */
    private suspend fun open(): Int? =
        scope.async(start = CoroutineStart.UNDISPATCHED) { openSaved() }.also { opening = it }.await()

    private suspend fun openSaved(): Int? {
        detach(Phase.boot, credential)
        val at = generation
        if (credential == null) {
            if (problem() != null) removeAgain()
            val stored = if (problem() == null) storage.withLock { read() } else Stored(null)
            if (at != generation) return null
            if (stored == null) {
                emit { copy(error = "This phone couldn’t read the saved connection. Try again.") }
                return null
            }
            credential = stored.credential
        }
        val saved = credential
        if (saved == null) {
            detach(Phase.welcome)
            return null
        }
        emit { copy(address = saved.address) }
        try {
            val state = client.send(ApiRequest(saved.address, listOf("state"), cookie = saved.cookie)).decode<State>()
            if (at != generation) return null
            enterLive(saved, state)
            return at
        } catch (e: RequestError) {
            if (at == generation) {
                if (e.status == 401) expire(saved) else emit { copy(error = e.message) }
            }
            return null
        }
    }

    /** True when the server has no family yet and expects [setup] instead of [join]. */
    suspend fun needsSetup(address: ServerAddress): Boolean = confined {
        client.send(ApiRequest(address, listOf("status"))).decode<ServerStatus>().setup
    }

    suspend fun setup(address: ServerAddress, code: String, name: String, baby: Baby) =
        signIn(address, "setup", code, name, baby)

    /** [name] is needed only for a new caregiver. */
    suspend fun join(address: ServerAddress, code: String, name: String = "") = signIn(address, "join", code, name)

    /**
     * The code is spent as soon as the server accepts it. From then on the sign-in lives in memory, and
     * neither a cancelled caller, a failing storage nor a lost connection asks for the code again.
     * Each attempt replaces the one before it from the start.
     */
    private suspend fun signIn(address: ServerAddress, path: String, code: String, name: String, baby: Baby? = null) = uninterrupted {
        detach(Phase.welcome)
        val at = generation
        val body = buildJsonObject {
            put("code", code.trim())
            put("name", name.trim())
            if (baby != null) put("baby", json.encodeToJsonElement(baby.copy(name = baby.name.trim())))
        }
        val cookie = client.send(ApiRequest(address, listOf(path), "POST", body)).cookie ?: throw RequestError(requestFailed, 200)
        if (at != generation) throw notPaired()
        val accepted = Credential(address, cookie)
        detach(Phase.boot, accepted)
        save(accepted)
        if (credential == accepted && backend == null) open()
        if (credential != accepted) throw notPaired()
    }

    suspend fun startDemo() = confined {
        val initial = demoState(now(), zone())
        detach(Phase.demo, state = initial)
        backend = Demo(initial)
    }

    /** Ends the demo, or signs this device out on the server and then here. */
    suspend fun logout() = uninterrupted {
        val live = backend as? Live
        if (live == null) {
            open()
        } else {
            try {
                live.logout()
            } catch (e: RequestError) {
                if (e.status == 401) return@uninterrupted // The sign-in has already ended.
                throw e
            }
            end()
        }
    }

    /** Drops the sign-in on this phone without telling the server, for one that can no longer be reached. */
    suspend fun forget() = uninterrupted { end() }

    private suspend fun end() {
        val ended = credential
        detach(Phase.welcome)
        remove(ended)
    }

    /** Tries again to fix a [SessionSnapshot.storageProblem]. */
    suspend fun retryStorage() = uninterrupted {
        if (unsaved != null) saveAgain() else removeAgain()
    }

    /** Opens the live connection. Call it again when the network returns. */
    fun enterForeground() {
        scope.launch {
            foreground = true
            (backend as? Live)?.follow(refreshFirst = true)
        }
    }

    /** Closes the live connection and keeps the state. */
    fun enterBackground() {
        scope.launch {
            foreground = false
            (backend as? Live)?.unfollow()
        }
    }

    suspend fun refresh() {
        confined { backend?.refresh() }
    }

    /**
     * Fetches the journal for scheduled background work, booting first when the process is new and
     * waiting for a boot that is already under way.
     * Runs [apply] and returns true only for a fresh state of the family that this call started with.
     * Signing out cannot overlap [apply].
     */
    suspend fun refreshInBackground(apply: (State) -> Unit): Boolean = confined {
        val at: Int?
        if (current.value.phase == Phase.boot) {
            val underWay = opening?.takeIf { it.isActive }
            at = if (underWay != null) underWay.await() else open()
        } else {
            at = generation
            if ((backend as? Live)?.refresh() != true) return@confined false
        }
        val state = current.value.state
        if (at != generation || state == null) return@confined false
        apply(state)
        true
    }

    /** [previous] is the entry as it was when the form opened. */
    suspend fun saveEntry(input: LogEntryInput, previous: Entry? = null) = confined { signedIn().saveEntry(input, previous) }

    /** [entry] is the entry as it was when the form opened. */
    suspend fun deleteEntry(entry: Entry) = confined { signedIn().deleteEntry(entry) }

    suspend fun updateBaby(baby: Baby) = confined { signedIn().updateBaby(baby.copy(name = baby.name.trim())) }

    suspend fun setNewborn(enabled: Boolean) = confined { signedIn().setNewborn(enabled) }

    /** The JPEG attached to an entry. Recent ones come from memory. */
    suspend fun photo(entry: Entry): ByteArray = confined { signedIn().photo(entry) }

    /** [device] signs in another device as this caregiver. Otherwise the code adds a new caregiver. */
    suspend fun invite(device: Boolean): Invite = confined { live().invite(device) }

    suspend fun revokeMember(id: String) = confined { live().revokeMember(id) }

    suspend fun backupStatus(): BackupStatus = confined { live().send("backups").decode() }

    suspend fun runBackup(): BackupStatus = confined { live().send("backups", method = "POST").decode() }

    private suspend fun <T> confined(block: suspend CoroutineScope.() -> T): T = withContext(dispatcher, block)

    /** Runs to the end even when the caller goes away. */
    private suspend fun uninterrupted(block: suspend () -> Unit) =
        scope.async { runCatching { block() } }.await().getOrThrow()

    private fun signedIn() = backend ?: throw notPaired()
    private fun live() = backend as? Live ?: throw notPaired()
    private fun notPaired() = RequestError("Pair this device to view your family journal.", 401)

    private fun emit(change: SessionSnapshot.() -> SessionSnapshot) {
        current.value = current.value.change()
    }

    /** Ends whatever is on screen at once. Everything that was waiting for it becomes late. */
    private fun detach(phase: Phase, credential: Credential? = null, state: State? = null) {
        generation++
        revision = -1
        (backend as? Live)?.unfollow()
        backend = null
        this.credential = credential
        if (unsaved != credential) unsaved = null
        current.value = SessionSnapshot(phase, state, address = credential?.address, storageProblem = problem())
    }

    private fun enterLive(credential: Credential, state: State) {
        revision = state.revision
        val live = Live(credential, generation)
        backend = live
        emit { copy(phase = Phase.live, state = state, connected = true, error = "") }
        if (foreground) live.follow(refreshFirst = false)
    }

    /** The journal leaves the screen first. Cleaning up storage may take longer or fail. */
    private fun expire(credential: Credential) {
        detach(Phase.welcome)
        scope.launch { remove(credential) }
    }

    private fun problem() = when {
        unsaved != null && seen?.credential == null && unremoved.isEmpty() && !unreadRemoval -> StorageProblem.notSaved
        unsaved != null -> StorageProblem.notReplaced
        unremoved.isNotEmpty() || unreadRemoval -> StorageProblem.notRemoved
        else -> null
    }

    /** A new pairing is the latest decision, so it replaces whatever is stored. */
    private suspend fun save(credential: Credential) = storage.withLock {
        if (credential != this.credential) return@withLock
        saved(credential, bounded { credentials.save(credential) } != null)
    }

    /** By now another session may have saved a newer sign-in, which stays. */
    private suspend fun saveAgain() = storage.withLock {
        val credential = unsaved ?: return@withLock
        val succeeded = bounded {
            // Without knowing what was stored, this writes only when nothing is.
            // A write that was given up on may have arrived after all.
            credentials.replace(seen?.credential, credential) || credentials.load() == credential
        } == true
        saved(credential, succeeded)
    }

    private fun saved(credential: Credential, succeeded: Boolean) {
        if (succeeded) {
            seen = Stored(credential)
            unremoved = emptySet()
            unreadRemoval = false
        }
        unsaved = credential.takeIf { !succeeded && it == this.credential }
        emit { copy(storageProblem = problem()) }
    }

    /**
     * Removes the sign-in that [ended], and the one it replaced in case it was never saved itself.
     * Without that, the next start would open the previous family again.
     */
    private suspend fun remove(ended: Credential?) = storage.withLock {
        // With nothing open, the person means whatever is stored at this moment.
        if (ended == null && seen == null && problem() == null) read()
        unremoved = unremoved + setOfNotNull(ended, seen?.credential) - setOfNotNull(credential)
        unreadRemoval = seen == null
        removeListed()
    }

    private suspend fun removeAgain() = storage.withLock {
        if (problem() == StorageProblem.notRemoved) removeListed()
    }

    /** Anything stored that is not listed may be a newer sign-in. It is reported, never removed. */
    private suspend fun removeListed() {
        unremoved = unremoved.filterTo(mutableSetOf()) { bounded { credentials.clear(it) } == null }
        if (unreadRemoval) unreadRemoval = bounded { Stored(credentials.load()) }.let { it == null || it.credential != null }
        if (unremoved.isEmpty() && !unreadRemoval) seen = Stored(null)
        emit { copy(storageProblem = problem()) }
    }

    private suspend fun read(): Stored? = bounded { Stored(credentials.load()) }.also { seen = it }

    /** Null when storage fails or does not answer, so that a stuck keystore cannot hold up every later step. */
    private suspend fun <T : Any> bounded(step: suspend () -> T): T? = withTimeoutOrNull(10.seconds) {
        try {
            step()
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            null
        }
    }

    private interface Backend {
        /** True when the state on screen is up to date. */
        suspend fun refresh(): Boolean
        suspend fun saveEntry(input: LogEntryInput, previous: Entry?)
        suspend fun deleteEntry(entry: Entry)
        suspend fun updateBaby(baby: Baby)
        suspend fun setNewborn(enabled: Boolean)
        suspend fun photo(entry: Entry): ByteArray
    }

    private inner class Live(private val credential: Credential, private val at: Int) : Backend {
        private val photos = PhotoCache()
        private var following: Job? = null
        private var streaming = false

        /** Every answer passes here, and one that comes after this sign-in ended goes no further. */
        suspend fun send(vararg path: String, method: String = "GET", body: JsonElement? = null): ApiResponse {
            val response = try {
                client.send(ApiRequest(credential.address, path.asList(), method, body, credential.cookie))
            } catch (e: RequestError) {
                if (at != generation) throw notPaired()
                if (e.status == 401) expire(credential)
                throw e
            }
            if (at != generation) throw notPaired()
            return response
        }

        override suspend fun refresh(): Boolean {
            try {
                val next = send("state").decode<State>()
                // The same revision is the same journal. Keeping the object spares every screen a redraw.
                if (next.revision == revision) emit { copy(connected = true, error = "") }
                if (next.revision > revision) {
                    revision = next.revision
                    emit { copy(state = next, connected = true, error = "") }
                }
                return true
            } catch (e: RequestError) {
                if (at == generation) emit { copy(connected = false, error = e.message) }
                return false
            }
        }

        fun follow(refreshFirst: Boolean) {
            unfollow()
            following = scope.launch {
                var announced = revision
                var stale = false
                val wake = Channel<Unit>(Channel.CONFLATED)
                fun refreshSoon() {
                    stale = true
                    wake.trySend(Unit)
                }
                // Fetching has its own job, so that waiting to try again never hides a stream that has ended.
                launch {
                    for (signal in wake) {
                        if (stale || announced != revision) {
                            stale = false
                            refresh()
                        }
                        var retry = 1.seconds
                        while (revision < announced) {
                            delay(retry)
                            retry = minOf(retry * 2, longestWait)
                            refresh()
                        }
                    }
                }
                launch {
                    while (true) {
                        delay(longestWait)
                        if (!streaming) refreshSoon()
                    }
                }
                if (refreshFirst) refreshSoon()
                var wait = 1.seconds
                while (true) {
                    var steady: Job? = null
                    try {
                        client.stream(credential).collect { next ->
                            ensureActive()
                            streaming = true
                            // Every connection starts with a revision, so only one that lasts proves the server is well.
                            steady = steady ?: launch {
                                delay(30.seconds)
                                wait = 1.seconds
                            }
                            announced = next
                            if (next == revision) emit { copy(connected = true, error = "") } else wake.trySend(Unit)
                        }
                    } catch (e: RequestError) {
                        ensureActive()
                        if (e.status == 401) {
                            expire(credential)
                            return@launch
                        }
                    }
                    ensureActive()
                    steady?.cancel()
                    streaming = false
                    emit { copy(connected = false) }
                    refreshSoon()
                    delay(wait)
                    wait = minOf(wait * 2, longestWait)
                }
            }
        }

        fun unfollow() {
            following?.cancel()
            streaming = false
        }

        private suspend fun change(vararg path: String, method: String, body: JsonElement? = null) {
            send(*path, method = method, body = body)
            refresh()
            if (at != generation) throw notPaired()
        }

        override suspend fun saveEntry(input: LogEntryInput, previous: Entry?) =
            if (previous == null) change("entries", method = "POST", body = input.toJson())
            else change("entries", input.id, method = "PUT", body = input.toJson(previous.version))

        override suspend fun deleteEntry(entry: Entry) =
            change("entries", entry.id, method = "DELETE", body = buildJsonObject { put("version", entry.version) })

        override suspend fun updateBaby(baby: Baby) = change("baby", method = "PUT", body = json.encodeToJsonElement(baby))

        override suspend fun setNewborn(enabled: Boolean) =
            change("newborn", method = "PUT", body = buildJsonObject { put("enabled", enabled) })

        override suspend fun photo(entry: Entry): ByteArray {
            val key = "${entry.id}:${entry.version}"
            return photos[key] ?: send("entries", entry.id, "photo").body.also { photos[key] = it }
        }

        suspend fun invite(device: Boolean): Invite {
            val invite = send("invites", method = "POST", body = buildJsonObject { put("device", device) }).decode<InviteCode>()
            val kind = if (device) PairingKind.device else PairingKind.caregiver
            return Invite(Pairing(credential.address, kind, invite.code), invite.expiresAt)
        }

        suspend fun revokeMember(id: String) = change("members", id, method = "DELETE")

        suspend fun logout() {
            send("logout", method = "POST")
        }
    }

    private inner class Demo(private var state: State) : Backend {
        private val photos = mutableMapOf<String, ByteArray>()
        private var storedNewborn = state.newborn

        private fun commit(next: State) {
            state = next
            emit { copy(state = next) }
        }

        private fun commit(entries: List<Entry>) =
            commit(state.copy(entries = entries, newborn = effectiveNewborn(storedNewborn, latestFeed(entries))))

        override suspend fun refresh() = true

        override suspend fun saveEntry(input: LogEntryInput, previous: Entry?) {
            if (input.running && state.entries.any { it.kind == input.kind && it.id != input.id && it.running }) {
                throw UserError("This timer is already running.")
            }
            when (val photo = input.photo) {
                PhotoEdit.Keep -> Unit
                PhotoEdit.Remove -> photos -= input.id
                is PhotoEdit.Replace -> photos[input.id] = photo.jpeg
            }
            var entry = input.toEntry(
                author = previous?.author ?: state.me.id,
                updatedBy = state.me.id,
                version = (previous?.version ?: 0) + 1,
                hasPhoto = input.id in photos,
            )
            val priorFeed = latestFeed(state.entries)
            if (entry.kind == Kind.feed) {
                val prepared = prepareFeedWrite(entry, storedNewborn, previous, priorFeed, input.newbornEnabled)
                entry = prepared.entry
                storedNewborn = prepared.settingsToSave ?: storedNewborn
            }
            var entries = (state.entries.filter { it.id != entry.id } + entry).sortedByDescending { it.start }
            if (entry.kind == Kind.feed) {
                val finalized = finalizeFeedSchedule(entry, storedNewborn, priorFeed, latestFeed(entries)?.id == entry.id)
                finalized.backfillPriorFeed?.let { backfill -> entries = entries.map { if (it.id == backfill.id) backfill else it } }
                storedNewborn = finalized.settingsToSave ?: storedNewborn
            }
            commit(entries)
        }

        override suspend fun deleteEntry(entry: Entry) {
            photos -= entry.id
            commit(state.entries.filter { it.id != entry.id })
        }

        // The checks a real server makes.
        override suspend fun updateBaby(baby: Baby) {
            if (baby.name.isEmpty()) throw UserError("Enter a baby name.")
            if (baby.name.length > 60 || '\u0000' in baby.name) throw UserError("Use up to 60 characters for a baby name.")
            val birth = parseDate(baby.birthDate)
            if (birth == null || birth.year < 1900 || birth > localDate(now(), zone())) throw UserError("Enter a valid birth date.")
            commit(state.copy(baby = baby))
        }

        override suspend fun setNewborn(enabled: Boolean) {
            storedNewborn = effectiveNewborn(storedNewborn, latestFeed(state.entries)).copy(enabled = enabled)
            commit(state.entries)
        }

        override suspend fun photo(entry: Entry) = photos[entry.id] ?: throw UserError("Photo not found.")
    }
}

private val longestWait = 20.seconds

/** An answer from storage, so that an empty one is not mistaken for no answer. */
private class Stored(val credential: Credential?)

@Serializable
private class ServerStatus(val setup: Boolean)

@Serializable
private class InviteCode(val code: String, val expiresAt: Long)

/** The most recently viewed photos, up to 16 MB. */
private class PhotoCache {
    private val photos = LinkedHashMap<String, ByteArray>(16, 0.75f, true)
    private var bytes = 0

    operator fun get(key: String): ByteArray? = photos[key]

    operator fun set(key: String, jpeg: ByteArray) {
        bytes += jpeg.size - (photos.put(key, jpeg)?.size ?: 0)
        val oldest = photos.values.iterator()
        while (bytes > 16_000_000 && photos.size > 1) {
            bytes -= oldest.next().size
            oldest.remove()
        }
    }
}

private fun LogEntryInput.toEntry(author: String, updatedBy: String, version: Int, hasPhoto: Boolean) = Entry(
    id = id, kind = kind, start = start, end = end, running = running, note = note, method = method, nextFeed = nextFeed,
    side = side, milk = milk, amountMl = amountMl, food = food, diaper = diaper, color = color, weightG = weightG,
    lengthCm = lengthCm, headCm = headCm, title = title, dose = dose, tempC = tempC, extra = extra,
    author = author, updatedBy = updatedBy, version = version, hasPhoto = hasPhoto,
)
