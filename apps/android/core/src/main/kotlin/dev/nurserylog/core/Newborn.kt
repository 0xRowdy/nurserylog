package dev.nurserylog.core

import kotlinx.serialization.Serializable

val defaultNewborn = NewbornMode(enabled = false, from = CountFrom.start, minutes = 120)
const val reminderGraceMs = 15 * minuteMs

@Serializable
data class CareSnapshot(val start: Long, val end: Long? = null, val running: Boolean = false)

val Entry.care get() = CareSnapshot(start, end, running)

fun feedTiming(mode: NewbornMode) = FeedTiming(mode.from, mode.minutes)

/** An untimed feed has just one timestamp. A running feed has no end yet. */
fun nextFeedAt(timing: FeedTiming, feed: CareSnapshot?): Long? {
    if (feed == null || (timing.from == CountFrom.end && feed.running)) return null
    val anchor = if (timing.from == CountFrom.start) feed.start else feed.end ?: feed.start
    return anchor + timing.minutes * minuteMs
}

fun effectiveNewborn(stored: NewbornMode, latestFeed: Entry?): NewbornMode =
    latestFeed?.nextFeed?.let { stored.copy(from = it.from, minutes = it.minutes) } ?: stored

fun latestFeed(entries: List<Entry>): Entry? = entries.firstOrNull { it.kind == Kind.feed }

fun isEarlierFeed(entries: List<Entry>, id: String, start: Long) =
    entries.any { it.kind == Kind.feed && it.id != id && it.start > start }

internal data class PreparedFeed(val entry: Entry, val settingsToSave: NewbornMode?)

internal fun prepareFeedWrite(
    entry: Entry,
    stored: NewbornMode,
    previous: Entry?,
    priorLatest: Entry?,
    newbornEnabled: Boolean?,
): PreparedFeed {
    val settings = effectiveNewborn(stored, priorLatest).let { it.copy(enabled = newbornEnabled ?: it.enabled) }
    val nextFeed = entry.nextFeed ?: previous?.nextFeed ?: if (settings.enabled) feedTiming(settings) else null
    return PreparedFeed(entry.copy(nextFeed = nextFeed), settings.takeIf { newbornEnabled != null })
}

internal data class FinalizedFeed(val settingsToSave: NewbornMode? = null, val backfillPriorFeed: Entry? = null)

internal fun finalizeFeedSchedule(entry: Entry, stored: NewbornMode, priorLatest: Entry?, isNewest: Boolean): FinalizedFeed {
    if (entry.nextFeed == null || !isNewest) return FinalizedFeed()
    // A feed logged before newborn mode used the family default. Keep that
    // deadline available if this new feed is later deleted or moved back.
    val backfill = priorLatest?.takeIf { it.id != entry.id && it.nextFeed == null }
        ?.copy(nextFeed = feedTiming(stored))
    return FinalizedFeed(effectiveNewborn(stored, entry), backfill)
}

@Serializable
data class NewbornSchedule(val enabled: Boolean, val due: Long? = null)

fun reminderDueAt(kind: Kind, newborn: NewbornSchedule, lastCare: CareSnapshot?, deviceMinutes: Int): Long? {
    if (kind == Kind.feed && newborn.enabled) return newborn.due
    if (lastCare == null || lastCare.running || deviceMinutes == 0) return null
    return (lastCare.end ?: lastCare.start) + deviceMinutes * minuteMs
}

/** False when the deadline is still ahead, was already announced at [sentAt], or passed too long ago to be useful. */
fun isReminderDue(due: Long?, sentAt: Long, now: Long) = due != null && due <= now && due > sentAt && now - due <= reminderGraceMs
