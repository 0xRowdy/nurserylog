import { useState, type ReactNode } from 'react'
import { ChevronLeft, ChevronRight, MoonStar, Plus, Printer } from 'lucide-react'
import type { Entry, Kind, State, Units } from '../shared/types.ts'
import { dailyTotals, localDay, sleepEstimate, type Totals } from '../shared/analytics.ts'
import { dateKey, duration, gramsPerOz, length, mlPerOz, time, volume, weight } from '../shared/format.ts'
import { summary } from './entries.tsx'
import './insights.css'

type Props = {
  state: State
  now: number
  onEdit: (entry: Entry) => void
  onAdd: (kind: Kind) => void
  view: 'trends' | 'growth' | 'report'
}

const shortDate = new Intl.DateTimeFormat(undefined, { month: 'short', day: 'numeric' })
const fullDate = new Intl.DateTimeFormat(undefined, { month: 'short', day: 'numeric', year: 'numeric' })
const weekday = new Intl.DateTimeFormat(undefined, { weekday: 'short' })
const digits = new Intl.NumberFormat(undefined, { maximumFractionDigits: 3 })
const items = (n: number, name: string) => `${n} ${name}${n === 1 ? '' : 's'}`
const startOf = (date: string) => new Date(`${date}T00:00`).getTime()

const measurements = {
  weightG: 'Weight',
  lengthCm: 'Length',
  headCm: 'Head circumference',
}
type Measure = keyof typeof measurements
const measures = Object.keys(measurements) as Measure[]

function measureText(field: Measure, value: number, units: Units) {
  return field === 'weightG' ? weight(value, units) : length(value, units)
}

function growthText(entry: Entry, units: Units) {
  return measures.flatMap(key => {
    const value = entry[key]
    return value == null ? [] : [`${measurements[key]} ${measureText(key, value, units)}`]
  }).join(' · ')
}

function Plot({ values, zero, integer, children }: {
  values: number[], zero?: boolean, integer?: boolean,
  children: (height: (n: number) => number) => ReactNode
}) {
  const min = zero ? 0 : Math.min(...values)
  const max = Math.max(...values)
  const pad = zero ? 0 : Math.max((max - min) * 0.05, max * 0.005)
  const step = Math.max(integer ? 1 : 0.001, (max - min + 2 * pad) / 4)
  const scale = 10 ** Math.floor(Math.log10(step))
  const tick = ([1, 2, 5, 10].find(m => m * scale >= step) ?? 10) * scale
  const lo = Math.max(0, Math.floor((min - pad) / tick))
  const hi = Math.max(lo + 1, Math.ceil((max + pad) / tick))
  const height = (n: number) => 100 * (n / tick - lo) / (hi - lo)

  return <div className="ins-plot">
    {Array.from({ length: hi - lo + 1 }, (_, i) =>
      <div key={i} className="ins-grid" aria-hidden="true" style={{ bottom: `${i / (hi - lo) * 100}%` }}>
        <span>{digits.format((lo + i) * tick)}</span>
      </div>)}
    {children(height)}
  </div>
}

