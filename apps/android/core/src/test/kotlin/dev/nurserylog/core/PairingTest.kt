package dev.nurserylog.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class PairingTest {
    @Test
    fun `typed addresses are normalized to the exact origin`() {
        for ((typed, origin) in mapOf(
            " https://family.example/ " to "https://family.example",
            "family.example" to "https://family.example",
            "family.example:9443" to "https://family.example:9443",
            "HTTPS://Family.Example:443/" to "https://family.example",
            "http://localhost:80" to "http://localhost",
            "http://127.0.0.1:9182" to "http://127.0.0.1:9182",
            "bücher.example" to "https://xn--bcher-kva.example",
            "https://[::1]:9443" to "https://[::1]:9443",
        )) assertEquals(origin, ServerAddress.parse(typed)?.origin, typed)
        assertEquals("family.example:9443", ServerAddress.parse("family.example:9443")?.host)
    }

    @Test
    fun `anything but a bare origin is refused`() {
        for (typed in listOf(
            "", " ", "https://", "http://family.example", "http://127.0.0.1.evil.example", "http://localhost@evil.example",
            "https://family.example/login", "https://family.example//", "https://family.example?x", "https://family.example#x",
            "https://user@family.example", "ftp://family.example", "javascript:alert(1)", "family example", "https://family.example:0",
            "https:\\\\family.example", "http://[::1]:9182",
        )) assertNull(ServerAddress.parse(typed), typed)
    }

    @Test
    fun `text of values with secrets reveals nothing`() {
        val address = ServerAddress.parse("https://family.example")!!
        val pairing = Pairing(address, PairingKind.device, "ABCD-EFGH-JKLM-NP23")
        val text = listOf(
            address, pairing, Invite(pairing, 0), Credential(address, "nl-local=secret"),
            ApiRequest(address, listOf("state"), cookie = "nl-local=secret"), ApiResponse(ByteArray(0), "nl-local=secret"),
            SessionSnapshot(address = address),
        ).joinToString()
        for (secret in listOf("family.example", "ABCD", "secret")) assertFalse(secret in text, secret)
    }
}
