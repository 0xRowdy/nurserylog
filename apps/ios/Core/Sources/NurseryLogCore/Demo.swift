// Ported from src/demo.ts and the demo backend in src/session.ts.
import Foundation

func demoState(now: Milliseconds, _ calendar: Calendar) -> JournalState {
    let members = [Member(id: "1", name: "Sam", owner: true), Member(id: "2", name: "Alex", owner: false)]
    var entries: [Entry] = []
    func add(_ ago: Int, _ kind: Kind, minutes: Int? = nil, _ fill: (inout EntryFields) -> Void = { _ in }) {
        let author = entries.count % 3 == 0 ? "2" : "1"
        var fields = EntryFields(kind: kind, start: now - ago * 60_000)
        fields.end = minutes.map { fields.start + $0 * 60_000 }
        fill(&fields)
        entries.append(Entry(fields, author: author, updatedBy: author, version: 1, hasPhoto: false))
    }
    for i in 0..<7 {
        let day = 1440 * i
        for j in 0..<8 {
            let ago = day + j * 180
            add(ago + 109, .sleep, minutes: 68 + (i + j * 3) % 25)
            if j % 2 == 1 {
                add(ago + 11, .feed, minutes: 9) {
                    $0.method = .nursing
                    $0.side = j % 4 == 1 ? .left : .right
                }
            } else {
                add(ago + 11, .feed) {
                    $0.method = .bottle
                    $0.milk = .breast
                    $0.amountMl = Double(74 + (i + j) % 4 * 5)
                }
            }
            if j != 5 { add(ago + 27, .diaper) { $0.diaper = j % 3 == 0 ? .both : .wet } }
        }
        add(day + 151, .pump, minutes: 15) {
            $0.side = .both
            $0.amountMl = Double(88 + i)
        }
    }
    add(6, .note) { $0.note = "Fresh bottles are on the top shelf." }
    add(185, .milestone) {
        $0.title = "First walk outside"
        $0.note = "Slept most of the way around the park."
    }
    add(1580, .visit) {
        $0.title = "Well-baby checkup"
        $0.note = "Bring the growth chart next time."
    }
    for week in 0..<5 {
        add(1590 + week * 7 * 1440, .growth) {
            $0.weightG = Double(4490 - 195 * week)
            $0.lengthCm = Double(55 - week)
            $0.headCm = 37 - 0.65 * Double(week)
        }
    }
    let birthDate = Format.dateKey(localDay(now, calendar, offset: -37), calendar)
    return JournalState(
        baby: Baby(name: "Riley", birthDate: birthDate, units: .us), newborn: defaultNewborn, me: members[0], members: members,
        entries: entries.sorted { $0.start > $1.start }, revision: 0)
}

/// The demo journal. It follows the server's rules for timers and newborn mode, and lives in memory.
struct DemoFamily {
    private(set) var state: JournalState
    private(set) var photos: [String: Data] = [:]
    private var storedNewborn: NewbornMode

    init(now: Milliseconds, _ calendar: Calendar) {
        state = demoState(now: now, calendar)
        storedNewborn = state.newborn
    }

    mutating func save(_ input: LogEntryInput, previous: Entry?) throws {
        if input.isRunning && state.entries.contains(where: { $0.kind == input.kind && $0.id != input.id && $0.isRunning }) {
            throw UserError("This timer is already running.")
        }
        switch input.photo {
        case .keep: break
        case .remove: photos[input.id] = nil
        case .replace(let jpeg): photos[input.id] = jpeg
        }
        let priorFeed = input.kind == .feed ? latestFeed(state.entries) : nil
        var entry = Entry(
            input.fields, author: previous?.author ?? state.me.id, updatedBy: state.me.id,
            version: (previous?.version ?? 0) + 1, hasPhoto: photos[input.id] != nil)
        if entry.kind == .feed {
            let prepared = prepareFeedWrite(
                entry: entry.fields, stored: storedNewborn, previous: previous?.nextFeed,
                priorLatest: priorFeed?.nextFeed, newbornEnabled: input.newbornEnabled)
            entry.fields = prepared.entry
            storedNewborn = prepared.settingsToSave ?? storedNewborn
        }
        var entries = state.entries.filter { $0.id != input.id } + [entry]
        entries.sort { $0.start > $1.start }
        if entry.kind == .feed {
            let finalized = finalizeFeedSchedule(
                entry: entry.fields, stored: storedNewborn, priorLatest: priorFeed?.fields, isNewest: latestFeed(entries)?.id == entry.id)
            if let backfill = finalized.backfillPriorFeed, let index = entries.firstIndex(where: { $0.id == backfill.id }) {
                entries[index].fields = backfill
            }
            storedNewborn = finalized.settingsToSave ?? storedNewborn
        }
        commit(entries)
    }

    mutating func remove(_ id: String) {
        photos[id] = nil
        commit(state.entries.filter { $0.id != id })
    }

    mutating func updateBaby(_ baby: Baby) { state.baby = baby }

    mutating func setNewborn(_ enabled: Bool) {
        storedNewborn = effectiveNewborn(storedNewborn, latestFeed(state.entries)?.nextFeed)
        storedNewborn.enabled = enabled
        state.newborn = storedNewborn
    }

    private mutating func commit(_ entries: [Entry]) {
        state.entries = entries
        state.newborn = effectiveNewborn(storedNewborn, latestFeed(entries)?.nextFeed)
    }
}
