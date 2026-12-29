import NurseryLogCore
import SwiftUI

struct TodayView: View {
    @Environment(AppModel.self) private var app
    @Environment(Session.self) private var session
    @Environment(\.calendar) private var calendar

    var body: some View {
        if let state = session.state {
            let name = state.baby.name
            let today = Date(ms: app.minute).formatted(.dateTime.weekday(.wide).month(.wide).day())
            Screen(
                name + (name.lowercased().hasSuffix("s") ? "’" : "’s") + " day",
                subtitle: today + " · " + Format.age(state.baby.birthDate, now: app.minute, calendar),
                logsActivity: true
            ) {
                DaySections(state: state, minute: app.minute).equatable()
            }
        }
    }
}

/// Everything below the title. The totals and the estimate read the whole journal, so they change with
/// the journal and the minute. The parts that count seconds follow the clock themselves.
private struct DaySections: View, Equatable {
    @Environment(AppModel.self) private var app
    @Environment(Session.self) private var session
    @Environment(\.calendar) private var calendar
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.isNarrow) private var isNarrow
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    let state: JournalState
    let minute: Milliseconds

    nonisolated static func == (a: Self, b: Self) -> Bool { a.minute == b.minute && a.state == b.state }

    var body: some View {
        // Not the app's clock: it can be older than an entry that just arrived, which would then not count yet.
        let now = Date.now.ms
        let units = state.baby.units
        let planned = state.entries.prefix { $0.start > now + EntryLimits.plannedThresholdMs }
        let past = Array(state.entries.dropFirst(planned.count))
        // A key path here would double the time this body takes with a long journal.
        let running = past.filter { $0.isRunning }

        VStack(alignment: .leading, spacing: 0) {
            VStack(spacing: 0) {
                if state.newborn.enabled {
                    NextFeedRow(mode: state.newborn, feed: latestFeed(state.entries))
                    if session.phase == .live && !app.alertsActive {
                        Button(action: app.openNotifications) {
                            IconLabel("Set up feed alerts on this phone", icon: .bell, size: 17)
                                .multilineTextAlignment(.center)
                                .padding(.horizontal, 13)
                                .frame(maxWidth: .infinity)
                        }
                        .buttonStyle(.text)
                        .accessibilityIdentifier("feed-alerts")
                        Hairline()
                    }
                }
                lastThree(running: running, past: past, units: units)
                SleepHint(estimate: sleepEstimate(past, now: now, calendar), action: showTrends)
            }
            .panel()

            if !running.isEmpty {
                VStack(spacing: Spacing.icon) {
                    ForEach(running) { RunningTimer(entry: $0, units: units).transition(.timer) }
                }
                .padding(.top, 14)
                .transition(.timer)
            }

            Text("Quick log").type(.title).accessibilityAddTraits(.isHeader).padding(.top, 23)
            quickLog.padding(.top, Spacing.controls).padding(.bottom, 18)

            SectionHeading("Recent activity") {
                Button("See all", icon: .chevronRight, iconTrails: true) { app.tab = .journal }.buttonStyle(.text)
            }
            if past.isEmpty { EmptyJournal() } else { rows(past.prefix(6), now) }

            SectionHeading("Today so far").padding(.top, Spacing.section)
            totals(dailyTotals(past, from: now, through: now, now: now, calendar).total, units).padding(.top, 7)
            Button("View trends", icon: .chevronRight, iconTrails: true, action: showTrends).buttonStyle(.text).padding(.top, 7)

            if !planned.isEmpty {
                IconLabel("Coming up", icon: .calendarDays, size: 19)
                    .type(.title)
                    .accessibilityElement(children: .combine)
                    .accessibilityAddTraits(.isHeader)
                    .padding(.top, Spacing.section)
                    .padding(.bottom, 5)
                rows(planned.suffix(2).reversed(), now)
            }
        }
        // Another caregiver's timer moves the quick log, which nobody should have to chase.
        .animation(reduceMotion ? nil : .snappy(duration: 0.24), value: running.map(\.id))
    }

    private func lastThree(running: [Entry], past: [Entry], units: Units) -> some View {
        let stacks = typeSize.stacksPairs(isNarrow: isNarrow)
        let layout = stacks ? AnyLayout(VStackLayout(spacing: 0)) : AnyLayout(HStackLayout(alignment: .top, spacing: 0))
        return layout {
            ForEach([Kind.feed, .diaper, .sleep], id: \.self) { kind in
                if kind != .feed {
                    Palette.line
                        .frame(width: stacks ? nil : 1, height: stacks ? 1 : nil)
                        .accessibilityHidden(true)
                }
                LastCare(kind: kind, entry: running.first { $0.kind == kind } ?? past.first { $0.kind == kind }, units: units)
            }
        }
        .fixedSize(horizontal: false, vertical: true)
    }

    private var quickLog: some View {
        let kinds: [Kind?] = [.feed, .diaper, .sleep, .pump, .milestone, nil]
        let columns = typeSize.isAccessibilitySize ? 2 : 3
        return Grid(horizontalSpacing: 9, verticalSpacing: 9) {
            ForEach(Array(stride(from: 0, to: kinds.count, by: columns)), id: \.self) { first in
                GridRow {
                    ForEach(kinds[first..<first + columns], id: \.self) { kind in
                        if let kind {
                            QuickTile(kind.label, icon: kind.icon, tone: kind.tone) { app.log(kind) }
                                .accessibilityIdentifier("quick-\(kind.rawValue)")
                        } else {
                            QuickTile("More", icon: .plus) { app.openPicker() }.accessibilityIdentifier("quick-more")
                        }
                    }
                }
            }
        }
        .fixedSize(horizontal: false, vertical: true)
    }

    private func rows(_ entries: some Sequence<Entry>, _ now: Milliseconds) -> some View {
        let today = localDay(now, calendar)..<localDay(now, calendar, offset: 1)
        return DividedRows {
            ForEach(Array(entries)) { entry in
                EntryRow(entry: entry, date: today.contains(entry.start) ? nil : Format.shortDate(entry.start, calendar))
            }
        }
        .padding(.top, 7)
    }

    private func totals(_ total: Totals, _ units: Units) -> some View {
        DividedRows {
            StatRow("Feeds", value: "\(total.feeds)")
            StatRow("Bottle milk", value: Format.volume(total.bottleMl, units))
            StatRow("Nursing", value: Format.duration(total.nursingMs))
            StatRow("Diapers", value: "\(total.diapers)")
            StatRow("Sleep", value: Format.duration(total.sleepMs))
            StatRow("Pumped", value: Format.volume(total.pumpedMl, units))
            StatRow("Tummy time", value: Format.duration(total.tummyMs))
        }
    }

    private func showTrends() {
        app.insightsPage = .trends
        app.tab = .trends
    }
}

