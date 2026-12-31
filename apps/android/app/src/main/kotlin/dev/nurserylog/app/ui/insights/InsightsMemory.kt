package dev.nurserylog.app.ui.insights

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue

/**
 * What Trends, Growth and Report keep for one family while another page or tab is open. It lives in
 * memory only, so a birth date picked for a report never reaches the saved state that Android writes to disk.
 */
@Stable
internal class InsightsMemory {
    var metric by mutableStateOf(Metric.Feeds)
    var range by mutableIntStateOf(7)

    /** The selected day as YYYY-MM-DD, which outlasts a change of time zone. Null, or a day out of range, stands for today. */
    var day by mutableStateOf<String?>(null)

    /** Null until the person picks one, for the first measurement that the latest entry has. */
    var measure by mutableStateOf<Measure?>(null)

    /** Set once to the last week. After that only the person moves it, or limits that no longer include it. */
    var period by mutableStateOf<ReportPeriod?>(null)
    var includeNotes by mutableStateOf(false)
    val printer = ReportPrinter()

    // Results from the background. Each knows what it was made from, and is shown only while that matches the screen.
    var trends by mutableStateOf<Trends?>(null, referentialEqualityPolicy())
    var report by mutableStateOf<Report?>(null, referentialEqualityPolicy())
}
