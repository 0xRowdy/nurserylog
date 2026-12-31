import Foundation
import Testing
@testable import NurseryLogCore

@Suite struct ReportHTMLTests {
    let calendar = Fixture.calendar
    let locale = Locale(identifier: "en_US")
    let now = 1_793_647_230_000 // 2 November 2026, 14:20 in New York.
    let hour = 3_600_000

    func html(_ entries: [Entry], name: String = "Riley", units: Units = .us, includeNotes: Bool = false, from: String = "2026-11-01") -> String? {
        let baby = Baby(name: name, birthDate: "2026-09-20", units: units)
        let report = buildReport(entries, birthDate: baby.birthDate, from: from, through: "2026-11-02", now: now, calendar)
        return reportHTML(report, baby: baby, includeNotes: includeNotes, now: now, calendar, locale: locale)
    }

    @Test func showsWhatTheWebReportShows() throws {
        let entries = [
            makeEntry(.sleep, start: now - hour / 2) { $0.running = true },
            makeEntry(.feed, start: now - hour) { $0.method = .bottle; $0.milk = .breast; $0.amountMl = 90 },
            makeEntry(.feed, start: now - 2 * hour) { $0.method = .nursing; $0.side = .left; $0.end = now - 2 * hour + 1_200_000 },
            makeEntry(.diaper, start: now - 3 * hour) { $0.diaper = .both },
            makeEntry(.growth, start: now - 4 * hour) { $0.weightG = 4490; $0.lengthCm = 55 },
            makeEntry(.medicine, start: now - 5 * hour) { $0.title = "Vitamin D"; $0.dose = "1 drop" },
        ]
        let page = try #require(html(entries)?.replacing("\u{202F}", with: " "))
        for text in [
            "<h1>Pediatrician report</h1>", "<strong>Riley</strong>", "Born Sep 20, 2026", "Nov 1, 2026 – Nov 2, 2026",
            "Family log prepared Nov 2, 2026 at 2:20 PM (America/New_York). Running timers are included through this time.",
            "<dt>Feeds</dt><dd>2 total · 1 nursing · 1 bottle · 0 solids</dd>", "<dt>Nursing time</dt><dd>20m</dd>",
            "<dt>Bottle intake</dt><dd>3.04 fl oz</dd>", "<dt>Pumping</dt><dd>0 sessions</dd>",
            "<dt>Diapers</dt><dd>1 total · 1 wet · 1 dirty · 0 dry</dd>", "<dt>Sleep</dt><dd>30m</dd>", "<dt>Tummy time</dt><dd>—</dd>",
            "<th scope=\"row\">Nov 1</th><td>—</td><td>—</td><td>—</td><td>—</td><td>—</td><td>—</td>",
            "<th scope=\"row\">Nov 2</th><td>2</td><td>3.04 fl oz</td><td>1</td><td>1</td><td>1</td><td>30m</td>",
            "Weight 9 lb 14.4 oz · Length 21.65 in", "Medicine · Vitamin D · 1 drop", "Nov 2, 2026 · 9:20 AM",
        ] { #expect(page.contains(text), "\(text)") }
        #expect(!page.contains("Other notes and milestones"))
        #expect(html([])?.contains("None recorded in this period.") == true)
        #expect(html([], from: "2020-01-01") == nil)
    }

    @Test func repeatsTheTableHeadingsEveryFourWeeks() throws {
        let rows = try #require(html([], from: "2026-09-20")).split(separator: "\n").filter { $0.contains("<tr") }
        #expect(rows.count == 44 + 2)
        #expect(rows.indices.filter { rows[$0].contains("<th scope=\"col\">Sleep</th>") } == [0, 29])
    }

    @Test func stopsWhenItsTaskIsCancelled() async {
        let page = Task {
            withUnsafeCurrentTask { $0?.cancel() }
            return html([])
        }
        #expect(await page.value == nil)
    }

    @Test func escapesEverythingAFamilyCanType() throws {
        let attack = #"<script>alert("x")</script>&'"#
        let entries = [Kind.medicine, .vaccine, .visit, .milestone, .note, .temperature].map { kind in
            makeEntry(kind, start: now - hour) { $0.title = attack; $0.dose = attack; $0.note = attack; $0.tempC = 37 }
        } + [makeEntry(.diaper, start: now) { $0.color = attack; $0.note = attack }]
        let page = try #require(html(entries, name: attack, includeNotes: true))
        #expect(!page.contains("<script"))
        #expect(!page.contains(#"alert("x")"#))
        let escaped = page.ranges(of: "&lt;script&gt;alert(&quot;x&quot;)&lt;/script&gt;&amp;&#39;")
        #expect(escaped.count == 1 + 7 + 8, "The name, seven notes, and eight titles, doses and colors")
        #expect(!page.contains("http://") && !page.contains("https://"))
    }

    /// Swift compares whole characters, so these don't contain "<" as far as `contains` can tell. A browser reads bytes.
    @Test func escapesMarkupHiddenByCombiningMarks() throws {
        let attack = "\u{600}<style\u{301}>*{display:none}\u{600}</style>\u{301}\u{600}\"\u{600}&\u{600}'"
        let page = try #require(html([makeEntry(.note, start: now - hour) { $0.title = attack; $0.note = attack }], name: attack, includeNotes: true))
        let clean = try #require(html([makeEntry(.note, start: now - hour) { $0.title = "a"; $0.note = "a" }], name: "a", includeNotes: true))
        for byte in "<>\"'".utf8 { #expect(page.utf8.count { $0 == byte } == clean.utf8.count { $0 == byte }) }
        #expect(page.utf8.count { $0 == UInt8(ascii: "&") } == 3 * 7)
    }
}
