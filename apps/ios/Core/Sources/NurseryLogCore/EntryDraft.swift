// Ported from the form state and submit() in src/EntryForm.tsx.
import Foundation

/// Everything the entry form holds. Keep one draft while the form is open: an unchanged draft resends the same entry.
/// A write replaces the stored entry, so every field the caregiver didn't change goes back exactly as it was.
public struct EntryDraft: Sendable {
    public enum Mode: String, CaseIterable, Sendable { case timer, manual, amount }

    public let id: String
    public let kind: Kind
    /// The entry as it was when the form opened. Pass it to `Session.saveEntry` unchanged.
    public let previous: Entry?
    public let units: Units

    // Nil when the entry doesn't say. Show "Not recorded" or nothing selected, also for a value outside `allCases`.
    public var method: FeedMethod? {
        didSet { if method != oldValue { methodChanged(from: oldValue) } }
    }
    public var side: Side?
    public var milk: Milk?
    public var diaper: Diaper?
    /// One of `availableModes`, when there are any.
    public var mode: Mode
    /// Only shown when `manual`.
    public var end: Date
    /// Only shown when `showsOptionalEnd`.
    public var optionalEnd: Date?
    /// The newborn mode switch.
    public var newborn: Bool {
        didSet { if newborn != oldValue { newbornMoved = newborn != familyNewborn } }
    }
    /// Where the next feed counts from while `newborn` is on.
    public var countFrom: FeedTiming.Anchor
    /// Whole minutes until the next feed, as text for the custom field.
    public var intervalMinutes: String

    // Numbers stay text while they are typed. A comma works as the decimal separator.
    public var amount = "", pounds = "", ounces = "", kilograms = "", length = "", head = "", temperature = ""
    public var food, color, title, dose, note: String
    public var photo = PhotoChange.keep

    private let started: Milliseconds
    // What was picked. A new timer starts now, so its start is kept apart from that of care that is over.
    private var timerStart: Date?
    private var pastStart: Date?
    /// The schedule this feed has without a choice here: its own, or else the family's.
    private var givenTiming: FeedTiming
    private var familyNewborn: Bool
    /// Whether the switch was moved here, and not back. Only then does saving change newborn mode for the family.
    public private(set) var newbornMoved = false

    public init(kind: Kind, entry: Entry? = nil, state: JournalState, now: Milliseconds) {
        self.kind = kind
        previous = entry
        id = entry?.id ?? UUID().uuidString.lowercased()
        units = state.baby.units
        started = entry?.start ?? now
        if let entry {
            (method, side, milk, diaper) = (entry.method, entry.side, entry.milk, entry.diaper)
            mode = entry.isRunning ? .timer : entry.end != nil ? .manual : .amount
        } else {
            (method, side, milk, diaper) = (.nursing, kind == .pump ? .both : .left, .breast, .wet)
            mode = .timer
        }
        end = Date(ms: entry?.end ?? now)
        optionalEnd = entry?.end.map(Date.init(ms:))
        newborn = state.newborn.enabled
        familyNewborn = newborn
        givenTiming = entry?.nextFeed ?? feedTiming(state.newborn)
        countFrom = givenTiming.from
        intervalMinutes = String(givenTiming.minutes)
        food = entry?.food ?? ""
        color = entry?.color ?? ""
        title = entry?.title ?? ""
        dose = entry?.dose ?? ""
        note = entry?.note ?? ""
        let units = units
        func text(_ value: Double?, _ display: (Double) -> Double) -> String { value.map { Format.number(display($0)) } ?? "" }
        amount = text(entry?.amountMl) { Format.volumeToDisplay($0, units) }
        length = text(entry?.lengthCm) { Format.lengthToDisplay($0, units) }
        head = text(entry?.headCm) { Format.lengthToDisplay($0, units) }
        temperature = text(entry?.tempC) { Format.temperatureToDisplay($0, units) }
        if let weight = entry?.weightG.map({ Format.weightToForm($0, units) }) {
            pounds = weight.lb.map(Format.number) ?? ""
            ounces = weight.oz.map(Format.number) ?? ""
            kilograms = weight.kg.map(Format.number) ?? ""
        }
    }

