// Ported from shared/analytics.ts.
import Foundation

private let minute: Milliseconds = 60_000
private let hour: Milliseconds = 60 * minute

public let medicalKinds: [Kind] = [.visit, .vaccine, .medicine, .temperature]

/// Local midnight of the day containing `time`, moved by whole days.
public func localDay(_ time: Milliseconds, _ calendar: Calendar, offset: Int = 0) -> Milliseconds {
    let date = calendar.date(byAdding: .day, value: offset, to: Date(ms: time))!
    return calendar.startOfDay(for: date).ms
}

private struct Span {
    var start: Milliseconds
    var end: Milliseconds
}

// A sleep logged twice by different caregivers is still one span of time.
private func sleepSpans(_ entries: [Entry], from: Milliseconds, until: Milliseconds, joinGap: Milliseconds = 0) -> [Span] {
    var merged: [Span] = []
    let sleeps = entries.indices.lazy.filter { entries[$0].fields.kind == .sleep }.compactMap { index -> Span? in
        let start = entries[index].fields.start
        let end = min(until, entries[index].fields.isRunning ? until : entries[index].fields.end ?? start)
        return end > max(from, start) ? Span(start: max(from, start), end: end) : nil
    }
    for sleep in sleeps.sorted(by: { $0.start < $1.start }) {
        let (start, end) = (sleep.start, sleep.end)
        if let last = merged.last, start <= last.end + joinGap {
            merged[merged.count - 1].end = max(last.end, end)
        } else {
            merged.append(Span(start: start, end: end))
        }
    }
    return merged
}

public struct Totals: Decodable, Hashable, Sendable {
    public var feeds = 0, bottles = 0, bottleMl = 0.0, nursing = 0, nursingMs = 0, solids = 0
    public var diapers = 0, wet = 0, dirty = 0, dry = 0, pumps = 0, pumpedMl = 0.0, sleepMs = 0, tummyMs = 0

    public init() {}

    static func += (total: inout Totals, day: Totals) {
        total.feeds += day.feeds
        total.bottles += day.bottles
        total.bottleMl += day.bottleMl
        total.nursing += day.nursing
        total.nursingMs += day.nursingMs
        total.solids += day.solids
        total.diapers += day.diapers
        total.wet += day.wet
        total.dirty += day.dirty
        total.dry += day.dry
        total.pumps += day.pumps
        total.pumpedMl += day.pumpedMl
        total.sleepMs += day.sleepMs
        total.tummyMs += day.tummyMs
    }
}

/// One local day. Its totals read directly, such as `day.feeds`.
@dynamicMemberLookup
public struct DayTotals: Identifiable, Hashable, Sendable {
    public var date: Milliseconds
    public var totals = Totals()

    public var id: Milliseconds { date }
    public subscript<T>(dynamicMember path: KeyPath<Totals, T>) -> T { totals[keyPath: path] }
}

/// Counts belong to the start date. Elapsed time belongs to the days it spans.
public func dailyTotals(
    _ entries: [Entry], from: Milliseconds, through: Milliseconds, now: Milliseconds, _ calendar: Calendar
) -> (days: [DayTotals], total: Totals) {
    let first = localDay(from, calendar)
    let until = min(localDay(through, calendar, offset: 1), now + 1)
    guard first < until else { return ([], Totals()) }
    var days: [DayTotals] = []
    var start = first
    while start < until {
        days.append(DayTotals(date: start))
        start = localDay(start, calendar, offset: 1)
    }

    // The day that contains a time from `first` on. Asking the calendar for every entry is far slower.
    func day(_ time: Milliseconds) -> Int {
        var low = 0, high = days.count - 1
        while low < high {
            let middle = (low + high + 1) / 2
            if days[middle].date <= time { low = middle } else { high = middle - 1 }
        }
        return low
    }

    func addDuration(_ key: WritableKeyPath<Totals, Int>, _ start: Milliseconds, _ end: Milliseconds) {
        var cursor = max(first, start)
        let stop = min(until, now, end)
        guard cursor < stop else { return }
        for index in day(cursor)..<days.count {
            guard cursor < stop else { break }
            let boundary = index + 1 < days.count ? min(days[index + 1].date, stop) : stop
            days[index].totals[keyPath: key] += boundary - cursor
            cursor = boundary
        }
    }

    // Reading through the index avoids copying every entry.
    for index in entries.indices where entries[index].fields.start < until {
        let (kind, start) = (entries[index].fields.kind, entries[index].fields.start)
        let nursing = kind == .feed && entries[index].fields.method == .nursing
        if nursing || kind == .tummy {
            addDuration(nursing ? \.nursingMs : \.tummyMs, start, entries[index].fields.isRunning ? now : entries[index].fields.end ?? start)
        }
        guard start >= first else { continue }
        let day = day(start)
        switch kind {
        case .feed:
            days[day].totals.feeds += 1
            if entries[index].fields.method == .nursing { days[day].totals.nursing += 1 }
            if entries[index].fields.method == .solids { days[day].totals.solids += 1 }
            if entries[index].fields.method == .bottle {
                days[day].totals.bottles += 1
                days[day].totals.bottleMl += entries[index].fields.amountMl ?? 0
            }
        case .pump:
            days[day].totals.pumps += 1
            days[day].totals.pumpedMl += entries[index].fields.amountMl ?? 0
        case .diaper:
            days[day].totals.diapers += 1
            if entries[index].fields.diaper == .both || entries[index].fields.diaper == .wet { days[day].totals.wet += 1 }
            if entries[index].fields.diaper == .both || entries[index].fields.diaper == .dirty { days[day].totals.dirty += 1 }
            if entries[index].fields.diaper == .dry { days[day].totals.dry += 1 }
        default: break
        }
    }
    for span in sleepSpans(entries, from: first, until: until) { addDuration(\.sleepMs, span.start, span.end) }

    return (days, days.reduce(into: Totals()) { $0 += $1.totals })
}

