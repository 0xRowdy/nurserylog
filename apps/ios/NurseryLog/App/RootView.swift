import Network
import NurseryLogCore
import SwiftUI

struct RootView: View {
    @Environment(AppModel.self) private var app
    @Environment(Session.self) private var session
    @Environment(\.scenePhase) private var scenePhase
    @AppStorage(Appearance.key) private var appearance = Appearance.system
    @State private var isNarrow = false
    /// SwiftUI's own calendar redraws nothing when the time zone changes.
    @State private var calendar = Calendar.current

    var body: some View {
        let clock = clockInterval
        Group {
            switch session.phase {
            case .boot: BootView().toastHost()
            case .welcome: ConnectView().type(.body).toastHost()
            case .live, .demo: MainView()
            }
        }
        .foregroundStyle(Palette.ink)
        .tint(Palette.accent)
        .environment(\.isNarrow, isNarrow)
        .environment(\.calendar, calendar)
        .onReceive(NotificationCenter.default.publisher(for: .NSSystemTimeZoneDidChange)) { _ in calendar = .current }
        .onGeometryChange(for: Bool.self) { $0.size.width <= 360 } action: { isNarrow = $0 }
        .modifier(AppearanceChoice(appearance: appearance))
        .sensoryFeedback(trigger: app.toast) { _, toast in toast?.feedback }
        .task {
            #if DEBUG
            if LaunchHooks.startsDemo { return session.startDemo() }
            #endif
            // iOS can take long to answer about notifications, for example right after the phone starts. The journal doesn't wait for it.
            async let permission: Void = app.alerts.refreshPermission()
            await session.boot()
            await permission
            await app.alerts.journalChanged()
        }
        .task {
            // The first path is the network the app opened on. Later ones include a private network turning on.
            for await path in NWPathMonitor().dropFirst() where path.status == .satisfied && UIApplication.shared.applicationState != .background {
                session.resume()
            }
        }
        .onChange(of: session.state) {
            // An entry that just arrived must not lie ahead of the clock.
            app.tick()
            Task { await app.alerts.journalChanged() }
        }
        .onChange(of: session.phase) {
            // No sign-in was found. A restored backup brings the choices of an earlier one.
            if session.phase == .welcome { app.alerts.reset() }
        }
        .onChange(of: session.storageIssue) { app.alerts.save() }
        .task(id: clock) {
            guard let clock else { return }
            while !Task.isCancelled {
                app.tick()
                try? await Task.sleep(for: clock)
            }
        }
        .onChange(of: scenePhase) {
            switch scenePhase {
            case .active:
                app.tick()
                session.resume()
                Task { await app.alerts.refreshPermission() }
            case .background:
                session.suspend()
                app.alerts.appClosed()
            default: break
            }
        }
    }

    /// Nil stops the clock in the background.
    private var clockInterval: Duration? {
        if scenePhase == .background { return nil }
        guard let state = session.state else { return .seconds(15) }
        return .seconds(state.newborn.enabled || state.entries.contains { $0.isRunning } ? 1 : 15)
    }
}

private struct AppearanceChoice: ViewModifier {
    let appearance: Appearance

    func body(content: Content) -> some View {
        if #available(iOS 26, *) {
            content.preferredColorScheme(appearance.colorScheme)
        } else {
            // Before iOS 26 any preferred scheme, even none, also fixes the status bar, which is unreadable on Welcome's night sky.
            content.onChange(of: appearance, initial: true) {
                for case let scene as UIWindowScene in UIApplication.shared.connectedScenes {
                    for window in scene.windows { window.overrideUserInterfaceStyle = UIUserInterfaceStyle(appearance.colorScheme) }
                }
            }
        }
    }
}

private struct BootView: View {
    @Environment(Session.self) private var session
    @State private var confirmsForget = false

    var body: some View {
        ViewThatFits(in: .vertical) {
            content
            ScrollView { content }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Palette.bg)
        .onChange(of: session.error) {
            if !session.error.isEmpty { AccessibilityNotification.Announcement(session.error).post() }
        }
    }

    private var content: some View {
        VStack(spacing: 15) {
            Image("mark").resizable().frame(width: 72, height: 72).accessibilityHidden(true)
            Text("NurseryLog").type(.headline).accessibilityAddTraits(.isHeader)
            StorageBanner()
            if session.error.isEmpty {
                Text("Connecting…")
            } else {
                Text(session.error)
                Button("Retry connection") { Task { await session.boot() } }
                    .buttonStyle(.compact(.primary))
                    .accessibilityIdentifier("boot-retry")
                // Without this, a server that moved or shut down would lock the app here.
                Button("Use a different server") { confirmsForget = true }
                    .buttonStyle(.text)
                    .accessibilityIdentifier("boot-switch")
                    .confirmationDialog("Use a different server?", isPresented: $confirmsForget, titleVisibility: .visible) {
                        Button("Forget saved connection", role: .destructive) { session.forgetServer() }
                            .accessibilityIdentifier("boot-switch-confirm")
                    } message: {
                        Text("This phone forgets its saved connection. To come back, you’ll need a new QR code or invitation.")
                    }
            }
        }
        .type(.body)
        .multilineTextAlignment(.center)
        .padding(Spacing.section)
        .frame(maxWidth: .infinity)
    }
}

extension View {
    /// Shows `AppModel.toast` above the bottom safe area, clear of the tab bar.
    func toastHost() -> some View { modifier(ToastHost()) }
}

private struct ToastHost: ViewModifier {
    @Environment(AppModel.self) private var app
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func body(content: Content) -> some View {
        content.overlay(alignment: .bottom) {
            ZStack {
                if let toast = app.toast {
                    ToastView(message: toast.message)
                        .padding(Spacing.gutter)
                        .transition(reduceMotion ? .opacity : .move(edge: .bottom).combined(with: .opacity))
                        .id(toast.id)
                }
            }
            .animation(.snappy(duration: 0.24), value: app.toast)
            .allowsHitTesting(false)
        }
    }
}
