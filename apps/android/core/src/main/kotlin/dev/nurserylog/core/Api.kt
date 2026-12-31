package dev.nurserylog.core

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.security.MessageDigest
import java.util.Base64
import java.util.Locale

/** A failure whose message is written for the caregiver. */
open class UserError(override val message: String) : Exception(message)

/** [status] is the HTTP status, or 0 when the server could not be reached. */
class RequestError(message: String, val status: Int) : UserError(message)

fun message(error: Throwable): String =
    if (error is UserError) error.message else "Something went wrong. Please try again."

internal const val requestFailed = "The server could not complete that request. Try again."

/** A sign-in: the cookie belongs to this exact origin and is never sent anywhere else. */
data class Credential(val address: ServerAddress, val cookie: String) {
    /** Tells sign-ins apart without revealing anything about them. */
    internal val fingerprint: String
        get() = MessageDigest.getInstance("SHA-256").digest("${address.origin}\n$cookie".toByteArray())
            .take(16).joinToString("") { "%02x".format(Locale.ROOT, it) }

    override fun toString() = "Credential"
}

/** [path] is `status` or the segments below `/api/nl/`. Only signed-in requests have a [cookie]. */
class ApiRequest(
    val address: ServerAddress,
    val path: List<String>,
    val method: String = "GET",
    val body: JsonElement? = null,
    val cookie: String? = null,
)

/** [cookie] is the session cookie as `name=value`, when the server issued one. */
class ApiResponse(val body: ByteArray, val cookie: String? = null)

interface ApiClient {
    /** Throws [RequestError] for anything but a successful response. */
    suspend fun send(request: ApiRequest): ApiResponse

    /** Household revisions as the server announces them. Ends or throws [RequestError] when the connection does. */
    fun stream(credential: Credential): Flow<Int>
}

internal val json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
}

internal inline fun <reified T> ApiResponse.decode(): T = try {
    json.decodeFromString(body.decodeToString())
} catch (_: IllegalArgumentException) {
    // The original error quotes the response, so it must not travel any further.
    throw RequestError(requestFailed, 200)
}

/** [version] is the one the caregiver started editing from. */
internal fun LogEntryInput.toJson(version: Int? = null): JsonObject = buildJsonObject {
    extra.forEach(::put)
    json.encodeToJsonElement(this@toJson).jsonObject.forEach(::put)
    when (photo) {
        PhotoEdit.Keep -> Unit
        PhotoEdit.Remove -> put("photo", JsonNull)
        is PhotoEdit.Replace -> put("photo", "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(photo.jpeg))
    }
    if (version != null) put("version", version)
}
