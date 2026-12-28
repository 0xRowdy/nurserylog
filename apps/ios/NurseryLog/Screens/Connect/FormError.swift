import SwiftUI

/// The error of a form. It takes VoiceOver's focus, because it can appear away from the button that caused it.
struct FormError: View {
    @AccessibilityFocusState private var isFocused: Bool
    private let message: String
    private let attempt: Int

    /// A new `attempt` reads out a message that is the same as before.
    init(_ message: String, attempt: Int = 0) {
        self.message = message
        self.attempt = attempt
    }

    init(_ request: FormRequest) { self.init(request.error, attempt: request.failures) }

    var body: some View {
        if !message.isEmpty {
            ErrorBanner(message)
                .accessibilityFocused($isFocused)
                .task(id: message) { isFocused = true }
                .id(attempt)
        }
    }
}
