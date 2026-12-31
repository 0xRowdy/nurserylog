import NurseryLogCore
import SwiftUI

/// The newborn mode part of the feed form: when the next feed is due.
struct FeedSchedule: View {
    private static let intervals = Array(stride(from: 30, through: 360, by: 15))

    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.isNarrow) private var isNarrow
    /// Stays on while a number is typed that happens to be in the list.
    @State private var isCustom = false
    @State private var openedOn: Bool
    @Binding private var draft: EntryDraft
    private let isEarlier: Bool

    init(draft: Binding<EntryDraft>, isEarlier: Bool) {
        _draft = draft
        _openedOn = State(initialValue: draft.wrappedValue.newborn)
        self.isEarlier = isEarlier
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            ToggleRow("Newborn mode", detail: draft.newborn ? nil : "Share a countdown to the next feed.", isOn: $draft.newborn)
            if let notice {
                HStack(alignment: .top, spacing: Spacing.icon) {
                    Glyph(.alarmClock, size: 18)
                    Text(notice).frame(maxWidth: .infinity, alignment: .leading)
                }
                .type(.figtree(13.6, 600))
                .foregroundStyle(Palette.diaper)
                .padding(Spacing.controls)
                .background(Palette.diaperBg, in: .rect(cornerRadius: Radius.field))
            }
            if draft.newborn {
                let layout = typeSize.stacksPairs(isNarrow: isNarrow)
                    ? AnyLayout(VStackLayout(alignment: .leading, spacing: 10)) : AnyLayout(HStackLayout(alignment: .bottom, spacing: 12))
                layout {
                    Choices("Count from", options: [(.start, "Start"), (.end, "End")], selection: $draft.countFrom)
                    SelectRow("Next feed after", options: options, selection: interval, minHeight: 52)
                }
                if showsCustom { NumberField("Interval in minutes", text: typedInterval, allowsDecimals: false) }
                NextFeedPreview(draft: draft, isEarlier: isEarlier)
                Text("All caregivers with notifications on get the reminder.").type(.small).foregroundStyle(Palette.muted)
            }
        }
        .onChange(of: notice) { if let notice { AccessibilityNotification.Announcement(notice).post() } }
        .padding(.top, 10)
        .padding(.bottom, 15)
        .overlay(alignment: .top) { Hairline() }
        .overlay(alignment: .bottom) { Hairline() }
    }

    private var isOffered: Bool { Self.intervals.contains { String($0) == draft.intervalMinutes } }
    private var showsCustom: Bool { isCustom || !isOffered }

    /// Another caregiver can switch newborn mode while the form is open. The draft follows until someone moves the switch here.
    private var notice: String? {
        if draft.newbornMoved || draft.newborn == openedOn { return nil }
        return draft.newborn
            ? "Newborn mode was turned on while this form was open. Saving starts the family’s countdown."
            : "Newborn mode was turned off while this form was open. Saving won’t start a countdown."
    }

    private var options: [(Int?, String)] {
        Self.intervals.map { ($0, Format.duration($0 * 60_000)) } + [(nil, "Custom")]
    }

    private var typedInterval: Binding<String> {
        Binding {
            draft.intervalMinutes
        } set: { text in
            isCustom = true
            draft.intervalMinutes = text
        }
    }

    /// Nil stands for the custom field.
    private var interval: Binding<Int?> {
        Binding {
            showsCustom ? nil : Int(draft.intervalMinutes)
        } set: { minutes in
            isCustom = minutes == nil
            if let minutes { draft.intervalMinutes = String(minutes) }
        }
    }
}

private struct NextFeedPreview: View {
    @Environment(AppModel.self) private var app
    @Environment(\.calendar) private var calendar
    let draft: EntryDraft
    let isEarlier: Bool

    var body: some View {
        if isEarlier {
            Text("An earlier feed won’t replace the latest countdown.").type(.small).foregroundStyle(Palette.muted)
        } else if let text {
            Text(text).type(.figtree(14.9, 720)).foregroundStyle(Palette.feed)
        }
    }

    private var text: String? {
        guard draft.timing != nil else { return nil }
        guard let due = draft.nextFeedDue else { return "Countdown starts when this feed ends." }
        return "Next feed \(due <= app.minute ? "was due" : "at") \(deadlineText(due, now: app.minute, calendar))"
    }
}
