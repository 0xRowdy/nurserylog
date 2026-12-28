import NurseryLogCore
import SwiftUI

/// Navigation, sheets, toasts and the clock. The journal itself lives in `Session`.
@MainActor @Observable
final class AppModel {
    enum Tab { case today, journal, trends, family }
    enum InsightsPage: String { case trends, growth, report }

    enum Sheet: Identifiable {
        case picker
        case entry(Kind, Entry?)
        case notifications

        var id: String {
            switch self {
            case .picker: "picker"
            case let .entry(kind, entry): entry?.id ?? kind.rawValue
            case .notifications: "notifications"
            }
        }
    }

    let session: Session
    let alerts: Alerts
    var tab = Tab.today
    var insightsPage = InsightsPage.trends { didSet { insightsVisit += 1 } }
    /// Changes whenever an insights page is opened, also when it is the one already there.
    private(set) var insightsVisit = 0
    private(set) var insights = InsightsMemory()
    var sheet: Sheet? { didSet { presentation += 1 } }
    /// Changes whenever a sheet opens or closes, so that a slow save can tell whether its form is still there.
    @ObservationIgnored private var presentation = 0
    private(set) var toast: Toast?
    /// Moves every second while a countdown or timer runs, otherwise every 15 seconds.
    private(set) var now = Date.now.ms
    /// The start of the current minute. Use it wherever seconds don't show: a view that reads `now` redraws every second,
    /// and an open menu inside it flickers and loses taps.
    private(set) var minute = Date.now.ms / 60_000 * 60_000

    init(session: Session = Session(store: InstallStore())) {
        self.session = session
        alerts = Alerts(session: session)
        session.onReset = { [weak self] in self?.reset() }
        alerts.onOpen = { [weak self] in self?.openToday() }
        ReportPrinter.cancel()
    }

    /// Whether reminders reach this phone: the switch and the permission are on, and iOS accepted them.
    var alertsActive: Bool { alerts.isActive && alerts.problem.isEmpty }

    func openNotifications() { sheet = .notifications }

    /// Leaves an open entry form alone, so an alert never discards what was typed.
    private func openToday() {
        tab = .today
        if case .entry = sheet { return }
        sheet = nil
    }

    func openPicker() { sheet = .picker }

    /// Opens an empty form, or the running timer of that kind when there is one.
    func log(_ kind: Kind) {
        sheet = .entry(kind, session.state?.entries.first { $0.kind == kind && $0.isRunning })
    }

    func edit(_ entry: Entry) { sheet = .entry(entry.kind, entry) }

    /// Saves or deletes, then closes the form. When it throws, the form stays open to show the error.
    /// A save that outlives its form or its sign-in ends silently.
    func save(_ input: LogEntryInput, previous: Entry? = nil, remove: Bool = false) async throws {
        let form = presentation
        try await session.saveEntry(input, previous: previous, remove: remove)
        guard presentation == form else { return }
        sheet = nil
        tick()
        if remove {
            show("Entry deleted", feedback: .success)
        } else if input.isRunning {
            show("Timer running", feedback: .start)
        } else if previous?.isRunning == true {
            show("Entry updated", feedback: .stop)
        } else {
            show(previous == nil ? "Entry saved" : "Entry updated", feedback: .success)
        }
    }

    func showReport() {
        insightsPage = .report
        tab = .trends
    }

    func show(_ message: String, feedback: SensoryFeedback? = nil) {
        let toast = Toast(message: message, feedback: feedback)
        self.toast = toast
        AccessibilityNotification.Announcement(message).post()
        Task {
            try? await Task.sleep(for: toast.duration)
            if self.toast == toast { self.toast = nil }
        }
    }

    func tick() {
        now = Date.now.ms
        if now / 60_000 * 60_000 != minute { minute = now / 60_000 * 60_000 }
    }

    /// Returns to a clean Today after a demo start, a sign-out or an expired sign-in.
    private func reset() {
        alerts.reset()
        ReportPrinter.cancel()
        tab = .today
        insightsPage = .trends
        insights = InsightsMemory()
        sheet = nil
        toast = nil
        tick()
    }
}