private struct LastCare: View {
    @Environment(AppModel.self) private var app
    @Environment(\.calendar) private var calendar
    @Environment(\.isNarrow) private var isNarrow
    let kind: Kind
    let entry: Entry?
    let units: Units

    var body: some View {
        let running = entry?.isRunning == true
        let title = (running ? "Active " : "Last ") + kind.rawValue
        Button {
            if let entry { app.edit(entry) } else { app.log(kind) }
        } label: {
            VStack(alignment: .leading, spacing: 5) {
                VStack(alignment: .leading, spacing: 7) {
                    CareIcon(kind, size: 21)
                    Text(title).type(.figtree(isNarrow ? 12.5 : 13.9, 750))
                }
                .foregroundStyle(kind.tone.foreground)
                Group {
                    if let entry, running {
                        ElapsedText(since: entry.start)
                    } else {
                        Text(passed).fixedSize(horizontal: false, vertical: true)
                    }
                }
                .type(.nunito(isNarrow ? 15.2 : 16.4, 840, lineHeight: 1.15, tracking: -0.035))
                Text(detail).type(.figtree(isNarrow ? 12.5 : 13.4, 600)).fixedSize(horizontal: false, vertical: true)
                if let time {
                    Text(time)
                        .type(.figtree(isNarrow ? 12.5 : 12.3, 500))
                        .foregroundStyle(Palette.muted)
                        .frame(maxHeight: .infinity, alignment: .bottom)
                }
            }
            .multilineTextAlignment(.leading)
            .padding(.horizontal, isNarrow ? 8 : 11)
            .padding(.vertical, Spacing.gutter - 2)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
            .contentShape(.rect)
        }
        .buttonStyle(.dimming)
        .accessibilityLabel(title)
        .accessibilityValue([passed, detail, time].compactMap(\.self).joined(separator: ", "))
        .accessibilityIdentifier("last-\(kind.rawValue)")
    }

