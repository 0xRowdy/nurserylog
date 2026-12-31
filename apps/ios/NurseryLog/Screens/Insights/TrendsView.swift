import NurseryLogCore
import SwiftUI

struct TrendsView: View {
    @Environment(AppModel.self) private var app
    @Environment(\.calendar) private var calendar
    let entries: [Entry]
    let units: Units
    let now: Milliseconds

    var body: some View {
        @Bindable var memory = app.insights
        let (days, total) = dailyTotals(entries, from: localDay(now, calendar, offset: 1 - memory.range), through: now, now: now, calendar)
        let rangeMenu = SelectRow(
            "Date range", options: [7, 14, 30].map { ($0, "Last \($0) days") }, selection: $memory.range, showsTitle: false, fitsOptions: true
        ).accessibilityIdentifier("trends-range")
        VStack(alignment: .trailing, spacing: 0) {
            ViewThatFits(in: .horizontal) {
                rangeMenu.fixedSize()
                rangeMenu
            }
            .padding(.bottom, 20)
            TrendsPanel(range: memory.range, days: days, total: total, units: units)
            SleepEstimateSection(entries: entries, now: now).padding(.top, 32)
        }
    }
}

private struct TrendsPanel: View {
    @Environment(AppModel.self) private var app
    @Environment(\.calendar) private var calendar
    let range: Int
    let days: [DayTotals]
    let total: Totals
    let units: Units

    private var metric: Metric { app.insights.metric }

    var body: some View {
        @Bindable var memory = app.insights
        let index = days.firstIndex { dateKey($0) == memory.day } ?? days.count - 1
        let metricMenu = SelectRow(
            "Care metric", options: Metric.allCases.map { ($0, $0.name) }, selection: $memory.metric, showsTitle: false, fitsOptions: true
        ).accessibilityIdentifier("trends-metric")
        let span = Text(Format.shortDate(days[0].date, calendar) + " – " + Format.shortDate(days[days.count - 1].date, calendar))
            .type(.figtree(12.8, 600))
            .foregroundStyle(Palette.muted)
        VStack(alignment: .leading, spacing: 0) {
            ViewThatFits(in: .horizontal) {
                HStack(spacing: 0) {
                    metricMenu.fixedSize()
                    Spacer(minLength: Spacing.icon)
                    span
                }
                VStack(alignment: .leading, spacing: 10) {
                    metricMenu
                    span
                }
            }
            if metric.value(total) > 0 {
                ReflowRow(spacing: 6) {
                    reading(index).frame(maxWidth: .infinity, alignment: .leading)
                    HStack(spacing: Spacing.inset) {
                        IconButton("Previous day", icon: .chevronLeft) { select(index - 1) }.disabled(index == 0)
                        IconButton("Next day", icon: .chevronRight) { select(index + 1) }.disabled(index == days.count - 1)
                    }
                }
                .padding(.top, Spacing.section)
                let title = metric.name + " per day" + (metric.unit(units).map { " (\($0))" } ?? "")
                Text(title)
                    .type(.caption)
                    .foregroundStyle(Palette.muted)
                    .padding(.top, Spacing.section)
                    .padding(.bottom, Spacing.section)
                DayChart(title: title, metric: metric, days: days, units: units, index: index, select: select)
                Text("\(metric.text(total, units)) logged in \(range) days."
                    + (metric == .diapers ? " A mixed diaper counts once and appears in both wet and dirty totals." : ""))
                    .type(.insightNote)
                    .foregroundStyle(Palette.muted)
                    .padding(.top, 14)
            } else {
                Text("No \(metric.name.lowercased()) logged in this range")
                    .type(.insightHeading)
                    .accessibilityAddTraits(.isHeader)
                    .padding(.top, 28)
                Text(metric.isVolume
                    ? "Add a volume to a session to start this chart."
                    : "Log care or select a longer date range to see a trend.")
                    .foregroundStyle(Palette.muted)
                    .padding(.top, 7)
                    .padding(.bottom, 6)
            }
            Button(metric.action, icon: .plus) { app.log(metric.kind) }
                .buttonStyle(.compact(.secondary))
                .padding(.top, 16)
        }
        .panel(padding: Spacing.stack)
    }

    private func dateKey(_ day: DayTotals) -> String { Format.dateKey(day.date, calendar) }

    private func select(_ index: Int) { app.insights.day = dateKey(days[index]) }

