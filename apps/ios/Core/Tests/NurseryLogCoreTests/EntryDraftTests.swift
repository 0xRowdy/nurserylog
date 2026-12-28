import Foundation
import Testing
@testable import NurseryLogCore

@Suite struct EntryDraftTests {
    let minute = 60_000
    let now = 1_793_647_230_000 // 30 seconds past the minute.
    var thisMinute: Int { now - 30_000 }

    func draft(_ kind: Kind, _ entry: Entry? = nil, units: Units = .metric, newborn: NewbornMode = defaultNewborn) -> EntryDraft {
        EntryDraft(kind: kind, entry: entry, state: makeState(units: units, newborn: newborn), now: now)
    }

    @Test func aNewFeedStartsATimer() throws {
        let input = try draft(.feed).makeInput(now: now)
        #expect(input.method == .nursing && input.side == .left && input.isRunning)
        #expect(input.start == now && input.end == nil)
        #expect(input.nextFeed == nil && input.newbornEnabled == nil)
        #expect(draft(.pump).side == .both)
    }

    @Test func switchingToManualSuggestsAnEarlierStart() throws {
        for (kind, minutes) in [(Kind.sleep, 60), (.feed, 10), (.tummy, 10)] {
            var draft = draft(kind)
            draft.mode = .manual
            let input = try draft.makeInput(now: now)
            #expect(input.start == thisMinute - minutes * minute)
            #expect(input.end == thisMinute)
            #expect(input.running == nil)
            draft.mode = .timer
            #expect(draft.startMs == now)
        }
        var moved = draft(.sleep)
        moved.start = Date(ms: now - 25 * minute)
        moved.mode = .manual
        #expect(moved.startMs == thisMinute - 25 * minute)
    }

    @Test func aPickedStartIsThereAgainAfterTryingAnotherTiming() {
        var pump = draft(.pump)
        pump.mode = .manual
        pump.start = Date(ms: now - 600 * minute)
        pump.mode = .timer
        #expect(pump.startMs == now)
        pump.mode = .manual
        #expect(pump.startMs == thisMinute - 600 * minute)
        pump.mode = .amount
        #expect(pump.startMs == thisMinute - 600 * minute)
        var untouched = draft(.pump)
        untouched.mode = .manual
        untouched.mode = .amount
        #expect(untouched.startMs == now)

        // A feed: the timer keeps its own start, and what was picked last for a feed that is over stays with it.
        var feed = draft(.feed)
        feed.start = Date(ms: now - 20 * minute)
        feed.mode = .manual
        #expect(feed.startMs == thisMinute - 20 * minute)
        feed.start = Date(ms: now - 90 * minute)
        feed.mode = .timer
        #expect(feed.startMs == thisMinute - 20 * minute)
        feed.method = .bottle
        feed.start = Date(ms: now - 70 * minute)
        feed.optionalEnd = Date(ms: now - 50 * minute)
        feed.method = .nursing
        #expect(feed.mode == .manual && feed.startMs == thisMinute - 70 * minute && feed.end == feed.optionalEnd)
        feed.method = .bottle
        #expect(feed.startMs == thisMinute - 70 * minute)
        feed.optionalEnd = nil
        feed.method = .nursing
        #expect(feed.mode == .timer && feed.startMs == thisMinute - 20 * minute)
        feed.method = .bottle
        #expect(feed.optionalEnd == nil)

        // The start a bottle shows stays with its end.
        var bottle = draft(.feed)
        bottle.method = .bottle
        bottle.optionalEnd = Date(ms: now + minute)
        bottle.method = .nursing
        #expect(bottle.mode == .manual && bottle.startMs == now)
    }

    @Test func aPickedStartCountsAsAChangeUntilItIsUndone() {
        var sleep = draft(.sleep)
        sleep.mode = .manual
        let usual = sleep.start
        sleep.start = Date(ms: now - 200 * minute)
        sleep.mode = .timer
        var untouched = sleep
        untouched.mode = .manual
        untouched.start = usual
        untouched.mode = .timer
        #expect(sleep.differs(from: untouched))
        var tried = untouched
        tried.mode = .manual
        tried.mode = .timer
        #expect(!tried.differs(from: untouched))
    }

