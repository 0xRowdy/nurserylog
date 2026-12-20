import { useMemo, useState } from 'react'
import { Bell, CalendarDays, ChevronRight, ClipboardList, CloudMoon, Image, Plus, Search, Square, Timer, X } from 'lucide-react'
import { entryLimits, kinds, type Entry, type Kind, type State } from '../shared/types.ts'
import { dailyTotals, localDay, sleepEstimate } from '../shared/analytics.ts'
import { age, dateKey, duration, elapsed, shortDate, time, volume } from '../shared/format.ts'
import { latestFeed } from '../shared/newborn.ts'
import { CareIcon, labels, summary } from './entries.tsx'
import { Sheet } from './ui.tsx'
import { NextFeed } from './Newborn.tsx'

type JournalProps = {
  state: State, now: number, onEdit: (entry: Entry) => void, onAdd: (kind: Kind) => void,
  openPicker: () => void, photoUrl: (entry: Entry) => string
}

export function Picker({ onAdd, close }: { onAdd: JournalProps['onAdd'], close: () => void }) {
  return <Sheet title="Log an activity" onClose={close}><div className="picker">
    {kinds.map(k => <button className={'pick ' + k} key={k} onClick={() => onAdd(k)}>
      <span className="symbol"><CareIcon kind={k}/></span>{labels[k]}</button>)}
  </div></Sheet>
}

function Entries({ state, entries, onEdit, photoUrl, now, byDay }: Pick<JournalProps, 'state'|'onEdit'|'photoUrl'|'now'> & { entries: Entry[], byDay?: boolean }) {
  const today = dateKey(now)
  const yesterday = dateKey(localDay(now, -1))
  return <div className="entries">{entries.map((e,i) => {
    const [title, detail] = summary(e, state.baby.units)
    const day = dateKey(e.start)
    const author = state.members.find(m => m.id === e.author)?.name
    const name = day === today ? 'Today' : day === yesterday ? 'Yesterday' : new Date(e.start).toLocaleDateString(undefined, {dateStyle:'medium'})
    return <div key={e.id}>
      {byDay && (!i || dateKey(entries[i - 1].start) !== day) && <h3 className="date-heading">{name}</h3>}
      <button className={'entry-row ' + e.kind} onClick={() => onEdit(e)}>
        {e.hasPhoto ? <img className="entry-thumb" src={photoUrl(e)} alt="Attached photo" loading="lazy"/> : <span className="symbol"><CareIcon kind={e.kind}/></span>}
        <span className="entry-copy"><strong>{title}</strong>{detail && <span>{detail}</span>}
          {e.note && <span className="entry-note">{e.note}</span>}
          <small>{author}{e.updatedBy !== e.author && ' · Edited by ' + state.members.find(m => m.id === e.updatedBy)?.name}</small>
        </span>
        <span className="entry-time">{!byDay && day !== today && <small>{shortDate(e.start)}</small>}{time(e.start)}
          {'running' in e && e.running && <small className="running"><Timer size={13}/> {elapsed(now-e.start)}</small>}
          {e.start > now + entryLimits.plannedThresholdMs && <small>Planned</small>}
        </span><ChevronRight size={16}/>
      </button>
    </div>
  })}</div>
}

function Empty({ onClick }: { onClick: () => void }) {
  return <div className="empty"><ClipboardList size={32}/><h3>Your log is ready</h3>
    <p>Record the first activity and everyone in your family will see it here.</p>
    <button className="button secondary" onClick={onClick}><Plus size={18}/>Log an activity</button></div>
}

const handoff = ['feed', 'diaper', 'sleep'] as const
const quick: Kind[] = ['feed', 'diaper', 'sleep', 'pump', 'milestone']

function since(t: number, now: number) {
  const minutes = Math.floor((now - t) / 60_000)
  if (minutes < 1) return 'Just now'
  if (minutes >= 1440) return Math.floor(minutes / 1440) + 'd ago'
  return duration(now - t) + ' ago'
}

