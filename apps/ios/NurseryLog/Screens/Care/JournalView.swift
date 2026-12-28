import NurseryLogCore
import SwiftUI

struct JournalView: View {
    private static let page = 40

    @Environment(AppModel.self) private var app
    @Environment(Session.self) private var session
    @Environment(\.calendar) private var calendar
    @State private var filter = JournalFilter()
    @State private var limit = page
    /// Nil until the first search finishes. Belongs to an earlier search while a new one runs.
    @State private var found: (search: JournalSearch, results: [JournalResult])?

    var body: some View {
        Screen("Journal", logsActivity: true) {
            if let state = session.state, let search {
                JournalFilters(filter: $filter).padding(.bottom, 9)
                if let results = found?.results {
                    summary(results.count)
                    if state.entries.isEmpty {
                        EmptyJournal()
                    } else if results.isEmpty {
                        Text("No entries match these filters.")
                    } else {
                        // Rows of an earlier search stay in place for a moment, but don't open anything.
                        list(results.prefix(limit)).allowsHitTesting(found?.search == search)
                    }
                    if results.count > limit {
                        Button("Show older entries") { limit += Self.page }
                            .buttonStyle(.compact(.secondary))
                            .padding(.vertical, 22)
                            .frame(maxWidth: .infinity)
                    }
                }
            }
        }
        .scrollDismissesKeyboard(.immediately)
        .task(id: search) {
            // Typing waits for a short pause. A newer change cancels this task, and with it the search below.
            if let found, found.search.filter.text != filter.text { try? await Task.sleep(for: .milliseconds(150)) }
            // The filter can change again before the view, and with it this task, hears about it.
            guard let search, let results = await search.run(), search == self.search else { return }
            let isAnswer = found.map { $0.search.filter != search.filter } ?? false
            found = (search, results)
            if isAnswer { AccessibilityNotification.Announcement(countText(results.count)).post() }
        }
        .onChange(of: filter) { limit = Self.page }
    }

    private func countText(_ count: Int) -> String { count == 1 ? "1 entry" : count.formatted() + " entries" }

    private var search: JournalSearch? {
        session.state.map {
            // Only the upcoming filter moves with the clock.
            JournalSearch(state: $0, filter: filter, calendar: calendar, minute: filter.activity == .upcoming ? app.minute / 60_000 : 0)
        }
    }

    private func summary(_ count: Int) -> some View {
        AdaptiveRow {
            Text(countText(count)).type(.figtree(14.4)).foregroundStyle(Palette.muted)
        } trailing: {
            if filter != JournalFilter() {
                Button {
                    dismissKeyboard()
                    filter = JournalFilter()
                } label: {
                    IconLabel("Clear filters", icon: .x, size: 15)
                }
                .buttonStyle(.text)
            }
        }
        .frame(minHeight: 44)
    }

    /// Older entries come in pages, so this isn't a lazy stack: on iOS 26 one of those can lay out forever when its rows
    /// differ in height and change, which freezes the app.
    private func list(_ results: ArraySlice<JournalResult>) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            Hairline()
            ForEach(results) { result in
                if result.startsDay { DayHeading(day: result.entry.start) }
                EntryRow(entry: result.entry)
                Hairline()
            }
        }
    }
}

private struct DayHeading: View {
    @Environment(AppModel.self) private var app
    @Environment(\.calendar) private var calendar
    let day: Milliseconds

    var body: some View {
        Text(name)
            .type(.subheading)
            .foregroundStyle(Palette.accent)
            .accessibilityAddTraits(.isHeader)
            .padding(.top, 18)
            .padding(.bottom, 8)
    }

    private var name: String {
        switch localDay(day, calendar) {
        case localDay(app.minute, calendar): "Today"
        case localDay(app.minute, calendar, offset: -1): "Yesterday"
        default: Format.fullDate(day, calendar)
        }
    }
}

struct JournalFilter: Equatable {
    enum Activity: Hashable { case all, upcoming, kind(Kind) }

    var text = ""
    var activity = Activity.all
    var day: DateComponents?
    var photosOnly = false
}

private struct JournalResult: Identifiable, Sendable {
    let entry: Entry
    let startsDay: Bool

    var id: String { entry.id }
}

/// Reads the whole journal off the main actor.
private struct JournalSearch: Equatable {
    let state: JournalState
    let filter: JournalFilter
    let calendar: Calendar
    let minute: Int

    /// Nil when a newer search replaced this one.
    @concurrent func run() async -> [JournalResult]? {
        let now = Date.now.ms
        let text = filter.text.trimmingCharacters(in: .whitespaces).lowercased()
        let day = filter.day.flatMap(calendar.date(from:)).map { localDay($0.ms, calendar)..<localDay($0.ms, calendar, offset: 1) }
        var results: [JournalResult] = []
        var shownDay = 0..<0
        for entry in state.entries {
            if Task.isCancelled { return nil }
            guard matches(entry.kind, start: entry.start, now: now), day?.contains(entry.start) ?? true,
                  entry.hasPhoto || !filter.photosOnly, text.isEmpty || words(entry).contains(text) else { continue }
            let startsDay = !shownDay.contains(entry.start)
            if startsDay { shownDay = localDay(entry.start, calendar)..<localDay(entry.start, calendar, offset: 1) }
            results.append(JournalResult(entry: entry, startsDay: startsDay))
        }
        return results
    }

    private func matches(_ kind: Kind, start: Milliseconds, now: Milliseconds) -> Bool {
        switch filter.activity {
        case .all: true
        case .upcoming: start > now
        case .kind(let wanted): kind == wanted
        }
    }

    private func words(_ entry: Entry) -> String {
        let (title, detail) = summary(entry, state.baby.units)
        return [title, detail, entry.note ?? "", state.memberName(entry.author) ?? ""].joined(separator: " ").lowercased()
    }
}