    /// Takes over newborn mode after another caregiver changed it. What was chosen here, or is stored with the feed, stays.
    public mutating func follow(_ mode: NewbornMode) {
        familyNewborn = mode.enabled
        if !newbornMoved { newborn = mode.enabled }
        guard previous?.nextFeed == nil else { return }
        let untouched = countFrom == givenTiming.from && intervalMinutes == String(givenTiming.minutes)
        givenTiming = feedTiming(mode)
        if untouched { (countFrom, intervalMinutes) = (givenTiming.from, String(givenTiming.minutes)) }
    }

    // MARK: What the form shows

    public var nursing: Bool { kind == .feed && method == .nursing }
    public var bottle: Bool { kind == .feed && method == .bottle }
    /// The choices for `mode`. Empty when the form has no timing.
    public var availableModes: [Mode] {
        if kind == .pump { return Mode.allCases }
        return nursing || kind == .sleep || kind == .tummy ? [.timer, .manual] : []
    }
    public var timed: Bool { !availableModes.isEmpty }
    public var manual: Bool { timed && mode == .manual }
    /// Whether the entry runs once this draft is saved. A running bottle keeps running until it is stopped or gets an end.
    public var timer: Bool { mode == .timer && (timed || previous?.isRunning == true && optionalEnd == nil) }
    /// Whether saving can also stop the timer, with `makeInput(now:stop: true)`.
    public var canStop: Bool { timer && previous?.isRunning == true }
    public var showsOptionalEnd: Bool {
        kind == .feed && !timed && ((newborn && countFrom == .end) || previous?.end != nil || optionalEnd != nil)
    }
    public var showsStoolColor: Bool { kind == .diaper && (diaper == .both || diaper == .dirty) }
    /// Whether the entry has a photo once this draft is saved.
    public var hasPhoto: Bool {
        switch photo {
        case .keep: previous?.hasPhoto == true
        case .remove: false
        case .replace: true
        }
    }

    private var startsNow: Bool { previous == nil && timed && mode == .timer }

    public var start: Date {
        get {
            let ago = previous == nil && mode == .manual ? (kind == .sleep ? 60 : 10) * 60_000 : 0
            return (startsNow ? nil : pastStart) ?? timerStart ?? Date(ms: started - ago)
        }
        set {
            let own = startsNow ? \Self.timerStart : \Self.pastStart
            self[keyPath: own] = nil
            if newValue.ms / 60_000 != start.ms / 60_000 { self[keyPath: own] = newValue }
        }
    }

    /// The start that will be saved. Dates are chosen to the minute, so an unchanged minute keeps its exact time.
    public var startMs: Milliseconds { Self.resolve(start, original: started) }

    private var endMs: Milliseconds? {
        (manual ? end : showsOptionalEnd ? optionalEnd : nil).map { Self.resolve($0, original: previous?.end) }
    }

    /// `countFrom` and `intervalMinutes` together, or nil while the text isn't a valid interval.
    public var timing: FeedTiming? { try? checkedTiming() }

    /// The deadline this feed would set. Nil while it waits for a running feed to end, or while the interval isn't valid.
    public var nextFeedDue: Milliseconds? {
        timing.flatMap { nextFeedAt($0, CareSnapshot(start: startMs, end: endMs, running: timer)) }
    }

    private static func resolve(_ date: Date, original: Milliseconds?) -> Milliseconds {
        let minute = date.ms / 60_000
        if let original, original / 60_000 == minute { return original }
        return minute * 60_000
    }

    // Nursing has a timer or an end. Other methods have an optional end. What was chosen in one moves to the other.
    private mutating func methodChanged(from old: FeedMethod?) {
        if old == .nursing {
            optionalEnd = mode == .manual ? end : nil
        } else if method == .nursing {
            if let optionalEnd {
                // The start on the form belongs to this end.
                if previous == nil && mode != .manual { pastStart = pastStart ?? timerStart ?? Date(ms: started) }
                end = optionalEnd
                mode = .manual
            } else {
                mode = .timer
            }
        }
    }

