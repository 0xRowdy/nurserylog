import SwiftUI

/// A label above any control, with an optional hint below. Give the control its own accessibility label.
struct LabelledField<Content: View>: View {
    let title: String
    var hint: String?
    @ViewBuilder let content: Content

    init(_ title: String, hint: String? = nil, @ViewBuilder content: () -> Content) {
        self.title = title
        self.hint = hint
        self.content = content()
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(title).type(.label).accessibilityHidden(true)
            content.accessibilityHint(hint ?? "")
            FieldHint(hint)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// VoiceOver reads the hint with the control. As its own element it would also take the control's identifier.
private struct FieldHint: View {
    private let text: String?

    init(_ text: String?) { self.text = text }

    var body: some View {
        if let text { Text(text).type(.small).foregroundStyle(Palette.muted).accessibilityHidden(true) }
    }
}

extension EnvironmentValues {
    /// The space between a field's border and its text. The web app tightens it for filters that share a row.
    @Entry var fieldInset: CGFloat = 12
}

extension View {
    /// The bordered box around text inputs and menus.
    func fieldBox(isFocused: Bool = false, minHeight: CGFloat = 46) -> some View {
        modifier(FieldBox(isFocused: isFocused, minHeight: minHeight))
    }
}

private struct FieldBox: ViewModifier {
    @Environment(\.isEnabled) private var isEnabled
    @Environment(\.fieldInset) private var inset
    let isFocused: Bool
    let minHeight: CGFloat

    func body(content: Content) -> some View {
        content
            .type(.input)
            .foregroundStyle(Palette.ink)
            .padding(.horizontal, inset)
            .padding(.vertical, 10)
            .frame(maxWidth: .infinity, minHeight: minHeight, alignment: .leading)
            .background(Palette.paper, in: .rect(cornerRadius: Radius.field))
            .overlay {
                RoundedRectangle(cornerRadius: Radius.field)
                    .strokeBorder(isFocused ? Palette.focus : Palette.paper.mix(with: Palette.muted, by: 0.51, in: .device), lineWidth: isFocused ? 2 : 1)
            }
            .contentShape(.rect(cornerRadius: Radius.field))
            .opacity(isEnabled ? 1 : 0.58)
    }
}

/// One line by default. Pass `lines: 2...8` for notes. `limit` counts UTF-16 units, as the server does.
struct TextEntryField: View {
    @FocusState private var isFocused: Bool
    private let title: String
    private let prompt: String
    private let hint: String?
    private let limit: Int
    private let lines: ClosedRange<Int>
    @Binding private var text: String

    init(_ title: String, text: Binding<String>, prompt: String = "", hint: String? = nil, limit: Int = 200, lines: ClosedRange<Int> = 1...1) {
        self.title = title
        self.prompt = prompt
        self.hint = hint
        self.limit = limit
        self.lines = lines
        _text = text
    }

    var body: some View {
        LabelledField(title, hint: hint) {
            input
                .accessibilityLabel(title)
                .focused($isFocused)
                .fieldBox(isFocused: isFocused)
                .onTapGesture { isFocused = true }
                .onChange(of: text) { old, new in
                    // Undo the edit instead of cutting the end off, which could be older text.
                    if new.utf16.count > limit && new.utf16.count > old.utf16.count { text = old }
                }
        }
    }

    @ViewBuilder private var input: some View {
        if lines.upperBound > 1 {
            // The built-in prompt never wraps, so large text would cut it off.
            ZStack(alignment: .topLeading) {
                if text.isEmpty { placeholder(prompt).accessibilityHidden(true) }
                TextField(title, text: $text, prompt: Text(verbatim: ""), axis: .vertical).lineLimit(lines)
            }
        } else {
            TextField(title, text: $text, prompt: placeholder(prompt))
        }
    }
}

/// Keeps what was typed as text, so a half-finished number is never rewritten.
struct NumberField: View {
    @FocusState private var isFocused: Bool
    private let title: String
    private let hint: String?
    private let allowsDecimals: Bool
    @Binding private var text: String

    init(_ title: String, text: Binding<String>, hint: String? = nil, allowsDecimals: Bool = true) {
        self.title = title
        self.hint = hint
        self.allowsDecimals = allowsDecimals
        _text = text
    }

    var body: some View {
        LabelledField(title, hint: hint) {
            TextField(title, text: $text, prompt: placeholder("0"))
                .keyboardType(allowsDecimals ? .decimalPad : .numberPad)
                .accessibilityLabel(title)
                .focused($isFocused)
                .fieldBox(isFocused: isFocused)
                .onTapGesture { isFocused = true }
        }
    }
}

private func placeholder(_ text: String) -> Text { Text(text).foregroundStyle(Palette.muted) }

struct SelectRow<Value: Hashable>: View {
    private let title: String
    private let showsTitle: Bool
    private let options: [(Value, String)]
    private let minHeight: CGFloat
    private let fitsOptions: Bool
    @Binding private var selection: Value

    /// Pass `minHeight: 52` beside `Choices`, so that both line up. With `fitsOptions` the menu's ideal width
    /// is that of its longest option, whichever is chosen.
    init(_ title: String, options: [(Value, String)], selection: Binding<Value>, showsTitle: Bool = true, minHeight: CGFloat = 46, fitsOptions: Bool = false) {
        self.title = title
        self.options = options
        self.showsTitle = showsTitle
        self.minHeight = minHeight
        self.fitsOptions = fitsOptions
        _selection = selection
    }

    var body: some View {
        if showsTitle {
            LabelledField(title) { menu }
        } else {
            menu
        }
    }

    private var menu: some View {
        Menu {
            Picker(title, selection: $selection) {
                ForEach(options, id: \.0) { value, label in Text(label).tag(value) }
            }
        } label: {
            HStack(spacing: Spacing.icon) {
                ZStack {
                    if fitsOptions { ForEach(options, id: \.0) { Text($0.1).lineLimit(1).hidden() } }
                    Text(current).frame(maxWidth: .infinity, alignment: .leading)
                }
                Image(systemName: "chevron.up.chevron.down").imageScale(.small).foregroundStyle(Palette.muted)
            }
            .multilineTextAlignment(.leading)
        }
        .menuStyle(.button)
        .buttonStyle(FieldButtonStyle(minHeight: minHeight))
        .accessibilityLabel(title)
        .accessibilityValue(current)
    }

    private var current: String { options.first { $0.0 == selection }?.1 ?? "" }
}

private struct FieldButtonStyle: ButtonStyle {
    let minHeight: CGFloat

    func makeBody(configuration: Configuration) -> some View {
        configuration.label.fieldBox(minHeight: minHeight).opacity(configuration.isPressed ? 0.6 : 1)
    }
}

/// Large text can make the system picker wider than a small phone. Only then does it stop growing.
struct FittingDatePicker: View {
    let title: String
    @Binding var date: Date
    var range: ClosedRange<Date> = .distantPast ... .distantFuture
    let components: DatePickerComponents

    var body: some View {
        let picker = DatePicker(title, selection: $date, in: range, displayedComponents: components).labelsHidden()
        ViewThatFits(in: .horizontal) {
            picker
            picker.dynamicTypeSize(...DynamicTypeSize.accessibility2)
            picker.dynamicTypeSize(...DynamicTypeSize.large)
        }
    }
}

/// The system date and time picker on one row, or under its label when the text is large.
struct DateTimeField: View {
    private let title: String
    private let range: ClosedRange<Date>
    private let components: DatePickerComponents
    @Binding private var date: Date

    init(_ title: String, date: Binding<Date>, in range: ClosedRange<Date> = .distantPast ... .distantFuture, components: DatePickerComponents = [.date, .hourAndMinute]) {
        self.title = title
        self.range = range
        self.components = components
        _date = date
    }

    var body: some View {
        AdaptiveRow {
            Text(title).type(.label).accessibilityHidden(true)
        } trailing: {
            FittingDatePicker(title: title, date: $date, range: range, components: components)
        }
        .frame(minHeight: 46)
    }
}

/// A date that can stay blank. Adding one starts from `initial`.
struct OptionalDateTimeField: View {
    private let title: String
    private let hint: String?
    private let range: ClosedRange<Date>
    private let components: DatePickerComponents
    private let initial: () -> Date
    @Binding private var date: Date?

    init(_ title: String, date: Binding<Date?>, in range: ClosedRange<Date> = .distantPast ... .distantFuture, hint: String? = nil, components: DatePickerComponents = [.date, .hourAndMinute], initial: @escaping () -> Date = { .now }) {
        self.title = title
        self.hint = hint
        self.range = range
        self.components = components
        self.initial = initial
        _date = date
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            if let value = Binding($date) {
                let picker = FittingDatePicker(title: name, date: value, range: range, components: components).accessibilityHint(hint ?? "")
                ViewThatFits(in: .horizontal) {
                    HStack(spacing: 0) {
                        label
                        Spacer(minLength: Spacing.icon)
                        picker
                        clearButton
                    }
                    VStack(alignment: .leading, spacing: 0) {
                        HStack(spacing: 0) {
                            label
                            Spacer(minLength: 0)
                            clearButton
                        }
                        picker
                    }
                }
                .frame(minHeight: 46)
            } else {
                AdaptiveRow {
                    label
                } trailing: {
                    Button("Add") { date = initial() }
                        .buttonStyle(.text)
                        .accessibilityLabel("Add \(name.lowercased())")
                        .accessibilityHint(hint ?? "")
                }
                .frame(minHeight: 46)
            }
            FieldHint(hint)
        }
    }

    /// The title without " · Optional", which VoiceOver would read as "middle dot".
    private var name: String { title.components(separatedBy: " · ")[0] }

    private var label: some View { Text(title).type(.label).accessibilityHidden(true) }

    private var clearButton: some View {
        IconButton("Clear \(name.lowercased())", icon: .x, color: Palette.muted) { date = nil }
    }
}

/// Tapping anywhere in the row moves the switch. VoiceOver sees only the switch.
struct ToggleRow: View {
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.isEnabled) private var isEnabled
    private let title: String
    private let detail: String?
    @Binding private var isOn: Bool