    /// A retry sends the earlier input again while the form says the same, so it has to notice every difference.
    @Test func aBottleThatRunsDiffersFromAStoppedOne() {
        let running = makeEntry(.feed, start: now - 20 * minute) { $0.method = .bottle; $0.amountMl = 60; $0.running = true }
        var stopped = draft(.feed, running)
        stopped.method = .nursing
        stopped.mode = .manual
        stopped.method = .bottle
        stopped.optionalEnd = nil
        #expect(!stopped.timer)
        var resumed = stopped
        resumed.method = .nursing
        resumed.method = .bottle
        #expect(resumed.timer && resumed.differs(from: stopped))
    }

    @Test func anEndThatWasPutBackIsNoChange() {
        let bottle = makeEntry(.feed, start: now - 20 * minute) { $0.method = .bottle; $0.amountMl = 60; $0.end = now - 10 * minute }
        let opened = draft(.feed, bottle)
        var draft = opened
        draft.optionalEnd = Date(ms: now - 5 * minute)
        draft.method = .nursing
        #expect(draft.differs(from: opened))
        draft.method = .bottle
        draft.optionalEnd = opened.optionalEnd
        #expect(!draft.differs(from: opened))

        let open = makeEntry(.feed, start: now - 20 * minute) { $0.method = .bottle; $0.amountMl = 60 }
        var ended = self.draft(.feed, open)
        ended.optionalEnd = Date(ms: now - 5 * minute)
        ended.method = .nursing
        ended.method = .bottle
        ended.optionalEnd = nil
        #expect(!ended.differs(from: self.draft(.feed, open)))
    }

    @Test func aPickedStartStaysWithItsEndEvenIfItLooksLikeASuggestion() {
        var feed = draft(.feed)
        feed.method = .bottle
        feed.start = Date(ms: now - 10 * minute)
        feed.optionalEnd = Date(ms: now - 5 * minute)
        feed.method = .nursing
        feed.mode = .timer
        feed.start = Date(ms: now - 20 * minute)
        feed.mode = .manual
        #expect(feed.startMs == thisMinute - 10 * minute)
    }

    @Test func aSwitchMovedBackIsNoChoice() throws {
        let on = NewbornMode(enabled: true, from: .start, minutes: 180), off = NewbornMode(enabled: false, from: .start, minutes: 120)
        var draft = draft(.feed, newborn: off)
        draft.newborn = true
        draft.newborn = false
        #expect(!draft.newbornMoved)
        draft.follow(on)
        let input = try draft.makeInput(now: now)
        #expect(draft.newborn && input.newbornEnabled == nil && input.nextFeed == nil)
    }

    @Test func editingKeepsExactTimesUntilTheMinuteChanges() throws {
        let entry = makeEntry(.sleep, start: now - 90 * minute, by: "m2", version: 4) { $0.end = now - 20 * minute }
        var draft = draft(.sleep, entry)
        #expect(draft.mode == .manual)
        #expect(draft.previous?.version == 4)
        draft.mode = .timer
        draft.mode = .manual
        let unchanged = try draft.makeInput(now: now)
        #expect(unchanged.id == entry.id && unchanged.start == entry.start && unchanged.end == entry.end)
        draft.end = Date(ms: now - 10 * minute)
        #expect(try draft.makeInput(now: now).end == thisMinute - 10 * minute)
    }

    @Test func stoppingARunningTimer() throws {
        let entry = makeEntry(.sleep, start: now - 30 * minute) { $0.running = true }
        let draft = draft(.sleep, entry)
        #expect(draft.canStop)
        let running = try draft.makeInput(now: now)
        #expect(running.isRunning && running.end == nil)
        let stopped = try draft.makeInput(now: now, stop: true)
        #expect(stopped.running == nil && stopped.end == now)
    }

