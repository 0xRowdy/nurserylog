import SwiftUI
import UIKit

/// A text style from DESIGN.md. Sizes are CSS pixels, which map to points at the default text size.
struct TypeStyle {
    enum Face: String { case nunito = "Nunito", figtree = "Figtree" }

    var face: Face
    var size: CGFloat
    var weight: CGFloat
    var lineHeight: CGFloat
    /// Letter spacing in ems.
    var tracking: CGFloat = 0
    var scalesWith: Font.TextStyle = .body

    static func nunito(_ size: CGFloat, _ weight: CGFloat = 820, lineHeight: CGFloat = 1.2, tracking: CGFloat = -0.025) -> Self {
        .init(face: .nunito, size: size, weight: weight, lineHeight: lineHeight, tracking: tracking)
    }

    static func figtree(_ size: CGFloat, _ weight: CGFloat = 400, lineHeight: CGFloat = 1.45) -> Self {
        .init(face: .figtree, size: size, weight: weight, lineHeight: lineHeight)
    }

    static let display = Self(face: .nunito, size: 41, weight: 850, lineHeight: 1.04, tracking: -0.038, scalesWith: .largeTitle)
    static let headline = Self(face: .nunito, size: 29.6, weight: 820, lineHeight: 1.2, tracking: -0.025, scalesWith: .title)
    static let title = Self(face: .nunito, size: 20.3, weight: 820, lineHeight: 1.2, tracking: -0.025, scalesWith: .title3)
    static let subheading = nunito(17.3)
    static let elapsed = nunito(16.4, 840, lineHeight: 1.15, tracking: -0.035)

    static let body = figtree(16)
    static let strong = figtree(16, 720)
    static let label = figtree(14.9, 650)
    static let action = figtree(15.4, 700, lineHeight: 1.25)
    static let input = figtree(16, 480, lineHeight: 1.4)
    static let small = figtree(13.6, 500)

    /// Variable fonts need the weight axis set directly: `Font.weight` only knows the nine named steps.
    func uiFont(size: CGFloat) -> UIFont {
        let weightAxis = 0x7767_6874 // "wght"
        return UIFont(descriptor: UIFontDescriptor(fontAttributes: [
            .family: face.rawValue,
            .init(rawValue: kCTFontVariationAttribute as String): [weightAxis: weight],
            .featureSettings: [[
                UIFontDescriptor.FeatureKey.type: kNumberSpacingType,
                UIFontDescriptor.FeatureKey.selector: kMonospacedNumbersSelector,
            ]],
        ]), size: size)
    }
}

extension View {
    /// Sets the font, letter spacing and line height, scaled with Dynamic Type.
    /// Pass `maxScale` only for text inside a shape that stops growing.
    func type(_ style: TypeStyle, maxScale: CGFloat = .infinity) -> some View { modifier(TypeModifier(style: style, maxScale: maxScale)) }
}

private struct TypeModifier: ViewModifier {
    @Environment(\.legibilityWeight) private var legibilityWeight
    @ScaledMetric private var scaledSize: CGFloat
    private let style: TypeStyle
    private let maxScale: CGFloat

    init(style: TypeStyle, maxScale: CGFloat) {
        self.style = style
        self.maxScale = maxScale
        _scaledSize = ScaledMetric(wrappedValue: style.size, relativeTo: style.scalesWith)
    }

    func body(content: Content) -> some View {
        var style = style
        if legibilityWeight == .bold { style.weight += 100 }
        let size = min(scaledSize, style.size * maxScale)
        let font = style.uiFont(size: size)
        let text = content.font(Font(font)).tracking(size * style.tracking)
        return Group {
            if #available(iOS 26, *) {
                text.lineHeight(.exact(points: size * style.lineHeight))
            } else {
                // `lineSpacing` ignores negative values, so Nunito needs the multiple, which trims only above
                // each line. The offset centers the text again.
                let extra = size * style.lineHeight - font.lineHeight
                text.lineSpacing(max(0, extra))
                    .environment(\._lineHeightMultiple, min(1, 1 + extra / font.lineHeight))
                    .offset(y: max(0, -extra / 2))
            }
        }
    }
}

/// Navigation bar titles have no SwiftUI font API.
@MainActor func applyNavigationBarFonts() {
    func attributes(_ style: TypeStyle, _ textStyle: UIFont.TextStyle, maximum: CGFloat) -> [NSAttributedString.Key: Any] {
        let font = UIFontMetrics(forTextStyle: textStyle).scaledFont(for: style.uiFont(size: style.size), maximumPointSize: maximum)
        return [
            .font: font,
            .kern: font.pointSize * style.tracking,
            .foregroundColor: UIColor(Palette.ink),
        ]
    }
    let bar = UINavigationBar.appearance()
    bar.largeTitleTextAttributes = attributes(.headline, .title1, maximum: 48)
    bar.titleTextAttributes = attributes(.subheading, .headline, maximum: 24)
}
