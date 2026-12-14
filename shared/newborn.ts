import type { EntryInput, FeedTiming, NewbornMode } from './types.ts'

export const defaultNewborn: NewbornMode = { enabled: false, from: 'start', minutes: 120 }

// An untimed feed has just one timestamp. A running feed has no end yet.
export function nextFeedAt(timing: FeedTiming, feed?: Pick<EntryInput, 'start' | 'end' | 'running'>) {
  if (!feed || (timing.from === 'end' && feed.running)) return
  const anchor = timing.from === 'start' ? feed.start : feed.end ?? feed.start
  return anchor + timing.minutes * 60_000
}

export function feedTiming(mode: NewbornMode): FeedTiming {
  return { from: mode.from, minutes: mode.minutes }
}
