import CoreImage.CIFilterBuiltins
import LinkPresentation
import NurseryLogCore
import SwiftUI
import UniformTypeIdentifiers

/// Creates a one-time code for another caregiver, or for another device of this one.
struct PairingSheet: View {
    @Environment(AppModel.self) private var app
    @Environment(Session.self) private var session
    let device: Bool
    @State private var invite: Invite?
    @State private var isSharing = false
    @State private var request = FormRequest()

    var body: some View {
        SheetScaffold(device ? "Link my device" : "Invite a caregiver") {
            Text(device
                ? "Scan with your other device to sign in as you. Keep this QR code private."
                : "Ask the other caregiver to scan this QR code to view and edit the log, including photos.")
                .foregroundStyle(Palette.muted)
            if let invite, let address = session.address {
                if !isExpired {
                    pairing(invite, address)
                } else {
                    Text("This code has expired.").type(.strong)
                    Button("Create a new QR code", action: create).buttonStyle(.primary)
                }
            } else if request.isBusy {
                Text("Creating your QR code…").foregroundStyle(Palette.muted).frame(maxWidth: .infinity, minHeight: QRCode.side)
            }
            FormError(request)
            if !request.error.isEmpty { Button("Try again", action: create).buttonStyle(.secondary) }
        }
        .task { create() }
        // Otherwise the share sheet would open again with the next code.
        .onChange(of: isExpired) { isSharing = false }
    }

    private var isExpired: Bool { invite.map { app.now >= $0.expiresAt } ?? false }

    private func create() {
        isSharing = false
        request.run {
            invite = nil
            invite = try await session.invite(device: device)
        }
    }

    @ViewBuilder private func pairing(_ invite: Invite, _ address: ServerAddress) -> some View {
        let link = pairingLink(address, Pairing(kind: device ? .device : .caregiver, code: invite.code))
        VStack(spacing: Spacing.icon) {
            QRCode(link)
                .modifier(BrightScreen())
                .accessibilityLabel(device ? "Device sign-in QR code" : "Caregiver invitation QR code")
            Text("One use · Expires \(Date(ms: invite.expiresAt).formatted(date: .abbreviated, time: .shortened))")
                .type(.figtree(14.7))
                .multilineTextAlignment(.center)
                .foregroundStyle(Palette.muted)
        }
        .frame(maxWidth: .infinity)
        EmphasizedText("On your private network, use the phone’s camera or tap ", strong: "Connect this device", " in the app.")
        Hairline()
        HelpDisclosure(title: "Can’t scan? Use a code or link") {
            VStack(spacing: Spacing.stack) {
                if let url = URL(string: link) {
                    Button("Share private link", icon: .share) { isSharing = true }
                        .buttonStyle(.secondary)
                        .sheet(isPresented: $isSharing) {
                            ShareSheet(link: url).presentationDetents([.medium, .large]).ignoresSafeArea()
                        }
                }
                CopyField("App address", value: address.origin)
                CopyField("One-time code", value: invite.code, isSecret: true, identifier: "pairing-code")
                CopyField("Private link with code", value: link, isSecret: true, isShortened: true)
            }
        }
    }
}

/// Always dark on white, with the quiet zone scanners need, in every theme.
private struct QRCode: View {
    static let side: CGFloat = 264

    @Environment(\.displayScale) private var displayScale
    private let text: String
    @State private var image: CGImage?

    init(_ text: String) { self.text = text }

    var body: some View {
        ZStack {
            if let image { Image(decorative: image, scale: displayScale) }
        }
        .frame(width: Self.side, height: Self.side)
        .background(.white)
        .clipShape(.rect(cornerRadius: Radius.button))
        .accessibilityElement()
        .accessibilityAddTraits(.isImage)
        .onChange(of: text, initial: true) { image = render() }
    }

    /// Each module covers a whole number of pixels, so its edges stay sharp.
    private func render() -> CGImage? {
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(text.utf8)
        filter.correctionLevel = "M"
        // Core Image adds one module of quiet zone. Three more make the standard four.
        guard let code = filter.outputImage else { return nil }
        let modules = code.extent.insetBy(dx: -3, dy: -3)
        let scale = (Self.side * displayScale / modules.width).rounded(.down)
        let image = code.composited(over: CIImage(color: .white).cropped(to: modules))
            .samplingNearest()
            .transformed(by: CGAffineTransform(scaleX: scale, y: scale))
        return CIContext().createCGImage(image, from: image.extent)
    }
}

