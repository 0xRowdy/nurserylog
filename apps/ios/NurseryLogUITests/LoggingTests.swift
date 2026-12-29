import XCTest

final class LoggingTests: NurseryLogTestCase {
    func testEachKindIsStoredAsTyped() throws {
        try signIn(to: .empty)

        try step("A nursing timer from start to finish") {
            app.tap("quick-feed")
            app.tap("choice-right")
            app.save()
            app.find("last-feed", containing: "Active feed")
            let started = try server.state().only("feed")
            XCTAssertEqual(started.method, "nursing")
            XCTAssertEqual(started.side, "right")
            XCTAssertEqual(started.running, true)
            XCTAssertNil(started.end)

            if #available(iOS 26.1, *) { app.tap("timer-accessory") } else { app.tap("timer-feed") }
            app.tap("entry-stop")
            app.waitUntilGone("entry-stop")
            app.waitUntilGone("timer-accessory")
            app.find("last-feed", containing: "Last feed")
            let finished = try server.state().only("feed")
            XCTAssertNil(finished.running)
            XCTAssertEqual(finished.start, started.start)
            XCTAssertGreaterThan(try XCTUnwrap(finished.end), started.start)
        }
        try step("A bottle in US units") {
            app.tap("quick-feed")
            app.tap("choice-bottle")
            app.choose("Formula", from: "Milk")
            app.type("3.25", into: "field-amount")
            app.save()
            app.find("last-feed", containing: "3.25")
            let bottle = try XCTUnwrap(server.state().entries.first)
            XCTAssertEqual(bottle.method, "bottle")
            XCTAssertEqual(bottle.amountMl, 96.114)
            XCTAssertEqual(bottle.milk, "formula")
        }
        try step("A decimal typed with Arabic digits") {
            app.tap("quick-pump")
            app.tap("choice-amount")
            app.type("١٫٥", into: "field-amount")
            app.save()
            let pump = try server.state().only("pump")
            XCTAssertEqual(pump.amountMl, 44.36, "1.5 fl oz, not 15")
            XCTAssertEqual(pump.side, "both")
        }
        try step("A diaper") {
            app.tap("quick-diaper")
            app.tap("choice-dirty")
            app.type("Yellow", into: "Stool color · Optional")
            app.save()
            let diaper = try server.state().only("diaper")
            XCTAssertEqual(diaper.diaper, "dirty")
            XCTAssertEqual(diaper.color, "Yellow")
        }
        try step("A sleep with a start and an end") {
            app.tap("quick-sleep")
            app.tap("choice-manual")
            app.save()
            let sleep = try server.state().only("sleep")
            XCTAssertEqual(try XCTUnwrap(sleep.end) - sleep.start, 3_600_000)
        }
        try step("Growth, from the picker") {
            app.tap("quick-more")
            app.tap("pick-growth")
            app.type("9", into: "Weight (lb)")
            app.type("6.5", into: "Plus ounces")
            app.type("21.5", into: "Length (in)")
            app.save()
            let growth = try server.state().only("growth")
            XCTAssertEqual(growth.weightG, 4266.6)
            XCTAssertEqual(growth.lengthCm, 54.61)
        }
        try step("A medicine") {
            app.tap("log-activity")
            app.tap("pick-medicine")
            app.type("Vitamin D", into: "field-title")
            app.type("1 drop", into: "Dose · Optional")
            app.save()
            let medicine = try server.state().only("medicine")
            XCTAssertEqual(medicine.title, "Vitamin D")
            XCTAssertEqual(medicine.dose, "1 drop")
        }
        try step("A note") {
            app.tap("quick-more")
            app.tap("pick-note")
            app.type("Slept through the storm", into: "field-note")
            app.save()
            app.find("entry-row", containing: "Slept through the storm")
            XCTAssertEqual(try server.state().only("note").note, "Slept through the storm")
        }
    }
}
