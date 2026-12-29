import SwiftUI

/// "Try again" that shows it is working. A failure that repeats is felt and read out, because nothing on screen changes.
struct RetryButton: View {
    /// Returns the error that is left, or nothing.
    let action: @MainActor () async -> String
    @State private var request = FormRequest()
    @State private var failures = 0

    var body: some View {
        Button(request.isBusy ? "Trying…" : "Try again", icon: .refreshCw) {
            request.run {
                let error = await action()
                // Most attempts end at once, too fast to notice.
                try? await Task.sleep(for: .milliseconds(600))
                guard !error.isEmpty else { return }
                failures += 1
                AccessibilityNotification.Announcement(error).post()
            }
        }
        .disabled(request.isBusy)
        .sensoryFeedback(.error, trigger: failures)
    }
}