    /// Whether the form says something else than `other`, so undoing every change counts as none.
    public func differs(from other: EntryDraft) -> Bool {
        func minute(_ date: Date?) -> Int? { date.map { $0.ms / 60_000 } }
        // Only one of the two ends shows. The other follows it when the method changes.
        func timing(_ draft: EntryDraft) -> Mode? { draft.timed ? draft.mode : nil }
        func end(_ draft: EntryDraft) -> Int? { minute(draft.timed ? draft.end : draft.optionalEnd) }
        return (method, side, milk, diaper, timing(self), photo) != (other.method, other.side, other.milk, other.diaper, timing(other), other.photo)
            // A start that shows again with another timing is still something to lose.
            || (startMs, minute(timerStart), minute(pastStart)) != (other.startMs, minute(other.timerStart), minute(other.pastStart))
            // A bottle hides its timing, but may still be running.
            || (timer, end(self)) != (other.timer, end(other))
            || (newborn, newbornMoved) != (other.newborn, other.newbornMoved)
            || (countFrom, intervalMinutes) != (other.countFrom, other.intervalMinutes)
            || texts != other.texts
    }

    private var texts: [String] { [amount, pounds, ounces, kilograms, length, head, temperature, food, color, title, dose, note] }

    // MARK: Submitting

    /// Checks the form and returns what to save. Throws a `UserError` whose message belongs in the form.
    public func makeInput(now: Milliseconds, stop: Bool = false) throws -> LogEntryInput {
        let end = endMs ?? (timer && stop ? now : nil)
        if previous == nil || startMs != previous?.start || end != previous?.end { try checkTimes(end: end, now: now) }
        if case .replace(let jpeg) = photo, jpeg.count > EntryLimits.maxPhotoBytes { throw UserError("Photos must be under 3 MB.") }

        var fields = previous?.fields ?? EntryFields(id: id, kind: kind, start: startMs)
        fields.start = startMs
        fields.note = try Self.text(note, stored: previous?.note, "note", limit: EntryLimits.maxNote)
        if timedKinds.contains(kind) {
            let running = timer && !stop
            if timed && !running && end == nil && !(kind == .pump && mode == .amount) {
                throw UserError(nursing ? "Enter a nursing duration or start the timer." : "Enter a duration or start the timer.")
            }
            if running != fields.isRunning { fields.running = running ? true : nil }
            fields.end = end
        }
        switch kind {
        case .feed: try fillFeed(&fields)
        case .pump:
            fields.side = side
            fields.amountMl = try volume("the pumped amount", required: mode == .amount)
        case .sleep, .tummy: break
        case .diaper:
            guard let diaper else { throw UserError("Choose a diaper type.") }
            fields.diaper = diaper
            if showsStoolColor {
                fields.color = try Self.text(color, stored: previous?.color, "color")
            } else if diaper != previous?.diaper {
                fields.color = nil
            }
        case .growth:
            fields.weightG = try weight()
            fields.lengthCm = try Self.number(length, "the length").map { Format.lengthFromDisplay($0, units, previousCm: previous?.lengthCm) }
            fields.headCm = try Self.number(head, "the head size").map { Format.lengthFromDisplay($0, units, previousCm: previous?.headCm) }
            if [fields.weightG, fields.lengthCm, fields.headCm].allSatisfy({ $0 ?? 0 == 0 }) { throw UserError("Add at least one measurement.") }
            try Self.check(fields.weightG, "the weight", max: 250_000)
            try Self.check(fields.lengthCm, "the length", max: 300)
            try Self.check(fields.headCm, "the head size", max: 150)
        case .temperature:
            guard let value = try Self.number(temperature, "the temperature") else { throw UserError("Check the temperature.") }
            fields.tempC = Format.temperatureFromDisplay(value, units, previousC: previous?.tempC)
            try Self.check(fields.tempC, "the temperature", min: 10, max: 55)
        case .medicine, .vaccine:
            guard let title = try Self.text(title, stored: previous?.title, "title") else { throw UserError("Enter a name.") }
            fields.title = title
            fields.dose = try Self.text(dose, stored: previous?.dose, "dose")
        case .milestone, .visit, .note:
            fields.title = try Self.text(title, stored: previous?.title, "title")
            if fields.title == nil && fields.note == nil && !hasPhoto { throw UserError("Add a title, note, or photo.") }
        }
        return LogEntryInput(fields, photo: photo, newbornEnabled: kind == .feed && newbornMoved ? newborn : nil)
    }

