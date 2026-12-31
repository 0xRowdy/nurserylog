import BackgroundTasks
import NurseryLogCore
import OSLog
import UIKit
import UserNotifications

/// Care reminders and update alerts, scheduled and posted on this phone.
@MainActor @Observable
final class Alerts: NSObject {
    nonisolated static let refreshTask = "dev.nurserylog.app.refresh"
    nonisolated private static let log = Logger(subsystem: "dev.nurserylog.app", category: "alerts")

    var preferences = Preferences() {
        didSet {
            guard isLoaded else { return }
            save()
            Task { await schedule() }
        }
    }
    /// Nil until the system has answered.
    private(set) var permission: UNAuthorizationStatus?
    /// Whether iOS agreed to check for changes while the app is closed.
    private(set) var refreshesInBackground = true
    /// The switch is on, but the system never got an answer about the permission.
    private var isUndecided = false
    private var schedulingFailed = false
    /// Why alerts are missing although the switch is on. Empty when all is well.
    var problem: String {
        if isUndecided { return "This phone couldn’t ask for permission to send notifications." }
        return schedulingFailed ? "This phone couldn’t schedule your reminders." : ""
    }

    /// Both the switch on this phone and the system permission are on.
    var isActive: Bool { preferences.enabled && permission == .authorized }

    /// Runs when someone taps an alert.
    @ObservationIgnored var onOpen: (() -> Void)?

    @ObservationIgnored private let session: Session
    @ObservationIgnored private let center = UNUserNotificationCenter.current()
    /// Counts plans, so that an older one stops when a newer one or a sign-out replaces it.
    @ObservationIgnored private var plans = 0
    @ObservationIgnored private var isAsking = false
    @ObservationIgnored private var isLoaded = false
    @ObservationIgnored private var seen: UpdateDigest? { didSet { save() } }
    /// The sign-in these choices were made for.
    @ObservationIgnored private var owner: String?

    init(session: Session) {
        self.session = session
        super.init()
        center.delegate = self
        guard !load() else { return }
        Task {
            for await _ in NotificationCenter.default.notifications(named: UIApplication.protectedDataDidBecomeAvailableNotification).map({ _ in }) {
                await refreshPermission()
                if isLoaded { return }
            }
        }
    }

    /// Asks for permission the first time. Later answers can only change in Settings.
    func turnOn() async {
        if !preferences.enabled {
            isUndecided = false
            preferences.enabled = true
        }
        isAsking = true
        _ = try? await center.requestAuthorization(options: [.alert, .sound])
        isAsking = false
        await refreshPermission()
    }

    func refreshPermission() async {
        #if DEBUG
        if LaunchHooks.areNotificationsStuck { try? await Task.sleep(for: .seconds(3600)) }
        #endif
        permission = await center.notificationSettings().authorizationStatus
        if !isAsking { isUndecided = preferences.enabled && permission == .notDetermined }
        scheduleRefresh()
        await schedule()
        await recordBaseline()
    }

    func sendTest() async throws {
        do { try await post(.test) } catch { throw UserError("This phone couldn’t send a test notification. Please try again.") }
    }

    /// Call it after each change to the journal. What is on screen counts as seen.
    func journalChanged() async {
        if isActive && !isInBackground, session.phase == .live, let state = session.state { seen = UpdateDigest(state) }
        await schedule()
    }

    /// Call it when the app leaves the screen. Changes that loaded in the background count as seen once the app was open.
    func appClosed() {
        scheduleRefresh()
        if seen != nil && session.connected, let state = session.state { seen = UpdateDigest(state) }
    }

    /// Alerts belong to one sign-in, so the next one starts with them off.
    func reset() {
        plans += 1
        isLoaded = true
        owner = nil
        preferences = Preferences()
        seen = nil
        isUndecided = false
        schedulingFailed = false
        center.removeAllPendingNotificationRequests()
        center.removeAllDeliveredNotifications()
        BGTaskScheduler.shared.cancel(taskRequestWithIdentifier: Self.refreshTask)
    }

    /// Replaces the pending reminders. They stay as they are while the server can't be reached.
    /// Until iOS has answered about the permission, they can only be removed.
    private func schedule() async {
        guard load() else { return }
        claim()
        plans += 1
        let current = plans
        var reminders: [Reminder] = []
        if isActive || preferences.enabled && permission == nil {
            guard session.phase == .live, let state = session.state else { return }
            reminders = ReminderPlan.reminders(state, preferences, now: Date.now.ms)
        } else if seen != nil {
            seen = nil
        }
        var failed = false
        for alert in [CareAlert.feed, .diaper] {
            // Measured for each request, because the app can be suspended on the way here. A deadline that passed has been delivered.
            let delay = reminders.first { $0.alert == alert }.map { Double($0.due - Date.now.ms) / 1000 } ?? 0
            if delay > 0 {
                guard permission != nil else { continue }
                do { try await post(alert, after: delay) } catch { failed = true }
                guard plans == current else { return }
            } else {
                center.removePendingNotificationRequests(withIdentifiers: [alert.id])
            }
        }
        schedulingFailed = failed
    }

