import SwiftUI

@main
struct NurseryLogApp: App {
    @State private var app: AppModel

    init() {
        #if DEBUG
        LaunchHooks.prepare()
        #endif
        applyNavigationBarFonts()
        _app = State(initialValue: AppModel())
    }

    var body: some Scene {
        WindowGroup {
            RootView()
                .environment(app)
                .environment(app.session)
                #if DEBUG
                .transaction { if LaunchHooks.isStill { $0.disablesAnimations = true } }
                #endif
        }
        .backgroundTask(.appRefresh(Alerts.refreshTask)) { await app.alerts.refreshInBackground() }
    }
}
