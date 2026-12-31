package dev.nurserylog.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

class HttpApiClientTest {
    private val server = MockWebServer()
    private val client = HttpApiClient()
    private val address by lazy { ServerAddress.parse("http://127.0.0.1:${server.port}")!! }
    private val unreachable = "Can’t reach your family server. Check your connection and try again."
    private val failed = "The server could not complete that request. Try again."

    @BeforeTest
    fun start() = server.start()

    @AfterTest
    fun stop() = server.close()

    private fun answer(body: String = "{}", code: Int = 200, change: MockResponse.Builder.() -> Unit = {}) =
        server.enqueue(MockResponse.Builder().code(code).body(body).apply(change).build())

    private fun failure(request: ApiRequest = ApiRequest(address, listOf("state")), client: ApiClient = this.client) =
        assertFailsWith<RequestError> { runBlocking { client.send(request) } }

    @Test
    fun `writes carry the origin and the given cookie, reads only the cookie`() = runBlocking {
        repeat(4) { answer() }
        client.send(ApiRequest(address, listOf("state"), cookie = "nl-local=abc"))
        client.send(ApiRequest(address, listOf("entries", "1"), "PUT", buildJsonObject { put("id", "1") }, "nl-local=abc"))
        client.send(ApiRequest(address, listOf("logout"), "POST", cookie = "nl-local=abc"))
        client.send(ApiRequest(address, listOf("status")))

        val read = server.takeRequest()
        assertEquals("GET /api/nl/state HTTP/1.1", read.requestLine)
        assertEquals("nl-local=abc", read.headers["Cookie"])
        assertNull(read.headers["Origin"])
        val write = server.takeRequest()
        assertEquals("PUT /api/nl/entries/1 HTTP/1.1", write.requestLine)
        assertEquals(address.origin, write.headers["Origin"])
        assertEquals("application/json; charset=utf-8", write.headers["Content-Type"])
        assertEquals("""{"id":"1"}""", write.body?.utf8())
        val empty = server.takeRequest()
        assertEquals("0", empty.headers["Content-Length"])
        assertEquals(address.origin, empty.headers["Origin"])
        val status = server.takeRequest()
        assertEquals("GET /api/status HTTP/1.1", status.requestLine)
        assertNull(status.headers["Cookie"])
    }

    @Test
    fun `only the session pair is returned, and nothing is remembered`() = runBlocking {
        answer { addHeader("Set-Cookie", "proxy=1; Path=/").addHeader("Set-Cookie", "__Secure-nl=a-b_c; Path=/api/nl/; HttpOnly; Secure") }
        answer { addHeader("Set-Cookie", "nl-local=xyz; Path=/api/nl/") }
        answer { addHeader("Set-Cookie", "nl-local=; Max-Age=0") }
        answer { addHeader("Cache-Control", "max-age=600") }
        answer("""{"fresh":true}""")
        assertEquals("__Secure-nl=a-b_c", client.send(ApiRequest(address, listOf("join"), "POST")).cookie)
        assertEquals("nl-local=xyz", client.send(ApiRequest(address, listOf("setup"), "POST")).cookie)
        assertNull(client.send(ApiRequest(address, listOf("logout"), "POST")).cookie)
        client.send(ApiRequest(address, listOf("state")))
        assertEquals("""{"fresh":true}""", client.send(ApiRequest(address, listOf("state"))).body.decodeToString())
        repeat(5) { assertNull(server.takeRequest().headers["Cookie"]) }
    }

    @Test
    fun `redirects are never followed`() {
        MockWebServer().use { other ->
            other.start()
            answer(code = 307) { addHeader("Location", other.url("/api/nl/state").toString()) }
            answer(code = 302) { addHeader("Location", "/api/nl/elsewhere") }
            assertEquals(307, failure(ApiRequest(address, listOf("state"), cookie = "nl-local=abc")).status)
            assertEquals(302, failure().status)
            assertEquals(0, other.requestCount)
            assertEquals(2, server.requestCount)
        }
    }

