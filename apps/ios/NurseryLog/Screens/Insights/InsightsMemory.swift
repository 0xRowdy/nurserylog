import NurseryLogCore
import Observation

/// What Trends, Growth and Report keep for one family while another page or tab is open. In memory only.
@MainActor @Observable
final class InsightsMemory {
    var metric = Metric.feeds
    var range = 7
    /// YYYY-MM-DD, so that the day survives a change of time zone. Nil, or a day out of range, stands for today.
    var day: String?
    /// Nil until the caregiver picks one, for the first measurement that the latest entry has.
    var measure: Measure?
    /// Set once to the last week. After that only the caregiver moves it, or limits that no longer include it.
    var period: ReportPeriod?
    var includesNotes = false
}
