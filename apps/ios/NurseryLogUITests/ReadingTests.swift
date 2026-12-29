import XCTest

/// Finding things in a week of care. The expected numbers come from the server's own journal.
final class ReadingTests: NurseryLogTestCase {
    func testJournalTrendsGrowthAndReport() throws {
        try signIn(to: .family)
        let entries = try server.state().entries
        let diapers = entries.filter { $0.kind == "diaper" }
        func day(_ offset: Int) -> Date { Calendar.current.date(byAdding: .day, value: offset, to: .now)! }
        func diaperCount(on day: Date) -> Int { diapers.count { Calendar.current.isDate($0.date, inSameDayAs: day) } }

        app.open(.journal)
        step("Search") {
            app.find("\(entries.count) entries")
            app.type("the park\n", into: "journal-search")
            app.find("1 entry")
            app.find("entry-row", containing: "First walk outside")
            app.tap("Clear filters")
            app.find("\(entries.count) entries")
        }
        step("Filter by activity and date") {
            app.choose("Diaper", from: "journal-kind")
            app.find("\(diapers.count) entries")
            app.tap("journal-date")
            app.pickDay(day(-1))
            app.find("\(diaperCount(on: day(-1))) entries")
            app.tap("journal-date")
            app.tap("Show all dates")
            app.find("\(diapers.count) entries")
            app.tap("Clear filters")
            app.find("\(entries.count) entries")
        }

        app.open(.trends)
        step("Trends by metric, range and day") {
            func date(_ day: Date) -> String { day.formatted(.dateTime.month(.abbreviated).day().year()) }
            app.choose("Diapers", from: "trends-metric")
            app.choose("Last 14 days", from: "trends-range")
            app.find("chart", containing: "Diapers per day")
            app.find(containing: "\(diapers.count) diapers logged in 14 days.")
            app.tap("Previous day")
            app.find(containing: "\(date(day(-1))), \(diaperCount(on: day(-1))) diapers")
            app.element("chart").buttons[date(day(-3))].tap()
            app.find(containing: "\(date(day(-3))), \(diaperCount(on: day(-3))) diapers")
        }
        step("Growth") {
            app.tap("insights-growth")
            app.tap("choice-headCm")
            app.find("chart", containing: "Head circumference in in. 5 measurements")
        }
        step("A report whose dates are reversed can’t be printed") {
            app.tap("insights-report")
            app.find("Care totals")
            XCTAssertTrue(app.element("report-print").isEnabled)
            app.datePickers["Through"].tap()
            app.pickDay(day(-7)) // The report starts six days ago.
            app.find(containing: "with the start date first.")
            XCTAssertFalse(app.element("report-print").isEnabled)
            XCTAssertFalse(app.element("Care totals").exists)
        }
    }
}
