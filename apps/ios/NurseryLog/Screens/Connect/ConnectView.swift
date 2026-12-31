import NurseryLogCore
import SwiftUI

/// Learns the family server and redeems a one-time code. Nothing is sent to an address before Continue.
struct ConnectView: View {
    private enum Step: Hashable {
        case scan, address
        case form(ServerAddress, setup: Bool, Pairing?)
    }

    @Environment(Session.self) private var session
    @State private var path: [Step] = []
    @State private var scanned: ScannedPairing?
    @State private var address = ""
    @State private var scanError = ""
    @State private var statusBarHeight: CGFloat = 0

    var body: some View {
        NavigationStack(path: $path) {
            WelcomeStep(statusBarHeight: statusBarHeight) { path = [.scan] } startDemo: { session.startDemo() }
                .navigationDestination(for: Step.self) { step in
                    switch step {
                    case .scan:
                        ScanStep(error: $scanError) { pairing in
                            scanned = pairing
                            address = pairing.address.origin
                            path.append(.address)
                        } onManual: {
                            path.append(.address)
                        }
                    case .address:
                        AddressStep(address: $address, scanned: scanned?.address, onStatus: openForm)
                    case let .form(address, setup, pairing):
                        PairingForm(address: address, setup: setup, pairing: pairing)
                    }
                }
        }
        .onGeometryChange(for: CGFloat.self) { $0.safeAreaInsets.top } action: { statusBarHeight = $0 }
        // Going back drops the code. The address stays, for typing the code instead.
        .onChange(of: path) { old, new in if new.count < old.count { scanned = nil } }
    }

    private func openForm(_ server: ServerAddress, setup: Bool) {
        if let kind = scanned?.pairing.kind, setup != (kind == .setup) {
            scanError = setup
                ? "Scan the setup QR code from your server first."
                : "This family is already set up. Scan a new QR code from Family."
            path = [.scan]
        } else {
            path.append(.form(server, setup: setup, scanned?.pairing))
        }
    }
}

private struct WelcomeStep: View {
    @Environment(Session.self) private var session
    @Environment(\.isNarrow) private var isNarrow
    let statusBarHeight: CGFloat
    let connect: () -> Void
    let startDemo: () -> Void
    @State private var isPastArt = false

    var body: some View {
        GeometryReader { proxy in
            let size = proxy.size
            let insets = proxy.safeAreaInsets
            // Beside each other when there is room, as on the web.
            let isWide = size.width > 720 || size.width > size.height
            let artHeight = max(255, size.width * 0.76)
            let layout = isWide ? AnyLayout(HStackLayout(spacing: 0)) : AnyLayout(VStackLayout(spacing: 0))
            ScrollView {
                layout {
                    art(leading: insets.leading, isWide: isWide)
                        .frame(width: isWide ? size.width * 0.47 + insets.leading : nil, height: isWide ? nil : artHeight + statusBarHeight)
                    content
                        .fixedSize(horizontal: false, vertical: true)
                        .frame(maxWidth: 520)
                        .padding(.horizontal, isNarrow ? 18 : 25)
                        .padding(.vertical, 31)
                        .padding(.bottom, insets.bottom)
                        .frame(maxWidth: .infinity, minHeight: isWide ? size.height + insets.top + insets.bottom : nil)
                }
                .fixedSize(horizontal: false, vertical: true)
            }
            .scrollBounceBehavior(.basedOnSize)
            .ignoresSafeArea(edges: [.top, .leading, .bottom])
            .onScrollGeometryChange(for: Bool.self) { !isWide && $0.contentOffset.y > artHeight } action: { isPastArt = $1 }
            .modifier(WelcomeBar(isWide: isWide, isPastArt: isPastArt))
        }
        .background(Palette.paper)
        .navigationBarTitleDisplayMode(.inline)
    }

    private func art(leading: CGFloat, isWide: Bool) -> some View {
        Palette.nightSky
            .overlay(alignment: isWide ? .center : .top) {
                Image("night").resizable().aspectRatio(contentMode: .fit).fixedSize(horizontal: false, vertical: true)
                    .padding(.top, isWide ? 0 : statusBarHeight)
                    .accessibilityHidden(true)
            }
            .clipped()
            .overlay(alignment: .topLeading) {
                Wordmark(isFramed: true)
                    .foregroundStyle(Palette.white)
                    .dynamicTypeSize(...DynamicTypeSize.accessibility1)
                    .accessibilityElement()
                    .accessibilityLabel("NurseryLog")
                    .padding(.leading, 20 + leading)
                    .padding(.top, 14 + statusBarHeight)
            }
    }

    private var content: some View {
        VStack(alignment: .leading, spacing: 0) {
            Text("Baby care,\ntogether.").type(.display).accessibilityAddTraits(.isHeader)
            Text("See when your baby last ate, slept, or had a diaper change. Keep one private log that both of you can update.")
                .type(.figtree(16.8, lineHeight: 1.44))
                .foregroundStyle(Palette.muted)
                .padding(.top, 13)
            if session.storageIssue != nil { StorageBanner().padding(.top, Spacing.stack) }
            VStack(spacing: Spacing.controls) {
                Button("Connect this device", icon: .scanQrCode, action: connect)
                    .buttonStyle(.primary)
                    .accessibilityIdentifier("welcome-connect")
                Button("Try a demo family", icon: .usersRound, action: startDemo)
                    .buttonStyle(.secondary)
                    .accessibilityIdentifier("welcome-demo")
            }
            .environment(\.actionHeight, 52)
            .padding(.top, session.storageIssue == nil ? 21 : 14)
            PrivacyNote("Family records stay on your server.").padding(.top, 14)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// Clear over the art, and paper once the text scrolls under the clock.
private struct WelcomeBar: ViewModifier {
    let isWide: Bool
    let isPastArt: Bool

    func body(content: Content) -> some View {
        if #available(iOS 26, *) {
            content
                // Would pale the sky behind the clock.
                .scrollEdgeEffectHidden(true, for: .top)
                // The status bar follows this scheme only while the bar shows a background, even a clear one.
                // Beside the art it would be half on paper, so there the system chooses.
                .toolbarColorScheme(isWide || isPastArt ? nil : .dark, for: .navigationBar)
                .toolbarBackground(isPastArt ? Palette.paper : .clear, for: .navigationBar)
                .toolbarBackgroundVisibility(.visible, for: .navigationBar)
        } else {
            // Here the status bar adapts by itself, and a clear background would still blur the sky.
            content
                .toolbarBackground(Palette.paper, for: .navigationBar)
                .toolbarBackgroundVisibility(isPastArt ? .visible : .hidden, for: .navigationBar)
        }
    }
}
