package dev.nurserylog.app.platform

import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.core.net.toUri
import dev.nurserylog.core.ServerAddress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.UnknownHostException

/**
 * Android 17 keeps apps away from the home network until the person allows it. A blocked request
 * only times out, so ask for [PERMISSION] before the first one when the server [isBlocked].
 */
class LocalNetwork(private val context: Context) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)

    /** Android restricts the home network, and the person hasn't allowed it. */
    val isRestricted
        get() = Build.VERSION.SDK_INT >= 37 && context.checkSelfPermission(PERMISSION) != PackageManager.PERMISSION_GRANTED

    /**
     * Whether [address] is on the home network while the app may not use that yet. Looks up its name,
     * but sends nothing to the server.
     */
    suspend fun isBlocked(address: ServerAddress): Boolean {
        if (!isRestricted) return false
        val host = address.origin.toUri().host.orEmpty()
        if (host.endsWith(".local")) return true // Even the lookup is blocked.
        return withContext(Dispatchers.IO) {
            try {
                InetAddress.getAllByName(host).any(::isLocal)
            } catch (_: UnknownHostException) {
                false
            }
        }
    }

    private fun isLocal(ip: InetAddress): Boolean {
        if (ip.isLoopbackAddress) return false
        val network = connectivity.activeNetwork
        val capabilities = connectivity.getNetworkCapabilities(network)
        val routes = connectivity.getLinkProperties(network)?.routes.orEmpty()
        // A VPN such as Tailscale is not the local network, even though its addresses are private.
        val vpn = capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        if (vpn && routes.any { it.matches(ip) }) return false
        val neighbor = capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == false &&
            routes.any { !it.isDefaultRoute && it.matches(ip) }
        return neighbor || ip.isPrivate
    }

    private val InetAddress.isPrivate: Boolean
        get() = isSiteLocalAddress || isLinkLocalAddress || when (this) {
            is Inet4Address -> address[0].toInt() == 100 && address[1].toInt() and 0xC0 == 0x40 // 100.64.0.0/10
            is Inet6Address -> address[0].toInt() and 0xFE == 0xFC // fc00::/7
            else -> false
        }

    companion object {
        const val PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK"
    }
}
