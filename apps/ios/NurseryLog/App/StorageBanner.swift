import NurseryLogCore
import SwiftUI

/// Says that this phone couldn't save or remove its sign-in, and offers to try again. Empty when all is well.
struct StorageBanner: View {
    @Environment(AppModel.self) private var app
    @Environment(Session.self) private var session

    var body: some View {
        if let issue = session.storageIssue {
            VStack(alignment: .leading, spacing: 0) {
                ErrorBanner(issue.message)
                RetryButton {
                    session.retryStorage()
                    if let left = session.storageIssue { return left.message }
                    app.show(issue == .notRemoved ? "Sign-in removed" : "Sign-in saved", feedback: .success)
                    return ""
                }
                .buttonStyle(.text)
            }
            .multilineTextAlignment(.leading)
        }
    }
}