    @Test
    fun `no id can move a request or the cookie outside the family's API`() {
        for (id in listOf("..", ".", "../../../status", "a/../..", "x?y#z", "%2e%2e", "\\..\\..", "//evil.example")) {
            answer()
            val path = listOf("entries", id, "photo")
            runCatching { runBlocking { client.send(ApiRequest(address, path, cookie = "nl-local=abc")) } }
                .onFailure { assertEquals(failed, message(it), id) }
        }
        assertEquals(6, server.requestCount)
        repeat(6) {
            val target = server.takeRequest().target
            assertTrue(Regex("/api/nl/entries/[^/?]+/photo").matches(target), target)
        }
    }

    @Test
    fun `failures use the server's words or the web app's`() {
        answer("""{"error":"Someone changed this entry. Reopen it before saving."}""", 409)
        answer("<h1>Bad gateway</h1>", 502)
        answer("[]", 500)
        answer("""{"error":500}""", 500)
        failure().let {
            assertEquals(409, it.status)
            assertEquals("Someone changed this entry. Reopen it before saving.", message(it))
        }
        repeat(3) { assertEquals(failed, failure().message) }
        assertEquals("Something went wrong. Please try again.", message(IllegalStateException("internal")))
    }

    @Test
    fun `an unreachable or silent server fails without naming it`() {
        answer { headersDelay(5, TimeUnit.SECONDS) }
        val slow = failure(client = HttpApiClient(200.milliseconds))
        server.close()
        val gone = failure()
        for (error in listOf(slow, gone)) {
            assertEquals(unreachable, error.message)
            assertEquals(0, error.status)
            assertTrue("127.0.0.1" !in error.stackTraceToString())
        }
    }

    @Test
    fun `cancelling the caller cancels the request`() = runBlocking {
        answer { headersDelay(10, TimeUnit.SECONDS) }
        val request = async { client.send(ApiRequest(address, listOf("state"))) }
        while (server.requestCount == 0) delay(5)
        assertTrue(measureTime { request.cancelAndJoin() } < 2.seconds)
        assertFailsWith<CancellationException> { request.await() }
        Unit
    }

    @Test
    fun `the stream yields revisions and ends with the connection`() = runBlocking {
        answer("data: 4\n\n: keepalive\n\ndata: 5\r\n\r\nevent: x\ndata: oops\n\ndata: 6\n\n") { addHeader("Content-Type", "text/event-stream") }
        assertEquals(listOf(4, 5, 6), client.stream(Credential(address, "nl-local=abc")).toList())
        val request = server.takeRequest()
        assertEquals("GET /api/nl/stream HTTP/1.1", request.requestLine)
        assertEquals("nl-local=abc", request.headers["Cookie"])
    }

    @Test
    fun `the stream delivers before the response ends and can be closed`() = runBlocking {
        answer("data: 4\n\n" + ": keepalive\n\n".repeat(50)) { throttleBody(9, 1, TimeUnit.SECONDS) }
        assertTrue(measureTime { assertEquals(4, client.stream(Credential(address, "nl-local=abc")).first()) } < 3.seconds)
    }

    @Test
    fun `a refused stream reports its status`() = runBlocking {
        answer("""{"error":"Pair this device to view your family journal."}""", 401)
        assertEquals(401, assertFailsWith<RequestError> { client.stream(Credential(address, "nl-local=old")).toList() }.status)
    }

    @Test
    fun `lines are assembled into messages`() {
        val parser = EventStreamParser()
        val lines = listOf("", ": keepalive", "", "data: 1", "", "data:2", "", "data", "", "id: 9", "", "data: a", "data:  b", "", "data: cut")
        assertEquals(listOf("1", "2", "", "a\n b"), lines.mapNotNull(parser::accept))
        assertNotNull(parser.accept(""))
        assertNull(parser.accept(""))
    }
}
