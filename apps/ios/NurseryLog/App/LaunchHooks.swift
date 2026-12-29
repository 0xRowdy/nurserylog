#if DEBUG
import UIKit

/// Launch arguments for UI tests: `-nl-demo`, `-nl-reset`, `-nl-appearance light|dark`, `-nl-still`, which turns animations off,
/// and `-nl-notifications-stuck`, which acts like an iOS that never answers about notifications.
@MainActor
enum LaunchHooks {
    private static let arguments = ProcessInfo.processInfo.arguments

    static var startsDemo: Bool { arguments.contains("-nl-demo") }
    static let isStill = arguments.contains("-nl-still")
    static let areNotificationsStuck = arguments.contains("-nl-notifications-stuck")

    static func prepare() {
        if isStill { UIView.setAnimationsEnabled(false) }
        if arguments.contains("-nl-reset") {
            // Without its marker the app starts like a new install, which also clears the Keychain.
            try? FileManager.default.removeItem(at: InstallStore.marker)
            UserDefaults.standard.removePersistentDomain(forName: Bundle.main.bundleIdentifier!)
        }
        if let index = arguments.firstIndex(of: "-nl-appearance"), arguments.indices.contains(index + 1) {
            UserDefaults.standard.set(arguments[index + 1], forKey: Appearance.key)
        }
    }
}
#endif
