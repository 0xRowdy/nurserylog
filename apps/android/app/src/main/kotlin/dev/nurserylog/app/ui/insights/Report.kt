package dev.nurserylog.app.ui.insights

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.nurserylog.app.AppModel
import dev.nurserylog.app.R
import dev.nurserylog.app.theme.Radius
import dev.nurserylog.app.theme.Spacing
import dev.nurserylog.app.theme.Type
import dev.nurserylog.app.theme.palette
import dev.nurserylog.app.ui.LocalFormats
import dev.nurserylog.app.ui.care.authors
import dev.nurserylog.app.ui.care.rememberNow
import dev.nurserylog.app.ui.components.DateInput
import dev.nurserylog.app.ui.components.ErrorBanner
import dev.nurserylog.app.ui.components.EvenGrid
import dev.nurserylog.app.ui.components.PrimaryButton
import dev.nurserylog.app.ui.components.ToggleRow
import dev.nurserylog.app.ui.components.divided
import dev.nurserylog.app.ui.components.isCramped
import dev.nurserylog.core.DateFormats
import dev.nurserylog.core.Entry
import dev.nurserylog.core.Kind
import dev.nurserylog.core.ReportBounds
import dev.nurserylog.core.ReportData
import dev.nurserylog.core.State
import dev.nurserylog.core.buildReport
import dev.nurserylog.core.careTotals
import dev.nurserylog.core.dateKey
import dev.nurserylog.core.growthText
import dev.nurserylog.core.reportBounds
import dev.nurserylog.core.reportHtml
import dev.nurserylog.core.startOfDate
import dev.nurserylog.core.summary
import kotlin.math.ceil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.time.LocalDate

internal class ReportDocument(val data: ReportData, val table: DailyTable)

/** What a journal says about one [period]. A long one takes a while to read, so create it in the background. */
internal class Report(val state: State, private val period: ReportPeriod, val now: Long, val formats: DateFormats) {
    /** Null when the period isn't a range within the journal. */
    val document = buildReport(state.entries, state.baby, period.from, period.through, now, formats.zone)
        ?.let { ReportDocument(it, DailyTable(it.days, state.baby.units, formats)) }

    /**
     * Whether this is still what the screen should show. Any change to the journal or the units makes another
     * [state]. The report shows the time it was made, so minutes may pass, but not days.
     */
    fun matches(state: State?, period: ReportPeriod?, now: Long, formats: DateFormats) =
        this.state === state && this.period == period && this.formats === formats &&
            dateKey(this.now, formats.zone) == dateKey(now, formats.zone)
}

/** The chosen dates, as YYYY-MM-DD. */
internal data class ReportPeriod(val from: String, val through: String) {
    fun clamped(bounds: ReportBounds) =
        ReportPeriod(from.coerceIn(bounds.earliest, bounds.today), through.coerceIn(bounds.earliest, bounds.today))
}

private val nameStyle = Type.strong.copy(fontSize = 21.6.sp)
private val rangeStyle = Type.strong.copy(fontWeight = FontWeight(700))
private val totalStyle = rowTitle.copy(fontWeight = FontWeight(700))