export function Today(props: JournalProps & { setupAlerts?: () => void, journal: () => void, trends: () => void, invite:React.ReactNode, handoffGuide:React.ReactNode, quickGuide:React.ReactNode }) {
  const { state, now, onEdit, onAdd, openPicker, journal, trends } = props
  const { entries, baby } = state
  const feed = latestFeed(entries)
  const minute = Math.floor(now / 60_000)
  const { total, estimate, active, latest, recent, planned } = useMemo(() => {
    const past = entries.filter(e => e.start <= now + entryLimits.plannedThresholdMs)
    const active = past.filter(e => 'running' in e && e.running)
    return {
      total: dailyTotals(past, now, now, now).total,
      estimate: sleepEstimate(past, now), active,
      latest: handoff.map(k => active.find(e => e.kind === k) ?? past.find(e => e.kind === k)),
      recent: past.slice(0, 6), planned: entries.filter(e => e.start > now + entryLimits.plannedThresholdMs).slice(-2).reverse()
    }
  }, [entries, minute])
  const today = new Date(now).toLocaleDateString(undefined, { weekday: 'long', month: 'long', day: 'numeric' })
  const name = baby.name + (baby.name.toLowerCase().endsWith('s') ? '’' : '’s')
  return <>
    <div className="section-heading day-heading"><div><h1>{name} day</h1>
      <p>{today} <span>·</span> {age(baby.birthDate, now)}</p></div>
      <button className="button desktop-add" onClick={openPicker}><Plus size={20}/>Log activity</button>
    </div>
    {props.handoffGuide}
    <section aria-label="Last care" className="handoff">
      {state.newborn.enabled && <NextFeed mode={state.newborn} feed={feed} now={now}
        open={() => feed ? onEdit(feed) : onAdd('feed')}/>}
      {state.newborn.enabled && props.setupAlerts && <button className="text-button feed-alerts" onClick={props.setupAlerts}>
        <Bell size={17}/>Set up feed alerts on this phone</button>}
      <div className="last-three">{handoff.map((kind, i) => {
        const entry = latest[i]
        const running = entry && 'running' in entry && entry.running
        const ended = entry && 'end' in entry ? entry.end : undefined
        const [title, detail] = entry ? summary(entry, baby.units) : ['', '']
        const sub = kind === 'feed' ? [title, detail.split(' · ')[0]].filter(Boolean).join(' · ').replace(' fl oz', '\u00a0fl\u00a0oz') : detail
        return <button className={'last ' + kind} key={kind} onClick={() => entry ? onEdit(entry) : onAdd(kind)}>
          <span className="last-title"><CareIcon kind={kind} size={20}/> {running ? 'Active ' : 'Last '}{kind}</span>
          <strong>{entry ? running ? elapsed(now - entry.start) : since(ended ?? entry.start, now) : 'Log ' + kind}</strong>
          <span className="last-detail">{entry ? sub || (running ? 'Started ' + time(entry.start) : time(entry.start)) : 'No entries yet'}</span>
          {entry && !running && <small>{ended ? 'Ended ' : ''}{time(ended ?? entry.start)}</small>}
        </button>
      })}</div>
      <button className="sleep-hint" onClick={trends}>
        <CloudMoon size={24}/><span><strong>{estimate.label}{estimate.time != null && ' · ' + time(estimate.time) + (estimate.end ? ' – ' + time(estimate.end) : '')}</strong>
        <span>{estimate.detail}</span></span><ChevronRight size={17}/>
      </button>
    </section>
    {active.length > 0 && <section className="active-timers" aria-label="Running timers">{active.map(e => <button key={e.id} onClick={() => onEdit(e)}>
      <Timer size={20}/><strong>{summary(e, baby.units)[0]} · {elapsed(now-e.start)}</strong><span><Square size={13}/> Finish</span>
    </button>)}</section>}
    {props.quickGuide}
    <section className="quick-section"><div className="quick-heading"><h2>Quick log</h2>{props.invite}</div>
      <div className="quick">
        {quick.map(k => <button className={'quick-item ' + k} key={k} onClick={() => onAdd(k)}>
          <CareIcon kind={k} size={25}/>{labels[k]}</button>)}
        <button className="quick-item more" onClick={openPicker}><Plus size={25}/>More</button>
      </div>
    </section>
    <div className="day-columns">
      <section className="recent">
        <div className="section-heading"><h2>Recent activity</h2><button className="text-button" onClick={journal}>See all <ChevronRight size={16}/></button></div>
        {recent.length ? <Entries {...props} entries={recent}/> : <Empty onClick={openPicker}/>}
      </section>
      <aside className="day-stats">
        <div className="section-heading"><h2>Today so far</h2></div>
        <dl>{[
          ['Feeds', total.feeds],
          ['Bottle milk', volume(total.bottleMl, baby.units)],
          ['Nursing', duration(total.nursingMs)],
          ['Diapers', total.diapers],
          ['Sleep', duration(total.sleepMs)],
          ['Pumped', volume(total.pumpedMl, baby.units)],
          ['Tummy time', duration(total.tummyMs)]
        ].map(([label,value]) => <div key={label}><dt>{label}</dt><dd>{value}</dd></div>)}</dl>
        <button className="text-button" onClick={trends}>View trends <ChevronRight size={16}/></button>
        {!!planned.length && <><h2 className="upcoming"><CalendarDays size={19}/>Coming up</h2><Entries {...props} entries={planned}/></>}
      </aside>
    </div>
  </>
}

