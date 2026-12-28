import SwiftUI

/// The choice in Family. Read it with `@AppStorage(Appearance.key)`.
enum Appearance: String, CaseIterable {
    case system, light, dark

    static let key = "appearance"

    var label: String { rawValue.capitalized }

    var colorScheme: ColorScheme? {
        switch self {
        case .system: nil
        case .light: .light
        case .dark: .dark
        }
    }
}
