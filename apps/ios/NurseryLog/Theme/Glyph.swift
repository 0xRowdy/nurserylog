import SwiftUI

/// A decorative content icon that grows with the text beside it. Name the control, not the icon.
struct Glyph: View {
    /// Icons and badges stop here so that text keeps the room at the largest sizes.
    static let maxScale = 1.7

    @ScaledMetric private var scale = 1.0
    private let icon: Icon
    private let size: CGFloat
    private let maxScale: CGFloat

    /// Lower `maxScale` inside a bar whose height the system fixes.
    init(_ icon: Icon, size: CGFloat = 20, maxScale: CGFloat = Glyph.maxScale) {
        self.icon = icon
        self.size = size
        self.maxScale = maxScale
    }

    var body: some View {
        icon.image
            .resizable()
            .frame(width: side, height: side)
            .accessibilityHidden(true)
    }

    private var side: CGFloat { size * min(scale, maxScale) }
}

/// An icon beside its text, 8 pt apart.
struct IconLabel: View {
    private let title: String
    private let icon: Icon
    private let size: CGFloat
    private let iconTrails: Bool

    init(_ title: String, icon: Icon, size: CGFloat = 18, iconTrails: Bool = false) {
        self.title = title
        self.icon = icon
        self.size = size
        self.iconTrails = iconTrails
    }

    var body: some View {
        HStack(spacing: Spacing.icon) {
            if !iconTrails { Glyph(icon, size: size) }
            Text(title)
            if iconTrails { Glyph(icon, size: size) }
        }
    }
}
