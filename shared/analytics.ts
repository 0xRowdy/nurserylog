import type { Entry } from './types.ts'

const minute = 60_000
const hour = 60 * minute

export function localDay(time: number, offset = 0) {
  const date = new Date(time)
  date.setDate(date.getDate() + offset)
  date.setHours(0, 0, 0, 0)
  return date.getTime()
}

type Span = { start: number, end: number }

// A sleep logged twice by different caregivers is still one span of time.
function sleepSpans(entries: Entry[], from: number, until: number, joinGap = 0) {
  const merged: Span[] = []
  for (const entry of entries.filter(e => e.kind === 'sleep').sort((a, b) => a.start - b.start)) {
    const start = Math.max(from, entry.start)
    const end = Math.min(until, entry.running ? until : entry.end ?? entry.start)
    if (end <= start) continue
    const last = merged.at(-1)
    if (last && start <= last.end + joinGap) last.end = Math.max(last.end, end)
    else merged.push({ start, end })
  }
  return merged
}

function totals() {
  return {
    feeds: 0, bottles: 0, bottleMl: 0, nursing: 0, nursingMs: 0, solids: 0,
    diapers: 0, wet: 0, dirty: 0, dry: 0, pumps: 0, pumpedMl: 0, sleepMs: 0, tummyMs: 0,
  }
}

export type Totals = ReturnType<typeof totals>

// Counts belong to the start date. Elapsed time belongs to the days it spans.
export function dailyTotals(entries: Entry[], from: number, through: number, now: number) {
  const days = new Map<number, Totals>()
  const first = localDay(from)
  const until = Math.min(localDay(through, 1), now + 1)
  if (!(first < until)) return { days: [], total: totals() }
  for (let start = first; start < until; start = localDay(start, 1)) days.set(start, totals())

  function addDuration(key: 'sleepMs' | 'nursingMs' | 'tummyMs', start: number, end: number) {
    let cursor = Math.max(first, start)
    const stop = Math.min(until, now, end)
    while (cursor < stop) {
      const boundary = Math.min(localDay(cursor, 1), stop)
      days.get(localDay(cursor))![key] += boundary - cursor
      cursor = boundary
    }
  }

  for (const entry of entries) {
    const { kind, start, method, diaper } = entry
    if (start >= until) continue
    if ((kind === 'feed' && method === 'nursing') || kind === 'tummy') {
      addDuration(kind === 'tummy' ? 'tummyMs' : 'nursingMs', start, entry.running ? now : entry.end ?? start)
    }
    if (start < first) continue
    const day = days.get(localDay(start))!
    if (kind === 'feed') {
      day.feeds++
      if (method === 'nursing') day.nursing++
      if (method === 'solids') day.solids++
      if (method === 'bottle') {
        day.bottles++
        day.bottleMl += entry.amountMl ?? 0
      }
    } else if (kind === 'pump') {
      day.pumps++
      day.pumpedMl += entry.amountMl ?? 0
    } else if (kind === 'diaper') {
      day.diapers++
      if (diaper === 'both' || diaper === 'wet') day.wet++
      if (diaper === 'both' || diaper === 'dirty') day.dirty++
      if (diaper === 'dry') day.dry++
    }
  }
  for (const span of sleepSpans(entries, first, until)) addDuration('sleepMs', span.start, span.end)

  const total = totals()
  const keys = Object.keys(total) as (keyof Totals)[]
  for (const day of days.values()) for (const key of keys) total[key] += day[key]
  return { days: [...days].map(([date, counts]) => ({ date, ...counts })), total }
}

function middle(values: number[]) {
  const sorted = [...values].sort((a, b) => a - b)
  const mid = Math.floor(sorted.length / 2)
  return sorted.length % 2 ? sorted[mid] : (sorted[mid] + sorted[mid - 1]) / 2
}

function clockMinutes(time: number) {
  const date = new Date(time)
  return date.getHours() * 60 + date.getMinutes()
}

export type SleepEstimate = { label: string, detail: string, time?: number, end?: number }

export function sleepEstimate(entries: Entry[], now: number): SleepEstimate {
  if (entries.some(e => e.kind === 'sleep' && e.start <= now && e.running)) {
    return { label: 'Sleeping now', detail: 'End the sleep timer to update the next estimate.' }
  }
  const spans = sleepSpans(entries, localDay(now, -14), now, 10 * minute)
  const last = spans.at(-1)
  const learning = { label: 'Sleep estimate', detail: 'Log a few more sleeps to learn your baby’s rhythm.' }
  if (!last) return learning
  const stale = { label: 'Sleep estimate', detail: 'Log the latest sleep to refresh the estimate.' }
  if (now - last.end > 6 * hour) return stale

  const allGaps: number[] = []
  const similarGaps: number[] = []
  const nights = new Map<number, number>()
  for (const [index, span] of spans.entries()) {
    const prior = spans[index - 1]
    if (prior) {
      const gap = span.start - prior.end
      // Skip long gaps that can represent missed entries.
      if (gap <= 6 * hour) {
        allGaps.push(gap)
        const distance = Math.abs(clockMinutes(prior.end) - clockMinutes(last.end))
        if (Math.min(distance, 1440 - distance) <= 180) similarGaps.push(gap)
      }
    }

    // The first longer evening sleep anchors each night, including after midnight.
    let clock = clockMinutes(span.start)
    if (clock < 120) clock += 1440
    if (clock >= 18 * 60 && span.end - span.start >= 90 * minute) {
      const night = localDay(span.start, clock >= 1440 ? -1 : 0)
      if (!nights.has(night)) nights.set(night, clock)
    }
  }

  const gaps = (similarGaps.length >= 3 ? similarGaps : allGaps).slice(-12)
  const expected = gaps.length >= 3 ? last.end + middle(gaps) : undefined
  if (nights.size >= 3) {
    const starts = [...nights.values()].slice(-7)
    const median = middle(starts)
    const spread = middle(starts.map(t => Math.abs(t - median)))
    const evening = new Date(localDay(last.end, clockMinutes(last.end) < 120 ? -1 : 0))
    const center = evening.setMinutes(median)
    const radius = Math.max(15, spread) * minute
    if (spread <= 60 && center > last.end && center <= last.end + 3 * hour &&
        (!expected || center <= expected + hour) && center + radius >= now) {
      return {
        label: 'Bedtime', time: Math.max(last.end, center - radius), end: center + radius,
        detail: `Based on longer evening sleeps over ${starts.length} nights.`,
      }
    }
  }
  if (!expected) return learning
  const radius = Math.max(10 * minute, middle(gaps.map(gap => Math.abs(last.end + gap - expected))))
  if (expected + radius < now) return stale
  const clock = clockMinutes(expected)
  return {
    label: clock >= 5 * 60 && clock < 18 * 60 ? 'Next nap' : 'Next sleep',
    time: Math.max(last.end, expected - radius), end: expected + radius,
    detail: `Based on ${gaps.length} recent stretches of awake time.`,
  }
}