    @Test func unitsConvertAndAnUneditedValueIsPreserved() throws {
        var bottle = draft(.feed, units: .us)
        bottle.method = .bottle
        bottle.amount = "2,5"
        #expect(try bottle.makeInput(now: now).amountMl == 73.934)

        let feed = makeEntry(.feed, start: now) { $0.method = .bottle; $0.amountMl = 74 }
        var edited = draft(.feed, feed, units: .us)
        #expect(edited.amount == "2.5")
        #expect(try edited.makeInput(now: now).amountMl == 74)
        edited.amount = "3"
        #expect(try edited.makeInput(now: now).amountMl == 88.721)

        let growth = makeEntry(.growth, start: now) { $0.weightG = 4490; $0.lengthCm = 55; $0.headCm = 36.35 }
        for units in Units.allCases {
            let input = try draft(.growth, growth, units: units).makeInput(now: now)
            #expect(input.weightG == 4490 && input.lengthCm == 55 && input.headCm == 36.35)
        }
        #expect(draft(.growth, growth, units: .us).pounds == "9")
        #expect(draft(.growth, growth, units: .us).ounces == "14.38")
        #expect(draft(.growth, growth).kilograms == "4.49")

        let fever = makeEntry(.temperature, start: now) { $0.tempC = 37.777 }
        #expect(try draft(.temperature, fever, units: .us).makeInput(now: now).tempC == 37.777)
    }

    @Test func anOptionalEndShowsWhenItMatters() throws {
        var draft = draft(.feed)
        draft.method = .bottle
        draft.amount = "90"
        #expect(!draft.showsOptionalEnd)
        #expect(draft.nextFeedDue == now + 120 * minute)
        draft.newborn = true
        draft.countFrom = .end
        #expect(draft.showsOptionalEnd)
        #expect(try draft.makeInput(now: now).end == nil)
        draft.start = Date(ms: now - 30 * minute)
        draft.optionalEnd = Date(ms: now - 5 * minute)
        #expect(try draft.makeInput(now: now).end == thisMinute - 5 * minute)
        #expect(draft.nextFeedDue == thisMinute + 115 * minute)

        let timed = makeEntry(.feed, start: now - 30 * minute) { $0.method = .bottle; $0.amountMl = 90; $0.end = now - 5 * minute }
        #expect(try self.draft(.feed, timed).makeInput(now: now).end == now - 5 * minute)

        var nursing = self.draft(.feed, timed)
        nursing.method = .nursing
        nursing.mode = .timer
        #expect(nursing.nextFeedDue == now + 90 * minute)
        nursing.countFrom = .end
        #expect(nursing.nextFeedDue == nil)
    }

    @Test func newbornChoicesAreSentOnlyWhenMoved() throws {
        let mode = NewbornMode(enabled: true, from: .end, minutes: 150)
        var draft = draft(.feed, newborn: mode)
        #expect(draft.newborn)
        var input = try draft.makeInput(now: now)
        // Another caregiver may have changed the schedule, and the server knows the current one.
        #expect(input.nextFeed == nil && input.newbornEnabled == nil)
        #expect(try JSON(encoding: input)["newbornEnabled"] == nil)

        draft.newborn = false
        input = try draft.makeInput(now: now)
        #expect(input.nextFeed == nil && input.newbornEnabled == false)

        draft = self.draft(.feed, newborn: mode)
        draft.newborn = true
        #expect(try draft.makeInput(now: now).newbornEnabled == nil)
        draft.countFrom = .start
        #expect(try draft.makeInput(now: now).nextFeed == FeedTiming(from: .start, minutes: 150))
        draft = self.draft(.feed, newborn: NewbornMode(enabled: false, from: .end, minutes: 150))
        draft.newborn = true
        #expect(try draft.makeInput(now: now).nextFeed == FeedTiming(from: .end, minutes: 150))

        let own = makeEntry(.feed, start: now) { $0.method = .solids; $0.food = "Oats"; $0.nextFeed = FeedTiming(from: .start, minutes: 90) }
        #expect(self.draft(.feed, own, newborn: mode).timing == FeedTiming(from: .start, minutes: 90))
    }

