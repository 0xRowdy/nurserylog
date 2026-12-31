import SwiftUI

/// Muted body text around one strong phrase. SwiftUI's own bold changes the size of a variable font.
struct EmphasizedText: View {
    @ScaledMetric private var size = TypeStyle.body.size
    private let before: String
    private let strong: String
    private let after: String

    init(_ before: String, strong: String, _ after: String) {
        self.before = before
        self.strong = strong
        self.after = after
    }

    var body: some View {
        Text("\(before)\(Text(strong).font(Font(TypeStyle.strong.uiFont(size: size))))\(after)").foregroundStyle(Palette.muted)
    }
}
