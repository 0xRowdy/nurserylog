package dev.nurserylog.core

import kotlinx.serialization.Serializable
import java.security.MessageDigest

val reminderMinutes = listOf(0, 30, 60, 90, 120, 150, 180, 210, 240, 300, 360)

/** This phone's alert settings. [enabled] is the device switch. [feed] and [diaper] are [reminderMinutes], 0 for off. */
@Serializable
data class Preferences(val enabled: Boolean = false, val updates: Boolean = true, val feed: Int = 0, val diaper: Int = 0)

/** Alerts carry no names, notes or amounts. Show them under the title NurseryLog. */
enum class Alert(val text: String) {
    update("Another caregiver updated the family log."),
    feed("Time for the next feed. Check the family log."),
    diaper("Your diaper reminder is here. Check the latest entry."),
    test("Test notification received. This device is connected."),
}

data class Reminder(val alert: Alert, val at: Long)

/** Every reminder this phone should have pending. It replaces all that were scheduled before. */
fun reminderPlan(state: State, preferences: Preferences, now: Long): List<Reminder> {
    if (!preferences.enabled) return emptyList()
    val newborn = NewbornSchedule(state.newborn.enabled, nextFeedAt(feedTiming(state.newborn), latestFeed(state.entries)?.care))
    fun due(kind: Kind, minutes: Int) = reminderDueAt(kind, newborn, lastCare(state.entries, kind, now), minutes)
    return listOfNotNull(
        due(Kind.feed, preferences.feed)?.let { Reminder(Alert.feed, it) },
        due(Kind.diaper, preferences.diaper)?.let { Reminder(Alert.diaper, it) },
    ).filter { it.at > now }
}

private fun lastCare(entries: List<Entry>, kind: Kind, now: Long): CareSnapshot? {
    val entry = entries.firstOrNull { it.kind == kind && it.running }
        ?: entries.firstOrNull { it.kind == kind && it.start <= now + EntryLimits.plannedThresholdMs }
    return entry?.care
}

/**
 * All that background refresh remembers between runs, and nothing about the journal itself. Whenever a
 * state is shown or fetched, store the one that [newest] returns. Drop it when alerts are turned off or
 * on sign-out.
 */
@Serializable
data class JournalMark(val revision: Int, val hashes: Set<String>) {
    /**
     * True when another caregiver added or changed an entry after [previous]. Deletions and this
     * caregiver's own changes don't count. A missing [previous] only sets the baseline.
     */
    fun hasNewsSince(previous: JournalMark?): Boolean =
        previous != null && revision > previous.revision && hashes.any { it !in previous.hashes }

    /** The mark to keep: this one, unless [stored] already describes a later revision. */
    fun newest(stored: JournalMark?): JournalMark = if (stored != null && stored.revision > revision) stored else this
}

fun journalMark(state: State): JournalMark {
    val digest = MessageDigest.getInstance("SHA-256")
    val hashes = HashSet<String>()
    for (entry in state.entries) {
        if (entry.updatedBy != state.me.id) hashes += shortHex(digest.digest("${entry.id}:${entry.version}".toByteArray()))
    }
    return JournalMark(state.revision, hashes)
}

private const val hexDigits = "0123456789abcdef"

private fun shortHex(hash: ByteArray): String {
    val text = CharArray(10)
    for (i in 0 until 5) {
        text[2 * i] = hexDigits[hash[i].toInt() shr 4 and 15]
        text[2 * i + 1] = hexDigits[hash[i].toInt() and 15]
    }
    return String(text)
}