    @Test func anOpenFormFollowsTheFamilyUntilSomethingIsChosen() throws {
        let start120 = NewbornMode(enabled: true, from: .start, minutes: 120), end180 = NewbornMode(enabled: true, from: .end, minutes: 180)
        var draft = draft(.feed, newborn: start120)
        draft.follow(end180)
        #expect(draft.timing == feedTiming(end180))
        #expect(try draft.makeInput(now: now).nextFeed == nil, "Following is not a choice")
        draft.countFrom = .start
        draft.intervalMinutes = "120"
        #expect(try draft.makeInput(now: now).nextFeed == feedTiming(start120), "Choosing the old schedule is one")
        draft.follow(NewbornMode(enabled: true, from: .end, minutes: 240))
        #expect(draft.timing == feedTiming(start120))
    }

    @Test func anOpenFormFollowsTheSwitchWithoutMovingIt() throws {
        let on = NewbornMode(enabled: true, from: .start, minutes: 120), off = NewbornMode(enabled: false, from: .start, minutes: 120)
        var draft = draft(.feed, newborn: on)
        draft.intervalMinutes = ""
        draft.follow(off)
        var input = try draft.makeInput(now: now) // The empty interval is hidden, so it can't be an error.
        #expect(!draft.newborn && input.nextFeed == nil && input.newbornEnabled == nil)

        draft = self.draft(.feed, newborn: off)
        draft.follow(on)
        #expect(draft.newborn && !draft.newbornMoved)
        draft.newborn = false
        input = try draft.makeInput(now: now)
        #expect(draft.newbornMoved && input.newbornEnabled == false)
        draft.follow(off)
        draft.follow(on)
        #expect(!draft.newborn, "A moved switch stays")

        let own = makeEntry(.feed, start: now) { $0.method = .solids; $0.food = "Oats"; $0.nextFeed = FeedTiming(from: .start, minutes: 90) }
        draft = self.draft(.feed, own, newborn: on)
        draft.follow(NewbornMode(enabled: true, from: .end, minutes: 240))
        #expect(try draft.timing == own.nextFeed && draft.makeInput(now: now).nextFeed == own.nextFeed)
    }

    @Test func aCustomIntervalIsTypedText() throws {
        var draft = draft(.feed, newborn: NewbornMode(enabled: true, from: .start, minutes: 120))
        #expect(draft.intervalMinutes == "120" && draft.nextFeedDue == now + 120 * minute)
        draft.intervalMinutes = " 95 "
        #expect(try draft.makeInput(now: now).nextFeed == FeedTiming(from: .start, minutes: 95))
        for (text, message) in [
            ("", "Choose a whole number of minutes for the next feed."), ("90.5", "Choose a whole number of minutes for the next feed."),
            ("abc", "Choose a whole number of minutes for the next feed."), ("0", "Check the time until the next feed (1–1440 minutes)."),
            ("1441", "Check the time until the next feed (1–1440 minutes)."),
        ] {
            draft.intervalMinutes = text
            #expect(draft.timing == nil && draft.nextFeedDue == nil, "\(text)")
            #expect(throws: UserError(message)) { try draft.makeInput(now: now) }
        }
        draft.newborn = false
        #expect(try draft.makeInput(now: now).nextFeed == nil)
    }

    // MARK: Editing

