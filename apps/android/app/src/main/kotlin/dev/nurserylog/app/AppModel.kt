package dev.nurserylog.app

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.nurserylog.app.theme.Appearance
import dev.nurserylog.app.theme.AppearancePreference
import dev.nurserylog.app.ui.care.CareMemory
import dev.nurserylog.app.ui.insights.InsightsMemory
import dev.nurserylog.core.Baby
import dev.nurserylog.core.Entry
import dev.nurserylog.core.Kind
import dev.nurserylog.core.LogEntryInput
import dev.nurserylog.core.Phase
import dev.nurserylog.core.ServerAddress
import dev.nurserylog.core.Session
import dev.nurserylog.core.StorageProblem
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import java.util.UUID

enum class Tab { Today, Journal, Trends, Family }
enum class InsightsPage { Trends, Growth, Report }

/** An open entry form: a new [kind], or an existing [entry]. */
class Edit(val kind: Kind, val entry: Entry? = null) {
    /** Differs each time a form opens. */
    val id: String = UUID.randomUUID().toString()
}

/** Two equal messages in a row are still two toasts, so this has no value equality. */
class ToastMessage(val text: String)

/** Navigation, sheets, toasts and the clock. The journal itself lives in [session]. */
class AppModel(application: Application) : AndroidViewModel(application) {
    private val process = application as NurseryLogApplication
    private val connectivity = application.getSystemService(ConnectivityManager::class.java)

    val session: Session = process.session
    val alerts = process.alerts
    val localNetwork = process.localNetwork
    val appearance = AppearancePreference(application)

    var snapshot by mutableStateOf(session.snapshot.value)
        private set
    val isDemo get() = snapshot.phase == Phase.demo
    /** The live log may be out of date. */
    val isPaused get() = snapshot.phase == Phase.live && (!snapshot.connected || snapshot.error.isNotEmpty())

    var tab by mutableStateOf(Tab.Today)
    var insightsPage by mutableStateOf(InsightsPage.Trends)
    var picker by mutableStateOf(false)
    var edit by mutableStateOf<Edit?>(null)
    var notifications by mutableStateOf(false)
    var toast by mutableStateOf<ToastMessage?>(null)

    /** The open tab was tapped again, which leads back to its top. */
    val returns = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** What Today and Journal keep for this family. A new visit starts with an empty one. */
    internal var care by mutableStateOf(CareMemory())
        private set

    /** The same for Trends, Growth and Report. */
    internal var insights by mutableStateOf(InsightsMemory())
        private set

    /** The open tab has changes that nobody has saved yet, so an alert must not lead away from it. */
    var unsaved = false

    /** Android keeps this phone from the saved server until the person allows it. */
    var networkBlocked by mutableStateOf(false)
        private set

    /** Night artwork is behind the status bar, whatever the theme. */
    var nightOnTop by mutableStateOf(false)

    /** Counts the tries to solve `snapshot.storageProblem`, so that another failure is news again. */
    var storageAttempts by mutableIntStateOf(0)
        private set

    /** The same for paused updates. */
    var refreshAttempts by mutableIntStateOf(0)
        private set

    /**
     * Ticks every second while a countdown or a timer needs it, otherwise every 15 seconds. Read it in
     * the smallest composable that shows it, because every reader recomposes on every tick.
     */
    var now by mutableLongStateOf(System.currentTimeMillis())
        private set

    /** [now] at the start of its minute. Use it for lists, totals and estimates. */
    val minute by derivedStateOf { now / 60_000 * 60_000 }

    /** Counts the times someone signed in, signed out or changed families. */
    private var visit = 0

    init {
        viewModelScope.launch {
            session.snapshot.collect { next ->
                if (next.phase != snapshot.phase) startVisit()
                // An entry that just arrived must not lie ahead of the clock.
                if (next.state !== snapshot.state) tick()
                snapshot = next
            }
        }
    }

    private var started = false

    fun start(hooks: LaunchHooks) {
        if (started) return
        started = true
        hooks.appearance?.let { appearance.value = it }
        viewModelScope.launch {
            if (hooks.reset) {
                session.forget()
                if (hooks.appearance == null) appearance.value = Appearance.System
            }
            when {
                hooks.demo -> session.startDemo()
                // The process may already be signed in when only the window was closed.
                session.snapshot.value.phase == Phase.boot -> open()
            }
        }
    }

    private var foreground = false

