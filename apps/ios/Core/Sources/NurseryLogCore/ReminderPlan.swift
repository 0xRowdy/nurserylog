// The device-side counterpart of server/push.ts, worded like public/service-worker.js.
import CryptoKit
import Foundation

public enum CareAlert: String, Sendable {
    case update, feed, diaper, test

    public static let title = "NurseryLog"

    /// Use this as the notification identifier, so a newer alert replaces an older one of the same kind.
    public var id: String { "nl-" + rawValue }

    public var body: String {
        switch self {
        case .update: "Another caregiver updated the family log."
        case .feed: "Time for the next feed. Check the family log."
        case .diaper: "Your diaper reminder is here. Check the latest entry."
        case .test: "Test notification received. This device is connected."
        }
    }
}

public struct Reminder: Hashable, Sendable {
    public let alert: CareAlert
    public let due: Milliseconds
}

public enum ReminderPlan {
    /// The reminders that should be pending on this device. Replace all pending ones with these after every state change.
    public static func reminders(_ state: JournalState, _ preferences: Preferences, now: Milliseconds) -> [Reminder] {
        guard preferences.enabled else { return [] }
        let newborn = (enabled: state.newborn.enabled, due: nextFeedAt(feedTiming(state.newborn), latestFeed(state.entries)?.care))
        let choices: [(CareAlert, Kind, Int)] = [(.feed, .feed, preferences.feed), (.diaper, .diaper, preferences.diaper)]
        return choices.compactMap { alert, kind, minutes in
            let due = reminderDueAt(kind, newborn: newborn, lastCare: lastCare(kind, state.entries, now: now), deviceMinutes: minutes)
            return due.flatMap { $0 > now ? Reminder(alert: alert, due: $0) : nil }
        }
    }

    private static func lastCare(_ kind: Kind, _ entries: [Entry], now: Milliseconds) -> CareSnapshot? {
        let entries = entries.lazy.filter { $0.kind == kind }
        return (entries.first { $0.isRunning } ?? entries.first { $0.start <= now + EntryLimits.plannedThresholdMs })?.care
    }
}

/// What background refresh remembers between runs: a revision and one-way hashes, never entries.
/// Store a new one after every state change, also while the app is open, so only unseen changes alert.
public struct UpdateDigest: Codable, Hashable, Sendable {
    private let revision: Int
    private let hashes: Set<UInt64>

    public init(_ state: JournalState) {
        revision = state.revision
        hashes = Set(state.entries.filter { $0.updatedBy != state.me.id }.map { entry in
            SHA256.hash(data: Data("\(entry.id) \(entry.version)".utf8)).prefix(8).reduce(0) { $0 << 8 | UInt64($1) }
        })
    }

    /// Whether another caregiver added or changed an entry since `earlier`. Deletions never count, and neither does a first run without `earlier`.
    public func hasUpdates(since earlier: UpdateDigest?) -> Bool {
        guard let earlier, revision != earlier.revision else { return false }
        return !hashes.isSubset(of: earlier.hashes)
    }
}