    /// Everything the server can hold for each shape of entry, with the parts the form doesn't show.
    var stored: [Entry] {
        let titled: (inout EntryFields) -> Void = { $0.title = "From a shortcut"; $0.note = "Kept" }
        return [
            makeEntry(.feed, start: now - 9 * minute) { titled(&$0); $0.method = .bottle; $0.amountMl = 74; $0.running = true },
            makeEntry(.feed, start: now - 9 * minute) { $0.method = .bottle; $0.amountMl = 0.01 },
            makeEntry(.feed, start: now - 9 * minute) { $0.method = .bottle; $0.amountMl = 74; $0.milk = Milk(rawValue: "goat"); $0.end = now - minute },
            makeEntry(.feed, start: now - 9 * minute) { titled(&$0); $0.method = .nursing; $0.side = Side(rawValue: "middle"); $0.running = true },
            makeEntry(.feed, start: now - 9 * minute) { $0.method = .nursing; $0.side = .right; $0.end = now - minute; $0.nextFeed = FeedTiming(from: .end, minutes: 45) },
            makeEntry(.feed, start: now - 9 * minute) { $0.method = .solids; $0.food = "Oats" },
            makeEntry(.feed, start: now - 9 * minute) { $0.method = FeedMethod(rawValue: "tube"); $0.amountMl = 30; $0.food = "Fortified" },
            makeEntry(.pump, start: now - 9 * minute) { titled(&$0); $0.amountMl = 60 },
            makeEntry(.pump, start: now - 9 * minute) { $0.running = true },
            makeEntry(.pump, start: now - 9 * minute) { $0.end = now - minute },
            makeEntry(.diaper, start: now - 9 * minute) { titled(&$0); $0.diaper = .wet; $0.color = "Mustard" },
            makeEntry(.diaper, start: now + 3 * minute) { $0.diaper = Diaper(rawValue: "leaky") },
            makeEntry(.sleep, start: now - 9 * minute) { titled(&$0); $0.end = now - minute },
            makeEntry(.tummy, start: now - 9 * minute) { titled(&$0); $0.running = true },
            makeEntry(.growth, start: now - 9 * minute) { titled(&$0); $0.weightG = 2047; $0.headCm = 36.35 },
            makeEntry(.growth, start: now - 9 * minute) { $0.weightG = 0.02 },
            makeEntry(.temperature, start: now - 9 * minute) { titled(&$0); $0.tempC = 37.777 },
            makeEntry(.medicine, start: now - 9 * minute) { $0.title = "Vitamin D" },
            makeEntry(.vaccine, start: now + 90_000 * minute) { $0.title = "Hepatitis B"; $0.dose = "1st" },
            makeEntry(.milestone, start: now - 9 * minute, hasPhoto: true),
            makeEntry(.visit, start: now - 9 * minute) { $0.note = "Kept" },
        ]
    }

    @Test(arguments: Units.allCases, [false, true]) func anUntouchedEditSendsBackWhatWasStored(units: Units, newborn: Bool) throws {
        for entry in stored {
            let draft = draft(entry.kind, entry, units: units, newborn: NewbornMode(enabled: newborn, from: .start, minutes: 120))
            let input = try draft.makeInput(now: now)
            #expect(input == LogEntryInput(entry.fields), "\(entry.kind) \(units)")
        }
    }

    @Test func absentChoicesStayAbsentUntilPicked() throws {
        let bottle = makeEntry(.feed, start: now) { $0.method = .bottle; $0.amountMl = 74 }
        var draft = draft(.feed, bottle)
        #expect(draft.milk == nil && draft.side == nil)
        draft.note = "Warm"
        #expect(try draft.makeInput(now: now).milk == nil)
        draft.milk = .formula
        #expect(try draft.makeInput(now: now).milk == .formula)

        var pump = self.draft(.pump, makeEntry(.pump, start: now) { $0.amountMl = 60 })
        #expect(pump.side == nil)
        pump.side = .left
        #expect(try pump.makeInput(now: now).side == .left)
    }

    @Test func aRunningBottleCanBeStoppedOrGivenAnEnd() throws {
        let entry = makeEntry(.feed, start: now - 30 * minute) { $0.method = .bottle; $0.amountMl = 74; $0.running = true }
        var draft = draft(.feed, entry)
        #expect(draft.canStop && draft.timer)
        let stopped = try draft.makeInput(now: now, stop: true)
        #expect(stopped.running == nil && stopped.end == now)
        draft.optionalEnd = Date(ms: now - 5 * minute)
        let ended = try draft.makeInput(now: now)
        #expect(ended.running == nil && ended.end == thisMinute - 5 * minute)
    }