    /// Hands the request over at once, so that requests and removals reach the system in the order they were made.
    private func post(_ alert: CareAlert, after delay: TimeInterval? = nil) async throws {
        let content = UNMutableNotificationContent()
        content.title = CareAlert.title
        content.body = alert.body
        content.sound = .default
        let trigger = delay.map { UNTimeIntervalNotificationTrigger(timeInterval: $0, repeats: false) }
        let request = UNNotificationRequest(identifier: alert.id, content: content, trigger: trigger)
        try await withCheckedThrowingContinuation { (posted: CheckedContinuation<Void, any Error>) in
            center.add(request) { error in
                guard let error = error as NSError? else { return posted.resume() }
                Self.log.error("iOS refused \(alert.id, privacy: .public): \(error.domain, privacy: .public) \(error.code)")
                posted.resume(throwing: error)
            }
        }
    }

    /// A sign-out may have failed to store that alerts are off. Whatever belongs to another sign-in is dropped, never used.
    private func claim() {
        guard let current = session.signInID, current != owner else { return }
        if owner != nil { reset() }
        owner = current
        save()
    }

    // MARK: Background refresh

    private var isInBackground: Bool { UIApplication.shared.applicationState == .background }

    /// Asks iOS for one more check, also while the choices can't be read yet. iOS picks the time.
    private func scheduleRefresh() {
        guard !load() || isActive else { return }
        let request = BGAppRefreshTaskRequest(identifier: Self.refreshTask)
        request.earliestBeginDate = .now.addingTimeInterval(15 * 60)
        refreshesInBackground = (try? BGTaskScheduler.shared.submit(request)) != nil
    }

    /// Starts from a fresh journal after alerts are turned on. The one on screen may be old, and its missing changes aren't news.
    private func recordBaseline() async {
        guard isActive, seen == nil, !isInBackground, session.phase == .live, let state = await session.backgroundRefresh() else { return }
        if isActive && seen == nil { seen = UpdateDigest(state) }
    }

    func refreshInBackground() async {
        await refreshPermission()
        guard isActive else { return }
        // Another family's journal can have the same revision.
        guard let state = await session.backgroundRefresh(), let signIn = session.signInID else {
            if session.phase == .welcome { reset() }
            return
        }
        await schedule()
        let digest = UpdateDigest(state)
        // A sign-out turns alerts off, and a newer journal has its own digest.
        var isCurrent: Bool { isActive && session.signInID == signIn && session.state?.revision == state.revision }
        if isCurrent && isInBackground && preferences.updates && digest.hasUpdates(since: seen) {
            guard (try? await post(.update)) != nil else { return }
        }
        if isCurrent { seen = digest }
    }

    // MARK: Storage

    /// What outlives the app. Preferences would read as empty until the phone is unlocked once. A file says that it can't be read.
    private struct Stored: Codable {
        let preferences: Preferences
        let seen: UpdateDigest?
        let owner: String?
    }

    private static let file = URL.applicationSupportDirectory.appending(path: "alerts.json")

    /// Returns false while the choices can't be read, which doesn't mean that alerts are off.
    private func load() -> Bool {
        if isLoaded { return true }
        do {
            let data = try Data(contentsOf: Self.file)
            let stored = try? JSONDecoder().decode(Stored.self, from: data)
            preferences = stored?.preferences ?? Preferences()
            seen = stored?.seen
            owner = stored?.owner
        } catch CocoaError.fileReadNoSuchFile {
        } catch {
            return false
        }
        isLoaded = true
        return true
    }

    /// Alerts stay in memory while their sign-in isn't stored either, so no other family finds them after a restart.
    func save() {
        guard isLoaded, session.storageIssue == nil || session.storageIssue == .notRemoved else { return }
        try? JSONEncoder().encode(Stored(preferences: preferences, seen: seen, owner: owner)).write(to: Self.file, options: .atomic)
    }
}

extension Alerts: @MainActor UNUserNotificationCenterDelegate {
    func userNotificationCenter(
        _ center: UNUserNotificationCenter, willPresent notification: UNNotification,
        withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void
    ) {
        completionHandler([.banner, .list, .sound])
    }

    func userNotificationCenter(
        _ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse,
        withCompletionHandler completionHandler: @escaping () -> Void
    ) {
        onOpen?()
        completionHandler()
    }
}
