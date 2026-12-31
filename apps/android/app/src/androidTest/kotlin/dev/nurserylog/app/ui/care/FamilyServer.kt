package dev.nurserylog.app.ui.care

import dev.nurserylog.core.ServerAddress
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** A family server that refuses every save and keeps what was sent. */
internal class FamilyServer : AutoCloseable {
    private val server = MockWebServer()
    val address by lazy { ServerAddress.parse("http://127.0.0.1:${server.port}")!! }

    /** The bodies of the saves, in the order they came in. */
    val saves = LinkedBlockingQueue<String>()

    /** Saves are answered once this is open. */
    @Volatile
    var gate = CountDownLatch(0)

    @Volatile
    private var state = state(1, "off")

    private var revision = 1

    /** [newborn] is "off", or where the countdown starts and its minutes, like "start 120". */
    fun change(newborn: String) {
        state = state(++revision, newborn)
    }

    init {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val response = MockResponse.Builder()
                when (request.target) {
                    "/api/nl/join" -> response.addHeader("Set-Cookie", "nl-local=test; Path=/api/nl/").body("{}")
                    "/api/nl/state" -> response.body(state)
                    "/api/nl/entries" -> {
                        saves.put(request.body!!.utf8())
                        gate.await(TIMEOUT, TimeUnit.MILLISECONDS)
                        response.code(500).body("""{"error":"Not now."}""")
                    }
                    else -> response.code(404).body("{}")
                }
                return response.build()
            }
        }
        server.start()
    }

    override fun close() = server.close()

    private fun state(revision: Int, newborn: String): String {
        val (from, minutes) = if (newborn == "off") listOf("start", "120") else newborn.split(' ')
        return """
            {"baby":{"name":"Riley","birthDate":"2026-11-18","units":"us"},
            "newborn":{"enabled":${newborn != "off"},"from":"$from","minutes":$minutes},
            "me":{"id":"1","name":"Sam","owner":true},"members":[{"id":"1","name":"Sam","owner":true}],"entries":[],"revision":$revision}
        """.trimIndent()
    }
}
