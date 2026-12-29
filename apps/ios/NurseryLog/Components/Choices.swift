import SwiftUI

/// The web app's segmented group. Segments stack at accessibility text sizes.
/// Nothing looks selected while the selection is nil or not among the options.
struct Choices<Value: Hashable & RawRepresentable<String>>: View {
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.isNarrow) private var isNarrow
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Namespace private var places
    private let title: String
    private let showsTitle: Bool
    private let options: [(Value, String)]
    private let track: Color
    private let identifier: String
    private let spokenNames: [Value: String]
    @Binding private var selection: Value?

    /// Each segment is identified as `<identifier>-<value>`. `spokenNames` replaces labels that are shortened to fit.
    init(_ title: String, options: [(Value, String)], selection: Binding<Value?>, showsTitle: Bool = true, track: Color = Palette.soft, identifier: String = "choice", spokenNames: [Value: String] = [:]) {
        self.title = title
        self.options = options
        self.showsTitle = showsTitle
        self.track = track
        self.identifier = identifier
        self.spokenNames = spokenNames
        _selection = selection
    }

    init(_ title: String, options: [(Value, String)], selection: Binding<Value>, showsTitle: Bool = true, track: Color = Palette.soft, identifier: String = "choice", spokenNames: [Value: String] = [:]) {
        self.init(title, options: options, selection: Binding<Value?>(selection), showsTitle: showsTitle, track: track, identifier: identifier, spokenNames: spokenNames)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 7) {
            if showsTitle { Text(title).type(.label).accessibilityHidden(true) }
            segments
                .padding(Spacing.inset)
                .background(track, in: .rect(cornerRadius: Radius.button))
                .accessibilityElement(children: .contain)
                .accessibilityLabel(title)
        }
    }

    private var segments: some View {
        let layout = typeSize.isAccessibilitySize ? AnyLayout(VStackLayout(spacing: Spacing.inset)) : AnyLayout(HStackLayout(spacing: Spacing.inset))
        return layout {
            ForEach(options, id: \.0) { value, label in segment(value, label) }
        }
        .fixedSize(horizontal: false, vertical: true)
        .background {
            if let selection, options.contains(where: { $0.0 == selection }) {
                RoundedRectangle(cornerRadius: Radius.segment)
                    .fill(Palette.paper)
                    .shadow(color: .black.opacity(0.08), radius: 2.5, y: 2)
                    .matchedGeometryEffect(id: selection, in: places, isSource: false)
            }
        }
        .animation(reduceMotion ? nil : .snappy(duration: 0.24), value: selection)
    }

    private func segment(_ value: Value, _ label: String) -> some View {
        let isSelected = value == selection
        return Button { selection = value } label: {
            Text(label)
                .type(.figtree(isNarrow ? 13.6 : 14.9, 650, lineHeight: 1.25))
                .multilineTextAlignment(.center)
                .foregroundStyle(isSelected ? Palette.accent : Palette.ink)
                .padding(.horizontal, 3)
                .padding(.vertical, Spacing.icon)
                .frame(maxWidth: .infinity, minHeight: 44, maxHeight: .infinity)
                .matchedGeometryEffect(id: value, in: places)
                .contentShape(.rect)
        }
        .buttonStyle(.dimming)
        .accessibilityLabel(spokenNames[value] ?? label)
        .accessibilityAddTraits(isSelected ? .isSelected : [])
        .accessibilityIdentifier("\(identifier)-\(value.rawValue)")
    }
}

private enum PreviewSide: String { case left, right, both }

#Preview("Choices", traits: .themes) {
    @Previewable @State var side = PreviewSide.left
    @Previewable @State var absent: PreviewSide?
    VStack(spacing: Spacing.stack) {
        Choices("Side", options: [(.left, "Left"), (.right, "Right"), (.both, "Both")], selection: $side)
        Choices("Nothing chosen", options: [(.left, "Left"), (.right, "A label that wraps"), (.both, "Both")], selection: $absent)
        Choices("Disabled", options: [(.left, "Left"), (.right, "Right")], selection: $side).disabled(true)
    }
}
