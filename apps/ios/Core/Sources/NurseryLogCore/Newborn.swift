// Ported from shared/newborn.ts.
import Foundation

public let defaultNewborn = NewbornMode(enabled: false, from: .start, minutes: 120)
public let reminderGraceMs: Milliseconds = 15 * 60_000

/// When care happened. Both the last-care reminders and the next-feed countdown read this.
public struct CareSnapshot: Hashable, Sendable {
    public var start: Milliseconds
    public var end: Milliseconds?
    public var running: Bool

    public init(start: Milliseconds, end: Milliseconds? = nil, running: Bool = false) {
        self.start = start
        self.end = end
        self.running = running
    }
}

extension Entry {
    public var care: CareSnapshot { CareSnapshot(start: self.start, end: self.end, running: self.isRunning) }
}

public func feedTiming(_ mode: NewbornMode) -> FeedTiming {
    FeedTiming(from: mode.from, minutes: mode.minutes)
}

/// An untimed feed has just one timestamp. A running feed has no end yet. An unknown anchor has no deadline.
public func nextFeedAt(_ timing: FeedTiming, _ feed: CareSnapshot?) -> Milliseconds? {
    guard let feed, FeedTiming.Anchor.allCases.contains(timing.from), !(timing.from == .end && feed.running) else { return nil }
    let anchor = timing.from == .start ? feed.start : feed.end ?? feed.start
    return anchor + timing.minutes * 60_000
}

func effectiveNewborn(_ stored: NewbornMode, _ latestFeed: FeedTiming?) -> NewbornMode {
    guard let latestFeed else { return stored }
    return NewbornMode(enabled: stored.enabled, from: latestFeed.from, minutes: latestFeed.minutes)
}

public func latestFeed(_ entries: [Entry]) -> Entry? {
    entries.first { $0.kind == .feed }
}

public func isEarlierFeed(_ entries: [Entry], id: String, start: Milliseconds) -> Bool {
    entries.contains { $0.kind == .feed && $0.id != id && $0.start > start }
}

func prepareFeedWrite(
    entry: EntryFields, stored: NewbornMode, previous: FeedTiming?, priorLatest: FeedTiming?, newbornEnabled: Bool?
) -> (entry: EntryFields, settingsToSave: NewbornMode?) {
    var settings = effectiveNewborn(stored, priorLatest)
    if let newbornEnabled { settings.enabled = newbornEnabled }
    var entry = entry
    entry.nextFeed = entry.nextFeed ?? previous ?? (settings.enabled ? feedTiming(settings) : nil)
    return (entry, newbornEnabled == nil ? nil : settings)
}

func finalizeFeedSchedule(
    entry: EntryFields, stored: NewbornMode, priorLatest: EntryFields?, isNewest: Bool
) -> (settingsToSave: NewbornMode?, backfillPriorFeed: EntryFields?) {
    guard let nextFeed = entry.nextFeed, isNewest else { return (nil, nil) }
    var backfill: EntryFields?
    // A feed logged before newborn mode used the family default. Keep that
    // deadline available if this new feed is later deleted or moved back.
    if var prior = priorLatest, prior.id != entry.id, prior.nextFeed == nil {
        prior.nextFeed = feedTiming(stored)
        backfill = prior
    }
    return (effectiveNewborn(stored, nextFeed), backfill)
}

func reminderDueAt(
    _ kind: Kind, newborn: (enabled: Bool, due: Milliseconds?), lastCare: CareSnapshot?, deviceMinutes: Int
) -> Milliseconds? {
    if kind == .feed && newborn.enabled { return newborn.due }
    guard let lastCare, !lastCare.running, deviceMinutes > 0 else { return nil }
    return (lastCare.end ?? lastCare.start) + deviceMinutes * 60_000
}

func isReminderDue(_ due: Milliseconds?, sentAt: Milliseconds, now: Milliseconds) -> Bool {
    guard let due else { return false }
    return due <= now && due > sentAt && now - due <= reminderGraceMs
}