private func middle(_ values: [Double]) -> Double {
    let sorted = values.sorted()
    let mid = sorted.count / 2
    return sorted.count % 2 == 1 ? sorted[mid] : (sorted[mid] + sorted[mid - 1]) / 2
}

private func clockMinutes(_ time: Milliseconds, _ calendar: Calendar) -> Int {
    let parts = calendar.dateComponents([.hour, .minute], from: Date(ms: time))
    return parts.hour! * 60 + parts.minute!
}

public struct SleepEstimate: Hashable, Sendable {
    public var label: String
    public var detail: String
    /// The expected window, when there is enough history for one.
    public var time: Milliseconds?
    public var end: Milliseconds?
}

public func sleepEstimate(_ entries: [Entry], now: Milliseconds, _ calendar: Calendar) -> SleepEstimate {
    if entries.contains(where: { $0.kind == .sleep && $0.start <= now && $0.isRunning }) {
        return SleepEstimate(label: "Sleeping now", detail: "End the sleep timer to update the next estimate.")
    }
    let spans = sleepSpans(entries, from: localDay(now, calendar, offset: -14), until: now, joinGap: 10 * minute)
    let learning = SleepEstimate(label: "Sleep estimate", detail: "Log a few more sleeps to learn your baby’s rhythm.")
    guard let last = spans.last else { return learning }
    let stale = SleepEstimate(label: "Sleep estimate", detail: "Log the latest sleep to refresh the estimate.")
    if now - last.end > 6 * hour { return stale }

    let lastClock = clockMinutes(last.end, calendar)
    var allGaps: [Double] = []
    var similarGaps: [Double] = []
    var nights: [(day: Milliseconds, clock: Double)] = []
    for (index, span) in spans.enumerated() {
        if index > 0 {
            let prior = spans[index - 1]
            let gap = span.start - prior.end
            // Skip long gaps that can represent missed entries.
            if gap <= 6 * hour {
                allGaps.append(Double(gap))
                let distance = abs(clockMinutes(prior.end, calendar) - lastClock)
                if min(distance, 1440 - distance) <= 180 { similarGaps.append(Double(gap)) }
            }
        }

        // The first longer evening sleep anchors each night, including after midnight.
        var clock = clockMinutes(span.start, calendar)
        if clock < 120 { clock += 1440 }
        if clock >= 18 * 60 && span.end - span.start >= 90 * minute {
            let night = localDay(span.start, calendar, offset: clock >= 1440 ? -1 : 0)
            if nights.last?.day != night { nights.append((night, Double(clock))) }
        }
    }

    let lastEnd = Double(last.end)
    let gaps = (similarGaps.count >= 3 ? similarGaps : allGaps).suffix(12)
    let expected = gaps.count >= 3 ? lastEnd + middle(Array(gaps)) : nil
    if nights.count >= 3 {
        let starts = nights.suffix(7).map(\.clock)
        let median = middle(starts)
        let spread = middle(starts.map { abs($0 - median) })
        let evening = localDay(last.end, calendar, offset: lastClock < 120 ? -1 : 0)
        let center = Double(wallClock(evening, minutes: Int(median), calendar))
        let radius = max(15, spread) * Double(minute)
        if spread <= 60 && center > lastEnd && center <= lastEnd + Double(3 * hour)
            && expected.map({ center <= $0 + Double(hour) }) ?? true && center + radius >= Double(now) {
            return SleepEstimate(
                label: "Bedtime", detail: "Based on longer evening sleeps over \(starts.count) nights.",
                time: Int(max(lastEnd, center - radius)), end: Int(center + radius))
        }
    }
    guard let expected else { return learning }
    let radius = max(Double(10 * minute), middle(gaps.map { abs(lastEnd + $0 - expected) }))
    if expected + radius < Double(now) { return stale }
    let clock = clockMinutes(Int(expected), calendar)
    return SleepEstimate(
        label: clock >= 5 * 60 && clock < 18 * 60 ? "Next nap" : "Next sleep",
        detail: "Based on \(gaps.count) recent stretches of awake time.",
        time: Int(max(lastEnd, expected - radius)), end: Int(expected + radius))
}