    private func checkTimes(end: Milliseconds?, now: Milliseconds) throws {
        // A time the server accepted from a phone whose clock runs ahead doesn't block changing the other one.
        func latest(unchanged: Bool) -> Milliseconds { now + (unchanged ? EntryLimits.serverFutureSlackMs : EntryLimits.plannedThresholdMs) }
        if startMs > latest(unchanged: startMs == previous?.start) && !plannedKinds.contains(kind) {
            throw UserError("Choose a time that has already passed.")
        }
        if let end, end <= startMs || end > latest(unchanged: end == previous?.end) {
            throw UserError("End time must be after the start and no later than now.")
        }
        if startMs <= EntryLimits.earliest || startMs > EntryLimits.latest { throw UserError("Check the date and time.") }
    }

    private func fillFeed(_ fields: inout EntryFields) throws {
        guard let method else { throw UserError("Choose a feeding method.") }
        // What was logged for another method doesn't belong to this one.
        if method != previous?.method { (fields.side, fields.amountMl, fields.milk, fields.food) = (nil, nil, nil, nil) }
        fields.method = method
        // An untouched schedule is left out, so the server applies the family's current one instead of the one this form opened with.
        if newborn && (newbornMoved || timing != givenTiming) { fields.nextFeed = try checkedTiming() }
        if method == .nursing {
            guard let side else { throw UserError("Choose a side.") }
            fields.side = side
        } else if method == .bottle {
            fields.amountMl = try volume("the bottle amount", required: true)
            fields.milk = milk
        } else if method == .solids {
            guard let food = try Self.text(food, stored: previous?.food, "a food") else { throw UserError("Enter a food.") }
            fields.food = food
        }
    }

    private func checkedTiming() throws -> FeedTiming {
        guard let number = try? Self.number(intervalMinutes, ""), let minutes = Int(exactly: number) else {
            throw UserError("Choose a whole number of minutes for the next feed.")
        }
        guard 1...EntryLimits.maxFeedIntervalMinutes ~= minutes else {
            throw UserError("Check the time until the next feed (1–\(EntryLimits.maxFeedIntervalMinutes) minutes).")
        }
        var timing = givenTiming
        timing.from = countFrom
        timing.minutes = minutes
        return timing
    }

    private func volume(_ label: String, required: Bool) throws -> Double? {
        let value = try Self.number(amount, label)
        let ml = value.map { Format.volumeFromDisplay($0, units, previousMl: previous?.amountMl) }
        if let ml, ml == previous?.amountMl { return ml }
        if required && value ?? 0 == 0 { throw UserError("Enter the amount of milk.") }
        if let value, value < 0.001 { throw UserError("Check \(label).") }
        try Self.check(ml, label, max: 5000)
        return ml
    }

    private func weight() throws -> Double? {
        let label = "the weight"
        let typed = (lb: try Self.number(pounds, label), oz: try Self.number(ounces, label), kg: try Self.number(kilograms, label))
        if typed.oz ?? 0 > 15.999 { throw UserError("Check \(label).") }
        return Format.weightFromForm(lb: typed.lb, oz: typed.oz, kg: typed.kg, units, previousG: previous?.weightG)
    }

    private static func check(_ value: Double?, _ label: String, min: Double = 0, max: Double) throws {
        if let value, value <= min || value > max { throw UserError("Check \(label).") }
    }

    private static func text(_ value: String, stored: String?, _ label: String, limit: Int = EntryLimits.maxText) throws -> String? {
        value == stored ?? "" ? stored : try trimmed(value, label, limit: limit)
    }

    // Reads digits of any script, with a point or a comma before the decimals.
    private static func number(_ value: String, _ label: String) throws -> Double? {
        let value = value.trimmingCharacters(in: .whitespacesAndNewlines)
        if value.isEmpty { return nil }
        let plain = value.map { $0.wholeNumberValue.map(String.init) ?? (",٫".contains($0) ? "." : String($0)) }.joined()
        guard plain.allSatisfy({ "0123456789.".contains($0) }), let number = Double(plain) else { throw UserError("Check \(label).") }
        return number
    }
}
