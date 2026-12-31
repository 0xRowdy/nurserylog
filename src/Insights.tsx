import { useState, type ReactNode } from 'react'
import { ChevronLeft, ChevronRight, MoonStar, Plus, Printer } from 'lucide-react'
import type { Entry, GrowthEntry, Kind, State, Units } from '../shared/types.ts'
import { buildReport, computeAxis, dailyTotals, localDay, reportBounds, sleepEstimate, type Totals } from '../shared/analytics.ts'
import {
  duration, fullDate, length, lengthToDisplay, lengthUnit, plural,
  shortDate, time, volume, volumeToDisplay, volumeUnit, weight, weightToChart, weightUnit,
} from '../shared/format.ts'
import { summary } from './entries.tsx'
import './insights.css'

type Props = {
  state: State
  now: number
  onEdit: (entry: Entry) => void
  onAdd: (kind: Kind) => void
  view: 'trends' | 'growth' | 'report'
}

const weekday = new Intl.DateTimeFormat(undefined, { weekday: 'short' })
const digits = new Intl.NumberFormat(undefined, { maximumFractionDigits: 3 })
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
  const axis = computeAxis(values, { zero, integer })
  const span = axis.ticks.length - 1
  return <div className="ins-plot">
    {axis.ticks.map((value, i) =>
      <div key={i} className="ins-grid" aria-hidden="true" style={{ bottom: `${i / span * 100}%` }}>
        <span>{digits.format(value)}</span>
      </div>)}
    {children(axis.percent)}
  </div>
}

