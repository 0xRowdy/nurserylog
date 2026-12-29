package dev.nurserylog.core

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

private const val hourMs = 60 * minuteMs

val medicalKinds = listOf(Kind.visit, Kind.vaccine, Kind.medicine, Kind.temperature)

/** Midnight at the start of the local day, [offset] days away. */
fun localDay(time: Long, zone: ZoneId, offset: Int = 0): Long =
    localDate(time, zone).plusDays(offset.toLong()).atStartOfDay(zone).toInstant().toEpochMilli()

private data class Span(val start: Long, val end: Long)

/** A sleep logged twice by different caregivers is still one span of time. */
private fun sleepSpans(entries: List<Entry>, from: Long, until: Long, joinGap: Long = 0): List<Span> {
    val merged = mutableListOf<Span>()
    for (entry in entries.filter { it.kind == Kind.sleep }.sortedBy { it.start }) {
        val start = maxOf(from, entry.start)
        val end = minOf(until, if (entry.running) until else entry.end ?: entry.start)
        if (end <= start) continue
        val last = merged.lastOrNull()
        if (last != null && start <= last.end + joinGap) merged[merged.lastIndex] = last.copy(end = maxOf(last.end, end))
        else merged += Span(start, end)
    }
    return merged
}

@Serializable
data class Totals(
    val feeds: Int = 0,
    val bottles: Int = 0,
    val bottleMl: Double = 0.0,
    val nursing: Int = 0,
    val nursingMs: Long = 0,
    val solids: Int = 0,
    val diapers: Int = 0,
    val wet: Int = 0,
    val dirty: Int = 0,
    val dry: Int = 0,
    val pumps: Int = 0,
    val pumpedMl: Double = 0.0,
    val sleepMs: Long = 0,
    val tummyMs: Long = 0,
) {
    internal operator fun plus(o: Totals) = Totals(
        feeds + o.feeds, bottles + o.bottles, bottleMl + o.bottleMl, nursing + o.nursing, nursingMs + o.nursingMs,
        solids + o.solids, diapers + o.diapers, wet + o.wet, dirty + o.dirty, dry + o.dry, pumps + o.pumps,
        pumpedMl + o.pumpedMl, sleepMs + o.sleepMs, tummyMs + o.tummyMs,
    )
}

data class DayTotals(val date: Long, val totals: Totals)
data class DailyTotals(val days: List<DayTotals>, val total: Totals)

private fun count(entry: Entry): Totals {
    fun one(condition: Boolean) = if (condition) 1 else 0
    return when (entry.kind) {
        Kind.feed -> Totals(
            feeds = 1,
            nursing = one(entry.method == FeedMethod.nursing),
            solids = one(entry.method == FeedMethod.solids),
            bottles = one(entry.method == FeedMethod.bottle),
            bottleMl = if (entry.method == FeedMethod.bottle) entry.amountMl ?: 0.0 else 0.0,
        )
        Kind.pump -> Totals(pumps = 1, pumpedMl = entry.amountMl ?: 0.0)
        Kind.diaper -> Totals(
            diapers = 1,
            wet = one(entry.diaper == DiaperType.both || entry.diaper == DiaperType.wet),
            dirty = one(entry.diaper == DiaperType.both || entry.diaper == DiaperType.dirty),
            dry = one(entry.diaper == DiaperType.dry),
        )
        else -> Totals()
    }
}

