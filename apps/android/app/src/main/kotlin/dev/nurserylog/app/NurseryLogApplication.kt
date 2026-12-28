package dev.nurserylog.app

import android.app.Application
import dev.nurserylog.app.alerts.Alerts
import dev.nurserylog.app.platform.KeystoreCredentialStore
import dev.nurserylog.app.platform.LocalNetwork
import dev.nurserylog.core.HttpApiClient
import dev.nurserylog.core.Session
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/** Owns the one [Session] of the process, which the screens share with background work. */
class NurseryLogApplication : Application() {
    val credentials by lazy { KeystoreCredentialStore(this) }
    val session by lazy { Session(HttpApiClient(), credentials, CoroutineScope(SupervisorJob() + Dispatchers.Default)) }

    val alerts by lazy { Alerts(this, session) }
    val localNetwork by lazy { LocalNetwork(this) }

    override fun onCreate() {
        super.onCreate()
        alerts.start()
    }

    /** Whether Android would block the saved server, so that nothing should be sent to it yet. */
    suspend fun isServerBlocked(): Boolean {
        if (!localNetwork.isRestricted) return false
        val address = session.snapshot.value.address ?: withTimeoutOrNull(10.seconds) {
            try {
                credentials.load()?.address
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null // The session reads it too, and tells the person.
            }
        }
        return address != null && localNetwork.isBlocked(address)
    }
}
