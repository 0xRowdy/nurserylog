import Foundation
import Testing
@testable import NurseryLogCore

/// What the fixtures leave out.
@Suite struct FormatTests {
    let calendar = Fixture.calendar
    let now = 1_793_647_230_000 // 2 November 2026, 14:20 in New York.

    @Test func datesFollowTheLocaleAndZone() {
        func texts(_ identifier: String) -> [String] {
            let locale = Locale(identifier: identifier)
            return [
                Format.time(now, calendar, locale: locale), Format.shortDate(now, calendar, locale: locale), Format.fullDate(now, calendar, locale: locale),
            ].map { $0.replacing("\u{202F}", with: " ") }
        }
        #expect(texts("en_US") == ["2:20 PM", "Nov 2", "Nov 2, 2026"])
        #expect(texts("de_DE") == ["14:20", "2. Nov.", "2. Nov. 2026"])
    }

    @Test func storedDatesStayGregorian() {
        var buddhist = Calendar(identifier: .buddhist)
        buddhist.timeZone = calendar.timeZone
        #expect(Format.dateKey(now, buddhist) == "2026-11-02")
        #expect(Format.startOfDate("2026-11-02", buddhist) == localDay(now, calendar))
        #expect(Format.age("2026-09-20", now: now, buddhist) == "6 weeks old")
        for text in ["", "2026-02-31", "2026-13-01", "20261102", "2026-11-2"] { #expect(Format.startOfDate(text, calendar) == nil) }
    }

    @Test func wordsAndChartValues() {
        #expect(Format.plural(1, "bottle") == "1 bottle" && Format.plural(3, "bottle") == "3 bottles")
        #expect(Format.spokenDuration(45) == "45 min" && Format.spokenDuration(90) == "1 h 30 min")
        #expect([Format.volumeUnit(.us), Format.weightUnit(.us), Format.lengthUnit(.us), Format.temperatureUnit(.us)] == ["fl oz", "lb", "in", "°F"])
        #expect([Format.volumeUnit(.metric), Format.weightUnit(.metric), Format.lengthUnit(.metric), Format.temperatureUnit(.metric)] == ["ml", "kg", "cm", "°C"])
        #expect(Format.weightToChart(4500, .metric) == 4.5)
        #expect(abs(Format.weightToChart(4535.9237, .us) - 10) < 0.0001)
        #expect(Format.volumeToDisplay(88.7, .metric, places: nil) == 88.7)
    }

    @Test func numbersNeverUseAnExponent() {
        #expect(Format.number(0.00002) == "0.00002" && Format.number(1e-7) == "0.0000001" && Format.number(1.5e-6) == "0.0000015")
        #expect(Format.number(2) == "2" && Format.number(-0.0) == "0" && Format.number(3.40785) == "3.40785")
    }

    @Test func profilesFollowTheServer() throws {
        func check(_ name: String, _ birthDate: String) -> String? {
            do { _ = try babyProfile(Baby(name: name, birthDate: birthDate, units: .us), now: now) } catch { return errorMessage(error) }
            return nil
        }
        #expect(try babyProfile(Baby(name: " Riley\n", birthDate: "2026-09-20", units: .us), now: now).name == "Riley")
        #expect(check(" ", "2026-09-20") == "Enter a baby name.")
        #expect(check(String(repeating: "a", count: 61), "2026-09-20") == "Use up to 60 characters for a baby name.")
        #expect(check("a\0", "2026-09-20") == "Use up to 60 characters for a baby name.")
        for date in ["", "2026-02-31", "1899-12-31", "2026-11-04", "20 Sep 2026"] { #expect(check("Riley", date) == "Enter a valid birth date.", "\(date)") }
        // It is 19:20 UTC, so the next day has begun where clocks are 14 hours ahead.
        #expect(check("Riley", "2026-11-03") == nil && check("Riley", "1900-01-01") == nil)
    }
}