    @Test func aChosenEndFollowsTheMethod() throws {
        let running = makeEntry(.feed, start: now - 30 * minute) { $0.method = .nursing; $0.side = .left; $0.running = true }
        var draft = draft(.feed, running)
        draft.mode = .manual
        draft.end = Date(ms: now - 5 * minute)
        draft.method = .bottle
        draft.amount = "60"
        #expect(draft.showsOptionalEnd && !draft.timer && !draft.canStop)
        var input = try draft.makeInput(now: now)
        #expect(input.running == nil && input.end == thisMinute - 5 * minute)

        // Clearing the end doesn't start the timer again either.
        draft.optionalEnd = nil
        input = try draft.makeInput(now: now)
        #expect(input.running == nil && input.end == nil)

        // Back to nursing with another end, and then with the timer still running.
        draft.optionalEnd = Date(ms: now - 8 * minute)
        draft.method = .nursing
        input = try draft.makeInput(now: now)
        #expect(draft.mode == .manual && input.running == nil && input.end == thisMinute - 8 * minute)
        draft.mode = .timer
        draft.method = .solids
        draft.food = "Oats"
        input = try draft.makeInput(now: now)
        #expect(draft.canStop && input.isRunning && input.end == nil)

        var new = self.draft(.feed)
        new.mode = .manual
        new.method = .bottle
        new.amount = "60"
        #expect(try new.makeInput(now: now).end == thisMinute)
        #expect(try { new = self.draft(.feed); new.method = .bottle; new.amount = "60"; return try new.makeInput(now: now) }().running == nil)
    }

    @Test func aStoredTimeFromAFastClockDoesNotBlockTheOther() throws {
        let entry = makeEntry(.sleep, start: now - 30 * minute, by: "m2") { $0.end = now + 4 * minute }
        var draft = draft(.sleep, entry)
        draft.start = Date(ms: now - 40 * minute)
        let input = try draft.makeInput(now: now)
        #expect(input.start == thisMinute - 40 * minute && input.end == entry.end)
        let late = UserError("End time must be after the start and no later than now.")
        #expect(throws: late) { try draft.makeInput(now: now - 2 * minute) }
        draft.end = Date(ms: now + 3 * minute)
        #expect(throws: late) { try draft.makeInput(now: now) }

        let ahead = makeEntry(.feed, start: now + 3 * minute, by: "m2") { $0.method = .bottle; $0.amountMl = 60; $0.end = now + 4 * minute }
        draft = self.draft(.feed, ahead)
        draft.optionalEnd = nil
        #expect(try draft.makeInput(now: now).start == ahead.start)
        draft.start = Date(ms: now + 2 * minute)
        #expect(throws: UserError("Choose a time that has already passed.")) { try draft.makeInput(now: now) }
    }

    @Test func changingTheMethodDropsWhatBelongedToTheOldOne() throws {
        let entry = makeEntry(.feed, start: now - 30 * minute) {
            $0.method = .bottle; $0.amountMl = 74; $0.milk = .breast; $0.title = "Night"; $0.end = now - 20 * minute
        }
        var draft = draft(.feed, entry)
        draft.method = .nursing
        #expect(throws: UserError("Choose a side.")) { try draft.makeInput(now: now) }
        draft.side = .left
        let input = try draft.makeInput(now: now)
        #expect(input.amountMl == nil && input.milk == nil && input.side == .left)
        #expect(input.title == "Night" && input.end == entry.end)

        var diaper = self.draft(.diaper, makeEntry(.diaper, start: now) { $0.diaper = .dirty; $0.color = "Mustard" })
        diaper.diaper = .wet
        #expect(try diaper.makeInput(now: now).color == nil)
    }

    @Test func movingTheNewbornChoicesChangesTheStoredTiming() throws {
        let entry = makeEntry(.feed, start: now) { $0.method = .solids; $0.food = "Oats" }
        var draft = draft(.feed, entry, newborn: NewbornMode(enabled: true, from: .start, minutes: 120))
        #expect(try draft.makeInput(now: now).nextFeed == nil)
        draft.intervalMinutes = "150"
        #expect(try draft.makeInput(now: now).nextFeed == FeedTiming(from: .start, minutes: 150))
        draft = self.draft(.feed, entry)
        draft.newborn = true
        let input = try draft.makeInput(now: now)
        #expect(input.nextFeed == FeedTiming(from: .start, minutes: 120) && input.newbornEnabled == true)
    }