export function Journal(props: JournalProps & {guide: React.ReactNode}) {
  const {state, now, openPicker} = props
  const [kind, setKind] = useState('all')
  const [query, setQuery] = useState('')
  const [day, setDay] = useState('')
  const [limit, setLimit] = useState(40)
  const [photos, setPhotos] = useState(false)
  const filtered = useMemo(() => {
    const q = query.trim().toLowerCase()
    return state.entries.filter(e => (kind === 'all' || kind === e.kind || kind === 'upcoming' && e.start > now)
      && (!day || day === dateKey(e.start)) && (!photos || e.hasPhoto)
      && (!q || [...summary(e, state.baby.units), e.note, state.members.find(m => m.id === e.author)?.name].join(' ').toLowerCase().includes(q)))
  }, [state, kind, day, photos, query, Math.floor(now/60_000)])
  return <>
    <div className="section-heading"><h1>Journal</h1><button className="button desktop-add" onClick={openPicker}><Plus size={18}/>Log activity</button></div>
    {props.guide}
    <div className="filters">
      <label className="search"><Search size={19}/><input type="search" placeholder="Search notes and activities" aria-label="Search journal" value={query} onChange={e => {setQuery(e.target.value); setLimit(40)}}/></label>
      <select aria-label="Activity" value={kind} onChange={e => {setKind(e.target.value); setLimit(40)}}>
        <option value="all">All activities</option>
        <option value="upcoming">Upcoming</option>
        {kinds.map(k => <option key={k} value={k}>{labels[k]}</option>)}
      </select>
      <label className="filter-date"><input aria-label="Journal date" type="date" value={day} onChange={e => {setDay(e.target.value);setLimit(40)}}/>{!day && <span>All dates</span>}</label>
      <button className="icon-btn" aria-label="Photos only" aria-pressed={photos} title="Photos only" onClick={() => setPhotos(!photos)}><Image size={20}/></button>
    </div>
    <div className="filter-result"><span>{filtered.length} {filtered.length === 1 ? 'entry' : 'entries'}</span>
      {(query || day || photos || kind !== 'all') && <button className="text-button" onClick={() => {setQuery('');setKind('all');setDay('');setPhotos(false);setLimit(40)}}><X size={15}/>Clear filters</button>}
    </div>
    {!state.entries.length ? <Empty onClick={openPicker}/> : !filtered.length ? <p>No entries match these filters.</p> :
      <Entries {...props} entries={filtered.slice(0,limit)} byDay/>}
    {filtered.length > limit && <button className="button secondary more-entries" onClick={() => setLimit(limit+40)}>Show older entries</button>}
  </>
}
