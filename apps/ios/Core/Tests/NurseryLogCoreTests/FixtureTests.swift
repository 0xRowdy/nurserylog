import Foundation
import Testing
@testable import NurseryLogCore

/// The golden cases every implementation must reproduce.
@Suite struct FixtureTests {
    let calendar = Fixture.calendar

    @Test func everyFileHasATest() throws {
        let files = try FileManager.default.contentsOfDirectory(atPath: Fixture.folder.path(percentEncoded: false))
        #expect(Set(files) == [
            "analytics.json", "constants.json", "demo.json", "formatting.json", "newborn.json", "pairing.json", "state.json", "summaries.json",
        ])
    }

    @Test func constants() throws {
        struct Constants: Decodable {
            struct Limits: Decodable { let maxNote, maxText, maxFeedIntervalMinutes, plannedThresholdMs, serverFutureSlackMs: Int }
            let kinds, timedKinds, plannedKinds: [Kind]
            let entryLimits: Limits
            let reminderMinutes: [Int]
            let defaultNewborn: NewbornMode
            let reminderGraceMs: Int
        }
        let expected: Constants = try Fixture.load("constants")
        #expect(expected.kinds == Kind.allCases)
        #expect(expected.timedKinds == timedKinds)
        #expect(expected.plannedKinds == plannedKinds)
        #expect(expected.reminderMinutes == reminderMinutes)
        #expect(expected.defaultNewborn == defaultNewborn)
        #expect(expected.reminderGraceMs == reminderGraceMs)
        let limits = expected.entryLimits
        #expect(limits.maxNote == EntryLimits.maxNote && limits.maxText == EntryLimits.maxText)
        #expect(limits.maxFeedIntervalMinutes == EntryLimits.maxFeedIntervalMinutes)
        #expect(limits.plannedThresholdMs == EntryLimits.plannedThresholdMs)
        #expect(limits.serverFutureSlackMs == EntryLimits.serverFutureSlackMs)
    }

    // MARK: Formatting

    struct Call: Decodable { let args: [JSON], expected: JSON }

    @Test func formatting() throws {
        for (name, calls) in try Fixture.load("formatting", as: [String: [Call]].self) {
            #expect(!calls.isEmpty)
            for call in calls {
                #expect(evaluate(name, call.args) == call.expected, "\(name) \(call.args)")
            }
        }
    }

    private func evaluate(_ name: String, _ args: [JSON]) -> JSON? {
        let n = args[0].double ?? 0
        let previous = args.count > 2 ? args[2].double : nil
        switch name {
        case "round": return .number(Format.round(n, places: args[1].int))
        case "volume": return .string(Format.volume(n, args[1].units))
        case "weight": return .string(Format.weight(n, args[1].units))
        case "length": return .string(Format.length(n, args[1].units))
        case "temperature": return .string(Format.temperature(n, args[1].units))
        case "volumeToDisplay": return .number(Format.volumeToDisplay(n, args[1].units))
        case "volumeFromDisplay": return .number(Format.volumeFromDisplay(n, args[1].units, previousMl: previous))
        case "weightToForm":
            let form = Format.weightToForm(n, args[1].units)
            return .object(["lb": form.lb, "oz": form.oz, "kg": form.kg].compactMapValues { $0.map(JSON.number) })
        case "weightFromForm":
            return JSON(Format.weightFromForm(
                lb: args[0]["lb"]?.double, oz: args[0]["oz"]?.double, kg: args[0]["kg"]?.double, args[1].units, previousG: previous))
        case "lengthToDisplay": return .number(Format.lengthToDisplay(n, args[1].units))
        case "lengthFromDisplay": return .number(Format.lengthFromDisplay(n, args[1].units, previousCm: previous))
        case "temperatureToDisplay": return .number(Format.temperatureToDisplay(n, args[1].units))
        case "temperatureFromDisplay": return .number(Format.temperatureFromDisplay(n, args[1].units, previousC: previous))
        case "duration": return .string(Format.duration(args[0].int))
        case "reminderInterval": return .string(Format.reminderInterval(args[0].int))
        case "elapsed": return .string(Format.elapsed(args[0].int))
        case "dateKey": return .string(Format.dateKey(args[0].int, calendar))
        case "age": return .string(Format.age(args[0].text, now: args[1].int, calendar))
        case "since": return .string(Format.since(args[0].int, now: args[1].int))
        case "localDay": return .number(Double(localDay(args[0].int, calendar, offset: args[1].int)))
        default: return nil
        }
    }

    @Test func summaries() throws {
        struct Summaries: Decodable {
            struct Case: Decodable { let entry: Entry, units: Units, expected: [String] }
            let labels: [String: String]
            let cases: [Case]
        }
        let expected: Summaries = try Fixture.load("summaries")
        #expect(expected.labels == Dictionary(uniqueKeysWithValues: Kind.allCases.map { ($0.rawValue, $0.label) }))
        #expect(!expected.cases.isEmpty)
        for item in expected.cases {
            let (title, detail) = summary(item.entry, item.units)
            #expect([title, detail] == item.expected)
        }
    }

    // MARK: Newborn

    struct Schedule: Decodable {
        struct Feed: Decodable {
            let id: String?, start: Int?, end: Int?, running: Bool?, nextFeed: FeedTiming?

            var care: CareSnapshot { CareSnapshot(start: start!, end: end, running: running == true) }
            var fields: EntryFields {
                var fields = EntryFields(id: id ?? "entry", kind: .feed, start: 0)
                fields.nextFeed = nextFeed
                return fields
            }
        }
        struct Next: Decodable { let timing: FeedTiming, feed: Feed?, expected: Int? }
        struct Effective: Decodable { let stored: NewbornMode, feed: Feed?, expected: NewbornMode }
        struct Earlier: Decodable { let entries: [Entry], id: String, start: Int, expected: Bool }
        struct Prepare: Decodable {
            struct Expected: Decodable { let nextFeed: FeedTiming?, settingsToSave: NewbornMode? }
            let stored: NewbornMode, entry: Feed?, previous: Feed?, priorLatest: Feed?, newbornEnabled: Bool?, expected: Expected
        }
        struct Finalize: Decodable {
            struct Expected: Decodable { let settingsToSave: NewbornMode?, backfillPriorFeed: Feed? }
            let entry: Feed, stored: NewbornMode, priorLatest: Feed?, isNewest: Bool, expected: Expected
        }
        struct Due: Decodable {
            struct Mode: Decodable { let enabled: Bool, due: Int? }
            let kind: Kind, newborn: Mode, lastCare: Feed?, deviceMinutes: Int, expected: Int?
        }
        let nextFeedAt: [Next], effectiveNewborn: [Effective], isEarlierFeed: [Earlier]
        let prepareFeedWrite: [Prepare], finalizeFeedSchedule: [Finalize], reminderDueAt: [Due]
    }

    @Test func newborn() throws {
        let keys = try Fixture.load("newborn", as: [String: [JSON]].self)
        #expect(Set(keys.keys) == ["nextFeedAt", "effectiveNewborn", "isEarlierFeed", "prepareFeedWrite", "finalizeFeedSchedule", "reminderDueAt"])
        #expect(keys.values.allSatisfy { !$0.isEmpty })

        let schedule: Schedule = try Fixture.load("newborn")
        for item in schedule.nextFeedAt { #expect(nextFeedAt(item.timing, item.feed?.care) == item.expected) }
        for item in schedule.effectiveNewborn { #expect(effectiveNewborn(item.stored, item.feed?.nextFeed) == item.expected) }
        for item in schedule.isEarlierFeed { #expect(isEarlierFeed(item.entries, id: item.id, start: item.start) == item.expected) }
        for item in schedule.prepareFeedWrite {
            let result = prepareFeedWrite(
                entry: item.entry?.fields ?? EntryFields(kind: .feed, start: 0), stored: item.stored, previous: item.previous?.nextFeed,
                priorLatest: item.priorLatest?.nextFeed, newbornEnabled: item.newbornEnabled)
            #expect(result.entry.nextFeed == item.expected.nextFeed)
            #expect(result.settingsToSave == item.expected.settingsToSave)
        }
        for item in schedule.finalizeFeedSchedule {
            let result = finalizeFeedSchedule(
                entry: item.entry.fields, stored: item.stored, priorLatest: item.priorLatest?.fields, isNewest: item.isNewest)
            #expect(result.settingsToSave == item.expected.settingsToSave)
            #expect(result.backfillPriorFeed == item.expected.backfillPriorFeed?.fields)
        }
        for item in schedule.reminderDueAt {
            let due = reminderDueAt(
                item.kind, newborn: (item.newborn.enabled, item.newborn.due), lastCare: item.lastCare?.care, deviceMinutes: item.deviceMinutes)
            #expect(due == item.expected)
        }
    }

    // MARK: Pairing

    @Test func pairing() throws {
        struct Links: Decodable {
            struct Accepted: Decodable { let text, origin, kind, code: String }
            struct Built: Decodable { let origin, kind, code, expected: String }
            let accepted: [Accepted], rejected: [String], built: [Built]
        }
        let links: Links = try Fixture.load("pairing")
        #expect(!links.accepted.isEmpty && !links.rejected.isEmpty && !links.built.isEmpty)
        for item in links.accepted {
            let scanned = try #require(readPairing(item.text))
            #expect(scanned.address.origin == item.origin)
            #expect(scanned.pairing == Pairing(kind: try #require(Pairing.Kind(rawValue: item.kind)), code: item.code))
        }
        for text in links.rejected { #expect(readPairing(text) == nil, "\(text)") }
        for item in links.built {
            let pairing = Pairing(kind: try #require(Pairing.Kind(rawValue: item.kind)), code: item.code)
            #expect(pairingLink(try #require(ServerAddress(item.origin)), pairing) == item.expected)
        }
    }

    // MARK: Analytics

    struct Analysis: Decodable {
        struct Day: Decodable, Equatable {
            let date: Int, totals: Totals
            enum CodingKeys: CodingKey { case date }
            init(_ day: DayTotals) { (date, totals) = (day.date, day.totals) }
            init(from decoder: any Decoder) throws {
                date = try decoder.container(keyedBy: CodingKeys.self).decode(Int.self, forKey: .date)
                totals = try Totals(from: decoder)
            }
        }
        struct Range: Decodable { let days: [Day], total: Totals }
        struct Estimate: Decodable { let label, detail: String, time: Int?, end: Int? }
        struct Bounds: Decodable { let first: Int, earliest, today, defaultFrom: String }
        struct Report: Decodable {
            struct Expected: Decodable { let start, end: Int, total: Totals, days: Int, growth, medical, notes: [String], active: Bool }
            let from, through: String, valid: Bool, expected: Expected?
        }
        struct Scenario: Decodable, CustomTestStringConvertible {
            let name: String, now: Int, entries: [Entry], today, fortnight: Range, estimate: Estimate, bounds: Bounds, reports: [Report]
            var testDescription: String { name }
        }
        struct Axis: Decodable {
            struct Options: Decodable { let zero, integer: Bool? }
            let values: [Double], options: Options, ticks, percents: [Double]
        }
        let baby: Baby, scenarios: [Scenario], axes: [Axis]
    }

    @Test(arguments: try Fixture.load("analytics", as: Analysis.self).scenarios)
    func analytics(_ scenario: Analysis.Scenario) throws {
        let birthDate = try Fixture.load("analytics", as: Analysis.self).baby.birthDate
        let (now, entries) = (scenario.now, scenario.entries)
        for (from, expected) in [(now, scenario.today), (localDay(now, calendar, offset: -13), scenario.fortnight)] {
            let result = dailyTotals(entries, from: from, through: now, now: now, calendar)
            #expect(result.days.map(Analysis.Day.init) == expected.days)
            #expect(result.total == expected.total)
        }

        let estimate = sleepEstimate(entries, now: now, calendar)
        #expect(estimate == SleepEstimate(
            label: scenario.estimate.label, detail: scenario.estimate.detail, time: scenario.estimate.time, end: scenario.estimate.end))

        let bounds = scenario.bounds
        #expect(reportBounds(entries, birthDate: birthDate, now: now, calendar) == ReportBounds(
            first: bounds.first, earliest: bounds.earliest, today: bounds.today, defaultFrom: bounds.defaultFrom))

        #expect(!scenario.reports.isEmpty)
        for item in scenario.reports {
            let report = buildReport(entries, birthDate: birthDate, from: item.from, through: item.through, now: now, calendar)
            #expect(report.valid == item.valid)
            guard let expected = item.expected else { continue }
            #expect(report.start == expected.start)
            #expect(report.end == expected.end)
            #expect(report.total == expected.total)
            #expect(report.days.count == expected.days)
            #expect(report.growth.map(\.id) == expected.growth)
            #expect(report.medical.map(\.id) == expected.medical)
            #expect(report.notes.map(\.id) == expected.notes)
            #expect(report.active == expected.active)
        }
    }

    @Test func axes() throws {
        let cases = try Fixture.load("analytics", as: Analysis.self).axes
        #expect(!cases.isEmpty)
        for item in cases {
            let axis = computeAxis(item.values, zero: item.options.zero ?? false, integer: item.options.integer ?? false)
            #expect(axis.ticks == item.ticks)
            #expect(item.values.map(axis.percent) == item.percents)
        }
    }

    // MARK: State

    @Test func state() throws {
        let state: JournalState = try Fixture.load("state")
        #expect(state.revision == 42)
        #expect(state.baby == Baby(name: "Riley", birthDate: "2026-09-20", units: .us))
        #expect(state.newborn == NewbornMode(enabled: true, from: .end, minutes: 180))
        #expect(state.members.map(\.revoked) == [false, false, true])
        #expect(state.memberName("m2") == "Alex")
        let raw = try Fixture.load("state", as: JSON.self)
        guard case .array(let entries)? = raw["entries"] else { Issue.record("No entries"); return }
        #expect(state.entries.count == entries.count)
        for (entry, expected) in zip(state.entries, entries) {
            // Encoding the fields again proves none were lost.
            guard case .object(var fields) = expected else { Issue.record("Not an entry"); return }
            for key in ["author", "updatedBy", "version", "hasPhoto"] { fields[key] = nil }
            #expect(try JSON(encoding: entry.fields) == .object(fields))
        }
    }

    @Test func aNewerServerStillDecodes() throws {
        var raw = try #require(JSONSerialization.jsonObject(with: Fixture.data("state")) as? [String: Any])
        var entries = try #require(raw["entries"] as? [[String: Any]])
        let known = entries.count
        let feed = try #require(entries.firstIndex { $0["method"] as? String == "bottle" })
        entries[feed]["milk"] = "goat"
        entries[feed]["temperament"] = ["calm": true]
        entries.append(["kind": "bath", "id": "b1", "duck": 1])
        raw["entries"] = entries
        raw["weather"] = "sunny"
        let state = try JSONDecoder().decode(JournalState.self, from: JSONSerialization.data(withJSONObject: raw))
        #expect(state.entries.count == known)
        #expect(state.entries[feed].method == .bottle)
        // What this version doesn't know is kept, and goes back with an edit.
        #expect(state.entries[feed].milk == Milk(rawValue: "goat"))
        #expect(summary(state.entries[feed], .metric).detail == "90 ml · Goat")
        let written = try JSON(encoding: LogEntryInput(state.entries[feed].fields))
        #expect(written["milk"] == .string("goat") && written["temperament"] == .object(["calm": .bool(true)]))
        #expect(written["author"] == nil && written["version"] == nil && written["hasPhoto"] == nil)
    }

    @Test func anUnknownScheduleIsKeptAndSetsNoDeadline() throws {
        var raw = try #require(JSONSerialization.jsonObject(with: Fixture.data("state")) as? [String: Any])
        var entries = try #require(raw["entries"] as? [[String: Any]])
        let feed = try #require(entries.firstIndex { $0["method"] as? String == "bottle" })
        entries[feed]["nextFeed"] = ["from": "burp", "minutes": 90, "repeat": ["times": 3]]
        raw["entries"] = entries
        raw["newborn"] = ["enabled": true, "from": "burp", "minutes": 90]
        let state = try JSONDecoder().decode(JournalState.self, from: JSONSerialization.data(withJSONObject: raw))
        let entry = state.entries[feed]
        #expect(nextFeedAt(try #require(entry.nextFeed), entry.care) == nil)
        #expect(ReminderPlan.reminders(state, Preferences(enabled: true), now: 0).isEmpty)

        let now = entry.start + 60_000
        var draft = EntryDraft(kind: .feed, entry: entry, state: state, now: now)
        #expect(draft.nextFeedDue == nil)
        let sent: JSON = .object(["from": .string("burp"), "minutes": .number(90), "repeat": .object(["times": .number(3)])])
        #expect(try JSON(encoding: draft.makeInput(now: now))["nextFeed"] == sent)
        draft.intervalMinutes = "120"
        draft.countFrom = .start
        let changed: JSON = .object(["from": .string("start"), "minutes": .number(120), "repeat": .object(["times": .number(3)])])
        #expect(try JSON(encoding: draft.makeInput(now: now))["nextFeed"] == changed)
    }

    /// In a write, `photo: null` deletes the photo and `newbornEnabled` moves the family's switch.
    @Test func instructionsInAResponseAreNeverSentBack() throws {
        let json = """
        {"id":"e1","kind":"feed","method":"bottle","amountMl":90,"start":5,"author":"m2","updatedBy":"m2","version":3,"hasPhoto":true,
        "photo":null,"newbornEnabled":true,"brand":"Glass"}
        """
        let entry = try JSONDecoder().decode(Entry.self, from: Data(json.utf8))
        let draft = EntryDraft(kind: .feed, entry: entry, state: makeState(), now: 10)
        #expect(try JSON(encoding: draft.makeInput(now: 10)) == .object([
            "id": .string("e1"), "kind": .string("feed"), "method": .string("bottle"), "amountMl": .number(90), "start": .number(5), "brand": .string("Glass"),
        ]))
    }

    @Test func demo() throws {
        var raw = try #require(JSONSerialization.jsonObject(with: Fixture.data("demo")) as? [String: Any])
        let now = try #require(raw["now"] as? Int)
        var expected = try #require(raw.removeValue(forKey: "state") as? [String: Any])
        expected["entries"] = try #require(expected["entries"] as? [[String: Any]]).map { $0.merging(["id": "any"]) { $1 } }
        var state = demoState(now: now, calendar)
        #expect(Set(state.entries.map(\.id)).count == state.entries.count)
        for index in state.entries.indices { state.entries[index].fields.id = "any" }
        #expect(state == (try JSONDecoder().decode(JournalState.self, from: JSONSerialization.data(withJSONObject: expected))))
    }
}
