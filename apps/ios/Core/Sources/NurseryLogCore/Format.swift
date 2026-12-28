// Ported from shared/format.ts.
import Foundation

/// Units, durations and dates. A namespace, because names such as `time`, `round` and `duration` collide in views.
public enum Format {
    static let mlPerOz = 29.5735295625
    static let gramsPerOz = 28.349523125
    static let cmPerIn = 2.54

    /// Rounds like JavaScript's `toFixed`, which looks at the exact binary value and sends ties away from zero.
    public static func round(_ n: Double, places: Int = 1) -> Double {
        let scale = pow(10, Double(places))
        let scaled = abs(n) * scale
        let lost = (-scaled).addingProduct(abs(n), scale)
        let whole = scaled.rounded(.down)
        let up = (scaled - whole - 0.5) + lost >= 0
        return copysign((whole + (up ? 1 : 0)) / scale, n)
    }

    /// Prints a number the way JavaScript does, without a trailing `.0` or an exponent.
    public static func number(_ n: Double) -> String {
        if let whole = Int(exactly: n) { return String(whole) }
        let text = "\(n)"
        return text.contains("e") ? Decimal(string: text)?.description ?? text : text
    }

    public static func plural(_ n: Int, _ unit: String) -> String {
        "\(n) \(unit)\(n == 1 ? "" : "s")"
    }

    // MARK: Units

    public static func volumeUnit(_ units: Units) -> String { units == .us ? "fl oz" : "ml" }
    public static func weightUnit(_ units: Units) -> String { units == .us ? "lb" : "kg" }
    public static func lengthUnit(_ units: Units) -> String { units == .us ? "in" : "cm" }
    public static func temperatureUnit(_ units: Units) -> String { units == .us ? "°F" : "°C" }

    /// Pass nil for `places` to keep full precision for a chart.
    public static func volumeToDisplay(_ ml: Double, _ units: Units, places: Int? = 2) -> Double {
        let value = ml / (units == .us ? mlPerOz : 1)
        return places.map { round(value, places: $0) } ?? value
    }

    public static func volumeFromDisplay(_ value: Double, _ units: Units, previousMl: Double? = nil) -> Double {
        if let previousMl, value == volumeToDisplay(previousMl, units) { return previousMl }
        return round(value * (units == .us ? mlPerOz : 1), places: 3)
    }

    public static func weightToChart(_ g: Double, _ units: Units) -> Double {
        g / (units == .us ? gramsPerOz * 16 : 1000)
    }

    public static func weightToForm(_ g: Double, _ units: Units) -> (lb: Double?, oz: Double?, kg: Double?) {
        if units == .metric { return (nil, nil, g / 1000) }
        let oz = round(g / gramsPerOz, places: 2)
        return ((oz / 16).rounded(.down), round(oz.truncatingRemainder(dividingBy: 16), places: 2), nil)
    }

    public static func weightFromForm(lb: Double?, oz: Double?, kg: Double?, _ units: Units, previousG: Double? = nil) -> Double? {
        if units == .us {
            if lb == nil && oz == nil { return nil }
            let lb = lb ?? 0, oz = oz ?? 0
            // Added up, pounds and ounces can miss the stored weight by a rounding error.
            if let previousG {
                let shown = weightToForm(previousG, units)
                if lb == shown.lb && oz == shown.oz { return previousG }
            }
            return round((lb * 16 + oz) * gramsPerOz, places: 2)
        }
        guard let kg else { return nil }
        if let previousG, kg == previousG / 1000 { return previousG }
        return round(kg * 1000, places: 2)
    }

    /// Pass nil for `places` to keep full precision for a chart.
    public static func lengthToDisplay(_ cm: Double, _ units: Units, places: Int? = 2) -> Double {
        let value = cm / (units == .us ? cmPerIn : 1)
        return places.map { round(value, places: $0) } ?? value
    }

    public static func lengthFromDisplay(_ value: Double, _ units: Units, previousCm: Double? = nil) -> Double {
        if let previousCm, value == lengthToDisplay(previousCm, units) { return previousCm }
        return round(value * (units == .us ? cmPerIn : 1), places: 3)
    }

    public static func temperatureToDisplay(_ c: Double, _ units: Units) -> Double {
        round(units == .us ? c * 1.8 + 32 : c, places: 2)
    }

    public static func temperatureFromDisplay(_ value: Double, _ units: Units, previousC: Double? = nil) -> Double {
        if let previousC, value == temperatureToDisplay(previousC, units) { return previousC }
        return round(units == .us ? (value - 32) / 1.8 : value, places: 3)
    }

    public static func weight(_ g: Double, _ units: Units) -> String {
        if units == .metric { return number(round(g / 1000, places: 3)) + " kg" }
        let oz = round(g / gramsPerOz)
        return number((oz / 16).rounded(.down)) + " lb " + number(round(oz.truncatingRemainder(dividingBy: 16))) + " oz"
    }

