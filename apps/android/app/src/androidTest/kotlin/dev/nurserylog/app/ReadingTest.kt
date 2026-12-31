package dev.nurserylog.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.nurserylog.core.Kind
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Finds things in a week of care. The expected numbers come from the server's own journal.
 * `InsightsScreenTest` covers Trends, Growth and Report.
 */
@RunWith(AndroidJUnit4::class)
class ReadingTest : AppTest() {
    private val yesterday = LocalDate.now().minusDays(1)

    @Test
    fun theJournalIsSearchedAndFiltered() {
        signIn("family")
        val entries = TestServer.state().entries
        val diapers = entries.filter { it.kind == Kind.diaper }
        val diapersYesterday = diapers.count { Instant.ofEpochMilli(it.start).atZone(ZoneId.systemDefault()).toLocalDate() == yesterday }

        tap("tab-journal")
        find("${entries.size} entries")
        type("the park", into = "journal-search")
        find("1 entry")
        find("entry-row", containing = "First walk outside")
        tap("Clear filters")
        find("${entries.size} entries")

        choose("Diaper", from = "journal-kind")
        find("${diapers.size} entries")
        tap("journal-date")
        pickDay(yesterday)
        find("$diapersYesterday entries")
        tap("Clear filters")
        find("${entries.size} entries")
    }

    @Test
    fun theDateFilterIsClearedInItsCalendar() {
        signIn("empty")
        tap("tab-journal")
        tap("journal-date")
        pickDay(yesterday)
        find("Clear filters")
        tap("journal-date")
        tap("Clear")
        find("journal-date", containing = "All dates")
    }
}
