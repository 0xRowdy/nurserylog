import NurseryLogCore
import SwiftUI

/// Redeems the code: sets up a new server, joins as a new caregiver or links another device.
struct PairingForm: View {
    @Environment(Session.self) private var session
    let address: ServerAddress
    let setup: Bool
    let pairing: Pairing?
    @State private var code = ""
    @State private var name = ""
    @State private var baby = BabyDraft()
    @State private var request = FormRequest()

    var body: some View {
        ConnectPage(title: title, text: text) {
            ServerRow(address)
            if pairing == nil {
                TextEntryField(setup ? "Setup code" : "Invite or device code", text: $code, prompt: "XXXX-XXXX-XXXX-XXXX", limit: 60)
                    .textContentType(.oneTimeCode)
                    .textInputAutocapitalization(.characters)
                    .autocorrectionDisabled()
                    .accessibilityIdentifier("field-code")
            }
            if pairing?.kind != .device {
                TextEntryField(needsName ? "Your name" : "Your name · New caregivers only", text: $name, prompt: "What should we call you?", limit: 60)
                    .textContentType(.givenName)
                    .textInputAutocapitalization(.words)
                    .accessibilityIdentifier("field-name")
            }
            if setup { BabyFields(baby: $baby) }
            FormError(request)
            Button(
                request.isBusy ? "Connecting…" : setup ? "Create family log" : "Connect device",
                icon: .arrowRight, iconTrails: true, action: connect
            )
            .buttonStyle(.primary)
            .accessibilityIdentifier("connect-submit")
        }
        .disabled(request.isBusy)
        // Leaving now could spend the code without anyone seeing the result.
        .navigationBarBackButtonHidden(request.isBusy)
    }

    private var needsName: Bool { setup || pairing?.kind == .caregiver }

    private var title: String {
        pairing?.kind == .caregiver ? "Join the family log" : setup ? "Set up your family" : "Connect this device"
    }

    private var text: String {
        switch pairing?.kind {
        case nil: setup ? "Use the backup code shown below the setup QR code." : "Use the one-time code from Family or your server."
        case .device: "Only continue if you requested this link. This device will use your existing caregiver account."
        case .setup: "Add your name and your baby’s details to start your private log."
        case .caregiver, .join: "Use this invitation to share care updates with your family."
        }
    }

    private func connect() {
        request.run {
            let code = pairing?.code ?? code.trimmingCharacters(in: .whitespacesAndNewlines)
            let name = name.trimmingCharacters(in: .whitespacesAndNewlines)
            if code.isEmpty { throw UserError("Enter the code.") }
            if needsName && name.isEmpty { throw UserError("Enter your name.") }
            try await session.connect(to: address, code: code, name: name, baby: setup ? baby.baby : nil)
        }
    }
}
