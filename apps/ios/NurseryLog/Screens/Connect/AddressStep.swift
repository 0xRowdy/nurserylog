import NurseryLogCore
import SwiftUI

/// Shows the server before anything is sent to it. A scanned address can't be edited.
struct AddressStep: View {
    @Environment(Session.self) private var session
    @Binding var address: String
    let scanned: ServerAddress?
    let onStatus: (ServerAddress, _ setup: Bool) -> Void
    @State private var request = FormRequest()

    var body: some View {
        ConnectPage(
            title: "Connect this device",
            text: scanned == nil
                ? "Enter the address of your family’s server. A connected phone shows it in Family, above the one-time code."
                : "Only continue if this is your family’s server."
        ) {
            if let scanned {
                ServerRow(scanned)
            } else {
                TextEntryField("App address", text: $address, prompt: "https://", limit: 300)
                    .keyboardType(.URL)
                    .textContentType(.URL)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .submitLabel(.continue)
                    .onSubmit(check)
                    // The answer belongs to the address that was asked.
                    .disabled(request.isBusy)
                    .accessibilityIdentifier("field-address")
            }
            FormError(request)
            Button(request.isBusy ? "Connecting…" : "Continue", icon: .arrowRight, iconTrails: true, action: check)
                .buttonStyle(.primary)
                .disabled(request.isBusy)
                .accessibilityIdentifier("connect-continue")
        }
        .onDisappear { request.cancel() }
    }

    private func check() {
        request.run {
            guard let server = scanned ?? ServerAddress(address) else {
                throw UserError("Enter your server’s https:// address, with nothing after its name.")
            }
            let setup = try await session.needsSetup(at: server)
            try Task.checkCancellation()
            onStatus(server, setup)
        }
    }
}

/// The server that the code goes to, as fixed text.
struct ServerRow: View {
    private let address: ServerAddress

    init(_ address: ServerAddress) { self.address = address }

    var body: some View {
        LabelledField("App address") {
            Text(address.host)
                .type(.figtree(18, 700))
                .accessibilityLabel("App address")
                .accessibilityValue(address.host)
                .accessibilityIdentifier("field-address")
        }
    }
}