    // A new default network also ends connections that belonged to the old one, so follow the server again.
    private val networkChange = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            // One that was already on its way may still arrive after unregistering.
            if (foreground) session.enterForeground()
        }
    }

    fun enterForeground() {
        foreground = true
        tick()
        alerts.enterForeground()
        // The person may have allowed it in Settings.
        if (networkBlocked) boot()
        // Registering reports the current network right away. Without one, a server on this device still works.
        if (connectivity.activeNetwork == null) session.enterForeground()
        connectivity.registerDefaultNetworkCallback(networkChange, Handler(Looper.getMainLooper()))
    }

    fun enterBackground() {
        foreground = false
        connectivity.unregisterNetworkCallback(networkChange)
        alerts.enterBackground()
        session.enterBackground()
    }

    fun tick() {
        now = System.currentTimeMillis()
    }

    fun open(next: Tab) {
        if (next == tab) returns.tryEmit(Unit) else tab = next
    }

    /** Opens the form for a new entry, or for the timer of that kind that is already running. */
    fun log(kind: Kind) {
        picker = false
        edit = Edit(kind, snapshot.state?.entries?.find { it.kind == kind && it.running })
    }

    fun edit(entry: Entry) {
        edit = Edit(entry.kind, entry)
    }

    /** Someone tapped an alert. An open entry form stays, on top of Today. */
    fun openToday() {
        if (unsaved) return
        picker = false
        notifications = false
        tab = Tab.Today
    }

    fun showReport() {
        insightsPage = InsightsPage.Report
        tab = Tab.Trends
    }

    fun show(message: String) {
        toast = ToastMessage(message)
    }

    fun boot() {
        viewModelScope.launch { open() }
    }

    /** Opens the saved family, unless Android has to let this phone reach it first. */
    private suspend fun open() {
        networkBlocked = process.isServerBlocked()
        if (!networkBlocked) session.boot()
    }

    /** Drops the saved sign-in on this phone only, for a server that is gone. */
    fun forgetServer() {
        viewModelScope.launch { session.forget() }
    }

    fun startDemo() {
        viewModelScope.launch { session.startDemo() }
    }

    fun exitDemo() {
        viewModelScope.launch { session.logout() }
    }

    fun refresh() {
        viewModelScope.launch {
            session.refresh()
            refreshAttempts++
        }
    }

    /** Tries again to solve `snapshot.storageProblem`. */
    fun retryStorage() {
        viewModelScope.launch {
            val problem = session.snapshot.value.storageProblem ?: return@launch
            val asked = visit
            session.retryStorage()
            storageAttempts++
            if (asked == visit && session.snapshot.value.storageProblem == null) {
                show(if (problem == StorageProblem.notRemoved) "Sign-in removed" else "Sign-in saved")
            }
        }
    }

    // These suspend until the server answers and throw a `UserError` to show with core's `message(e)`.

    suspend fun setup(address: ServerAddress, code: String, name: String, baby: Baby) = finish { session.setup(address, code, name, baby) }

    suspend fun join(address: ServerAddress, code: String, name: String) = finish { session.join(address, code, name) }

    suspend fun signOut() = finish { session.logout() }

    /** Saves and closes the form. [previous] is the entry as it was when the form opened. */
    suspend fun save(input: LogEntryInput, previous: Entry?) {
        val form = edit
        val message = if (input.running) "Timer running" else if (previous != null) "Entry updated" else "Entry saved"
        finish({ closeForm(form, message) }) { session.saveEntry(input, previous) }
    }

    suspend fun delete(entry: Entry) {
        val form = edit
        finish({ closeForm(form, "Entry deleted") }) { session.deleteEntry(entry) }
    }

    suspend fun updateBaby(baby: Baby) = finish({ show("Profile saved") }) { session.updateBaby(baby) }

    suspend fun setNewborn(enabled: Boolean) =
        finish({ show(if (enabled) "Newborn mode is on" else "Newborn mode is off") }) { session.setNewborn(enabled) }

    /** A late answer leaves alone any other form that has been opened since. */
    private fun closeForm(form: Edit?, message: String) {
        if (edit !== form) return
        edit = null
        tick()
        show(message)
    }

    /**
     * Lets [work] end even when the screen that asked for it goes away, on a rotation or a change of
     * phase. [effect] follows only while the same family is still on screen.
     */
    private suspend fun finish(effect: () -> Unit = {}, work: suspend () -> Unit) {
        val asked = visit
        viewModelScope.async {
            work()
            if (asked == visit) effect()
        }.await()
    }

    private fun startVisit() {
        visit++
        tab = Tab.Today
        insightsPage = InsightsPage.Trends
        picker = false
        notifications = false
        edit = null
        toast = null
        networkBlocked = false
        care = CareMemory()
        insights.printer.close()
        insights = InsightsMemory()
        tick()
    }
}
