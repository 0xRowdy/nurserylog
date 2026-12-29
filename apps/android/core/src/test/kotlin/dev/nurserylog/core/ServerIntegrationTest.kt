package dev.nurserylog.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import java.net.HttpURLConnection
import java.net.URI
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** `NL_TEST_SERVER` is the control address of `scripts/native/test-server.ts`, such as http://127.0.0.1:9391. */
@EnabledIfEnvironmentVariable(named = "NL_TEST_SERVER", matches = ".+")
class ServerIntegrationTest {
    private fun control(path: String, body: String): JsonObject {
        val connection = URI(System.getenv("NL_TEST_SERVER") + path).toURL().openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.outputStream.use { it.write(body.toByteArray()) }
        return json.parseToJsonElement(connection.inputStream.use { it.readBytes().decodeToString() }).jsonObject
    }

    @Test
    fun `a caregiver joins, saves, edits, meets a conflict, follows live changes and signs out`() = runBlocking {
        val codes = control("/scenario", """{"name":"family"}""")
        val pairing = readPairing(codes.getValue("caregiver").jsonObject.text("link"))!!
        val credentials = MemoryCredentialStore()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val session = Session(HttpApiClient(), credentials, scope)
        suspend fun await(condition: (SessionSnapshot) -> Boolean) = withTimeout(10.seconds) { session.snapshot.first(condition) }
        fun state() = session.snapshot.value.state!!
        fun now() = System.currentTimeMillis()
        try {
            session.enterForeground()
            session.boot()
            assertEquals(Phase.welcome, session.snapshot.value.phase)
            assertFalse(session.needsSetup(pairing.address))
            assertEquals(403, assertFailsWith<RequestError> { session.join(pairing.address, "AAAA-AAAA-AAAA-AAAA", "Pat") }.status)
            session.join(pairing.address, pairing.code, "Pat")
            await { it.phase == Phase.live && it.connected }
            assertEquals("Pat", state().me.name)

            // Repeating the same draft after a lost answer must not create a second entry.
            val jpeg = byteArrayOf(-1, -40, -1) + ByteArray(20) + byteArrayOf(-1, -39)
            val draft = EntryDraft.of(state(), Kind.note, now()).copy(note = "First smile", photo = PhotoEdit.Replace(jpeg))
            repeat(2) { session.saveEntry(draft.toInput(now())) }
            val saved = state().entries.single { it.id == draft.id }
            assertEquals(state().me.id, saved.author)
            assertContentEquals(jpeg, session.photo(saved))

            val edit = EntryDraft.of(state(), Kind.note, now(), saved).copy(note = "First big smile", photo = PhotoEdit.Remove)
            session.saveEntry(edit.toInput(now()), edit.previous)
            val edited = state().entries.single { it.id == draft.id }
            assertEquals("First big smile", edited.note)
            assertEquals(2, edited.version)
            assertFalse(edited.hasPhoto)
            val conflict = assertFailsWith<RequestError> { session.saveEntry(edit.toInput(now()), edit.previous) }
            assertEquals(409, conflict.status)
            assertEquals("Someone changed this entry. Reopen it before saving.", conflict.message)

            val mark = journalMark(state())
            control("/partner", """{"entry":{"kind":"diaper","diaper":"wet","note":"From Alex"}}""")
            await { snapshot -> snapshot.state?.entries?.any { it.note == "From Alex" } == true }
            assertTrue(journalMark(state()).hasNewsSince(mark))

            // Saving an untouched form must leave what other apps stored as it is.
            for (stored in listOf(
                """{"kind":"feed","method":"bottle","amountMl":60,"running":true,"title":"Night feed"}""",
                """{"kind":"diaper","diaper":"wet","color":"Yellow","title":"Before bath"}""",
                """{"kind":"pump","amountMl":88}""",
                """{"kind":"temperature","tempC":37.777,"title":"After nap"}""",
            )) {
                val id = control("/partner", """{"entry":$stored}""").text("id")
                val before = await { snapshot -> snapshot.state?.entries?.any { it.id == id } == true }.state!!.entries.single { it.id == id }
                val open = EntryDraft.of(state(), before.kind, now(), before)
                session.saveEntry(open.toInput(now()), open.previous)
                assertEquals(before.copy(version = 2, updatedBy = state().me.id), state().entries.single { it.id == id })
            }

            session.setNewborn(true)
            assertTrue(state().newborn.enabled)
            session.deleteEntry(edited)
            assertTrue(state().entries.none { it.id == draft.id })

            session.logout()
            assertEquals(SessionSnapshot(Phase.welcome), session.snapshot.value)
            assertNull(credentials.load())
        } finally {
            scope.cancel()
        }
    }
}