    init(_ title: String, detail: String? = nil, isOn: Binding<Bool>) {
        self.title = title
        self.detail = detail
        _isOn = isOn
    }

    var body: some View {
        HStack(spacing: Spacing.controls) {
            VStack(alignment: .leading, spacing: 0) {
                Text(title).type(.figtree(16, 650))
                if let detail { Text(detail).type(.small).foregroundStyle(Palette.muted) }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            Toggle(title, isOn: $isOn)
                .labelsHidden()
                .tint(track(Palette.accent))
                // The system's own track is a translucent gray. This gives it the web's color while it is off.
                .background { Capsule().fill(track(Palette.muted)).opacity(isEnabled ? 1 : 0.58) }
        }
        .frame(minHeight: 44)
        .contentShape(.rect)
        .onTapGesture { if isEnabled { isOn.toggle() } }
        .accessibilityRepresentation {
            Toggle(isOn: $isOn) {
                Text(title)
                if let detail { Text(detail) }
            }
        }
    }

    /// The white knob needs a deeper track than the dark theme's pale colors.
    private func track(_ color: Color) -> Color { color.mix(with: Palette.paper, by: colorScheme == .dark ? 0.45 : 0, in: .device) }
}

#Preview("Fields", traits: .themes) {
    @Previewable @State var name = ""
    @Previewable @State var amount = "2.5"
    @Previewable @State var milk = "breast"
    @Previewable @State var start = Date.now
    @Previewable @State var end: Date?
    @Previewable @State var newborn = true
    VStack(spacing: Spacing.stack) {
        TextEntryField("Your name", text: $name, prompt: "What should we call you?")
        NumberField("Amount (fl oz)", text: $amount)
        SelectRow("Milk", options: [("breast", "Breast milk"), ("formula", "Formula")], selection: $milk)
        DateTimeField("Start", date: $start)
        OptionalDateTimeField("End time · Optional", date: $end, hint: "Leave blank to count from the logged time.")
        ToggleRow("Newborn mode", detail: "Share a countdown to the next feed.", isOn: $newborn)
    }
}
