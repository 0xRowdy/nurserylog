import NurseryLogCore
import SwiftUI

/// The newborn countdown on Today. Opens the latest feed, or a new one.
struct NextFeedRow: View {
    @Environment(AppModel.self) private var app
    @Environment(\.calendar) private var calendar
    @Environment(\.isNarrow) private var isNarrow
    let mode: NewbornMode
    let feed: Entry?

    var body: some View {
        let due = nextFeedAt(feedTiming(mode), feed?.care)
        let isDue = due.map { app.now >= $0 } ?? false
        let title = (isDue ? "Feed due" : "Next feed") + (due.map { " · " + deadlineText($0, now: app.now, calendar) } ?? "")
        Button {
            if let feed { app.edit(feed) } else { app.log(.feed) }
        } label: {
            HStack(spacing: 9) {
                if !isNarrow { Glyph(.alarmClock, size: 22) }
                AdaptiveRow {
                    VStack(alignment: .leading, spacing: 3) {
                        Text(title).type(.figtree(15, 720, lineHeight: 1.25))
                        Text(detail(due)).type(.figtree(13.3, lineHeight: 1.25))
                    }
                } trailing: {
                    if let due {
                        FittingText(isDue ? overdue(due) : Format.elapsed(due - app.now + 999))
                            .type(.nunito(isDue ? 16.8 : 19.7, lineHeight: 1.15))
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                Glyph(.chevronRight, size: 17)
            }
            .multilineTextAlignment(.leading)
            .foregroundStyle(isDue ? Palette.diaper : Palette.feed)
            .padding(13)
            .background(isDue ? Palette.diaperBg : Palette.feedBg)
            .contentShape(.rect)
        }
        .buttonStyle(.dimming)
        .accessibilityLabel(title + ", " + detail(due))
        .accessibilityValue(due.map { isDue ? overdue($0) : "In " + Format.duration($0 - app.now) } ?? "")
        .accessibilityIdentifier("next-feed")
    }

    private func detail(_ due: Milliseconds?) -> String {
        guard let feed else { return "Log a feed to start the countdown" }
        if due == nil { return "Countdown starts when this feed ends" }
        let anchor = mode.from == .end && feed.end == nil ? "logged time" : "feed " + mode.from.rawValue
        return Format.duration(mode.minutes * 60_000) + " from " + anchor
    }

    private func overdue(_ due: Milliseconds) -> String {
        app.now - due < 60_000 ? "Due now" : Format.duration(app.now - due) + " overdue"
    }
}

/// The time a feed is due, with its date when that isn't today.
func deadlineText(_ due: Milliseconds, now: Milliseconds, _ calendar: Calendar) -> String {
    let time = Format.time(due, calendar)
    return localDay(due, calendar) == localDay(now, calendar) ? time : Format.shortDate(due, calendar) + " · " + time
}