@Composable
internal fun report(app: AppModel, state: State): LazyListScope.() -> Unit {
    val formats = LocalFormats.current
    val now = rememberNow(app, state)
    val bounds = remember(state, now, formats) { reportBounds(state.entries, state.baby, now, formats.zone) }
    val memory = app.insights
    val period = (memory.period ?: ReportPeriod(bounds.defaultFrom, bounds.today)).clamped(bounds)
    SideEffect { memory.period = period }
    LaunchedEffect(memory, state, period, now, formats) {
        val next = withContext(Dispatchers.Default) { Report(state, period, now, formats) }
        // When only a minute has passed, the report stays the same while its copy is on the way to the print dialog.
        if (memory.report?.matches(state, period, now, formats) == true) snapshotFlow { memory.printer.busy }.first { !it }
        memory.report = next
    }
    val report = memory.report
    val document = report?.document
    val current = report?.matches(state, period, now, formats) == true
    val includeNotes = memory.includeNotes
    val columns = if (LocalDensity.current.fontScale < 1.5f) document?.let { rememberTableColumns(it.table) } else null
    val print = rememberPrintAction(app, report, includeNotes)

    return {
        item("print") {
            PrimaryButton(
                "Print or save PDF", print.start, Modifier.testTag("report-print"), icon = R.drawable.ic_printer,
                enabled = document != null && current && print.isAvailable && !memory.printer.busy,
            )
            if (!print.isAvailable) Note(PRINTING_UNAVAILABLE)
            else print.problem?.let { key(print.attempt) { ErrorBanner(it, Modifier.padding(top = 10.dp)) } }
        }
        item("options") {
            Column(Modifier.padding(vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                EvenGrid(columns = 2, gap = 10.dp, rowGap = 14.dp) {
                    ReportDate("From", period.from, bounds) { memory.period = period.copy(from = it) }
                    ReportDate("Through", period.through, bounds) { memory.period = period.copy(through = it) }
                }
                ToggleRow("Include other notes and milestones", includeNotes, { memory.includeNotes = it })
            }
        }
        if (document != null) document(report, document, current, includeNotes, columns)
        else if (current) item("invalid") {
            Text(
                "Choose dates from ${formats.fullDate(bounds.first)} to today, with the start date first.",
                Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
            )
        }
    }
}

/** The report on paper. Without [columns] its table becomes one block per day. */
private fun LazyListScope.document(
    report: Report, document: ReportDocument, current: Boolean, includeNotes: Boolean, columns: TableColumns?,
) {
    val data = document.data
    fun slice(key: String, top: Boolean = false, bottom: Boolean = false, content: @Composable ColumnScope.() -> Unit) =
        item(key) { Slice(current, top, bottom, content) }
    fun records(heading: String, records: List<Entry>) {
        slice(heading) {
            SectionTitle(heading)
            if (records.isEmpty()) Note("None recorded in this period.")
        }
        items(records, key = { it.id }, contentType = { "record" }) { Slice(current) { RecordRow(report.state, it) } }
    }
    slice("identity", top = true) { Identity(report, data) }
    slice("totals") {
        SectionTitle("Care totals")
        BoxWithConstraints {
            val stacked = isCramped
            val totals = careTotals(data.total, report.state.baby.units)
            Column { totals.forEach { (label, value) -> TotalRow(label, value, stacked) } }
        }
    }
    slice("daily") { SectionTitle("Daily log") }
    if (columns != null) stickyHeader("titles") { Slice(current) { TableTitles(columns) } }
    items(document.table.rows.size, key = { data.days[it].date }, contentType = { "day" }) {
        val cells = document.table.rows[it]
        Slice(current) { if (columns != null) TableDay(cells, columns) else DayBlock(cells) }
    }
    // The next pinned item pushes the titles away, so the table ends with an empty one.
    if (columns != null) stickyHeader("table-end") {}
    slice("legend") {
        Note(
            "A dash means no value was logged. A mixed diaper counts once and appears under both wet and dirty. " +
                "Sessions count on their start date. Durations split at midnight.",
        )
    }
    records("Growth", data.growth)
    records("Visits, vaccines and health", data.medical)
    if (includeNotes) records("Other notes and milestones", data.notes)
    slice("end", bottom = true) { Spacer(Modifier.height(panelInset)) }
}

/** [attempt] tells two failures with the same [problem] apart. */
private class PrintAction(val isAvailable: Boolean, val problem: String?, val attempt: Int, val start: () -> Unit)

/** Prints [report] exactly as it is on screen, or says why not. */
@Composable
private fun rememberPrintAction(app: AppModel, report: Report?, includeNotes: Boolean): PrintAction {
    val printing = LocalPrinting.current
    val activity = checkNotNull(LocalActivity.current)
    val scope = rememberCoroutineScope()
    val memory = app.insights
    val formats by rememberUpdatedState(LocalFormats.current)
    var isAvailable by remember(printing, activity) { mutableStateOf(printing.isAvailable(activity)) }
    var problem by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(printing, activity) {
        isAvailable = printing.isAvailable(activity)
        onPauseOrDispose {}
    }
    return PrintAction(isAvailable, problem, attempt) {
        val data = report?.document?.data ?: return@PrintAction
        problem = null
        memory.printer.print(
            printing, activity, scope,
            isCurrent = {
                memory.report === report && memory.includeNotes == includeNotes &&
                    report.matches(app.session.snapshot.value.state, memory.period, System.currentTimeMillis(), formats)
            },
            onProblem = { problem = it; attempt++ },
        ) { reportHtml(report.state.baby, data, includeNotes, report.now, report.formats) }
    }
}

@Composable
private fun ReportDate(label: String, date: String, bounds: ReportBounds, onChange: (String) -> Unit) = DateInput(
    label, LocalDate.parse(date), { onChange("$it") }, min = LocalDate.parse(bounds.earliest), max = LocalDate.parse(bounds.today),
)

@Composable
private fun Identity(report: Report, data: ReportData) {
    val formats = report.formats
    val baby = report.state.baby
    Column(Modifier.padding(top = panelInset), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(baby.name, style = nameStyle)
        Text("Born " + (startOfDate(baby.birthDate, formats.zone)?.let(formats.fullDate) ?: baby.birthDate))
        Text(formats.fullDate(data.start) + " – " + formats.fullDate(data.end), style = rangeStyle)
    }
    Note(
        "Family log prepared ${formats.fullDate(report.now)} at ${formats.time(report.now)} (${formats.zone.id})." +
            if (data.active) " Running timers are included through this time." else "",
    )
}

@Composable
private fun SectionTitle(text: String) = InsightHeading(text, Modifier.padding(top = 26.dp, bottom = 10.dp))

@Composable
private fun Note(text: String) = Text(text, Modifier.padding(top = 7.dp), style = note, color = palette.muted)

/** A label and its value, side by side or [stacked]. */
@Composable
private fun TotalRow(label: String, value: String, stacked: Boolean) {
    val row = Modifier
        .clearAndSetSemantics { contentDescription = "$label, ${spokenTotal(value)}" }
        .fillMaxWidth()
        .divided()
        .padding(vertical = 10.dp)
    if (stacked) Column(row) {
        Text(label, style = totalStyle)
        Text(value, style = rowText)
    } else Row(row, horizontalArrangement = Arrangement.spacedBy(Spacing.icon)) {
        Text(label, Modifier.weight(.33f), style = totalStyle)
        Text(value, Modifier.weight(.67f), style = rowText)
    }
}

@Composable
private fun RecordRow(state: State, entry: Entry) {
    val formats = LocalFormats.current
    val date = formats.fullDate(entry.start) + " · " + formats.time(entry.start)
    val (title, detail) = summary(entry, state.baby.units)
    val text = when {
        entry.kind == Kind.growth -> growthText(entry, state.baby.units)
        detail.isEmpty() -> title
        else -> "$title · $detail"
    }
    val note = entry.note.orEmpty()
    val spoken = listOf(date, text, note, authors(state, entry)).filter { it.isNotEmpty() }.joinToString(", ")
    Column(
        Modifier.clearAndSetSemantics { contentDescription = spoken }.fillMaxWidth().divided().padding(vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.inset),
    ) {
        Text(date, style = rowText, color = palette.muted)
        Text(text, style = rowTitle)
        if (note.isNotEmpty()) Text(note, style = rowText)
    }
}

/**
 * A piece of one tall `Panel`. A long report has too many rows for a single list item, so each item draws
 * its own part of the outline, with corners only at the [top] and the [bottom]. The outline stays while a
 * report that is no longer [current] makes way for the next.
 */
@Composable
private fun Slice(current: Boolean, top: Boolean = false, bottom: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val paper = palette.paper
    val line = palette.line
    fun hidden(edge: Boolean): Dp = if (edge) 0.dp else Radius.panel * 2
    Column(
        Modifier
            .fillMaxWidth()
            .drawBehind {
                val above = hidden(top).toPx()
                val outline = Size(size.width, above + size.height + hidden(bottom).toPx())
                val corner = Radius.panel.toPx()
                // As wide as `Modifier.border` draws it.
                val stroke = ceil(1.dp.toPx())
                clipRect {
                    drawRoundRect(paper, Offset(0f, -above), outline, CornerRadius(corner))
                    drawRoundRect(
                        line, Offset(stroke / 2, stroke / 2 - above), Size(outline.width - stroke, outline.height - stroke),
                        CornerRadius(corner - stroke / 2), Stroke(stroke),
                    )
                }
            }
            .showWhile(current)
            .padding(horizontal = panelInset),
        content = content,
    )
}
