import XCTest

/// Two caregivers change the same journal. This phone belongs to Sam unless a test says otherwise.
final class SharingTests: NurseryLogTestCase {
    func testTimersPassBetweenCaregivers() throws {
        try signIn(to: .empty)
        try step("Alex’s entry appears by itself") {
            try server.partnerSaves(Entry(kind: "diaper", diaper: "wet"))
            app.find("entry-row", containing: "Alex")
        }
        try step("A timer Alex starts counts at once") {
            try server.partnerSaves(Entry(kind: "sleep", running: true))
            app.find("timer-sleep")
            XCTAssertTrue(app.element("Sleeping now").waitForExistence(timeout: 3), "Not only once the minute is over")
            try server.partnerFinishes("sleep")
            app.waitUntilGone("timer-sleep")
        }
        try step("Alex finishes a timer started here") {
            app.tap("quick-sleep")
            app.save()
            app.find("timer-sleep")
            try server.partnerFinishes("sleep")
            app.waitUntilGone("timer-sleep")
            app.find("last-sleep", containing: "Last sleep")
        }
        try step("Alex finishes a timer whose form is open here") {
            app.tap("quick-feed")
            app.save()
            app.tap("timer-feed")
            app.find("entry-stop")
            try server.partnerFinishes("feed")
            app.find("form-error", containing: "Alex finished this timer. Reopen the entry to change it.")
            XCTAssertFalse(app.element("entry-stop").exists)
            XCTAssertFalse(app.element("entry-save").exists)
            app.tap("entry-reopen")
            app.find("entry-save", containing: "Save changes")
            XCTAssertEqual(try server.state().only("feed").version, 2, "Only Alex’s change was stored")
        }
    }

    /// On iOS 26 a lazy stack could lay out Today forever when an entry arrived, which froze the app.
    /// It took rows of different heights and the edge of the screen at a certain row, so the page moves a little between entries.
    func testTodayKeepsAnsweringWhileEntriesArrive() throws {
        animates = true
        XCUIDevice.shared.orientation = .portrait
        try signIn(to: .newborn, ["-nl-appearance", "light", "-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryL"])
        try server.partnerSaves(Entry(kind: "sleep", running: true))
        app.find("timer-sleep")
        app.turnOnAlerts()

        func bottleArrives(note: String? = nil) throws {
            try server.partnerSaves(Entry(
                kind: "feed", note: note, method: "bottle", nextFeed: .init(from: "start", minutes: 120), amountMl: 80))
        }
        try step("While Family is open") {
            for _ in 1...6 {
                app.open(.family)
                app.find("family-newborn")
                try bottleArrives()
                app.open(.today)
                app.find("last-feed", containing: "Just now")
            }
            XCTAssertFalse(app.element("feed-alerts").exists)
        }
        try step("While Today is open") {
            for round in 1...10 {
                try bottleArrives(note: round.isMultiple(of: 2) ? "Bottle \(round)" : nil)
                app.nudgeUp()
                if round.isMultiple(of: 2) { app.find("entry-row", containing: "Bottle \(round)") }
            }
            app.tap("log-activity")
            app.find("pick-feed")
        }
    }

    func testEditingAStaleEditAndDeleting() throws {
        try signIn(to: .empty)
        var entry = Entry(kind: "diaper", diaper: "wet")
        try server.partnerSaves(entry)

        try step("An edit names its editor") {
            app.tap("entry-row")
            app.tap("choice-dirty")
            app.save()
            app.find("entry-row", containing: "Alex · Edited by Sam")
            XCTAssertEqual(try server.state().only("diaper").diaper, "dirty")
        }
        try step("A form that Alex overtook can’t be saved") {
            app.tap("entry-row")
            app.type("From Sam", into: "field-note")
            entry.note = "From Alex"
            try server.partnerSaves(entry)
            app.find("form-error", containing: "Alex changed this entry. Reopen it before saving.")
            XCTAssertFalse(app.element("entry-save").exists)
            app.tap("entry-reopen")
            app.alerts.buttons["Reopen"].tap()
            app.find("field-note", containing: "From Alex")
            XCTAssertEqual(try server.state().only("diaper").note, "From Alex")
        }
        try step("Deleting asks first") {
            app.tap("entry-delete", toShow: "entry-delete-confirm")
            app.tap("entry-delete-confirm")
            app.waitUntilGone("entry-row")
            XCTAssertEqual(try server.state().entries, [])
        }
    }

    /// Signs in as Alex, who logged the entries, so that the last editor stays the same too.
    func testSavingAnUntouchedFormInventsNothing() throws {
        try signIn(to: .empty, as: \.partner)
        let bottleWithoutMilk = Entry(kind: "feed", method: "bottle", amountMl: 61.5)
        let pumpWithoutSide = Entry(kind: "pump", amountMl: 48.25)
        for (entry, title) in [(bottleWithoutMilk, "Bottle"), (pumpWithoutSide, "Pumping")] {
            try server.partnerSaves(entry)
            var expected = try server.state().only(entry.kind)
            app.element("entry-row", containing: title).tap()
            app.save()
            expected.version = 2
            XCTAssertEqual(try server.state().only(entry.kind), expected)
        }
    }

    func testASaveWhoseReplyIsLostIsStoredOnce() throws {
        try signIn(to: .empty)
        app.tap("quick-feed")
        app.tap("choice-bottle")
        app.type("2", into: "field-amount")
        try server.loseNextReply()
        app.tap("entry-save")
        app.find("form-error", containing: "Can’t reach your family server")
        XCTAssertEqual(try server.state().only("feed").version, 1, "The server already has it")

        app.save()
        XCTAssertEqual(try server.state().only("feed").version, 1)
    }

    func testSavingOfflineKeepsTheFormForARetry() throws {
        try signIn(to: .empty)
        app.tap("quick-feed")
        app.tap("choice-bottle")
        app.type("2", into: "field-amount")
        try server.setOffline(true)
        app.find("status", containing: "Reconnecting")
        app.tap("entry-save")
        app.find("form-error", containing: "Can’t reach your family server")
        app.find("field-amount", containing: "2")

        try server.setOffline(false)
        app.save()
        app.find("status", containing: "Synced")
        XCTAssertEqual(try server.state().only("feed").amountMl, 59.147)
    }
}
