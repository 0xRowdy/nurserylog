import NurseryLogCore
import SwiftUI

/// The chosen dates, as YYYY-MM-DD.
struct ReportPeriod: Equatable {
    var from: String
    var through: String

    func clamped(to bounds: ReportBounds) -> Self {
        func clamp(_ key: String) -> String { min(max(key, bounds.earliest), bounds.today) }
        return Self(from: clamp(from), through: clamp(through))
    }
}

/// Everything the printed page shows.
private struct ReportSnapshot: Equatable, Sendable {
    let report: ReportData
    let baby: Baby
    let includesNotes: Bool
    let now: Milliseconds
    let calendar: Calendar

    @concurrent func html() async -> String? { reportHTML(report, baby: baby, includeNotes: includesNotes, now: now, calendar) }
}

struct ReportView: View {
    @Environment(AppModel.self) private var app
    @Environment(Session.self) private var session
    @Environment(\.calendar) private var calendar
    let entries: [Entry]
    let baby: Baby
    let now: Milliseconds

    var body: some View {
        let bounds = reportBounds(entries, birthDate: baby.birthDate, now: now, calendar)
        let period = (app.insights.period ?? ReportPeriod(from: bounds.defaultFrom, through: bounds.today)).clamped(to: bounds)
        ReportPage(
            report: buildReport(entries, birthDate: baby.birthDate, from: period.from, through: period.through, now: now, calendar),
            baby: baby, now: now,
            period: Binding { period } set: { app.insights.period = $0 },
            // Reads the newest values, which can be a moment ahead of the screen.
            isCurrent: {
                app.insights.period == period && session.state?.entries == entries && session.state?.baby == baby
                    && Calendar.current.timeZone == calendar.timeZone
            }
        )
        .onChange(of: period, initial: true) { if app.insights.period != period { app.insights.period = period } }
    }
}

private struct ReportPage: View {
    @Environment(AppModel.self) private var app
    @Environment(\.calendar) private var calendar
    @State private var printButton = CGRect.zero
    @State private var isPreparing = false
    let report: ReportData
    let baby: Baby
    let now: Milliseconds
    @Binding var period: ReportPeriod
    let isCurrent: () -> Bool

    private var includesNotes: Bool { app.insights.includesNotes }

    var body: some View {
        @Bindable var memory = app.insights
        let snapshot = ReportSnapshot(report: report, baby: baby, includesNotes: includesNotes, now: now, calendar: calendar)
        VStack(alignment: .leading, spacing: 0) {
            Button("Print or save PDF", icon: .printer) { isPreparing = true }
                .buttonStyle(.compact(.primary))
                .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { printButton = $0 }
                .disabled(!report.valid)
                .accessibilityIdentifier("report-print")
                .padding(.bottom, 20)
            ViewThatFits(in: .horizontal) {
                EqualColumns(spacing: 10) { dateFields }
                VStack(spacing: 10) { dateFields }
            }
            ToggleRow("Include other notes and milestones", isOn: $memory.includesNotes).padding(.top, 14).padding(.bottom, 20)
            if report.valid {
                ReportDocument(report: report, baby: baby, now: now, includesNotes: includesNotes)
            } else {
                let message = "Choose dates from \(Format.fullDate(report.bounds.first, calendar)) to today, with the start date first."
                Text(message).onAppear { AccessibilityNotification.Announcement(message).post() }
            }
        }
        // A long report takes a while, so its page is built off the main actor. When the journal, the time or
        // the time zone changes meanwhile, this starts over, so the page always matches the screen.
        .task(id: isPreparing ? snapshot : nil) {
            guard isPreparing else { return }
            let html = await snapshot.html()
            guard !Task.isCancelled, isCurrent(), includesNotes == snapshot.includesNotes else { return }
            isPreparing = false
            if let html { ReportPrinter.present(html, from: printButton) }
        }
        .onChange(of: period) { isPreparing = false }
        .onChange(of: includesNotes) { isPreparing = false }
        .onDisappear { isPreparing = false }
    }

    @ViewBuilder private var dateFields: some View {
        dateField("From", $period.from)
        dateField("Through", $period.through)
    }

    private func dateField(_ title: String, _ key: Binding<String>) -> some View {
        LabelledField(title) {
            FittingDatePicker(
                title: title, date: Binding { date(key.wrappedValue) } set: { key.wrappedValue = Format.dateKey($0.ms, calendar) },
                range: date(report.bounds.earliest)...date(report.bounds.today), components: .date)
        }
    }

