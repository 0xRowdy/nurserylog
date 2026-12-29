import Foundation
import Testing
@testable import NurseryLogCore

@Suite struct AnalyticsTests {
    let calendar = Fixture.calendar
    let now = 1_793_647_230_000
    let minute = 60_000

    @Test func totalsAskTheCalendarOncePerDayNotPerEntry() {
        let entries = (0..<20_000).map { index in
            makeEntry(.feed, start: now - index * 2 * minute) { $0.method = .nursing; $0.end = $0.start + minute }
        }
        // Days in this calendar are slow to compute, so one lookup per entry would stand out even in a debug build.
        var calendar = Calendar(identifier: .chinese)
        calendar.timeZone = self.calendar.timeZone
        // Processor time of this thread, so that a busy machine doesn't count.
        func cost(_ work: () -> Void) -> UInt64 {
            (0..<3).map { _ in
                let start = clock_gettime_nsec_np(CLOCK_THREAD_CPUTIME_ID)
                work()
                return clock_gettime_nsec_np(CLOCK_THREAD_CPUTIME_ID) - start
            }.min()!
        }
        let perEntry = cost { for entry in entries { _ = localDay(entry.start, calendar) } }
        var result: (days: [DayTotals], total: Totals)?
        let elapsed = cost { result = dailyTotals(entries, from: localDay(now, calendar, offset: -29), through: now, now: now, calendar) }
        #expect(result?.days.count == 30)
        #expect(result?.total.feeds == 20_000 && result?.total.nursingMs == 19_999 * minute)
        #expect(elapsed < perEntry)
    }

    @Test func anEmptyRangeHasNoTotals() {
        let entries = [makeEntry(.sleep, start: now - 100 * minute) { $0.end = now }, makeEntry(.feed, start: now) { $0.method = .nursing; $0.running = true }]
        for (from, through) in [(now, now - 5000 * minute), (now + 5000 * minute, now + 5000 * minute)] {
            let result = dailyTotals(entries, from: from, through: through, now: now, calendar)
            #expect(result.days.isEmpty && result.total == Totals())
        }
    }
}
