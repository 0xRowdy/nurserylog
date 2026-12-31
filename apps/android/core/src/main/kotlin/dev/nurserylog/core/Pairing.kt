package dev.nurserylog.core

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** The exact origin of a family server: https, or http on this device only. */
@JvmInline
value class ServerAddress private constructor(val origin: String) {
    /** Host and port, to show before connecting. */
    val host: String get() = origin.substringAfter("://")

    override fun toString() = "ServerAddress"

    companion object {
        private val pattern = Regex("""(https?://)?([^/?#@\\\s]+)/?""", RegexOption.IGNORE_CASE)

        /**
         * Normalizes a typed or stored address, assuming https when no scheme is typed.
         * Null when it is anything but a bare origin this app may talk to.
         */
        fun parse(text: String): ServerAddress? {
            val (scheme, authority) = pattern.matchEntire(text.trim())?.destructured ?: return null
            val url = (scheme.ifEmpty { "https://" } + authority).toHttpUrlOrNull() ?: return null
            if (!url.isHttps && url.host != "127.0.0.1" && url.host != "localhost") return null
            return ServerAddress(url.toString().removeSuffix("/"))
        }
    }
}

enum class PairingKind { setup, caregiver, device, join }

data class Pairing(val address: ServerAddress, val kind: PairingKind, val code: String) {
    override fun toString() = "Pairing($kind)"
}

private val pairing =
    Regex("""(https?://[^/]+)/#(setup|join)=([A-HJ-NP-Z2-9]{4}(?:-[A-HJ-NP-Z2-9]{4}){3})(?:&as=(caregiver|device))?""")

// Keep the secret out of HTTP requests, proxy logs and referrers.
fun pairingLink(pairing: Pairing): String {
    val action = if (pairing.kind == PairingKind.setup) "setup" else "join"
    val hint = if (pairing.kind == PairingKind.device || pairing.kind == PairingKind.caregiver) "&as=${pairing.kind}" else ""
    return "${pairing.address.origin}/#$action=${pairing.code}$hint"
}

/** Learns the server address from the link. Show its host and ask before using it. */
fun readPairing(text: String): Pairing? {
    val (origin, action, code, hint) = pairing.matchEntire(text)?.destructured ?: return null
    val address = ServerAddress.parse(origin) ?: return null
    if (action == "setup" && hint.isNotEmpty()) return null
    return Pairing(address, PairingKind.valueOf(hint.ifEmpty { action }), code)
}
