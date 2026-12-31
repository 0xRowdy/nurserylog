// Ported from shared/summary.ts and the text helpers in src/Insights.tsx.
import Foundation

extension Kind {
    public var label: String {
        switch self {
        case .visit: "Doctor visit"
        case .tummy: "Tummy time"
        default: capitalize(rawValue)
        }
    }
}

func capitalize(_ text: String) -> String {
    text.prefix(1).uppercased() + text.dropFirst()
}

private func join(_ items: String?...) -> String {
    items.compactMap { $0?.isEmpty == false ? $0 : nil }.joined(separator: " · ")
}

public func summary(_ entry: Entry, _ units: Units) -> (title: String, detail: String) {
    let span = entry.end.map { Format.duration($0 - entry.start) }
    let side = entry.side.map { $0 == .both ? "Both sides" : capitalize($0.rawValue) }
    let amount = entry.amountMl.map { Format.volume($0, units) }
    switch entry.kind {
    case .feed:
        if entry.method == .nursing { return ("Nursing", join(side, span)) }
        if entry.method == .solids { return ("Solids", join(entry.food, span)) }
        let milk = entry.milk.map { $0 == .breast ? "Breast milk" : capitalize($0.rawValue) }
        return (entry.method.map { capitalize($0.rawValue) } ?? "Bottle", join(amount, milk, span))
    case .diaper:
        return ("Diaper", join(entry.diaper.map { $0 == .both ? "Wet & dirty" : capitalize($0.rawValue) }, entry.color))
    case .pump:
        return ("Pumping", join(amount, span, side))
    case .growth:
        return ("Growth", join(
            entry.weightG.map { Format.weight($0, units) }, entry.lengthCm.map { Format.length($0, units) },
            entry.headCm.map { "Head " + Format.length($0, units) }))
    case .temperature:
        return ("Temperature", entry.tempC.map { Format.temperature($0, units) } ?? "")
    case .sleep, .tummy:
        return (entry.kind.label, span ?? "")
    case .medicine, .vaccine:
        return (entry.kind.label, join(entry.title, entry.dose))
    case .milestone, .visit, .note:
        return (entry.kind.label, entry.title ?? "")
    }
}

public enum Measure: String, CaseIterable, Sendable {
    case weightG, lengthCm, headCm

    public var label: String {
        switch self {
        case .weightG: "Weight"
        case .lengthCm: "Length"
        case .headCm: "Head circumference"
        }
    }

    public func value(in entry: Entry) -> Double? {
        switch self {
        case .weightG: entry.weightG
        case .lengthCm: entry.lengthCm
        case .headCm: entry.headCm
        }
    }

    public func text(_ value: Double, _ units: Units) -> String {
        self == .weightG ? Format.weight(value, units) : Format.length(value, units)
    }
}

/// "Weight 9 lb 14.4 oz · Length 21.65 in"
public func growthText(_ entry: Entry, _ units: Units) -> String {
    Measure.allCases.compactMap { measure in
        measure.value(in: entry).map { "\(measure.label) \(measure.text($0, units))" }
    }.joined(separator: " · ")
}

/// The captions under each total in Trends and in the report.
public struct TotalsText: Hashable, Sendable {
    public var feeds, bottleMl, diapers, sleepMs, pumpedMl, tummyMs: String
    /// Volumes, or a dash when nothing was logged.
    public var bottles, milk: String
}

public func totalsText(_ day: Totals, _ units: Units) -> TotalsText {
    TotalsText(
        feeds: "\(day.nursing) nursing · \(Format.plural(day.bottles, "bottle")) · \(day.solids) solids",
        bottleMl: Format.plural(day.bottles, "bottle"),
        diapers: "\(day.wet) wet · \(day.dirty) dirty · \(day.dry) dry",
        sleepMs: Format.duration(day.sleepMs),
        pumpedMl: Format.plural(day.pumps, "session"),
        tummyMs: Format.duration(day.tummyMs),
        bottles: day.bottleMl > 0 ? Format.volume(day.bottleMl, units) : "—",
        milk: day.pumpedMl > 0 ? Format.volume(day.pumpedMl, units) : "—")
}
