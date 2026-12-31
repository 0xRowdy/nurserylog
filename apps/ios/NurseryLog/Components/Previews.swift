import SwiftUI

extension PreviewTrait where T == Preview.ViewTraits {
    /// Shows a component in light, dark and at an accessibility text size.
    @MainActor static var themes: Self { .modifier(ThemesPreview()) }
}

private struct ThemesPreview: PreviewModifier {
    func body(content: Content, context: Void) -> some View {
        ScrollView {
            VStack(spacing: 0) {
                content.padding(Spacing.gutter).background(Palette.bg).environment(\.colorScheme, .light)
                content.padding(Spacing.gutter).background(Palette.bg).environment(\.colorScheme, .dark)
                content.padding(Spacing.gutter).background(Palette.bg).dynamicTypeSize(.accessibility3)
            }
        }
        .foregroundStyle(Palette.ink)
        .type(.body)
        .tint(Palette.accent)
    }
}