    private func reading(_ index: Int) -> some View {
        let day = days[index]
        let title = index == days.count - 1 ? "Today" : Format.fullDate(day.date, calendar)
        let value = metric.text(day.totals, units)
        let detail = metric.detail(day.totals, units)
        return VStack(alignment: .leading, spacing: 2) {
            Text(title).type(.readingHeading).foregroundStyle(Palette.muted)
            Text(value).type(.reading)
            if let detail { Text(detail).type(.figtree(15.2, lineHeight: 1.5)).foregroundStyle(Palette.muted) }
        }
        .accessibilityElement(children: .combine)
        .onChange(of: dateKey(day)) {
            AccessibilityNotification.Announcement([title, value, detail].compactMap(\.self).joined(separator: ", ")).post()
        }
    }
}

enum Metric: CaseIterable {
    case feeds, bottleVolume, diapers, sleep, pumpedMilk, tummyTime

    var name: String {
        switch self {
        case .feeds: "Feeds"
        case .bottleVolume: "Bottle volume"
        case .diapers: "Diapers"
        case .sleep: "Sleep"
        case .pumpedMilk: "Pumped milk"
        case .tummyTime: "Tummy time"
        }
    }

    var kind: Kind {
        switch self {
        case .feeds, .bottleVolume: .feed
        case .diapers: .diaper
        case .sleep: .sleep
        case .pumpedMilk: .pump
        case .tummyTime: .tummy
        }
    }

    var action: String { self == .pumpedMilk ? "Log pumping" : "Log " + kind.label.lowercased() }

    var color: Color { kind.tone.foreground }

    var isVolume: Bool { self == .bottleVolume || self == .pumpedMilk }

    func unit(_ units: Units) -> String? {
        switch self {
        case .feeds, .diapers: nil
        case .bottleVolume, .pumpedMilk: Format.volumeUnit(units)
        case .sleep: "hours"
        case .tummyTime: "minutes"
        }
    }

    func value(_ totals: Totals) -> Double {
        switch self {
        case .feeds: Double(totals.feeds)
        case .bottleVolume: totals.bottleMl
        case .diapers: Double(totals.diapers)
        case .sleep: Double(totals.sleepMs)
        case .pumpedMilk: totals.pumpedMl
        case .tummyTime: Double(totals.tummyMs)
        }
    }

    /// The value in the unit of the chart's axis.
    func charted(_ totals: Totals, _ units: Units) -> Double {
        switch self {
        case .feeds, .diapers: value(totals)
        case .bottleVolume, .pumpedMilk: Format.volumeToDisplay(value(totals), units, places: nil)
        case .sleep: value(totals) / 3_600_000
        case .tummyTime: value(totals) / 60_000
        }
    }

    func text(_ totals: Totals, _ units: Units) -> String {
        switch self {
        case .feeds: Format.plural(totals.feeds, "feed")
        case .diapers: Format.plural(totals.diapers, "diaper")
        case .bottleVolume, .pumpedMilk: Format.volume(value(totals), units)
        case .sleep: Format.duration(totals.sleepMs)
        case .tummyTime: Format.duration(totals.tummyMs)
        }
    }

    func detail(_ totals: Totals, _ units: Units) -> String? {
        let counts = totalsText(totals, units)
        return switch self {
        case .feeds: counts.feeds
        case .bottleVolume: counts.bottleMl
        case .diapers: counts.diapers
        case .pumpedMilk: counts.pumpedMl
        case .sleep, .tummyTime: nil
        }
    }
}

private struct DayChart: View {
    @Environment(\.calendar) private var calendar
    let title: String
    let metric: Metric
    let days: [DayTotals]
    let units: Units
    let index: Int
    let select: (Int) -> Void

    var body: some View {
        let values = days.map { metric.charted($0.totals, units) }
        let axis = computeAxis(values, zero: true, integer: metric.unit(units) == nil)
        ChartFrame(title: title, axis: axis) {
            GeometryReader { plot in
                HStack(spacing: 0) {
                    ForEach(days.indices, id: \.self) { bar($0, height: axis.percent(values[$0]) / 100) }
                }
                .gesture(SidewaysPan { x in
                    select(min(max(Int(x / plot.size.width * Double(days.count)), 0), days.count - 1))
                })
            }
        } labels: {
            Group {
                if days.count == 7 {
                    ViewThatFits(in: .horizontal) {
                        EqualColumns { ForEach(days.indices, id: \.self) { label(weekday($0, .abbreviated), $0).padding(.horizontal, 2) } }
                        EqualColumns { ForEach(days.indices, id: \.self) { label(weekday($0, .narrow), $0) } }
                    }
                } else {
                    EqualColumns { ForEach(days.indices, id: \.self) { label(date($0), $0) } }
                }
            }
            .accessibilityHidden(true)
        }
    }