function Growth({ state: { entries, baby: { units } }, onEdit, onAdd, now }: Props) {
  const history = entries.filter(e => e.kind === 'growth' && e.start <= now).sort((a, b) => a.start - b.start)
  const [field, setField] = useState<Measure | null>(null)
  const current = field ?? measures.find(f => history.at(-1)?.[f] != null) ?? 'weightG'
  const isWeight = current === 'weightG'
  const unit = isWeight ? (units === 'us' ? 'lb' : 'kg') : (units === 'us' ? 'in' : 'cm')
  const divisor = isWeight ? (units === 'us' ? gramsPerOz * 16 : 1000) : (units === 'us' ? 2.54 : 1)
  const points = history.filter(e => e[current] != null).map(e => ({ date: e.start, value: e[current]! }))
  const first = points[0]
  const last = points.at(-1)
  const heading = measurements[current]

  return <div className="insights">
    <header className="ins-header">
      <h1>Growth</h1>
      <button type="button" className="button" onClick={() => onAdd('growth')}><Plus size={18} /> Log growth</button>
    </header>
    <section className="ins-panel">
      <div className="ins-tabs" role="group" aria-label="Growth measurement">
        {measures.map(f => <button type="button" key={f} aria-label={measurements[f]}
          aria-pressed={f === current} onClick={() => setField(f)}>
          {f === 'headCm' ? 'Head' : measurements[f]}
        </button>)}
      </div>
      {last ? <>
        <div className="ins-reading">
          <h2>{heading} · {fullDate.format(last.date)}</h2>
          <strong>{measureText(current, last.value, units)}</strong>
        </div>
        {last.date === first.date
          ? <p className="ins-muted">Log another measurement later to see the change over time.</p>
          : <figure className="ins-growth" aria-label={`${heading} in ${unit}. ${items(points.length, 'measurement')}, listed below.`}>
            <figcaption>{heading} ({unit})</figcaption>
            <Plot values={points.map(p => p.value / divisor)}>{height => {
              const coords = points.map(p => ({
                x: (p.date - first.date) / (last.date - first.date) * 100,
                y: 100 - height(p.value / divisor),
              }))
              return <>
                <svg className="ins-line" aria-hidden="true" width="100%" height="100%">
                  <svg viewBox="0 0 100 100" preserveAspectRatio="none">
                    <polyline points={coords.map(p => `${p.x},${p.y}`).join(' ')}
                      stroke="currentColor" strokeWidth="2.5" fill="none" strokeLinejoin="round" vectorEffect="non-scaling-stroke" />
                  </svg>
                  {coords.map((point, index) => <circle key={index} cx={`${point.x}%`} cy={`${point.y}%`}
                    r="4.5" fill="currentColor" stroke="var(--paper)" strokeWidth="1.5" />)}
                </svg>
                <div className="ins-axis">
                  <span>{shortDate.format(first.date)}</span><span>{shortDate.format(last.date)}</span>
                </div>
              </>
            }}</Plot>
          </figure>}
      </> : <div className="ins-empty">
        <h2>{heading}</h2>
        <p>Log {heading.toLowerCase()} to start this chart.</p>
      </div>}
    </section>
    {history.length > 0 && <section className="ins-history">
      <h2>Measurements</h2>
      {history.reverse().map(entry => <button key={entry.id} type="button" onClick={() => onEdit(entry)}>
        <span><strong>{fullDate.format(entry.start)} · {time(entry.start)}</strong>
          <span>{growthText(entry, units)}</span>{entry.note && <span>{entry.note}</span>}
        </span>
        <ChevronRight size={19} />
      </button>)}
    </section>}
  </div>
}

const metrics = {
  feeds: { name: 'Feeds', kind: 'feed', action: 'Log feed' },
  bottleMl: { name: 'Bottle volume', kind: 'feed', action: 'Log feed' },
  diapers: { name: 'Diapers', kind: 'diaper', action: 'Log diaper' },
  sleepMs: { name: 'Sleep', kind: 'sleep', action: 'Log sleep' },
  pumpedMl: { name: 'Pumped milk', kind: 'pump', action: 'Log pumping' },
  tummyMs: { name: 'Tummy time', kind: 'tummy', action: 'Log tummy time' },
} as const
type Metric = keyof typeof metrics

function totalsText(day: Totals, units: Units) {
  return {
    feeds: [`${day.nursing} nursing`, items(day.bottles, 'bottle'), `${day.solids} solids`].join(' · '),
    bottleMl: items(day.bottles, 'bottle'),
    diapers: `${day.wet} wet · ${day.dirty} dirty · ${day.dry} dry`,
    sleepMs: duration(day.sleepMs),
    pumpedMl: items(day.pumps, 'session'),
    tummyMs: duration(day.tummyMs),
    bottles: day.bottleMl > 0 ? volume(day.bottleMl, units) : '—',
    milk: day.pumpedMl > 0 ? volume(day.pumpedMl, units) : '—',
  }
}

function Estimates({ entries, now }: { entries: Entry[], now: number }) {
  const estimate = sleepEstimate(entries, now)
  return <section className="ins-estimate">
    <MoonStar size={26} />
    <div>
      <h2>{estimate.label}</h2>
      {estimate.time != null && estimate.end != null &&
        <strong>{time(estimate.time)} – {time(estimate.end)}</strong>}
      <p>{estimate.detail}</p>
      <details>
        <summary>How estimates work</summary>
        <p>The estimate uses typical awake times from the past two weeks. It needs three recorded gaps between
          sleeps and favors similar times of day. Breaks of ten minutes or less stay part of one sleep.</p>
        <p>Bedtime uses the first sleep lasting at least 90 minutes between 6 pm and 2 am on three or more
          nights. These windows describe past patterns. Follow your baby’s cues and your clinician’s advice.</p>
      </details>
    </div>
  </section>
}

