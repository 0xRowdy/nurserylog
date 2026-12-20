import type { Entry, FeedEntry, FeedEntryInput, FeedTiming, NewbornMode } from './types.ts'

export const defaultNewborn: NewbornMode = { enabled: false, from: 'start', minutes: 120 }
export const reminderGraceMs = 15 * 60_000

export type CareSnapshot = { start: number, end: number | null, running: boolean }

export function feedTiming(mode: FeedTiming): FeedTiming {
  return { from: mode.from, minutes: mode.minutes }
}

// An untimed feed has just one timestamp. A running feed has no end yet.
export function nextFeedAt(timing: FeedTiming, feed?: Pick<FeedEntryInput, 'start' | 'end' | 'running'>) {
  if (!feed || (timing.from === 'end' && feed.running)) return
  const anchor = timing.from === 'start' ? feed.start : feed.end ?? feed.start
  return anchor + timing.minutes * 60_000
}

export function effectiveNewborn(stored: NewbornMode, latestFeed?: Pick<FeedEntryInput, 'nextFeed'>): NewbornMode {
  return { ...stored, ...latestFeed?.nextFeed }
}

export function latestFeed(entries: readonly Entry[]): FeedEntry | undefined {
  return entries.find((e): e is FeedEntry => e.kind === 'feed')
}

export function isEarlierFeed(entries: readonly Entry[], id: string, start: number) {
  return entries.some(e => e.kind === 'feed' && e.id !== id && e.start > start)
}

export function prepareFeedWrite<T extends { nextFeed?: FeedTiming } & Record<string, unknown>>(params: {
  entry: T
  stored: NewbornMode
  previous?: Pick<FeedEntryInput, 'nextFeed'>
  priorLatest?: Pick<FeedEntryInput, 'nextFeed'>
  newbornEnabled?: boolean
}): { entry: T & { nextFeed?: FeedTiming }, settingsToSave?: NewbornMode } {
  const settings = effectiveNewborn(params.stored, params.priorLatest)
  if (typeof params.newbornEnabled === 'boolean') settings.enabled = params.newbornEnabled
  // Older clients, shortcuts and Home Assistant don't send the optional timing fields.
  const nextFeed = params.entry.nextFeed ?? params.previous?.nextFeed ?? (settings.enabled ? feedTiming(settings) : undefined)
  const entry = nextFeed ? { ...params.entry, nextFeed } : { ...params.entry }
  return { entry, settingsToSave: params.newbornEnabled !== undefined ? settings : undefined }
}

export function finalizeFeedSchedule<T extends Pick<FeedEntryInput, 'id' | 'nextFeed'>>(params: {
  entry: Pick<FeedEntryInput, 'id' | 'nextFeed'>
  stored: NewbornMode
  priorLatest?: T
  isNewest: boolean
}): { settingsToSave?: NewbornMode, backfillPriorFeed?: T } {
  if (!params.entry.nextFeed || !params.isNewest) return {}
  let backfillPriorFeed: T | undefined
  // A feed logged before newborn mode used the family default. Keep that
  // deadline available if this new feed is later deleted or moved back.
  if (params.priorLatest && params.priorLatest.id !== params.entry.id && !params.priorLatest.nextFeed) {
    backfillPriorFeed = { ...params.priorLatest, nextFeed: feedTiming(effectiveNewborn(params.stored, params.priorLatest)) }
  }
  return { settingsToSave: effectiveNewborn(params.stored, params.entry), backfillPriorFeed }
}

export function reminderDueAt(params: {
  kind: 'feed' | 'diaper'
  newborn: { enabled: boolean, due?: number }
  lastCare: CareSnapshot | null
  deviceMinutes: number
}): number | undefined {
  if (params.kind === 'feed' && params.newborn.enabled) return params.newborn.due
  if (!params.lastCare || params.lastCare.running || !params.deviceMinutes) return undefined
  return (params.lastCare.end ?? params.lastCare.start) + params.deviceMinutes * 60_000
}

export function isReminderDue(due: number | undefined, sentAt: number, now: number) {
  return due != null && due <= now && due > sentAt && now - due <= reminderGraceMs
}