/** Counts belong to the start date. Elapsed time belongs to the days it spans. */
fun dailyTotals(entries: List<Entry>, from: Long, through: Long, now: Long, zone: ZoneId): DailyTotals {
    val first = localDay(from, zone)
    val until = minOf(localDay(through, zone, 1), now + 1)
    val days = generateSequence(first) { localDay(it, zone, 1) }.takeWhile { it < until }.associateWithTo(LinkedHashMap()) { Totals() }

    fun add(day: Long, amount: Totals) {
        days[day] = days.getValue(day) + amount
    }
    fun addDuration(start: Long, end: Long, amount: (Long) -> Totals) {
        var cursor = maxOf(first, start)
        val stop = minOf(until, now, end)
        while (cursor < stop) {
            val boundary = minOf(localDay(cursor, zone, 1), stop)
            add(localDay(cursor, zone), amount(boundary - cursor))
            cursor = boundary
        }
    }

    for (entry in entries) {
        if (entry.start >= until) continue
        val end = if (entry.running) now else entry.end ?: entry.start
        if (entry.kind == Kind.tummy) addDuration(entry.start, end) { Totals(tummyMs = it) }
        if (entry.kind == Kind.feed && entry.method == FeedMethod.nursing) addDuration(entry.start, end) { Totals(nursingMs = it) }
        if (entry.start >= first) add(localDay(entry.start, zone), count(entry))
    }
    for (span in sleepSpans(entries, first, until)) addDuration(span.start, span.end) { Totals(sleepMs = it) }

    return DailyTotals(days.map { DayTotals(it.key, it.value) }, days.values.fold(Totals(), Totals::plus))
}

private fun middle(values: List<Double>): Double {
    val sorted = values.sorted()
    val mid = sorted.size / 2
    return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid] + sorted[mid - 1]) / 2
}

private fun clockMinutes(time: Long, zone: ZoneId): Int =
    Instant.ofEpochMilli(time).atZone(zone).let { it.hour * 60 + it.minute }

@Serializable
data class SleepEstimate(val label: String, val detail: String, val time: Long? = null, val end: Long? = null)

fun sleepEstimate(entries: List<Entry>, now: Long, zone: ZoneId): SleepEstimate {
    if (entries.any { it.kind == Kind.sleep && it.start <= now && it.running }) {
        return SleepEstimate("Sleeping now", "End the sleep timer to update the next estimate.")
    }
    val spans = sleepSpans(entries, localDay(now, zone, -14), now, 10 * minuteMs)
    val learning = SleepEstimate("Sleep estimate", "Log a few more sleeps to learn your baby’s rhythm.")
    val last = spans.lastOrNull() ?: return learning
    val stale = SleepEstimate("Sleep estimate", "Log the latest sleep to refresh the estimate.")
    if (now - last.end > 6 * hourMs) return stale

    val allGaps = mutableListOf<Double>()
    val similarGaps = mutableListOf<Double>()
    val nights = LinkedHashMap<Long, Double>()
    for ((index, span) in spans.withIndex()) {
        val prior = spans.getOrNull(index - 1)
        // Skip long gaps that can represent missed entries.
        if (prior != null && span.start - prior.end <= 6 * hourMs) {
            val gap = (span.start - prior.end).toDouble()
            allGaps += gap
            val distance = abs(clockMinutes(prior.end, zone) - clockMinutes(last.end, zone))
            if (minOf(distance, 1440 - distance) <= 180) similarGaps += gap
        }

        // The first longer evening sleep anchors each night, including after midnight.
        val clock = clockMinutes(span.start, zone).let { if (it < 120) it + 1440 else it }
        if (clock >= 18 * 60 && span.end - span.start >= 90 * minuteMs) {
            nights.putIfAbsent(localDay(span.start, zone, if (clock >= 1440) -1 else 0), clock.toDouble())
        }
    }

    val gaps = (if (similarGaps.size >= 3) similarGaps else allGaps).takeLast(12)
    val expected = if (gaps.size >= 3) last.end + middle(gaps) else null
    if (nights.size >= 3) {
        val starts = nights.values.toList().takeLast(7)
        val median = middle(starts)
        val spread = middle(starts.map { abs(it - median) })
        val evening = localDate(last.end, zone).minusDays(if (clockMinutes(last.end, zone) < 120) 1 else 0)
        val center = evening.atStartOfDay().plusMinutes(median.toLong()).atZone(zone).toInstant().toEpochMilli()
        val radius = (maxOf(15.0, spread) * minuteMs).toLong()
        if (spread <= 60 && center > last.end && center <= last.end + 3 * hourMs &&
            (expected == null || center <= expected + hourMs) && center + radius >= now
        ) {
            return SleepEstimate(
                "Bedtime", "Based on longer evening sleeps over ${starts.size} nights.",
                maxOf(last.end, center - radius), center + radius,
            )
        }
    }
    if (expected == null) return learning
    val radius = maxOf(10.0 * minuteMs, middle(gaps.map { abs(last.end + it - expected) }))
    if (expected + radius < now) return stale
    return SleepEstimate(
        if (clockMinutes(expected.toLong(), zone) in 5 * 60 until 18 * 60) "Next nap" else "Next sleep",
        "Based on ${gaps.size} recent stretches of awake time.",
        maxOf(last.end, (expected - radius).toLong()), (expected + radius).toLong(),
    )
}

