import XCTest

final class NewbornTests: NurseryLogTestCase {
    func testCountdownFollowsTheNewestFeedAndItsSchedule() throws {
        try signIn(to: .newborn)
        app.find("next-feed", containing: "2h from feed start")
        app.find("feed-alerts")

        let custom = try step("A custom interval") {
            app.tap("quick-feed")
            app.tap("choice-bottle")
            app.choose("Custom", from: "Next feed after")
            app.type("95", into: "Interval in minutes")
            app.type("2", into: "field-amount")
            app.save()
            app.find("next-feed", containing: "1h 35m from feed start")
            app.find("next-feed", containing: "In 1h 3")
            let state = try server.state()
            XCTAssertEqual(state.newborn, .init(enabled: true, from: "start", minutes: 95))
            return try XCTUnwrap(state.entries.first)
        }

        try step("Alex’s newer schedule survives a form that was already open") {
            app.tap("quick-feed")
            app.tap("choice-bottle")
            app.type("3", into: "field-amount")
            // After the feed above and before the one in the form.
            try server.partnerSaves(Entry(
                kind: "feed", start: custom.start + 1, method: "bottle", nextFeed: .init(from: "end", minutes: 150), amountMl: 30))
            app.find("Next feed after", containing: "2h 30m")
            app.save()
            app.find("next-feed", containing: "2h 30m from logged time")
            let state = try server.state()
            XCTAssertEqual(state.newborn, .init(enabled: true, from: "end", minutes: 150))
            XCTAssertEqual(state.entries.first?.amountMl, 88.721)
            XCTAssertEqual(state.entries.first?.nextFeed, .init(from: "end", minutes: 150))
        }
    }

    func testARetryKeepsShowingTheScheduleItSends() throws {
        try signIn(to: .newborn)
        app.tap("quick-feed")
        app.tap("choice-bottle")
        app.choose("3h", from: "Next feed after")
        app.type("2", into: "field-amount")
        try server.loseNextReply()
        app.tap("entry-save")
        app.find("form-error")
        let mine = try XCTUnwrap(server.state().entries.first)
        XCTAssertEqual(mine.nextFeed, .init(from: "start", minutes: 180))

        try server.partnerSaves(Entry(
            kind: "feed", start: mine.start + 1, method: "bottle", nextFeed: .init(from: "end", minutes: 150), amountMl: 30))
        // Nothing on screen says that Alex's change arrived, because the form must not change.
        Thread.sleep(forTimeInterval: 2)
        app.find("Next feed after", containing: "3h")
        app.save()
        XCTAssertEqual(try server.state().newborn, .init(enabled: true, from: "end", minutes: 150), "The retry changed nothing")
    }
}
