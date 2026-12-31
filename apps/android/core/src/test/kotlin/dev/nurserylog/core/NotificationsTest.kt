package dev.nurserylog.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NotificationsTest {
    private val now = 1_793_647_230_000
    private val minute = 60_000L
    private val on = Preferences(enabled = true, feed = 180, diaper = 120)

    private fun state(vararg entries: Entry, newborn: NewbornMode = defaultNewborn, revision: Int = 1) =
        sampleState.copy(newborn = newborn, entries = entries.sortedByDescending { it.start }, revision = revision)

    @Test
    fun `reminders follow the latest feed and diaper`() {
        val state = state(
            entry(Kind.feed, now - 60 * minute).copy(end = now - 40 * minute),
            entry(Kind.feed, now - 300 * minute), entry(Kind.diaper, now - 30 * minute),
        )
        val feed = Reminder(Alert.feed, now + 140 * minute)
        val diaper = Reminder(Alert.diaper, now + 90 * minute)
        assertEquals(listOf(feed, diaper), reminderPlan(state, on, now))
        assertEquals(listOf(feed), reminderPlan(state, on.copy(diaper = 0), now))
        assertEquals(emptyList(), reminderPlan(state, on.copy(enabled = false), now))
        assertEquals(emptyList(), reminderPlan(state, Preferences().copy(feed = 180), now))
        assertEquals(emptyList(), reminderPlan(state(), on, now))
        assertEquals(listOf(diaper), reminderPlan(state, on.copy(feed = 30), now))
    }

    @Test
    fun `a running timer has no deadline, even when a later entry exists`() {
        val state = state(entry(Kind.feed, now - 90 * minute).copy(running = true), entry(Kind.feed, now - 10 * minute, id = "e2"))
        assertEquals(emptyList(), reminderPlan(state, on, now))
    }

    @Test
    fun `newborn mode replaces the feed interval with the shared deadline`() {
        val mode = NewbornMode(true, CountFrom.end, 90)
        val fed = state(entry(Kind.feed, now - 20 * minute), newborn = mode)
        val shared = listOf(Reminder(Alert.feed, now + 70 * minute))
        assertEquals(shared, reminderPlan(fed, on, now))
        assertEquals(shared, reminderPlan(fed, Preferences(enabled = true, updates = false), now))
        val feeding = state(entry(Kind.feed, now - 20 * minute).copy(running = true), newborn = mode)
        assertEquals(emptyList(), reminderPlan(feeding, on, now))
    }

    @Test
    fun `background alerts cover only what someone else added or changed`() {
        val mine = entry(Kind.feed, now, id = "a")
        val theirs = entry(Kind.diaper, now, id = "b", by = "m2")
        val seen = journalMark(state(mine, theirs, revision = 4))
        fun news(vararg entries: Entry, revision: Int = 5) = journalMark(state(*entries, revision = revision)).hasNewsSince(seen)

        assertFalse(seen.hasNewsSince(null))
        assertFalse(news(mine, theirs))
        assertFalse(news(mine))
        assertFalse(news(mine, theirs, entry(Kind.note, now, id = "c")))
        assertFalse(news(mine, theirs.copy(updatedBy = "m1", version = 2)))
        assertTrue(news(mine, theirs.copy(version = 2)))
        assertTrue(news(mine.copy(updatedBy = "m2", version = 2), theirs))
        assertTrue(news(mine, entry(Kind.note, now, id = "c", by = "m2")))
    }

    @Test
    fun `an older mark is never news and never replaces a newer one`() {
        val older = journalMark(state(entry(Kind.note, now, id = "a", by = "m2"), revision = 4))
        val newer = journalMark(state(entry(Kind.note, now, id = "b", by = "m2"), revision = 5))
        assertTrue(newer.hasNewsSince(older))
        assertFalse(older.hasNewsSince(newer))
        assertFalse(newer.copy(hashes = older.hashes).hasNewsSince(newer))
        assertEquals(newer, older.newest(newer))
        assertEquals(newer, newer.newest(older))
        assertEquals(older, older.newest(null))
    }

    @Test
    fun `a mark holds nothing that identifies an entry`() {
        val theirs = entry(Kind.note, now, id = "00000000-0000-4000-8000-000000000001", by = "m2").copy(note = "Smile")
        val saved = json.encodeToString(JournalMark.serializer(), journalMark(state(theirs)))
        assertTrue(Regex("""\{"revision":1,"hashes":\["[0-9a-f]{10}"]}""").matches(saved), saved)
    }

    @Test
    fun `a reminder is due once and not long after its time`() {
        assertTrue(isReminderDue(now, sentAt = 0, now = now))
        assertFalse(isReminderDue(now + 1, sentAt = 0, now = now))
        assertFalse(isReminderDue(now, sentAt = now, now = now))
        assertFalse(isReminderDue(now - reminderGraceMs - 1, sentAt = 0, now = now))
        assertFalse(isReminderDue(null, sentAt = 0, now = now))
    }
}
