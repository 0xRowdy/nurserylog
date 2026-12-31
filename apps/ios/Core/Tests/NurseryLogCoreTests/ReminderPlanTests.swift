import Foundation
import Testing
@testable import NurseryLogCore

@Suite struct ReminderPlanTests {
    let now = 1_793_647_230_000
    let minute = 60_000
    let choices = Preferences(enabled: true, updates: false, feed: 180, diaper: 120)

    func plan(_ preferences: Preferences, newborn: NewbornMode = defaultNewborn, _ entries: [Entry]) -> [CareAlert: Int] {
        let reminders = ReminderPlan.reminders(makeState(newborn: newborn, entries: entries), preferences, now: now)
        return Dictionary(uniqueKeysWithValues: reminders.map { ($0.alert, $0.due) })
    }

    @Test func remindersFollowTheLatestCare() {
        let feed = makeEntry(.feed, start: now - 60 * minute) { $0.end = now - 40 * minute }
        let diaper = makeEntry(.diaper, start: now - 30 * minute)
        #expect(plan(choices, [diaper, feed]) == [.feed: now + 140 * minute, .diaper: now + 90 * minute])
        #expect(plan(Preferences(enabled: true, updates: true), [diaper, feed]) == [:])
        #expect(plan(choices, []) == [:])

        let planned = makeEntry(.diaper, start: now + 60 * minute)
        #expect(plan(choices, [planned, diaper])[.diaper] == now + 90 * minute)
    }

    @Test func theDeviceSwitchIsOffByDefault() {
        #expect(!Preferences().enabled && Preferences().updates && Preferences().feed == 0 && Preferences().diaper == 0)
        var off = choices
        off.enabled = false
        let newborn = NewbornMode(enabled: true, from: .start, minutes: 120)
        #expect(plan(off, newborn: newborn, [makeEntry(.feed, start: now)]) == [:])
    }

    @Test func pastDeadlinesAndRunningTimersScheduleNothing() {
        #expect(plan(choices, [makeEntry(.diaper, start: now - 120 * minute)]) == [:])
        let running = makeEntry(.feed, start: now - 90 * minute) { $0.running = true }
        #expect(plan(choices, [makeEntry(.feed, start: now - 5 * minute), running]) == [:])
    }

    @Test func newbornModeReplacesTheFeedInterval() {
        let newborn = NewbornMode(enabled: true, from: .end, minutes: 150)
        let feed = makeEntry(.feed, start: now - 60 * minute) { $0.end = now - 40 * minute }
        #expect(plan(Preferences(enabled: true, updates: false), newborn: newborn, [feed]) == [.feed: now + 110 * minute])
        #expect(plan(choices, newborn: newborn, [feed])[.feed] == now + 110 * minute)
        #expect(plan(choices, newborn: newborn, [makeEntry(.feed, start: now) { $0.running = true }]) == [:])
    }

    @Test func aReminderIsDueOnceWithinTheGracePeriod() {
        let due = now + 60 * minute
        #expect(isReminderDue(due, sentAt: now, now: due))
        #expect(!isReminderDue(due, sentAt: due, now: due + minute))
        #expect(!isReminderDue(due, sentAt: now, now: due + reminderGraceMs + 1))
        #expect(!isReminderDue(due, sentAt: now, now: due - 1) && !isReminderDue(nil, sentAt: now, now: now))
    }

    @Test func onlyAnotherCaregiversChangeAlerts() throws {
        let mine = makeEntry(.feed, id: "a", start: 1)
        let theirs = makeEntry(.diaper, id: "b", start: 2, by: "m2")
        func digest(_ revision: Int, _ entries: [Entry]) -> UpdateDigest { UpdateDigest(makeState(revision: revision, entries: entries)) }
        let seen = digest(1, [theirs, mine])

        #expect(!seen.hasUpdates(since: nil))
        #expect(!seen.hasUpdates(since: seen))
        #expect(digest(2, [makeEntry(.sleep, id: "c", start: 3, by: "m2"), theirs, mine]).hasUpdates(since: seen))
        #expect(digest(2, [makeEntry(.diaper, id: "b", start: 2, by: "m2", version: 2), mine]).hasUpdates(since: seen))
        #expect(digest(3, [makeEntry(.sleep, id: "c", start: 3, by: "m2"), mine]).hasUpdates(since: seen))

        #expect(!digest(2, [makeEntry(.sleep, id: "c", start: 3), theirs, mine]).hasUpdates(since: seen))
        #expect(!digest(2, [mine]).hasUpdates(since: seen))
        #expect(!digest(2, [makeEntry(.diaper, id: "b", start: 2, by: "m1", version: 2), mine]).hasUpdates(since: seen))

        let stored = try JSONEncoder().encode(seen)
        #expect(try JSONDecoder().decode(UpdateDigest.self, from: stored) == seen)
    }

    @Test func wordingMatchesTheServiceWorker() throws {
        let worker = Fixture.folder.appending(path: "../../../public/service-worker.js").standardized
        let source = try String(contentsOf: worker, encoding: .utf8)
        for alert in [CareAlert.update, .feed, .diaper, .test] {
            #expect(source.contains("\(alert.rawValue): '\(alert.body)'"))
        }
    }
}
