import { useState } from 'react'
import { AlarmClock, ChevronRight } from 'lucide-react'
import { dateKey, duration, elapsed, shortDate, time } from '../shared/format.ts'
import { nextFeedAt } from '../shared/newborn.ts'
import type { FeedEntry, FeedTiming, NewbornMode } from '../shared/types.ts'
import { Choices } from './ui.tsx'

const intervals = Array.from({length: 23}, (_, i) => 30 + 15 * i)

function deadline(due: number, now: number) {
  return dateKey(due) === dateKey(now) ? time(due) : shortDate(due) + ' · ' + time(due)
}

export function FeedSchedule({enabled, setEnabled, timing, setTiming, due, now, earlier}: {
  enabled: boolean, setEnabled: (on: boolean) => void, timing: FeedTiming, setTiming: (next: FeedTiming) => void,
  due?: number, now: number, earlier: boolean
}) {
  const [custom, setCustom] = useState(false)
  const showCustom = custom || !intervals.includes(timing.minutes)
  return <div className="feed-schedule">
    <label className="mode-toggle"><span>Newborn mode
      {!enabled && <small>Share a countdown to the next feed.</small>}</span>
      <input type="checkbox" role="switch" checked={enabled} onChange={e => setEnabled(e.target.checked)}/>
    </label>
    {enabled && <>
      <div className="timing-fields">
        <div><Choices title="Count from" value={timing.from} options={[['start','Start'],['end','End']]}
          onChange={from => setTiming({...timing,from})}/></div>
        <label>Next feed after
          <select value={showCustom ? 'custom' : timing.minutes} onChange={e => {
            setCustom(e.target.value === 'custom')
            if (e.target.value !== 'custom') setTiming({...timing,minutes:Number(e.target.value)})
          }}>
            {intervals.map(m => <option key={m} value={m}>{duration(m * 60_000)}</option>)}
            <option value="custom">Custom</option>
          </select>
        </label>
      </div>
      {showCustom && <label>Interval in minutes<input type="number" inputMode="numeric" min="1" max="1440" step="1" required
        value={timing.minutes || ''} onChange={e => {setCustom(true); setTiming({...timing, minutes:Number(e.target.value)})}}/></label>}
      {earlier ? <small>An earlier feed won’t replace the latest countdown.</small> :
        due == null ? <strong>Countdown starts when this feed ends.</strong> :
        Number.isFinite(due) && timing.minutes > 0 && timing.minutes <= 1440 &&
          <strong>Next feed {due <= now ? 'was due' : 'at'} {deadline(due,now)}</strong>}
      <small>All caregivers with notifications on get the reminder.</small>
    </>}
  </div>
}

export function NextFeed({mode, feed, now, open}: {
  mode: NewbornMode, feed?: FeedEntry, now: number, open: () => void
}) {
  const due = nextFeedAt(mode, feed)
  const overdue = due != null && now >= due
  return <button className={'next-feed' + (overdue ? ' is-due' : '')} onClick={open}>
    <AlarmClock size={22} aria-hidden/>
    <span>
      <strong>{overdue ? 'Feed due' : 'Next feed'}{due != null && ' · ' + deadline(due,now)}</strong>
      <span>{!feed ? 'Log a feed to start the countdown' : due == null ? 'Countdown starts when this feed ends' :
        duration(mode.minutes * 60_000) + ' from ' + (mode.from === 'end' && !feed.end ? 'logged time' : 'feed ' + mode.from)}</span>
    </span>
    {due != null && <b role="timer">{overdue
      ? now - due < 60_000 ? 'Due now' : duration(now - due) + ' overdue'
      : elapsed(due - now + 999)}</b>}
    <ChevronRight size={17} aria-hidden/>
  </button>
}