/// The moment a wall clock shows this many minutes past midnight, also on days when clocks change.
private func wallClock(_ day: Milliseconds, minutes: Int, _ calendar: Calendar) -> Milliseconds {
    var parts = calendar.dateComponents([.era, .year, .month, .day], from: Date(ms: day))
    parts.day! += minutes / 1440
    parts.hour = minutes % 1440 / 60
    parts.minute = minutes % 60
    return calendar.date(from: parts)!.ms
}

/// Evenly spaced chart ticks. TypeScript calls this `Axis`, which would hide SwiftUI's `Axis`.
public struct ChartAxis: Hashable, Sendable {
    public let ticks: [Double]
    private let tick: Double
    private let low: Double
    private let high: Double

    fileprivate init(tick: Double, low: Double, high: Double) {
        self.tick = tick
        self.low = low
        self.high = high
        ticks = (0...Int(high - low)).map { (low + Double($0)) * tick }
    }

    /// The height of a value between the first and last tick, from 0 to 100.
    public func percent(_ value: Double) -> Double {
        100 * (value / tick - low) / (high - low)
    }
}

public func computeAxis(_ values: [Double], zero: Bool = false, integer: Bool = false) -> ChartAxis {
    let smallest = zero ? 0 : values.min() ?? 0
    let largest = values.max() ?? 0
    let pad = zero ? 0 : max((largest - smallest) * 0.05, largest * 0.005)
    let step = max(integer ? 1 : 0.001, (largest - smallest + 2 * pad) / 4)
    let scale = pow(10, log10(step).rounded(.down))
    let tick = ([1, 2, 5, 10].first { $0 * scale >= step } ?? 10) * scale
    let low = max(0, ((smallest - pad) / tick).rounded(.down))
    let high = max(low + 1, ((largest + pad) / tick).rounded(.up))
    return ChartAxis(tick: tick, low: low, high: high)
}

public struct ReportBounds: Hashable, Sendable {
    /// The birth date, or an earlier entry.
    public var first: Milliseconds
    /// The date limits and the default start date, as YYYY-MM-DD.
    public var earliest: String
    public var today: String
    public var defaultFrom: String
}

public func reportBounds(_ entries: [Entry], birthDate: String, now: Milliseconds, _ calendar: Calendar) -> ReportBounds {
    let first = entries.reduce(Format.startOfDate(birthDate, calendar) ?? now) { min($0, $1.start) }
    return ReportBounds(
        first: first,
        earliest: Format.dateKey(min(first, now), calendar),
        today: Format.dateKey(now, calendar),
        defaultFrom: Format.dateKey(max(first, localDay(now, calendar, offset: -6)), calendar))
}

public struct ReportData: Hashable, Sendable {
    /// False when the dates are out of range. The rest is then empty.
    public var valid = false
    public var bounds: ReportBounds
    public var start: Milliseconds = 0
    public var end: Milliseconds = 0
    public var days: [DayTotals] = []
    public var total = Totals()
    public var growth: [Entry] = []
    public var medical: [Entry] = []
    public var notes: [Entry] = []
    /// Whether the totals include a timer that is still running.
    public var active = false
}

/// `from` and `through` are YYYY-MM-DD.
public func buildReport(
    _ entries: [Entry], birthDate: String, from: String, through: String, now: Milliseconds, _ calendar: Calendar
) -> ReportData {
    let bounds = reportBounds(entries, birthDate: birthDate, now: now, calendar)
    var report = ReportData(bounds: bounds)
    guard let start = Format.startOfDate(from, calendar), let end = Format.startOfDate(through, calendar),
          from >= bounds.earliest, through <= bounds.today, start <= end else { return report }
    let until = min(localDay(end, calendar, offset: 1), now + 1)
    let records = entries.filter { $0.start >= start && $0.start < until }.sorted { $0.start < $1.start }
    report.valid = true
    report.start = start
    report.end = end
    (report.days, report.total) = dailyTotals(entries, from: start, through: end, now: now, calendar)
    report.growth = records.filter { $0.kind == .growth }
    report.medical = records.filter { medicalKinds.contains($0.kind) }
    report.notes = records.filter {
        !medicalKinds.contains($0.kind) && $0.kind != .growth && ($0.note?.isEmpty == false || $0.kind == .note || $0.kind == .milestone)
    }
    report.active = through == bounds.today && entries.contains { $0.isRunning && $0.start < until }
    return report
}