function Trends({ state: { entries, baby: { units } }, now, onAdd }: Props) {
  const [range, setRange] = useState(7)
  const [metric, setMetric] = useState<Metric>('feeds')
  const [selected, setSelected] = useState<number>()
  const { days, total } = dailyTotals(entries, localDay(now, 1 - range), now, now)
  const current = days.find(day => day.date === selected) ?? days[days.length - 1]
  const { name, kind, action } = metrics[metric]
  const isVolume = metric === 'bottleMl' || metric === 'pumpedMl'
  const isDuration = metric === 'sleepMs' || metric === 'tummyMs'
  const divisor = isVolume && units === 'us' ? mlPerOz : metric === 'sleepMs' ? 3600000 : metric === 'tummyMs' ? 60000 : 1
  const axisUnit = isVolume ? (units === 'us' ? 'fl oz' : 'ml') : metric === 'sleepMs' ? 'hours' : 'minutes'
  const valueText = (raw: number) => isVolume ? volume(raw, units) : isDuration ? duration(raw)
    : items(raw, kind)
  const hasData = total[metric] > 0

  return <div className="insights">
    <header className="ins-header">
      <h1>Trends</h1>
      <select aria-label="Date range" value={range} onChange={e => setRange(Number(e.target.value))}>
        {[7, 14, 30].map(n => <option key={n} value={n}>Last {n} days</option>)}
      </select>
    </header>
    <section className="ins-panel" data-series={kind}>
      <div className="ins-options">
        <select aria-label="Care metric" value={metric} onChange={e => setMetric(e.target.value as Metric)}>
          {(Object.keys(metrics) as Metric[]).map(m => <option key={m} value={m}>{metrics[m].name}</option>)}
        </select>
        <span>{shortDate.format(days[0].date)} – {shortDate.format(now)}</span>
      </div>
      {hasData ? <>
        <div className="ins-selected">
          <div className="ins-reading" aria-live="polite">
            <h2>{current.date === localDay(now) ? 'Today' : fullDate.format(current.date)}</h2>
            <strong>{valueText(current[metric])}</strong>
            {!isDuration && <p>{totalsText(current, units)[metric]}</p>}
          </div>
          <div>
            <button type="button" aria-label="Previous day" className="icon-btn" disabled={current.date === days[0].date}
              onClick={() => setSelected(localDay(current.date, -1))}><ChevronLeft size={19} /></button>
            <button type="button" aria-label="Next day" className="icon-btn" disabled={current.date === localDay(now)}
              onClick={() => setSelected(localDay(current.date, 1))}><ChevronRight size={19} /></button>
          </div>
        </div>
        <figure className="ins-columns">
          <figcaption>{name} per day{(isVolume || isDuration) && ` (${axisUnit})`}</figcaption>
          <Plot values={days.map(day => day[metric] / divisor)} zero integer={!isVolume && !isDuration}>
            {height => days.map((day, index) => {
              const label = range === 7 ? weekday.format(day.date) :
                index % (range === 14 ? 2 : 5) === 0 ? new Date(day.date).getDate() : ''
              const description = `${fullDate.format(day.date)}, ${valueText(day[metric])}`
              return <button type="button" className="ins-bar" key={day.date}
                aria-pressed={current.date === day.date} aria-label={description} title={description}
                onClick={() => setSelected(day.date)}>
                <span style={{ height: `${height(day[metric] / divisor)}%` }} />
                <span>{label}</span>
              </button>
            })}
          </Plot>
        </figure>
        <p className="ins-muted">{valueText(total[metric])} logged in {range} days.
          {metric === 'diapers' && ' A mixed diaper counts once and appears in both wet and dirty totals.'}</p>
      </> : <div className="ins-empty">
        <h2>No {name.toLowerCase()} logged in this range</h2>
        <p>{isVolume ? 'Add a volume to a session to start this chart.' : 'Log care or select a longer date range to see a trend.'}</p>
      </div>}
      <button type="button" className="button secondary" onClick={() => onAdd(kind)}><Plus size={17} /> {action}</button>
    </section>
    <Estimates entries={entries} now={now} />
  </div>
}

function Records({ heading, records, units }: { heading: string, records: Entry[], units: Units }) {
  return <section className="ins-records">
    <h2>{heading}</h2>
    {!records.length && <p className="ins-muted">None recorded in this period.</p>}
    {records.map(entry => <div key={entry.id}>
      <span>{fullDate.format(entry.start)} · {time(entry.start)}</span>
      <div>
        <strong>{entry.kind === 'growth' ? growthText(entry, units) : summary(entry, units).filter(Boolean).join(' · ')}</strong>
        {entry.note && <p>{entry.note}</p>}
      </div>
    </div>)}
  </section>
}