    private func date(_ key: String) -> Date { Date(ms: Format.startOfDate(key, calendar) ?? now) }
}

private struct ReportDocument: View {
    @Environment(Session.self) private var session
    @Environment(\.calendar) private var calendar
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.isNarrow) private var isNarrow
    @ScaledMetric private var labelWidth = 107
    let report: ReportData
    let baby: Baby
    let now: Milliseconds
    let includesNotes: Bool

    var body: some View {
        VStack(alignment: .leading, spacing: 26) {
            VStack(alignment: .leading, spacing: 3) {
                Text(baby.name).type(.figtree(21.6, 720))
                Text("Born " + (Format.startOfDate(baby.birthDate, calendar).map { Format.fullDate($0, calendar) } ?? baby.birthDate))
                Text(Format.fullDate(report.start, calendar) + " – " + Format.fullDate(report.end, calendar)).type(.figtree(16, 700))
                note("Family log prepared \(Format.fullDate(now, calendar)) at \(Format.time(now, calendar)) (\(calendar.timeZone.identifier))."
                    + (report.active ? " Running timers are included through this time." : ""))
            }
            section("Care totals") { totals }
            section("Daily log") {
                DailyTable(days: report.days, units: baby.units).equatable()
                note("A dash means no value was logged. A mixed diaper counts once and appears under both wet and dirty. Sessions count on their start date. Durations split at midnight.")
            }
            records("Growth", report.growth)
            records("Visits, vaccines and health", report.medical)
            if includesNotes { records("Other notes and milestones", report.notes) }
        }
        .panel(padding: Spacing.stack)
    }

    private func section(_ title: String, @ViewBuilder content: () -> some View) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            Text(title).type(.insightHeading).accessibilityAddTraits(.isHeader).padding(.bottom, 10)
            content()
        }
    }

    private func note(_ text: String) -> some View {
        Text(text).type(.insightNote).foregroundStyle(Palette.muted).padding(.top, 7)
    }

    private var totals: some View {
        let total = report.total
        let counts = totalsText(total, baby.units)
        let rows = [
            ("Feeds", "\(total.feeds) total · \(counts.feeds)"),
            ("Nursing time", total.nursingMs > 0 ? Format.duration(total.nursingMs) : "—"),
            ("Bottle intake", counts.bottles),
            ("Pumping", counts.pumpedMl + (total.pumpedMl > 0 ? " · " + counts.milk : "")),
            ("Diapers", "\(total.diapers) total · \(counts.diapers)"),
            ("Sleep", total.sleepMs > 0 ? counts.sleepMs : "—"),
            ("Tummy time", total.tummyMs > 0 ? counts.tummyMs : "—"),
        ]
        return VStack(alignment: .leading, spacing: 0) {
            ForEach(rows, id: \.0) { label, value in
                ReflowRow(alignment: .firstTextBaseline) {
                    Text(label)
                        .type(.figtree(16, 700, lineHeight: 1.4))
                        .frame(maxWidth: typeSize.stacksRows(isNarrow: isNarrow) ? .infinity : labelWidth, alignment: .leading)
                    Text(value).type(.figtree(16, lineHeight: 1.4)).frame(maxWidth: .infinity, alignment: .leading)
                }
                .accessibilityElement()
                .accessibilityLabel("\(label), \(spokenTotal(value))")
                .padding(.vertical, 10)
                Hairline()
            }
        }
    }

    private func records(_ title: String, _ entries: [Entry]) -> some View {
        section(title) {
            if entries.isEmpty { note("None recorded in this period.") }
            PagedRows(data: entries, id: \.id) { entry in
                let date = Format.fullDate(entry.start, calendar) + " · " + Format.time(entry.start, calendar)
                let text = recordText(entry)
                let note = entry.note ?? ""
                VStack(alignment: .leading, spacing: Spacing.inset) {
                    Text(date).foregroundStyle(Palette.muted)
                    Text(text).type(.figtree(16, 720, lineHeight: 1.4))
                    if !note.isEmpty { Text(note) }
                }
                .type(.figtree(16, lineHeight: 1.4))
                .accessibilityElement()
                .accessibilityLabel([date, text, note, session.authors(of: entry)].filter { !$0.isEmpty }.joined(separator: ", "))
                .padding(.vertical, 10)
            }
        }
    }

    private func recordText(_ entry: Entry) -> String {
        if entry.kind == .growth { return growthText(entry, baby.units) }
        let (title, detail) = summary(entry, baby.units)
        return detail.isEmpty ? title : title + " · " + detail
    }
}
