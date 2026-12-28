package dev.nurserylog.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.serialization.encodeToString
import java.io.IOException

class FakeStream {
    val revisions = Channel<Int>(Channel.UNLIMITED)
    var closed = false
}

class FakeServer(var revision: Int = 2) : ApiClient {
    val requests = mutableListOf<ApiRequest>()
    val streams = mutableListOf<FakeStream>()

    /** Set to hold back responses until it completes. */
    var gate: CompletableDeferred<Unit>? = null

    /** Fails requests and new streams. */
    var fail: RequestError? = null

    /** Fails only the journal. */
    var failState: RequestError? = null

    /** Fails only new streams. */
    var failStream: RequestError? = null

    /** What each new stream does first. */
    var onStream: (FakeStream) -> Unit = {}
    var name = "Riley"
    val calls get() = requests.map { "${it.method} ${it.path.joinToString("/")}" }

    private fun state() = sampleState.copy(revision = revision, baby = sampleState.baby.copy(name = name), entries = emptyList())

    override suspend fun send(request: ApiRequest): ApiResponse {
        requests += request
        val failure = fail ?: failState.takeIf { request.path == listOf("state") }
        val signsIn = request.path == listOf("join") || request.path == listOf("setup")
        val body = when (request.path.last()) {
            "status" -> """{"setup":false}"""
            "state" -> json.encodeToString(state())
            "invites" -> """{"code":"ABCD-EFGH-JKLM-NP23","expiresAt":9}"""
            "photo" -> request.path.joinToString("/")
            else -> """{"ok":true}"""
        }
        gate?.await()
        if (failure != null) throw failure
        return ApiResponse(body.toByteArray(), if (signsIn) "nl-local=new" else null)
    }

    override fun stream(credential: Credential): Flow<Int> = flow {
        (failStream ?: fail)?.let { throw it }
        val stream = FakeStream().also { streams += it }
        onStream(stream)
        try { emitAll(stream.revisions.receiveAsFlow()) } finally { stream.closed = true }
    }
}

/** Storage whose writes can be held back or broken. */
class FakeStore(credential: Credential? = null) : CredentialStore {
    private val memory = MemoryCredentialStore(credential)
    var loadGate: CompletableDeferred<Unit>? = null
    var saveGate: CompletableDeferred<Unit>? = null
    var clearGate: CompletableDeferred<Unit>? = null
    var broken = false
    var unreadable = false

    override suspend fun load(): Credential? {
        loadGate?.await()
        if (unreadable) throw IOException("Keystore")
        return memory.load()
    }

    override suspend fun replace(expected: Credential?, credential: Credential): Boolean {
        if (broken) throw IOException("Keystore")
        return memory.replace(expected, credential)
    }

    override suspend fun save(credential: Credential) {
        saveGate?.await()
        if (broken) throw IOException("Keystore")
        memory.save(credential)
    }

    override suspend fun clear(credential: Credential) {
        clearGate?.await()
        if (broken) throw IOException("Keystore")
        memory.clear(credential)
    }
}
