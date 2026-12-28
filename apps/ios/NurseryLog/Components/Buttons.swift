import SwiftUI

extension EnvironmentValues {
    /// 46 in content, 49 in a sheet's pinned actions, 52 on the welcome screen.
    @Entry var actionHeight: CGFloat = 46
    /// True at 360 pt and narrower, where the web app tightens its gutters and labels.
    @Entry var isNarrow = false
}

extension Button where Label == IconLabel {
    @MainActor init(_ title: String, icon: Icon, iconTrails: Bool = false, action: @escaping () -> Void) {
        self.init(action: action) { IconLabel(title, icon: icon, iconTrails: iconTrails) }
    }
}

struct ActionButtonStyle: ButtonStyle {
    enum Role { case primary, secondary, danger }

    @Environment(\.isEnabled) private var isEnabled
    @Environment(\.actionHeight) private var height
    @Environment(\.isNarrow) private var isNarrow
    var role: Role
    var fillsWidth = true

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            // The largest text would break a long word such as "temperature" on a small phone.
            .type(height >= 52 ? .figtree(16, 700, lineHeight: 1.25) : .action, maxScale: isNarrow ? 2.2 : 2.8)
            .multilineTextAlignment(.center)
            .foregroundStyle(foreground)
            .padding(.horizontal, 19)
            .padding(.vertical, 12)
            .frame(maxWidth: fillsWidth ? .infinity : nil, minHeight: height)
            .background(background, in: .rect(cornerRadius: Radius.button))
            .contentShape(.rect(cornerRadius: Radius.button))
            .brightness(configuration.isPressed ? -0.1 : 0)
            .opacity(isEnabled ? 1 : 0.58)
    }

    private var foreground: Color {
        switch role {
        case .primary: Palette.onAccent
        case .secondary: Palette.accent
        case .danger: Palette.white
        }
    }

    private var background: Color {
        switch role {
        case .primary: Palette.accent
        case .secondary: Palette.soft
        case .danger: Palette.delete
        }
    }
}

extension ButtonStyle where Self == ActionButtonStyle {
    static var primary: Self { .init(role: .primary) }
    static var secondary: Self { .init(role: .secondary) }
    static var danger: Self { .init(role: .danger) }
    /// A button as wide as its label.
    static func compact(_ role: ActionButtonStyle.Role) -> Self { .init(role: role, fillsWidth: false) }
}

struct TextButtonStyle: ButtonStyle {
    @Environment(\.isEnabled) private var isEnabled
    var color = Palette.accent

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .type(.figtree(14.9, 700, lineHeight: 1.25))
            .foregroundStyle(color)
            .padding(.vertical, Spacing.icon)
            .frame(minWidth: 44, minHeight: 44)
            .contentShape(.rect)
            .opacity(configuration.isPressed ? 0.6 : isEnabled ? 1 : 0.58)
    }
}

extension ButtonStyle where Self == TextButtonStyle {
    static var text: Self { .init() }
    static var dangerText: Self { .init(color: Palette.danger) }
}

/// Leaves the look to the label and dims it while it is pressed or disabled.
struct DimmingButtonStyle: ButtonStyle {
    @Environment(\.isEnabled) private var isEnabled

    func makeBody(configuration: Configuration) -> some View {
        configuration.label.opacity(configuration.isPressed ? 0.6 : isEnabled ? 1 : 0.58)
    }
}

extension ButtonStyle where Self == DimmingButtonStyle {
    static var dimming: Self { .init() }
}

/// Text that folds away under its title, with the chevron of the other rows.
struct FoldingStyle: DisclosureGroupStyle {
    func makeBody(configuration: Configuration) -> some View { Fold(configuration: configuration) }

    private struct Fold: View {
        @Environment(\.accessibilityReduceMotion) private var reduceMotion
        let configuration: Configuration

        var body: some View {
            let isOpen = configuration.isExpanded
            VStack(alignment: .leading, spacing: 0) {
                Button { configuration.isExpanded.toggle() } label: {
                    HStack(spacing: Spacing.icon) {
                        configuration.label.frame(maxWidth: .infinity, alignment: .leading)
                        Glyph(.chevronRight, size: 17).foregroundStyle(Palette.muted).rotationEffect(.degrees(isOpen ? 90 : 0))
                    }
                    .contentShape(.rect)
                }
                .buttonStyle(.dimming)
                .accessibilityValue(isOpen ? "Expanded" : "Collapsed")
                if isOpen { configuration.content }
            }
            .animation(reduceMotion ? nil : .snappy(duration: 0.24), value: isOpen)
        }
    }
}

extension DisclosureGroupStyle where Self == FoldingStyle {
    static var folding: Self { .init() }
}

/// A round 44 pt button that shows only an icon. `isOn` makes it a toggle.
struct IconButton: View {
    private let name: String
    private let icon: Icon
    private let color: Color
    private let isOn: Bool?
    private let action: () -> Void

    init(_ name: String, icon: Icon, color: Color = Palette.ink, isOn: Bool? = nil, action: @escaping () -> Void) {
        self.name = name
        self.icon = icon
        self.color = color
        self.isOn = isOn
        self.action = action
    }

    var body: some View {
        Button(action: action) {
            Glyph(icon)
                .foregroundStyle(isOn == true ? Palette.onAccent : color)
                .frame(minWidth: 44, minHeight: 44)
                .background(isOn == true ? Palette.accent : .clear, in: .circle)
                .contentShape(.circle)
        }
        .buttonStyle(.dimming)
        .accessibilityLabel(name)
        .accessibilityAddTraits(isOn == nil ? [] : .isToggle)
        .accessibilityValue(isOn.map { $0 ? "On" : "Off" } ?? "")
    }
}

#Preview("Buttons", traits: .themes) {
    VStack(spacing: Spacing.controls) {
        Button("Save feed", icon: .check) {}.buttonStyle(.primary)
        Button("Try a demo family", icon: .usersRound) {}.buttonStyle(.secondary)
        Button("Delete entry") {}.buttonStyle(.danger)
        Button("Saving…") {}.buttonStyle(.primary).disabled(true)
        Button("Log an activity", icon: .plus) {}.buttonStyle(.compact(.secondary))
        HStack {
            Button("See all", icon: .chevronRight, iconTrails: true) {}.buttonStyle(.text)
            Button("Remove") {}.buttonStyle(.dangerText)
            IconButton("Delete entry", icon: .trash2, color: Palette.danger) {}
            IconButton("Photos only", icon: .image, isOn: true) {}
        }
    }
}
