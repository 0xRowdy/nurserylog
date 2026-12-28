package dev.nurserylog.core

import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resumeWithException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Create one per process. It keeps no cookies and no cache, and follows no redirects. */
class HttpApiClient(timeout: Duration = 30.seconds) : ApiClient {
    private val http = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .callTimeout(timeout)
        .readTimeout(timeout)
        .writeTimeout(timeout)
        .build()

    // The server writes at least every 20 seconds, so a longer silence means the connection is gone.
    private val streaming = http.newBuilder().callTimeout(Duration.ZERO).readTimeout(45.seconds).build()

    override suspend fun send(request: ApiRequest): ApiResponse = suspendCancellableCoroutine { continuation ->
        val call = http.newCall(request.toHttp())
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(unreachable())
            override fun onResponse(call: Call, response: Response) = continuation.resumeWith(runCatching {
                reading(response) { ApiResponse(it.body.bytes(), sessionCookie(it)) }
            })
        })
    }

    override fun stream(credential: Credential): Flow<Int> = callbackFlow {
        val call = streaming.newCall(ApiRequest(credential.address, listOf("stream"), cookie = credential.cookie).toHttp())
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                close(unreachable())
            }
            override fun onResponse(call: Call, response: Response) {
                val result = runCatching {
                    reading(response) {
                        val lines = it.body.source()
                        val parser = EventStreamParser()
                        while (true) {
                            val line = lines.readUtf8Line() ?: break
                            parser.accept(line)?.toIntOrNull()?.let(::trySendBlocking)
                        }
                    }
                }
                close(result.exceptionOrNull())
            }
        })
        awaitClose { call.cancel() }
    }

    private fun ApiRequest.toHttp(): Request {
        val segments = if (path == listOf("status")) listOf("api", "status") else listOf("api", "nl") + path
        val url = address.origin.toHttpUrl().newBuilder().apply { segments.forEach(::addPathSegment) }.build()
        // An id such as ".." would lead out of the family's API, where the cookie must not go.
        if (url.pathSegments != segments) throw RequestError(requestFailed, 0)
        val content = when {
            method == "GET" -> null
            body == null -> ByteArray(0).toRequestBody()
            else -> body.toString().toRequestBody(jsonType)
        }
        return Request.Builder().url(url).method(method, content).apply {
            if (method != "GET") header("Origin", address.origin)
            if (cookie != null) header("Cookie", cookie)
        }.build()
    }

    /** Reports failures without a cause, because OkHttp's messages name the server. */
    private fun <T> reading(response: Response, read: (Response) -> T): T = try {
        response.use {
            if (!it.isSuccessful) throw RequestError(serverMessage(it.body.string()) ?: requestFailed, it.code)
            read(it)
        }
    } catch (_: IOException) {
        throw unreachable()
    }

    private fun unreachable() = RequestError("Can’t reach your family server. Check your connection and try again.", 0)

    private fun serverMessage(body: String): String? = try {
        (json.parseToJsonElement(body).jsonObject["error"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.ifEmpty { null }
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun sessionCookie(response: Response): String? =
        response.headers("Set-Cookie").firstNotNullOfOrNull { sessionPair.find(it)?.value }

    private companion object {
        val jsonType = "application/json".toMediaType()
        val sessionPair = Regex("^(?:__Secure-nl|nl-local)=[^;\\s]+")
    }
}

/** Assembles server-sent events. Comments and fields other than `data` are ignored. */
internal class EventStreamParser {
    private val data = mutableListOf<String>()

    /** Takes one line without its line break. Returns the message that a blank line completes. */
    fun accept(line: String): String? {
        if (line.isNotEmpty()) {
            if (line.substringBefore(':') == "data") data += line.substringAfter(':', "").removePrefix(" ")
            return null
        }
        if (data.isEmpty()) return null
        return data.joinToString("\n").also { data.clear() }
    }
}