    private var passed: String {
        guard let entry else { return "Log \(kind.rawValue)" }
        return entry.isRunning ? Format.duration(app.now - entry.start) : Format.since(entry.end ?? entry.start, now: app.now)
    }

    private var detail: String {
        guard let entry else { return "No entries yet" }
        var (title, detail) = summary(entry, units)
        if kind == .feed {
            detail = ([title] + detail.components(separatedBy: " · ").prefix(1)).filter { !$0.isEmpty }.joined(separator: " · ")
                .replacingOccurrences(of: " fl oz", with: "\u{a0}fl\u{a0}oz")
        }
        let start = Format.time(entry.start, calendar)
        return !detail.isEmpty ? detail : entry.isRunning ? "Started " + start : start
    }

    private var time: String? {
        guard let entry, !entry.isRunning else { return nil }
        return (entry.end == nil ? "" : "Ended ") + Format.time(entry.end ?? entry.start, calendar)
    }
}

private struct SleepHint: View {
    @Environment(\.calendar) private var calendar
    @Environment(\.isNarrow) private var isNarrow
    let estimate: SleepEstimate
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 10) {
                if !isNarrow { Glyph(.cloudMoon, size: 24) }
                VStack(alignment: .leading, spacing: 3) {
                    Text(title).type(.figtree(14.7, 720, lineHeight: 1.35))
                    Text(estimate.detail).type(.figtree(13.6, lineHeight: 1.35)).foregroundStyle(Palette.muted)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                Glyph(.chevronRight, size: 17)
            }
            .multilineTextAlignment(.leading)
            .foregroundStyle(Palette.sleep)
            .padding(13)
            .background(Palette.paper.mix(with: Palette.sleepBg, by: 0.65))
            .contentShape(.rect)
        }
        .buttonStyle(.dimming)
        .accessibilityElement(children: .combine)
    }

    private var title: String {
        let window = [estimate.time, estimate.end].compactMap { $0.map { Format.time($0, calendar) } }
        return ([estimate.label] + (window.isEmpty ? [] : [window.joined(separator: " – ")])).joined(separator: " · ")
    }
}

private extension AnyTransition {
    /// Shows only while the quick log is out of the way.
    static var timer: Self {
        .asymmetric(insertion: .opacity.animation(.easeOut(duration: 0.14).delay(0.1)), removal: .opacity.animation(.easeOut(duration: 0.08)))
    }
}

private struct RunningTimer: View {
    @Environment(AppModel.self) private var app
    let entry: Entry
    let units: Units

    var body: some View {
        let name = summary(entry, units).title
        let elapsed = app.now - entry.start
        Button { app.edit(entry) } label: {
            AdaptiveRow {
                HStack(spacing: 6) {
                    Glyph(.timer)
                    Text("\(name) · \(Format.elapsed(elapsed))").type(.figtree(15, 720, lineHeight: 1.25))
                }
            } trailing: {
                HStack(spacing: 6) {
                    Glyph(.square, size: 13)
                    Text("Finish").type(.figtree(15, 700, lineHeight: 1.25))
                }
            }
            .foregroundStyle(Palette.white)
            .padding(Spacing.controls)
            .frame(minHeight: 44)
            .background(Palette.sky, in: .rect(cornerRadius: Radius.button))
            .contentShape(.rect)
        }
        .buttonStyle(.dimming)
        .accessibilityLabel("Finish \(name.lowercased()) timer")
        .accessibilityValue(Format.duration(elapsed))
        .accessibilityIdentifier("timer-\(entry.kind.rawValue)")
    }
}
