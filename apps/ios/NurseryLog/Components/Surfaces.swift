import SwiftUI

extension View {
    /// Paper with a hairline border. Leave the padding at zero for edge-to-edge sections.
    func panel(padding: CGFloat = 0) -> some View {
        self.padding(padding)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Palette.paper)
            .clipShape(.rect(cornerRadius: Radius.panel))
            .overlay { RoundedRectangle(cornerRadius: Radius.panel).strokeBorder(Palette.line) }
    }
}

struct Hairline: View {
    var body: some View { Palette.line.frame(height: 1).accessibilityHidden(true) }
}

/// Rules above the first row and below every row. Not lazy: on iOS 26 a lazy stack whose rows differ in height can lay out forever
/// when a row is added, which freezes the app.
struct DividedRows<Content: View>: View {
    @ViewBuilder let content: Content

    var body: some View {
        Group(subviews: content) { rows in
            if !rows.isEmpty {
                VStack(alignment: .leading, spacing: 0) {
                    Hairline()
                    ForEach(rows) { row in
                        row
                        Hairline()
                    }
                }
            }
        }
    }
}

/// Side by side when both parts fit, otherwise stacked.
struct AdaptiveRow<Leading: View, Trailing: View>: View {
    var spacing = Spacing.icon
    @ViewBuilder let leading: Leading
    @ViewBuilder let trailing: Trailing

    var body: some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 0) {
                leading
                Spacer(minLength: spacing)
                trailing
            }
            VStack(alignment: .leading, spacing: 3) {
                leading
                trailing
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }
}

/// One line in full size when it fits. Otherwise it wraps between words, and only a word that is too wide shrinks.
struct FittingText: View {
    private let text: String

    init(_ text: String) { self.text = text }

    var body: some View {
        ViewThatFits(in: .horizontal) {
            Text(text).lineLimit(1)
            // A single word given two lines would break in the middle instead of shrinking.
            Text(text).lineLimit(text.contains(" ") ? 2 : 1).minimumScaleFactor(0.6)
        }
    }
}

struct StatRow: View {
    private let label: String
    private let value: String

    init(_ label: String, value: String) {
        self.label = label
        self.value = value
    }

    var body: some View {
        AdaptiveRow {
            Text(label).type(.body).foregroundStyle(Palette.muted)
        } trailing: {
            Text(value).type(.figtree(16, 700))
        }
        .padding(.vertical, 13)
        .accessibilityElement(children: .combine)
    }
}

struct SectionHeading<Trailing: View>: View {
    private let title: String
    private let trailing: Trailing

    init(_ title: String, @ViewBuilder trailing: () -> Trailing = { EmptyView() }) {
        self.title = title
        self.trailing = trailing()
    }

    var body: some View {
        AdaptiveRow(spacing: 16) {
            Text(title).type(.title).foregroundStyle(Palette.ink).accessibilityAddTraits(.isHeader)
        } trailing: {
            trailing
        }
        .frame(minHeight: 40)
    }
}

/// A round tinted badge that holds an icon or an initial.
struct SymbolBadge<Content: View>: View {
    @ScaledMetric private var scale = 1.0
    private let size: CGFloat
    private let tone: Tone
    private let content: Content

    init(tone: Tone = .neutral, size: CGFloat = 40, @ViewBuilder content: () -> Content) {
        self.tone = tone
        self.size = size
        self.content = content()
    }

    var body: some View {
        content
            .foregroundStyle(tone.foreground)
            .frame(width: side, height: side)
            .background(tone.background, in: .circle)
    }

    private var side: CGFloat { size * min(scale, Glyph.maxScale) }
}

struct Avatar: View {
    private let name: String

    init(_ name: String) { self.name = name }

    var body: some View {
        SymbolBadge(size: 44) {
            Text(name.prefix(1).uppercased()).type(.figtree(18.4, 760), maxScale: Glyph.maxScale)
        }
        .accessibilityHidden(true)
    }
}

struct QuickTile: View {
    @Environment(\.isNarrow) private var isNarrow
    private let title: String
    private let icon: Icon
    private let tone: Tone
    private let action: () -> Void