function Growth({ state: { entries, baby: { units } }, onEdit, onAdd, now }: Props) {
  const history = entries.filter((e): e is GrowthEntry => e.kind === 'growth' && e.start <= now).sort((a, b) => a.start - b.start)
  const [field, setField] = useState<Measure | null>(null)
  const current = field ?? measures.find(f => history.at(-1)?.[f] != null) ?? 'weightG'
  const isWeight = current === 'weightG'
  const unit = isWeight ? weightUnit(units) : lengthUnit(units)
  const toChart = (v: number) => isWeight ? weightToChart(v, units) : lengthToDisplay(v, units, null)
  const points = history.filter(e => e[current] != null).map(e => ({ date: e.start, value: e[current]! }))
  const first = points[0]
  const last = points.at(-1)
  const heading = measurements[current]

  return <div className="insights">
    <header className="ins-header">
      <h1>Growth</h1>
      <button type="button" className="button" onClick={() => onAdd('growth')}><Plus size={18} /> Log growth</button>
    </header>
    <section className="ins-panel" data-series="growth">
      <div className="ins-tabs" role="group" aria-label="Growth measurement">
        {measures.map(f => <button type="button" key={f} aria-label={measurements[f]}
          aria-pressed={f === current} onClick={() => setField(f)}>
          {f === 'headCm' ? 'Head' : measurements[f]}
        </button>)}
      </div>
      {last ? <>
        <div className="ins-reading">
          <h2>{heading} · {fullDate(last.date)}</h2>
          <strong>{measureText(current, last.value, units)}</strong>
        </div>
        {last.date === first.date
          ? <p className="ins-muted">Log another measurement later to see the change over time.</p>
          : <figure className="ins-growth" aria-label={`${heading} in ${unit}. ${plural(points.length, 'measurement')}, listed below.`}>
            <figcaption>{heading} ({unit})</figcaption>
            <Plot values={points.map(p => toChart(p.value))}>{height => {
              const coords = points.map(p => ({
                x: (p.date - first.date) / (last.date - first.date) * 100,
                y: 100 - height(toChart(p.value)),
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
                  <span>{shortDate(first.date)}</span><span>{shortDate(last.date)}</span>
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
      {history.toReversed().map(entry => <button key={entry.id} type="button" onClick={() => onEdit(entry)}>
        <span><strong>{fullDate(entry.start)} · {time(entry.start)}</strong>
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
    feeds: [`${day.nursing} nursing`, plural(day.bottles, 'bottle'), `${day.solids} solids`].join(' · '),
    bottleMl: plural(day.bottles, 'bottle'),
    diapers: `${day.wet} wet · ${day.dirty} dirty · ${day.dry} dry`,
    sleepMs: duration(day.sleepMs),
    pumpedMl: plural(day.pumps, 'session'),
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
  const toChart = (raw: number) => isVolume ? volumeToDisplay(raw, units, null)
    : metric === 'sleepMs' ? raw / 3_600_000 : metric === 'tummyMs' ? raw / 60_000 : raw
  const axisUnit = isVolume ? volumeUnit(units) : metric === 'sleepMs' ? 'hours' : 'minutes'
  const valueText = (raw: number) => isVolume ? volume(raw, units) : isDuration ? duration(raw)
    : plural(raw, kind)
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
        <span>{shortDate(days[0].date)} – {shortDate(now)}</span>
      </div>
      {hasData ? <>
        <div className="ins-selected">
          <div className="ins-reading" aria-live="polite">
            <h2>{current.date === localDay(now) ? 'Today' : fullDate(current.date)}</h2>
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
          <Plot values={days.map(day => toChart(day[metric]))} zero integer={!isVolume && !isDuration}>
            {height => days.map((day, index) => {
              const label = range === 7 ? weekday.format(day.date) :
                index % (range === 14 ? 2 : 5) === 0 ? new Date(day.date).getDate() : ''
              const description = `${fullDate(day.date)}, ${valueText(day[metric])}`
              return <button type="button" className="ins-bar" key={day.date}
                aria-pressed={current.date === day.date} aria-label={description} title={description}
                onClick={() => setSelected(day.date)}>
                <span style={{ height: `${height(toChart(day[metric]))}%` }} />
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

function Records({ heading, records, units }: { heading: string, records: readonly Entry[], units: Units }) {
  return <section className="ins-records">
    <h2>{heading}</h2>
    {!records.length && <p className="ins-muted">None recorded in this period.</p>}
    {records.map(entry => <div key={entry.id}>
      <span>{fullDate(entry.start)} · {time(entry.start)}</span>
      <div>
        <strong>{entry.kind === 'growth' ? growthText(entry, units) : summary(entry, units).filter(Boolean).join(' · ')}</strong>
        {entry.note && <p>{entry.note}</p>}
      </div>
    </div>)}
  </section>
}

function Report({ state: { entries, baby }, now }: Props) {
  const { units } = baby
  const bounds = reportBounds(entries, baby, now)
  const [from, setFrom] = useState(bounds.defaultFrom)
  const [through, setThrough] = useState(bounds.today)
  const [includeNotes, setIncludeNotes] = useState(false)
  const report = buildReport(entries, baby, from, through, now)
  const counts = totalsText(report.total, units)

  return <article className="insights ins-report">
    <header className="ins-header">
      <h1>Pediatrician report</h1>
      <button type="button" className="button ins-screen" disabled={!report.valid} onClick={() => window.print()}>
        <Printer size={18} /> Print or save PDF
      </button>
    </header>
    <div className="ins-controls ins-screen">
      <label>From<input type="date" min={report.earliest} max={report.today} value={from} onChange={e => setFrom(e.target.value)} /></label>
      <label>Through<input type="date" min={report.earliest} max={report.today} value={through} onChange={e => setThrough(e.target.value)} /></label>
      <label className="ins-check">
        <input type="checkbox" checked={includeNotes} onChange={e => setIncludeNotes(e.target.checked)} />
        Include other notes and milestones
      </label>
    </div>
    {!report.valid ? <p role="alert">Choose dates from {fullDate(report.first)} to today, with the start date first.</p>
      : <div className="ins-document">
        <div className="ins-identity">
          <strong>{baby.name}</strong>
          <span>Born {fullDate(startOf(baby.birthDate))}</span>
          <span>{fullDate(report.start)} – {fullDate(report.end)}</span>
        </div>
        <p className="ins-muted">Family log prepared {fullDate(now)} at {time(now)} ({Intl.DateTimeFormat().resolvedOptions().timeZone}).
          {report.active && ' Running timers are included through this time.'}</p>
        <section>
          <h2>Care totals</h2>
          <dl>
            <div><dt>Feeds</dt><dd>{report.total.feeds} total · {counts.feeds}</dd></div>
            <div><dt>Nursing time</dt><dd>{report.total.nursingMs ? duration(report.total.nursingMs) : '—'}</dd></div>
            <div><dt>Bottle intake</dt><dd>{counts.bottles}</dd></div>
            <div><dt>Pumping</dt><dd>{counts.pumpedMl}{report.total.pumpedMl > 0 && ` · ${counts.milk}`}</dd></div>
            <div><dt>Diapers</dt><dd>{report.total.diapers} total · {counts.diapers}</dd></div>
            <div><dt>Sleep</dt><dd>{report.total.sleepMs ? counts.sleepMs : '—'}</dd></div>
            <div><dt>Tummy time</dt><dd>{report.total.tummyMs ? counts.tummyMs : '—'}</dd></div>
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
              <tbody>{report.days.map(day => <tr key={day.date}>
                <th scope="row">{shortDate(day.date)}</th>
                <td>{day.feeds || '—'}</td><td>{day.bottleMl ? volume(day.bottleMl, units) : '—'}</td>
                <td>{day.diapers || '—'}</td><td>{day.wet || '—'}</td><td>{day.dirty || '—'}</td>
                <td>{day.sleepMs ? duration(day.sleepMs) : '—'}</td>
              </tr>)}</tbody>
            </table>
          </div>
          <p className="ins-muted">A dash means no value was logged. A mixed diaper counts once and appears under both wet and dirty.
            Sessions count on their start date. Durations split at midnight.</p>
        </section>
        <Records heading="Growth" records={report.growth} units={units} />
        <Records heading="Visits, vaccines and health" records={report.medical} units={units} />
        {includeNotes && <Records heading="Other notes and milestones" records={report.notes} units={units} />}
      </div>}
  </article>
}

export default function Insights(props: Props) {
  if (props.view === 'growth') return <Growth {...props} />
  if (props.view === 'report') return <Report {...props} />
  return <Trends {...props} />
}
