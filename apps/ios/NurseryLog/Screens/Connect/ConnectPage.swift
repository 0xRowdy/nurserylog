import SwiftUI

/// The page behind each step after Welcome.
struct ConnectPage<Content: View>: View {
    @Environment(\.isNarrow) private var isNarrow
    let title: String
    let text: String
    @ViewBuilder let content: Content

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                Text(title)
                    .type(.nunito(27.2, 850, lineHeight: 1.04, tracking: -0.038))
                    .accessibilityAddTraits(.isHeader)
                Text(text).foregroundStyle(Palette.muted).padding(.top, Spacing.controls)
                VStack(alignment: .leading, spacing: Spacing.stack) { content }
                    .environment(\.actionHeight, 52)
                    .padding(.top, 21)
            }
            .type(.body)
            .frame(maxWidth: 510, alignment: .leading)
            .padding(.horizontal, isNarrow ? 18 : 25)
            .padding(.vertical, 14)
            .frame(maxWidth: .infinity)
        }
        .scrollDismissesKeyboard(.interactively)
        .background(Palette.paper)
        .navigationBarTitleDisplayMode(.inline)
    }
}

struct PrivacyNote: View {
    private let text: String

    init(_ text: String) { self.text = text }

    var body: some View {
        IconLabel(text, icon: .lockKeyhole, size: 15).type(.figtree(13.8)).foregroundStyle(Palette.muted)
    }
}