function Report({ state: { entries, baby }, now }: Props) {
  const { units } = baby
  const today = dateKey(now)
  const first = entries.reduce((earliest, e) => Math.min(earliest, e.start), startOf(baby.birthDate))
  const earliest = dateKey(Math.min(first, now))
  const [from, setFrom] = useState(() => dateKey(Math.max(first, localDay(now, -6))))
  const [through, setThrough] = useState(today)
  const [includeNotes, setIncludeNotes] = useState(false)
  const start = startOf(from)
  const end = startOf(through)
  const valid = from.length === 10 && through.length === 10 && from >= earliest && through <= today && start <= end
  const until = Math.min(localDay(end, 1), now + 1)
  const records = valid ? entries.filter(e => e.start >= start && e.start < until).sort((a, b) => a.start - b.start) : []
  const { days, total } = dailyTotals(entries, valid ? start : Number.NaN, end, now)
  const counts = totalsText(total, units)
  const medical = ['visit', 'vaccine', 'medicine', 'temperature']
  const notes = records.filter(e => !medical.includes(e.kind) && e.kind !== 'growth' &&
    (e.note || e.kind === 'note' || e.kind === 'milestone'))
  const active = entries.some(e => e.running && e.start < until) && through === today

  return <article className="insights ins-report">
    <header className="ins-header">
      <h1>Pediatrician report</h1>
      <button type="button" className="button ins-screen" disabled={!valid} onClick={() => window.print()}>
        <Printer size={18} /> Print or save PDF
      </button>
    </header>
    <div className="ins-controls ins-screen">
      <label>From<input type="date" min={earliest} max={today} value={from} onChange={e => setFrom(e.target.value)} /></label>
      <label>Through<input type="date" min={earliest} max={today} value={through} onChange={e => setThrough(e.target.value)} /></label>
      <label className="ins-check">
        <input type="checkbox" checked={includeNotes} onChange={e => setIncludeNotes(e.target.checked)} />
        Include other notes and milestones
      </label>
    </div>
    {!valid ? <p role="alert">Choose dates from {fullDate.format(first)} to today, with the start date first.</p>
      : <div className="ins-document">
        <div className="ins-identity">
          <strong>{baby.name}</strong>
          <span>Born {fullDate.format(startOf(baby.birthDate))}</span>
          <span>{fullDate.format(start)} – {fullDate.format(end)}</span>
        </div>
        <p className="ins-muted">Family log prepared {fullDate.format(now)} at {time(now)} ({Intl.DateTimeFormat().resolvedOptions().timeZone}).
          {active && ' Running timers are included through this time.'}</p>
        <section>
          <h2>Care totals</h2>
          <dl>
            <div><dt>Feeds</dt><dd>{total.feeds} total · {counts.feeds}</dd></div>
            <div><dt>Nursing time</dt><dd>{total.nursingMs ? duration(total.nursingMs) : '—'}</dd></div>
            <div><dt>Bottle intake</dt><dd>{counts.bottles}</dd></div>
            <div><dt>Pumping</dt><dd>{counts.pumpedMl}{total.pumpedMl > 0 && ` · ${counts.milk}`}</dd></div>
            <div><dt>Diapers</dt><dd>{total.diapers} total · {counts.diapers}</dd></div>
            <div><dt>Sleep</dt><dd>{total.sleepMs ? counts.sleepMs : '—'}</dd></div>
            <div><dt>Tummy time</dt><dd>{total.tummyMs ? counts.tummyMs : '—'}</dd></div>
          </dl>
        </section>
        <section>
          <h2>Daily log</h2>
          <div className="ins-table" tabIndex={0} role="region" aria-label="Daily care totals">
            <table>
              <thead><tr>
                <th scope="col">Date</th><th scope="col">Feeds</th><th scope="col">Bottle intake</th>
                <th scope="col">Diapers</th><th scope="col">Wet</th><th scope="col">Dirty</th><th scope="col">Sleep</th>
              </tr></thead>
              <tbody>{days.map(day => <tr key={day.date}>
                <th scope="row">{shortDate.format(day.date)}</th>
                <td>{day.feeds || '—'}</td><td>{day.bottleMl ? volume(day.bottleMl, units) : '—'}</td>
                <td>{day.diapers || '—'}</td><td>{day.wet || '—'}</td><td>{day.dirty || '—'}</td>
                <td>{day.sleepMs ? duration(day.sleepMs) : '—'}</td>
              </tr>)}</tbody>
            </table>
          </div>
          <p className="ins-muted">A dash means no value was logged. A mixed diaper counts once and appears under both wet and dirty.
            Sessions count on their start date. Durations split at midnight.</p>
        </section>
        <Records heading="Growth" records={records.filter(e => e.kind === 'growth')} units={units} />
        <Records heading="Visits, vaccines and health" records={records.filter(e => medical.includes(e.kind))} units={units} />
        {includeNotes && <Records heading="Other notes and milestones" records={notes} units={units} />}
      </div>}
  </article>
}

export default function Insights(props: Props) {
  if (props.view === 'growth') return <Growth {...props} />
  if (props.view === 'report') return <Report {...props} />
  return <Trends {...props} />
}