    @Test func onlyPumpingCanSkipTheTimer() throws {
        #expect(draft(.pump).availableModes == [.timer, .manual, .amount])
        for kind in [Kind.sleep, .tummy, .feed] { #expect(draft(kind).availableModes == [.timer, .manual]) }
        #expect(draft(.diaper).availableModes.isEmpty)
        for (kind, message) in [
            (Kind.sleep, "Enter a duration or start the timer."), (.tummy, "Enter a duration or start the timer."),
            (.feed, "Enter a nursing duration or start the timer."),
        ] {
            var draft = draft(kind)
            draft.mode = .amount
            #expect(throws: UserError(message)) { try draft.makeInput(now: now) }
        }
    }

    @Test func aRetryResendsTheSamePayload() throws {
        var draft = draft(.note, newborn: NewbornMode(enabled: true, from: .start, minutes: 90))
        draft.title = "Smile"
        draft.photo = .replace(Data([255, 216, 255, 217]))
        var feed = self.draft(.feed)
        feed.newborn = true
        feed.mode = .manual
        for draft in [draft, feed] {
            let first = try JSON(encoding: draft.makeInput(now: now))
            #expect(try JSON(encoding: draft.makeInput(now: now + 7 * minute)) == first)
        }
        #expect(self.draft(.note).id != draft.id)
        #expect(UUID(uuidString: draft.id) != nil)
    }

    @Test func aPhotoIsKeptRemovedOrReplaced() throws {
        let entry = makeEntry(.milestone, start: now, hasPhoto: true)
        var draft = draft(.milestone, entry)
        #expect(draft.hasPhoto)
        #expect(try JSON(encoding: draft.makeInput(now: now))["photo"] == nil)
        draft.photo = .replace(Data([255, 216]))
        #expect(try JSON(encoding: draft.makeInput(now: now))["photo"] == .string("data:image/jpeg;base64,/9g="))
        draft.photo = .remove
        #expect(!draft.hasPhoto)
        #expect(throws: UserError("Add a title, note, or photo.")) { try draft.makeInput(now: now) }
        draft.note = " First laugh \n"
        let json = try JSON(encoding: draft.makeInput(now: now))
        #expect(json["photo"] == .null && json["note"] == .string("First laugh"))
    }

    @Test func hiddenFieldsAreLeftOut() throws {
        var diaper = draft(.diaper)
        diaper.color = "Mustard"
        #expect(try JSON(encoding: diaper.makeInput(now: now)) == .object([
            "id": .string(diaper.id), "kind": .string("diaper"), "start": .number(Double(now)), "diaper": .string("wet"),
        ]))
        diaper.diaper = .both
        #expect(try diaper.makeInput(now: now).color == "Mustard")

        var pump = draft(.pump)
        pump.mode = .amount
        pump.amount = "60"
        let input = try pump.makeInput(now: now)
        #expect(input.amountMl == 60 && input.running == nil && input.end == nil && input.side == .both)
    }

    @Test func messages() {
        func message(_ kind: Kind, units: Units = .metric, _ change: (inout EntryDraft) -> Void) -> String? {
            var draft = draft(kind, units: units)
            change(&draft)
            do { _ = try draft.makeInput(now: now) } catch { return errorMessage(error) }
            return nil
        }
        let future = Date(ms: now + 5 * minute)
        #expect(message(.diaper) { $0.start = future } == "Choose a time that has already passed.")
        #expect(message(.visit) { $0.start = future; $0.title = "Checkup" } == nil)
        let end = "End time must be after the start and no later than now."
        #expect(message(.sleep) { $0.mode = .manual; $0.end = future } == end)
        #expect(message(.sleep) { $0.mode = .manual; $0.end = $0.start } == end)
        #expect(message(.feed) { $0.method = .bottle } == "Enter the amount of milk.")
        #expect(message(.feed) { $0.method = .bottle; $0.amount = "0" } == "Enter the amount of milk.")
        #expect(message(.feed) { $0.method = .bottle; $0.amount = "1.2.3" } == "Check the bottle amount.")
        #expect(message(.feed) { $0.method = .solids; $0.food = "  " } == "Enter a food.")
        #expect(message(.pump) { $0.mode = .amount } == "Enter the amount of milk.")
        #expect(message(.pump) { _ in } == nil)
        #expect(message(.growth) { _ in } == "Add at least one measurement.")
        #expect(message(.growth, units: .us) { $0.pounds = "7"; $0.ounces = "16" } == "Check the weight.")
        #expect(message(.growth) { $0.length = "-5" } == "Check the length.")
        #expect(message(.temperature) { _ in } == "Check the temperature.")
        #expect(message(.medicine) { $0.note = "At noon" } == "Enter a name.")
        for kind in [Kind.milestone, .visit, .note] { #expect(message(kind) { _ in } == "Add a title, note, or photo.") }
    }

    /// What the server would refuse, because the demo has no server.
    @Test func limits() {
        func message(_ kind: Kind, _ change: (inout EntryDraft) -> Void) -> String? {
            var draft = draft(kind)
            change(&draft)
            do { _ = try draft.makeInput(now: now) } catch { return errorMessage(error) }
            return nil
        }
        func bottle(_ amount: String) -> String? { message(.feed) { $0.method = .bottle; $0.amount = amount } }
        #expect(bottle("5000") == nil && bottle("5000.1") == "Check the bottle amount.")
        #expect(bottle("0.001") == nil && bottle("0.0009") == "Check the bottle amount.")
        #expect(message(.note) { $0.note = "a\0b" } == "Use up to 4000 characters for note.")
        #expect(message(.medicine) { $0.title = "a\0b" } == "Use up to 200 characters for title.")
        for (ounces, expected) in [("15.999", nil), ("15.9991", "Check the weight.")] {
            var growth = EntryDraft(kind: .growth, state: makeState(units: .us), now: now)
            growth.ounces = ounces
            #expect((try? growth.makeInput(now: now)) == nil ? expected != nil : expected == nil)
        }
        #expect(message(.pump) { $0.amount = "0" } == "Check the pumped amount.")
        #expect(message(.growth) { $0.kilograms = "250" } == nil)
        #expect(message(.growth) { $0.kilograms = "251" } == "Check the weight.")
        #expect(message(.growth) { $0.kilograms = "0"; $0.length = "50" } == "Check the weight.")
        #expect(message(.growth) { $0.length = "301" } == "Check the length.")
        #expect(message(.growth) { $0.head = "151" } == "Check the head size.")
        #expect(message(.temperature) { $0.temperature = "10" } == "Check the temperature.")
        #expect(message(.temperature) { $0.temperature = "55" } == nil)
        #expect(message(.temperature) { $0.temperature = "55.1" } == "Check the temperature.")
        #expect(message(.note) { $0.note = String(repeating: "a", count: 4000) + "\n" } == nil)
        #expect(message(.note) { $0.note = String(repeating: "a", count: 4001) } == "Use up to 4000 characters for note.")
        #expect(message(.note) { $0.title = String(repeating: "👶", count: 101) } == "Use up to 200 characters for title.")
        #expect(message(.feed) { $0.method = .solids; $0.food = String(repeating: "a", count: 201) } == "Use up to 200 characters for a food.")
        #expect(message(.visit) { $0.title = "Checkup"; $0.start = Date(ms: 4_102_444_800_000 + minute) } == "Check the date and time.")
        #expect(message(.note) { $0.photo = .replace(Data(count: 3_145_728)) } == nil)
        #expect(message(.note) { $0.photo = .replace(Data(count: 3_145_729)) } == "Photos must be under 3 MB.")
    }
}
