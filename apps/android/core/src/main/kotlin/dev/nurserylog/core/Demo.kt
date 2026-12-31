package dev.nurserylog.core

import java.time.ZoneId
import java.util.UUID

fun demoState(now: Long, zone: ZoneId): State {
    val members = listOf(Member("1", "Sam", owner = true), Member("2", "Alex", owner = false))
    val entries = mutableListOf<Entry>()
    fun add(ago: Int, kind: Kind, minutes: Int? = null, details: Entry.() -> Entry = { this }) {
        val author = if (entries.size % 3 > 0) "1" else "2"
        val start = now - ago * minuteMs
        entries += Entry(
            id = UUID.randomUUID().toString(), kind = kind, start = start, end = minutes?.let { start + it * minuteMs },
            author = author, updatedBy = author, version = 1,
        ).details()
    }
    for (i in 0 until 7) {
        val day = 1440 * i
        for (j in 0 until 8) {
            val mins = day + j * 180
            add(mins + 109, Kind.sleep, 68 + (i + j * 3) % 25)
            if (j % 2 == 1) {
                add(mins + 11, Kind.feed, 9) { copy(method = FeedMethod.nursing, side = if (j % 4 == 1) Side.left else Side.right) }
            } else {
                add(mins + 11, Kind.feed) { copy(method = FeedMethod.bottle, milk = Milk.breast, amountMl = 74.0 + (i + j) % 4 * 5) }
            }
            if (j != 5) add(mins + 27, Kind.diaper) { copy(diaper = if (j % 3 > 0) DiaperType.wet else DiaperType.both) }
        }
        add(day + 151, Kind.pump, 15) { copy(side = Side.both, amountMl = 88.0 + i) }
    }
    add(6, Kind.note) { copy(note = "Fresh bottles are on the top shelf.") }
    add(185, Kind.milestone) { copy(title = "First walk outside", note = "Slept most of the way around the park.") }
    add(1580, Kind.visit) { copy(title = "Well-baby checkup", note = "Bring the growth chart next time.") }
    for (week in 0 until 5) {
        add(1590 + week * 7 * 1440, Kind.growth) {
            copy(weightG = 4490.0 - 195 * week, lengthCm = 55.0 - week, headCm = 37 - .65 * week)
        }
    }
    return State(
        baby = Baby("Riley", dateKey(localDay(now, zone, -37), zone), Units.us),
        newborn = defaultNewborn,
        me = members[0],
        members = members,
        entries = entries.sortedByDescending { it.start },
        revision = 0,
    )
}
