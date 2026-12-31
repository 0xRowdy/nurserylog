package dev.nurserylog.app

import dev.nurserylog.core.Entry
import dev.nurserylog.core.Kind
import dev.nurserylog.core.LogEntryInput
import dev.nurserylog.core.ServerAddress
import dev.nurserylog.core.State
import kotlinx.serialization.json.Json
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/** The disposable server of `scripts/native/e2e.sh`: the family's journal, Alex (the other caregiver) and the network. */
object TestServer {
    const val ORIGIN = "http://127.0.0.1:9190"
    val address = ServerAddress.parse(ORIGIN)!!
    private const val CONTROL = "http://127.0.0.1:9191"
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Replaces the family and returns a one-time code. The [role] is "setup" in the "new" scenario. In the others "owner"
     * signs in as Sam, "partner" as Alex, and "caregiver" adds someone new.
     */
    fun load(scenario: String, role: String): String =
        JSONObject(post("$CONTROL/scenario", "name" to scenario)).getJSONObject(role).getString("code")

    /** The journal as the owner's server stores it. */
    fun state(): State = json.decodeFromString(send("$CONTROL/state"))

    /** The only entry of that kind. Fails when there are none or several. */
    fun entry(kind: Kind): Entry = state().entries.filter { it.kind == kind }.also { check(it.size == 1) { "Stored: $it" } }.single()

    /** Alex logs an entry, or changes the one with the same id. */
    fun partnerSaves(entry: LogEntryInput) = post("$CONTROL/partner", "entry" to JSONObject(json.encodeToString(entry)))

    fun partnerFinishes(kind: Kind) = post("$CONTROL/partner/finish", "kind" to kind.name)

    fun removeCaregiver(name: String) = post("$CONTROL/revoke", "name" to name)

    fun setOffline(offline: Boolean) = post("$CONTROL/offline", "offline" to offline)

    /** The next entry that is saved gets stored, but the phone never hears of it. */
    fun loseNextReply() = post("$CONTROL/lose-reply")

    /** Gives this client access to a family that was set up in the app. */
    fun adopt(deviceCode: String) = post("$CONTROL/adopt", "code" to deviceCode)

    /** Joins as another phone would, without the control port. */
    fun join(code: String, name: String) = post("$ORIGIN/api/nl/join", "code" to code, "name" to name)

    private fun post(url: String, vararg fields: Pair<String, Any>) = send(url, JSONObject(fields.toMap()))

    private fun send(url: String, body: JSONObject? = null): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.setRequestProperty("Origin", ORIGIN)
        connection.setRequestProperty("Content-Type", "application/json")
        // Another scenario replaces the server, so a kept connection would be dead.
        connection.setRequestProperty("Connection", "close")
        if (body != null) {
            connection.doOutput = true
            connection.outputStream.use { it.write("$body".toByteArray()) }
        }
        check(connection.responseCode == 200) { "$url: ${connection.errorStream?.bufferedReader()?.readText()}" }
        return connection.inputStream.bufferedReader().readText()
    }
}

/** An entry as another phone would send it. */
fun newEntry(kind: Kind, start: Long = System.currentTimeMillis()) = LogEntryInput("${UUID.randomUUID()}", kind, start)