    /// As wide as in bold, so that selecting a day never changes what fits.
    private func label(_ text: String, _ day: Int) -> some View {
        ZStack {
            Text(text).type(.figtree(11.7, 800), maxScale: maxChartTextScale).hidden()
            Text(text)
                .type(.figtree(11.7, day == index ? 800 : 400), maxScale: maxChartTextScale)
                .foregroundStyle(day == index ? metric.color : Palette.muted)
        }
        .fixedSize()
    }

    private func weekday(_ day: Int, _ width: Date.FormatStyle.Symbol.Weekday) -> String {
        Date(ms: days[day].date).formatted(Date.FormatStyle(calendar: calendar, timeZone: calendar.timeZone).weekday(width))
    }

    private func date(_ day: Int) -> String {
        day % (days.count == 14 ? 2 : 5) == 0 ? "\(calendar.component(.day, from: Date(ms: days[day].date)))" : ""
    }

    private func bar(_ day: Int, height: Double) -> some View {
        let isSelected = day == index
        return Button { select(day) } label: {
            Bar(height: height)
                .fill(isSelected ? metric.color : Palette.paper.mix(with: metric.color, by: 0.66, in: .device))
                .background(isSelected ? metric.color.opacity(0.06) : .clear, in: .rect(cornerRadius: 5))
                .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(Format.fullDate(days[day].date, calendar))
        .accessibilityValue(metric.text(days[day].totals, units))
        .accessibilityAddTraits(isSelected ? .isSelected : [])
    }
}

private struct Bar: Shape {
    /// From 0 to 1.
    let height: Double

    func path(in rect: CGRect) -> Path {
        let width = min(rect.width * 0.64, 60)
        let bar = CGRect(x: rect.midX - width / 2, y: rect.maxY - rect.height * height, width: width, height: rect.height * height)
        return UnevenRoundedRectangle(topLeadingRadius: 6, topTrailingRadius: 6).path(in: bar)
    }
}

/// Reports where a sideways drag is. Vertical drags still scroll the page.
private struct SidewaysPan: UIGestureRecognizerRepresentable {
    let onMove: (CGFloat) -> Void

    func makeCoordinator(converter: CoordinateSpaceConverter) -> Coordinator { Coordinator() }

    func makeUIGestureRecognizer(context: Context) -> UIPanGestureRecognizer {
        let recognizer = UIPanGestureRecognizer()
        recognizer.delegate = context.coordinator
        return recognizer
    }

    func handleUIGestureRecognizerAction(_ recognizer: UIPanGestureRecognizer, context: Context) {
        if recognizer.state == .began || recognizer.state == .changed { onMove(context.converter.localLocation.x) }
    }

    final class Coordinator: NSObject, UIGestureRecognizerDelegate {
        func gestureRecognizerShouldBegin(_ recognizer: UIGestureRecognizer) -> Bool {
            guard let velocity = (recognizer as? UIPanGestureRecognizer)?.velocity(in: recognizer.view) else { return true }
            return abs(velocity.x) > abs(velocity.y)
        }
    }
}

private struct SleepEstimateSection: View {
    @Environment(\.calendar) private var calendar
    let entries: [Entry]
    let now: Milliseconds

    var body: some View {
        let estimate = sleepEstimate(entries, now: now, calendar)
        ReflowRow(alignment: .top, spacing: Spacing.controls) {
            Glyph(.moonStar, size: 26).foregroundStyle(Palette.sleep)
            VStack(alignment: .leading, spacing: 5) {
                Text(estimate.label).type(.insightHeading).accessibilityAddTraits(.isHeader)
                if let time = estimate.time, let end = estimate.end {
                    Text(Format.time(time, calendar) + " – " + Format.time(end, calendar))
                        .type(.figtree(17.6, 720))
                        .foregroundStyle(Palette.sleep)
                }
                Text(estimate.detail).type(.figtree(16, lineHeight: 1.5)).foregroundStyle(Palette.muted)
                DisclosureGroup {
                    VStack(alignment: .leading, spacing: 5) {
                        Text("The estimate uses typical awake times from the past two weeks. It needs three recorded gaps between sleeps and favors similar times of day. Breaks of ten minutes or less stay part of one sleep.")
                        Text("Bedtime uses the first sleep lasting at least 90 minutes between 6 pm and 2 am on three or more nights. These windows describe past patterns. Follow your baby’s cues and your clinician’s advice.")
                    }
                    .type(.figtree(16, lineHeight: 1.5))
                    .foregroundStyle(Palette.muted)
                    .frame(maxWidth: .infinity, alignment: .leading)
                } label: {
                    Text("How estimates work")
                        .type(.figtree(16, 700))
                        .foregroundStyle(Palette.accent)
                        .multilineTextAlignment(.leading)
                        .frame(minHeight: 44)
                }
                .disclosureGroupStyle(.folding)
            }
        }
    }
}
