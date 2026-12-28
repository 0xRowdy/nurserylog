import SwiftUI

/// Help that stays folded until someone needs it.
struct HelpDisclosure<Content: View>: View {
    let title: String
    @ViewBuilder let content: Content

    var body: some View {
        DisclosureGroup {
            VStack(alignment: .leading, spacing: 10) { content }
                .type(.figtree(14.7))
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.bottom, 10)
        } label: {
            Text(title).type(.figtree(16, 700)).foregroundStyle(Palette.accent).multilineTextAlignment(.leading).frame(minHeight: 44)
        }
        .disclosureGroupStyle(.folding)
    }
}
