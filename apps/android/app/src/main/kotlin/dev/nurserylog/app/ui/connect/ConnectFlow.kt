package dev.nurserylog.app.ui.connect

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import dev.nurserylog.app.AppModel
import dev.nurserylog.app.ui.FormRequest
import dev.nurserylog.app.ui.components.BabyForm
import dev.nurserylog.core.Pairing
import dev.nurserylog.core.PairingKind
import dev.nurserylog.core.ServerAddress
import dev.nurserylog.core.UserError
import dev.nurserylog.core.readPairing

internal sealed interface Step {
    data object Welcome : Step
    data object Scan : Step
    data object Address : Step

    /** Only the server at [address], which answered whether it needs [setup], gets the code. */
    @Stable
    class Form(val address: ServerAddress, val setup: Boolean, val pairing: Pairing?) : Step {
        val code = TextFieldState()
        val name = TextFieldState()
        val baby = BabyForm()
        val needsName = setup || pairing?.kind == PairingKind.caregiver
    }
}

/** The way from Welcome to a family. Keep it in `retain { }`, so that no code reaches saved state. */
@Stable
internal class ConnectFlow(val app: AppModel) {
    var step by mutableStateOf<Step>(Step.Welcome)
        private set

    /** What the QR code said. Without it the address and the code are typed. */
    var scanned by mutableStateOf<Pairing?>(null)
        private set
    val address = TextFieldState()

    /** Why the scanned code doesn't fit the server. */
    var mismatch by mutableStateOf("")
        private set

    /** The server is on the home network, which Android has to allow first. */
    var asksForNetwork by mutableStateOf(false)
        private set
    var networkDenied by mutableStateOf(false)
        private set

    /** The one request of the current step and its error. */
    val request = FormRequest(app.viewModelScope)

    /** The code may already be spent, so its answer has to be seen. */
    val canGoBack get() = step !is Step.Form || !request.busy

    fun start() = open(Step.Scan)

    fun enterCode() = open(Step.Address)

    /** Drops the code. The address stays, for typing the code instead. */
    fun back() {
        if (!canGoBack) return
        scanned = null
        open(
            when (step) {
                is Step.Form -> Step.Address
                Step.Address -> Step.Scan
                Step.Scan, Step.Welcome -> Step.Welcome
            },
        )
    }

    private fun open(next: Step) {
        request.cancel()
        clearErrors()
        step = next
    }

    fun clearErrors() {
        request.clear()
        mismatch = ""
        networkDenied = false
    }

    /** Takes the text of a QR code, or null when there was none to read. */
    fun read(code: suspend () -> String?) = request.run {
        val text = code() ?: throw UserError("Couldn’t read a QR code. Try a clearer image or enter the code.")
        val pairing = readPairing(text) ?: throw UserError("Use a NurseryLog QR code from your server or from Family.")
        scanned = pairing
        address.setTextAndPlaceCursorAtEnd(pairing.address.origin)
        step = Step.Address
    }

    /** Sends the first request to the address on screen. */
    fun checkServer() = request.run {
        networkDenied = false
        val server = scanned?.address ?: ServerAddress.parse(address.text.toString())
            ?: throw UserError("Enter your server’s https:// address, with nothing after its name.")
        if (app.localNetwork.isBlocked(server)) {
            asksForNetwork = true
            return@run
        }
        val setup = app.session.needsSetup(server)
        val kind = scanned?.kind
        if (kind == null || setup == (kind == PairingKind.setup)) {
            step = Step.Form(server, setup, scanned)
        } else {
            scanned = null
            step = Step.Scan
            mismatch = if (setup) "Scan the setup QR code from your server first."
            else "This family is already set up. Scan a new QR code from Family."
        }
    }

    /** Android's answer, or null when the person closed the explanation before the question. */
    fun answerNetwork(granted: Boolean?) {
        asksForNetwork = false
        networkDenied = granted == false
        if (granted == true) checkServer()
    }

    fun connect(form: Step.Form) = request.run {
        val code = form.pairing?.code ?: form.code.text.trim().toString().ifEmpty { throw UserError("Enter the code.") }
        val name = form.name.text.trim().toString()
        if (form.needsName && name.isEmpty()) throw UserError("Enter your name.")
        if (form.setup) app.setup(form.address, code, name, form.baby.toBaby()) else app.join(form.address, code, name)
    }
}