class Axis internal constructor(private val lo: Double, private val hi: Double, private val tick: Double) {
    val ticks: List<Double> = List((hi - lo).toInt() + 1) { (lo + it) * tick }
    fun percent(value: Double): Double = 100 * (value / tick - lo) / (hi - lo)
}

/** [values] must not be empty. */
fun computeAxis(values: List<Double>, zero: Boolean = false, integer: Boolean = false): Axis {
    val min = if (zero) 0.0 else values.min()
    val max = values.max()
    val pad = if (zero) 0.0 else maxOf((max - min) * 0.05, max * 0.005)
    val step = maxOf(if (integer) 1.0 else 0.001, (max - min + 2 * pad) / 4)
    val scale = 10.0.pow(floor(log10(step)))
    val tick = (listOf(1, 2, 5, 10).firstOrNull { it * scale >= step } ?: 10) * scale
    val lo = maxOf(0.0, floor((min - pad) / tick))
    return Axis(lo, maxOf(lo + 1, ceil((max + pad) / tick)), tick)
}

/** Midnight at the start of a YYYY-MM-DD date. Null when it is not a date. */
fun startOfDate(date: String, zone: ZoneId): Long? = parseDate(date)?.atStartOfDay(zone)?.toInstant()?.toEpochMilli()

/** Dates are YYYY-MM-DD except [first], the earliest record or birth date. */
@Serializable
data class ReportBounds(val first: Long, val earliest: String, val today: String, val defaultFrom: String)

fun reportBounds(entries: List<Entry>, baby: Baby, now: Long, zone: ZoneId): ReportBounds {
    val first = (entries.map { it.start } + listOfNotNull(startOfDate(baby.birthDate, zone))).minOrNull() ?: now
    return ReportBounds(
        first = first,
        earliest = dateKey(minOf(first, now), zone),
        today = dateKey(now, zone),
        defaultFrom = dateKey(maxOf(first, localDay(now, zone, -6)), zone),
    )
}

data class ReportData(
    val start: Long,
    val end: Long,
    val days: List<DayTotals>,
    val total: Totals,
    val growth: List<Entry>,
    val medical: List<Entry>,
    val notes: List<Entry>,
    /** Running timers are included through now. */
    val active: Boolean,
)

/** Null when the YYYY-MM-DD dates are not a range within [reportBounds]. */
fun buildReport(entries: List<Entry>, baby: Baby, from: String, through: String, now: Long, zone: ZoneId): ReportData? {
    val bounds = reportBounds(entries, baby, now, zone)
    val start = startOfDate(from, zone) ?: return null
    val end = startOfDate(through, zone) ?: return null
    if (from < bounds.earliest || through > bounds.today || start > end) return null
    val until = minOf(localDay(end, zone, 1), now + 1)
    val records = entries.filter { it.start in start until until }.sortedBy { it.start }
    val (days, total) = dailyTotals(entries, start, end, now, zone)
    return ReportData(
        start, end, days, total,
        growth = records.filter { it.kind == Kind.growth },
        medical = records.filter { it.kind in medicalKinds },
        notes = records.filter {
            it.kind !in medicalKinds && it.kind != Kind.growth &&
                (!it.note.isNullOrEmpty() || it.kind == Kind.note || it.kind == Kind.milestone)
        },
        active = through == bounds.today && entries.any { it.running && it.start < until },
    )
}