    public static func volume(_ ml: Double, _ units: Units) -> String {
        units == .metric ? number(round(ml)) + " ml" : number(round(ml / mlPerOz, places: 2)) + " fl oz"
    }

    public static func length(_ cm: Double, _ units: Units) -> String {
        units == .metric ? number(round(cm, places: 2)) + " cm" : number(round(cm / cmPerIn, places: 2)) + " in"
    }

    public static func temperature(_ c: Double, _ units: Units) -> String {
        units == .metric ? number(round(c)) + " °C" : number(round(c * 1.8 + 32)) + " °F"
    }

    // MARK: Durations

    /// "1h 30m"
    public static func duration(_ ms: Milliseconds) -> String {
        if ms < 60_000 { return ms > 0 ? "<1m" : "0m" }
        let minutes = ms / 60_000
        return [minutes >= 60 ? "\(minutes / 60)h" : "", minutes % 60 > 0 ? "\(minutes % 60)m" : ""]
            .filter { !$0.isEmpty }.joined(separator: " ")
    }

    /// "1 h 30 min"
    public static func spokenDuration(_ minutes: Int) -> String {
        minutes >= 60 ? "\(minutes / 60) h \(minutes % 60) min" : "\(minutes) min"
    }

    /// "1 hr 30 min", or "Off" for 0.
    public static func reminderInterval(_ minutes: Int) -> String {
        if minutes == 0 { return "Off" }
        return [minutes >= 60 ? "\(minutes / 60) hr" : "", minutes % 60 > 0 ? "\(minutes % 60) min" : ""]
            .filter { !$0.isEmpty }.joined(separator: " ")
    }

    /// "01:05:09"
    public static func elapsed(_ ms: Milliseconds) -> String {
        let seconds = max(0, ms / 1000)
        return [seconds / 3600, seconds / 60 % 60, seconds % 60]
            .map { $0 < 10 ? "0\($0)" : "\($0)" }.joined(separator: ":")
    }

    /// "Just now", "35m ago" or "2d ago". From shared/summary.ts.
    public static func since(_ time: Milliseconds, now: Milliseconds) -> String {
        let passed = now - time
        if passed < 60_000 { return "Just now" }
        if passed >= 86_400_000 { return "\(passed / 86_400_000)d ago" }
        return duration(passed) + " ago"
    }

    // MARK: Dates

    public static func time(_ ms: Milliseconds, _ calendar: Calendar, locale: Locale = .current) -> String {
        Date(ms: ms).formatted(style(calendar, locale).hour().minute())
    }

    public static func shortDate(_ ms: Milliseconds, _ calendar: Calendar, locale: Locale = .current) -> String {
        Date(ms: ms).formatted(style(calendar, locale).month(.abbreviated).day())
    }

    public static func fullDate(_ ms: Milliseconds, _ calendar: Calendar, locale: Locale = .current) -> String {
        Date(ms: ms).formatted(style(calendar, locale).month(.abbreviated).day().year())
    }

    private static func style(_ calendar: Calendar, _ locale: Locale) -> Date.FormatStyle {
        Date.FormatStyle(locale: locale, calendar: calendar, timeZone: calendar.timeZone)
    }

    /// The local date as YYYY-MM-DD.
    public static func dateKey(_ ms: Milliseconds, _ calendar: Calendar) -> String {
        let day = calendar.gregorian.dateComponents([.year, .month, .day], from: Date(ms: ms))
        return String(format: "%04d-%02d-%02d", day.year!, day.month!, day.day!)
    }

    /// Local midnight of a YYYY-MM-DD date, or nil when it isn't one.
    public static func startOfDate(_ key: String, _ calendar: Calendar) -> Milliseconds? {
        guard let day = components(key), let date = calendar.gregorian.date(from: day) else { return nil }
        return dateKey(date.ms, calendar) == key ? date.ms : nil
    }

    public static func age(_ birth: String, now: Milliseconds, _ calendar: Calendar) -> String {
        var utc = Calendar(identifier: .gregorian)
        utc.timeZone = .gmt
        guard let born = components(birth), let today = components(dateKey(now, calendar)),
              let days = utc.dateComponents([.day], from: born, to: today).day else { return "" }
        if days < 1 { return "Born today" }
        if days < 14 { return plural(days, "day") + " old" }
        if days < 84 { return plural(days / 7, "week") + " old" }
        let months = (today.year! - born.year!) * 12 + today.month! - born.month! - (today.day! < born.day! ? 1 : 0)
        return plural(months, "month") + " old"
    }

    private static func components(_ key: String) -> DateComponents? {
        let parts = key.split(separator: "-").compactMap { Int($0) }
        return key.count == 10 && parts.count == 3 ? DateComponents(year: parts[0], month: parts[1], day: parts[2]) : nil
    }
}

extension Calendar {
    /// Stored dates are Gregorian, whichever calendar the device shows.
    var gregorian: Calendar {
        if identifier == .gregorian { return self }
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = timeZone
        return calendar
    }
}