    init(_ title: String, icon: Icon, tone: Tone = .neutral, action: @escaping () -> Void) {
        self.title = title
        self.icon = icon
        self.tone = tone
        self.action = action
    }

    var body: some View {
        Button(action: action) {
            VStack(spacing: 6) {
                Glyph(icon, size: 24)
                FittingText(title).type(.figtree(isNarrow ? 13.8 : 14.9, 720, lineHeight: 1.25)).multilineTextAlignment(.center)
            }
            .foregroundStyle(tone.foreground)
            .padding(.horizontal, Spacing.inset)
            .padding(.vertical, Spacing.icon)
            .frame(maxWidth: .infinity, minHeight: 76, maxHeight: .infinity)
            .background(tone.background, in: .rect(cornerRadius: Radius.button))
            .contentShape(.rect(cornerRadius: Radius.button))
        }
        .buttonStyle(PressedScaleStyle())
    }
}

/// Shrinks a tile while it is pressed, or dims it when Reduce Motion is on.
struct PressedScaleStyle: ButtonStyle {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.isEnabled) private var isEnabled

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .scaleEffect(configuration.isPressed && !reduceMotion ? 0.96 : 1)
            .opacity(!isEnabled ? 0.58 : configuration.isPressed && reduceMotion ? 0.8 : 1)
            .animation(reduceMotion ? nil : .easeOut(duration: 0.17), value: configuration.isPressed)
    }
}

struct Wordmark: View {
    var markSize: CGFloat = 34
    /// The cream frame that sets the mark off from the welcome sky.
    var isFramed = false

    var body: some View {
        HStack(spacing: 7) {
            if isFramed {
                mark(28).padding(1).background(Color(red: 1, green: 0.945, blue: 0.804), in: .rect(cornerRadius: 9))
            } else {
                mark(markSize)
            }
            Text("NurseryLog").type(.nunito(17.6, 850)).fixedSize()
        }
        .accessibilityElement(children: .combine)
    }

    private func mark(_ size: CGFloat) -> some View { Image("mark").resizable().frame(width: size, height: size) }
}

struct EmptyState<Actions: View>: View {
    @ScaledMetric private var messageWidth = 270
    private let icon: Icon
    private let title: String
    private let message: String
    private let actions: Actions

    init(_ title: String, message: String, icon: Icon, @ViewBuilder actions: () -> Actions = { EmptyView() }) {
        self.title = title
        self.message = message
        self.icon = icon
        self.actions = actions()
    }

    var body: some View {
        VStack(spacing: Spacing.controls) {
            Glyph(icon, size: 32)
            Text(title).type(.subheading).foregroundStyle(Palette.ink).accessibilityAddTraits(.isHeader)
            Text(message).type(.body).frame(maxWidth: messageWidth)
            actions
        }
        .foregroundStyle(Palette.muted)
        .multilineTextAlignment(.center)
        .padding(.horizontal, 18)
        .padding(.vertical, 36)
        .frame(maxWidth: .infinity)
        .overlay(alignment: .top) { Hairline() }
    }
}

#Preview("Surfaces", traits: .themes) {
    VStack(alignment: .leading, spacing: Spacing.section) {
        Wordmark()
        Wordmark(isFramed: true).foregroundStyle(Palette.white).padding().background(Palette.nightSky)
        HStack(spacing: 9) {
            QuickTile("Feed", icon: .careFeed, tone: .feed) {}
            QuickTile("Milestone", icon: .bookHeart, tone: .rose) {}
            QuickTile("More", icon: .plus) {}
        }
        .fixedSize(horizontal: false, vertical: true)
        SectionHeading("Today so far") {
            Button("See all") {}.buttonStyle(.text)
        }
        DividedRows {
            StatRow("Feeds", value: "7")
            StatRow("Bottle milk", value: "10.69 fl oz")
        }
        HStack {
            Avatar("Sam")
            SymbolBadge(tone: .sleep) { Glyph(.moonStar, size: 22) }
        }
        Text("Panel").type(.body).panel(padding: 16)
        EmptyState("Your log is ready", message: "Record the first activity and everyone in your family will see it here.", icon: .clipboardList) {
            Button("Log an activity", icon: .plus) {}.buttonStyle(.compact(.secondary))
        }
    }
}
