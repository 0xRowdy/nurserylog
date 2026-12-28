package dev.nurserylog.app.ui.insights

import android.app.Activity
import android.text.format.DateFormat
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isNotEnabled
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.nurserylog.app.ui.care.CareScreens
import dev.nurserylog.app.ui.care.TIMEOUT
import dev.nurserylog.core.Kind
import dev.nurserylog.core.dateKey
import dev.nurserylog.core.localDay
import dev.nurserylog.core.reportBounds
import dev.nurserylog.core.reportHtml
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class InsightsScreenTest : CareScreens() {
    private val zone = ZoneId.systemDefault()
    private val printing = FakePrinting()
    private val report = hasText("Family log prepared", substring = true)
    private val bars get() = compose.onAllNodes(isSelectable() and hasAnyAncestor(hasTestTag("chart")))

    @Before
    fun openInsights() {
        openDemo()
        show { CompositionLocalProvider(LocalPrinting provides printing) { InsightsScreen(app, it) } }
        await(hasTestTag("chart"))
    }

    /** Results come from the background, which Compose doesn't know about. */
    private fun await(matcher: SemanticsMatcher) =
        compose.waitUntil(TIMEOUT) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }

    private fun scrollTo(matcher: SemanticsMatcher) = compose.onNode(hasScrollToNodeAction()).performScrollToNode(matcher)

    private fun choose(menu: String, option: String) {
        scrollTo(hasTestTag(menu))
        compose.onNodeWithTag(menu).performClick()
        compose.onNodeWithText(option).performClick()
    }

    private fun day(offset: Int) = dateKey(localDay(System.currentTimeMillis(), zone, offset), zone)

    @Test
    fun segmentsSwitchThePage() {
        compose.onNodeWithTag("insights-trends").assertIsSelected()

        compose.onNodeWithTag("insights-growth").performClick()
        await(hasText("Log growth"))
        compose.onNodeWithTag("choice-headCm").performClick()
        await(hasContentDescription("Head circumference in in. 5 measurements, listed below."))

        compose.onNodeWithTag("insights-report").performClick()
        await(hasText("Pediatrician report"))
        await(hasTestTag("report-print"))
        compose.onNodeWithTag("trends-range").assertDoesNotExist()
    }

    @Test
    fun metricAndRangeChangeTheChart() {
        bars.assertCountEquals(7)
        choose("trends-metric", "Sleep")
        await(hasText("Sleep per day (hours)"))

        choose("trends-range", "Last 14 days")
        await(hasText("logged in 14 days.", substring = true))
        scrollTo(hasTestTag("chart"))
        bars.assertCountEquals(14)
        assertEquals(listOf(Metric.Sleep, 14), listOf(app.insights.metric, app.insights.range))
    }

    @Test
    fun aTapAStepAndADragSelectADay() {
        scrollTo(hasTestTag("chart"))
        bars[1].performClick().assertIsSelected()
        assertEquals(day(-5), app.insights.day)
        val description = bars[1].fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()
        await(hasContentDescription(description, substring = true) and !isSelectable())

        compose.onNodeWithContentDescription("Next day").performClick()
        bars[2].assertIsSelected()

        compose.onNodeWithTag("chart").performTouchInput { swipeRight(startX = centerX) }
        bars[6].assertIsSelected()
        compose.onNodeWithContentDescription("Next day").assertIsNotEnabled()
    }

    private fun openReport() {
        compose.onNodeWithTag("insights-report").performClick()
        await(report)
    }

    /** Walks through the calendar as a person would. [shown] is the date in the field until now. */
    private fun pick(field: String, shown: LocalDate, date: LocalDate) {
        compose.onNode(hasText(field) and hasClickAction()).performClick()
        val months = ChronoUnit.MONTHS.between(YearMonth.from(shown), YearMonth.from(date)).toInt()
        val arrow = if (months < 0) "Change to previous month" else "Change to next month"
        repeat(abs(months)) { compose.onNodeWithContentDescription(arrow).performClick() }
        val locale = Locale.getDefault()
        val name = DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "yMMMMEEEEd"), locale).format(date)
        compose.onNode(hasText(name, substring = true) and hasClickAction()).performClick()
        compose.onNodeWithText("Set date").performClick()
    }

    private fun assertReversed() {
        await(hasText("with the start date first.", substring = true))
        compose.onNodeWithTag("report-print").assertIsNotEnabled()
    }

    private fun assertPrintable(from: LocalDate, through: LocalDate) {
        await(hasTestTag("report-print") and isEnabled())
        assertEquals(ReportPeriod("$from", "$through"), app.insights.period)
    }

    @Test
    fun theEndCanBePickedBeforeTheStart() {
        openReport()
        val today = LocalDate.now(zone)
        assertPrintable(today.minusDays(6), today)

        pick("Through", today, today.minusDays(10))
        assertReversed()
        pick("From", today.minusDays(6), today.minusDays(12))
        assertPrintable(today.minusDays(12), today.minusDays(10))
    }

    @Test
    fun theStartCanBePickedBeforeTheEnd() {
        openReport()
        val today = LocalDate.now(zone)
        pick("From", today.minusDays(6), today.minusDays(12))
        assertPrintable(today.minusDays(12), today)
        pick("Through", today, today.minusDays(10))
        assertPrintable(today.minusDays(12), today.minusDays(10))

        pick("From", today.minusDays(12), today.minusDays(8))
        assertReversed()
    }

    @Test
    fun reportDatesStayWithinTheJournal() {
        openReport()
        compose.runOnUiThread { app.insights.period = ReportPeriod("1999-01-01", day(-1)) }
        compose.waitForIdle()

        val earliest = reportBounds(state.entries, state.baby, System.currentTimeMillis(), zone).earliest
        assertEquals(ReportPeriod(earliest, day(-1)), app.insights.period)
    }

    private val notes get() = compose.onNodeWithText("Include other notes and milestones")
    private val print get() = compose.onNodeWithTag("report-print")

    private fun awaitPrinted(): String {
        compose.waitUntil(TIMEOUT) { printing.printed.isNotEmpty() }
        return printing.printed.single()
    }

    @Test
    fun printsTheReportOnScreen() {
        openReport()
        notes.performClick()
        print.performClick()

        val html = awaitPrinted()
        val shown = app.insights.report!!
        assertEquals(reportHtml(state.baby, shown.document!!.data, includeNotes = true, shown.now, shown.formats), html)
        assertTrue(html.contains("Fresh bottles are on the top shelf."))
    }

    @Test
    fun neverPrintsNotesThatWereSwitchedOffMeanwhile() {
        openReport()
        notes.performClick()
        printing.ready = CompletableDeferred()
        print.performClick()
        await(hasTestTag("report-print") and isNotEnabled())
        notes.performClick()
        printing.ready.complete(Unit)
        await(hasText(REPORT_CHANGED))
        assertEquals(emptyList<String>(), printing.printed)

        print.performClick()
        assertFalse(awaitPrinted().contains("Fresh bottles are on the top shelf."))
    }

    @Test
    fun opensNothingWhenTheJournalChangedMeanwhile() {
        openReport()
        printing.ready = CompletableDeferred()
        print.performClick()
        await(hasTestTag("report-print") and isNotEnabled())
        runBlocking { session.deleteEntry(latest(Kind.visit)) }
        printing.ready.complete(Unit)
        await(hasText(REPORT_CHANGED))
        assertEquals(emptyList<String>(), printing.printed)

        await(hasTestTag("report-print") and isEnabled())
        print.performClick()
        assertFalse(awaitPrinted().contains("Well-baby checkup"))
    }
}

/** Collects what would reach the print dialog. An unfinished [ready] holds the page back, as a slow phone does. */
private class FakePrinting : Printing {
    @Volatile var ready = CompletableDeferred(Unit)
    val printed = CopyOnWriteArrayList<String>()

    override fun isAvailable(activity: Activity) = true

    override suspend fun load(activity: Activity, html: String): Printing.Page {
        ready.await()
        return object : Printing.Page {
            override suspend fun print() {
                printed += html
            }

            override fun close() = Unit
            override fun destroy() = Unit
        }
    }
}