/// Raises the screen brightness while its content is visible.
private struct BrightScreen: ViewModifier {
    @Environment(\.scenePhase) private var scenePhase
    @State private var previous: CGFloat?

    func body(content: Content) -> some View {
        content
            .onAppear(perform: raise)
            .onDisappear(perform: restore)
            .onChange(of: scenePhase) { if scenePhase == .active { raise() } else { restore() } }
    }

    private var screen: UIScreen? { UIApplication.shared.connectedScenes.lazy.compactMap { ($0 as? UIWindowScene)?.screen }.first }

    private func raise() {
        guard previous == nil, let screen else { return }
        previous = screen.brightness
        screen.brightness = 1
    }

    private func restore() {
        guard let previous else { return }
        screen?.brightness = previous
        self.previous = nil
    }
}

/// The system share sheet without its Copy action, which would leave the code on the pasteboard of every device.
private struct ShareSheet: UIViewControllerRepresentable {
    let link: URL

    func makeUIViewController(context: Context) -> UIActivityViewController {
        let sheet = UIActivityViewController(activityItems: ["One-time link for NurseryLog", context.coordinator], applicationActivities: nil)
        sheet.excludedActivityTypes = [.copyToPasteboard, .addToReadingList]
        return sheet
    }

    func updateUIViewController(_ sheet: UIActivityViewController, context: Context) {}
    func makeCoordinator() -> Item { Item(link) }

    /// Brings its own title, so the system doesn't open the link for a preview.
    final class Item: NSObject, UIActivityItemSource {
        private let link: URL

        init(_ link: URL) { self.link = link }

        func activityViewControllerPlaceholderItem(_ sheet: UIActivityViewController) -> Any { link }
        func activityViewController(_ sheet: UIActivityViewController, itemForActivityType type: UIActivity.ActivityType?) -> Any? { link }

        func activityViewControllerLinkMetadata(_ sheet: UIActivityViewController) -> LPLinkMetadata? {
            let metadata = LPLinkMetadata()
            metadata.title = "NurseryLog"
            metadata.iconProvider = UIImage(named: "mark").map(NSItemProvider.init)
            return metadata
        }
    }
}

/// A value to copy. A secret stays on this phone's pasteboard and leaves it after ten minutes, so its text can't be selected.
private struct CopyField: View {
    @Environment(\.dynamicTypeSize) private var typeSize
    private let title: String
    private let value: String
    private let isSecret: Bool
    private let isShortened: Bool
    private let identifier: String
    @State private var copied = false

    /// Pass `isShortened` for a value that nobody types over by hand. Others always show in full.
    init(_ title: String, value: String, isSecret: Bool = false, isShortened: Bool = false, identifier: String = "") {
        self.title = title
        self.value = value
        self.isSecret = isSecret
        self.isShortened = isShortened
        self.identifier = identifier
    }

    var body: some View {
        LabelledField(title) {
            if isShortened && !typeSize.isAccessibilitySize {
                HStack(spacing: 7) {
                    text.lineLimit(1).truncationMode(.middle).fieldBox()
                    copyButton
                }
            } else {
                ViewThatFits(in: .horizontal) {
                    HStack(spacing: 7) {
                        text.fieldBox()
                        copyButton
                    }
                    VStack(alignment: .leading, spacing: 7) {
                        text.fieldBox()
                        copyButton
                    }
                }
            }
        }
        .foregroundStyle(Palette.ink)
    }

    private var text: some View {
        Text(value).accessibilityLabel(title).accessibilityValue(value).accessibilityIdentifier(identifier)
    }

    private var copyButton: some View {
        Button(copied ? "Copied" : "Copy", icon: copied ? .check : .copy, action: copy)
            .buttonStyle(.compact(.secondary))
            .fixedSize()
            .accessibilityLabel(copied ? "Copied" : "Copy \(title.lowercased())")
    }

    private func copy() {
        UIPasteboard.general.setItems(
            [[UTType.utf8PlainText.identifier: value]],
            options: isSecret ? [.localOnly: true, .expirationDate: Date.now.addingTimeInterval(600)] : [:])
        copied = true
        AccessibilityNotification.Announcement("Copied").post()
    }
}
