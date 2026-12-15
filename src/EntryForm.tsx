import { useState, type FormEvent } from 'react'
import { Camera, Check, Play, Square, Trash2, X } from 'lucide-react'
import type { Entry, EntryInput, FeedTiming, Kind, State } from '../shared/types.ts'
import { feedTiming, nextFeedAt } from '../shared/newborn.ts'
import { elapsed, gramsPerOz, localDateTime, mlPerOz, round } from '../shared/format.ts'
import { labels } from './entries.tsx'
import { Choices, Sheet } from './ui.tsx'
import { message } from './api.ts'
import { FeedSchedule } from './Newborn.tsx'

export type Edit = { kind: Kind, entry?: Entry }
type LogInput = EntryInput & { newbornEnabled?: boolean }
export type Save = (input: LogInput, previous?: Entry, remove?: boolean) => Promise<void>

async function preparePhoto(file: File) {
  if (file.size > 30_000_000) throw new Error('Use a photo smaller than 30 MB.')
  const image = new Image()
  const url = URL.createObjectURL(file)
  try {
    image.src = url
    await image.decode()
    const scale = Math.min(1, 1800 / Math.max(image.width, image.height))
    const canvas = document.createElement('canvas')
    canvas.width = Math.round(image.width * scale)
    canvas.height = Math.round(image.height * scale)
    const ctx = canvas.getContext('2d')!
    ctx.fillStyle = 'white'
    ctx.fillRect(0, 0, canvas.width, canvas.height)
    ctx.drawImage(image, 0, 0, canvas.width, canvas.height)
    // Re-encoding drops camera metadata including location before uploading.
    const result = canvas.toDataURL('image/jpeg', .84)
    if (!result.startsWith('data:image/jpeg') || result.length > 4_194_320) throw new Error('Photo too large')
    return result
  } catch { throw new Error('Couldn’t prepare this photo. Try a smaller JPEG or PNG.') }
  finally { URL.revokeObjectURL(url) }
}

function NumberField({ name, label, value, required = false, max, min = '0' }: {
  name: string, label: string, value?: number, required?: boolean, max?: number, min?: string
}) {
  return <label>{label}<input type="number" name={name} inputMode="decimal" min={min} max={max} step="any" placeholder="0" required={required} defaultValue={value}/></label>
}

const titles = { note:'Title', milestone:'Milestone', visit:'Visit or doctor', vaccine:'Vaccine name', medicine:'Medicine name' } as const

export default function EntryForm({ edit, state, now, save, close, photoUrl }: {
  edit: Edit, state: State, now: number, save: Save, close: () => void, photoUrl: (e: Entry) => string
}) {
  const { kind, entry: prev } = edit
  const [id] = useState(() => prev?.id ?? crypto.randomUUID())
  const [method, setMethod] = useState<NonNullable<Entry['method']>>(prev?.method ?? 'nursing')
  const [side, setSide] = useState<NonNullable<Entry['side']>>(prev?.side ?? (kind === 'pump' ? 'both' : 'left'))
  const [diaper, setDiaper] = useState<NonNullable<Entry['diaper']>>(prev?.diaper ?? 'wet')
  const [mode, setMode] = useState<'timer' | 'manual' | 'amount'>(prev ? prev.running ? 'timer' : prev.end ? 'manual' : 'amount' : 'timer')
  const [started] = useState(() => prev?.start ?? Date.now())
  const [startText, setStartText] = useState(localDateTime(started))
  const [endText, setEndText] = useState(localDateTime(prev?.end ?? Date.now()))
  const [enable, setEnable] = useState<boolean>()
  const [timing, setTiming] = useState<FeedTiming>()
  const [optionalEnd, setOptionalEnd] = useState(prev?.end && prev.method !== 'nursing' ? localDateTime(prev.end) : '')
  const newborn = enable ?? state.newborn.enabled
  const plan = timing ?? prev?.nextFeed ?? feedTiming(state.newborn)
  const [photo, setPhoto] = useState<string | null>()
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [deleting, setDeleting] = useState(false)
  const [units] = useState(state.baby.units)
  const us = units === 'us'
  const pump = kind === 'pump'
  const nursing = kind === 'feed' && method === 'nursing'
  const bottle = kind === 'feed' && method === 'bottle'
  const timed = nursing || pump || kind === 'sleep' || kind === 'tummy'
  const manual = timed && mode === 'manual'
  const timer = timed && mode === 'timer'
  const start = startText === localDateTime(started) ? started : new Date(startText).getTime()
  const showEnd = kind === 'feed' && !timed && ((newborn && plan.from === 'end') || !!prev?.end || !!optionalEnd)
  const endTime = manual ? endText : showEnd ? optionalEnd : ''
  const end = endTime ? prev?.end && endTime === localDateTime(prev.end) ? prev.end : new Date(endTime).getTime() : undefined
  const titleKey = kind in titles ? kind as keyof typeof titles : null
  const photoSrc = photo === undefined && prev?.hasPhoto ? photoUrl(prev) : photo
  const imperialOz = prev?.weightG == null ? undefined : round(prev.weightG / gramsPerOz, 2)
  const amountValue = prev?.amountMl == null ? undefined : round(prev.amountMl / (us ? mlPerOz : 1), 2)
  const measure = (v?: number) => v == null ? undefined : round(v / (us ? 2.54 : 1), 2)
  const temp = prev?.tempC == null ? undefined : round(us ? prev.tempC * 1.8 + 32 : prev.tempC, 2)
  const author = state.members.find(m => m.id === prev?.author)?.name
  const wasEdited = prev && prev.updatedBy !== prev.author
  const changedBy = state.members.find(m => m.id === prev?.updatedBy)?.name

  function changeMode(next: typeof mode) {
    setMode(next)
    if (prev) return
    if (next === 'manual' && !prev && startText === localDateTime(started)) {
      setStartText(localDateTime(started - (kind === 'sleep' ? 60 : 10) * 60_000))
    } else if (next !== 'manual') setStartText(localDateTime(started))
  }

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = new FormData(event.currentTarget)
    const field = (key: string) => String(form.get(key) ?? '').trim() || undefined
    const num = (key: string) => field(key) ? Number(field(key)) : undefined
    const input: LogInput = {id, kind, start, note: field('note'), photo}
    const submitter = (event.nativeEvent as SubmitEvent).submitter as HTMLButtonElement | null
    setBusy(true)
    setError('')
    try {
      if (submitter?.value === 'delete') { await save(input, prev, true); return }
      if (timer && submitter?.value !== 'stop') input.running = true
      if (timer && submitter?.value === 'stop') input.end = Date.now()
      if (end != null) input.end = end
      if (!Number.isFinite(start) || start > Date.now() + 60_000 && kind !== 'visit' && kind !== 'vaccine') throw new Error('Choose a time that has already passed.')
      if (input.end != null && (input.end <= start || input.end > Date.now() + 60_000)) throw new Error('End time must be after the start and no later than now.')
      if (kind === 'feed') {
        input.method = method
        // A retry must include the same explicit choice even after live sync.
        if (enable !== undefined) input.newbornEnabled = enable
        if (newborn) input.nextFeed = plan
        if (bottle) input.milk = field('milk') as Entry['milk']
        if (method === 'solids') input.food = field('food')
      }
      if (pump || nursing) input.side = side
      if (bottle || pump) {
        const value = num('amount')
        if (value != null) input.amountMl = value === amountValue ? prev?.amountMl : round(value * (us ? mlPerOz : 1), 3)
        if ((bottle || mode === 'amount') && !input.amountMl) throw new Error('Enter the amount of milk.')
      }
      if (kind === 'diaper') { input.diaper = diaper; input.color = field('color') }
      if (kind === 'growth') {
        if (us && (num('lb') != null || num('oz') != null)) {
          const oz = (num('lb') || 0) * 16 + (num('oz') || 0)
          input.weightG = oz === imperialOz ? prev?.weightG : round(oz * gramsPerOz, 2)
        } else if (num('kg') != null) input.weightG = round(num('kg')! * 1000, 2)
        for (const key of ['lengthCm', 'headCm'] as const) {
          const value = num(key)
          if (value != null) input[key] = value === measure(prev?.[key]) ? prev?.[key] : round(value * (us ? 2.54 : 1), 3)
        }
        if (!input.weightG && !input.lengthCm && !input.headCm) throw new Error('Add at least one measurement.')
      }
      if (kind === 'temperature') {
        const value = num('temp')!
        input.tempC = value === temp ? prev?.tempC : round(us ? (value - 32) / 1.8 : value, 3)
      }
      if (titleKey) {
        input.title = field('title')
        input.dose = field('dose')
        if (!input.title && !input.note && !photoSrc) throw new Error('Add a title, note, or photo.')
      }
      await save(input, prev)
    } catch (e) { setError(message(e)) }
    finally { setBusy(false) }
  }
  return <Sheet title={(prev ? 'Edit ' : 'Log ') + labels[kind].toLowerCase()} onClose={close} busy={busy}>
    <form onSubmit={submit} className="stack entry-form">
      {prev && <small>Logged by {author}{wasEdited && ' · Last edited by ' + changedBy}</small>}
      {prev?.running && <div className="timer-display">Timer running <b>{elapsed(now - prev.start)}</b></div>}
      {kind === 'feed' && <Choices title="Feeding method" value={method} options={[['nursing','Nursing'],['bottle','Bottle'],['solids','Solids']]}
        onChange={method => { setMethod(method); if (method === 'nursing' && mode === 'amount') setMode('timer') }}/>}
      {kind === 'feed' && <FeedSchedule enabled={newborn} setEnabled={setEnable} timing={plan} setTiming={setTiming}
        due={nextFeedAt(plan,{ start, end, running: timer })} now={now}
        earlier={state.entries.some(e => e.kind === 'feed' && e.id !== id && e.start > start)}/>}
      {(nursing || pump) && <Choices title="Side" options={[['left','Left'],['right','Right'],['both','Both']]} value={side} onChange={setSide}/>}
      {timed && <Choices title="Timing" options={pump ? [['timer', 'Timer'], ['manual','Start & end'], ['amount','Amount only']] : [['timer','Timer'],['manual','Start & end']]} value={mode} onChange={changeMode}/>}
      {bottle && <label>Milk<select name="milk" defaultValue={prev?.milk ?? 'breast'}>
        <option value="breast">Breast milk</option><option value="formula">Formula</option><option value="mixed">Mixed</option><option value="other">Other</option>
      </select></label>}
      {(pump || bottle) && <NumberField name="amount" label={'Amount (' + (us ? 'fl oz' : 'ml') + ')' + (pump && mode !== 'amount' ? ' · Optional' : '')} value={amountValue} required={bottle || mode === 'amount'} min="0.001"/>}
      {kind === 'feed' && method === 'solids' && <label>Food and amount<input name="food" defaultValue={prev?.food} placeholder="Avocado, 2 teaspoons" required maxLength={200}/></label>}
      {kind === 'diaper' && <>
        <Choices title="Diaper type" options={[['wet','Wet'],['dirty','Dirty'],['both','Both'],['dry','Dry']]} value={diaper} onChange={setDiaper}/>
        {(diaper === 'both' || diaper === 'dirty') && <label>Stool color · Optional<input name="color" defaultValue={prev?.color} maxLength={200}/></label>}
      </>}
      {kind === 'growth' && <>
        {us ? <div className="fields">
          <NumberField name="lb" label="Weight (lb)" value={imperialOz != null ? Math.floor(imperialOz / 16) : undefined}/>
          <NumberField name="oz" label="Plus ounces" value={imperialOz != null ? round(imperialOz % 16, 2) : undefined} max={15.999}/>
        </div> : <NumberField name="kg" label="Weight (kg)" value={prev?.weightG ? prev.weightG / 1000 : undefined}/>}
        <div className="fields">
          <NumberField name="lengthCm" label={'Length (' + (us ? 'in' : 'cm') + ')'} value={measure(prev?.lengthCm)}/>
          <NumberField name="headCm" label={'Head circumference (' + (us ? 'in' : 'cm') + ')'} value={measure(prev?.headCm)}/>
        </div>
      </>}
      {kind === 'temperature' && <NumberField name="temp" label={'Temperature (' + (us ? '°F' : '°C') + ')'} required value={temp}/>}
      {titleKey && <label>{titles[titleKey]}<input name="title" maxLength={200} required={kind === 'vaccine' || kind === 'medicine'} defaultValue={prev?.title}/></label>}
      {(kind === 'vaccine' || kind === 'medicine') && <label>Dose · Optional<input name="dose" maxLength={200} defaultValue={prev?.dose}/></label>}
      <label>{timed && mode !== 'amount' ? 'Start' : 'Date and time'}
        <input type="datetime-local" value={startText} onChange={e => setStartText(e.target.value)} required/>
      </label>
      {manual && <label>End<input type="datetime-local" value={endText} onChange={e => setEndText(e.target.value)} required/></label>}
      {showEnd && <label>End time · Optional<input type="datetime-local" value={optionalEnd} onChange={e => setOptionalEnd(e.target.value)}/>
        {newborn && plan.from === 'end' && <small>Leave blank to count from the logged time.</small>}
      </label>}
      <label>Notes<textarea name="note" rows={2} maxLength={4000} defaultValue={prev?.note} placeholder="Anything to remember?"/></label>
      {(kind === 'milestone' || kind === 'note' || prev?.hasPhoto) && <>
        {photoSrc ? <div className="photo-preview">
          <img src={photoSrc} alt="Attached memory"/><button className="button secondary" type="button" disabled={busy} onClick={() => setPhoto(null)}><X size={16}/>Remove photo</button>
        </div> : <label className="photo-button"><Camera size={20}/> Add a photo<input type="file" accept="image/*" disabled={busy} onChange={async event => {
          const file = event.target.files?.[0]
          if (!file) return
          event.target.value = ''
          setBusy(true); setError('')
          try {setPhoto(await preparePhoto(file))} catch (e) {setError(message(e))} finally {setBusy(false)}
        }}/></label>}
      </>}
      <footer className="sheet-actions">
        {error && <div className="error" role="alert">{error}</div>}
        {deleting ? <>
          <p>Delete this entry for everyone? This can’t be undone.</p>
          <div className="fields"><button type="button" className="button secondary" onClick={() => setDeleting(false)}>Keep entry</button>
            <button value="delete" formNoValidate disabled={busy} className="button danger">Delete entry</button></div>
        </> : <>
          {timer && prev?.running && <button className="button" value="stop" disabled={busy}><Square size={16}/>Stop & save</button>}
          <div className="actions">
            {prev && <button className="icon-btn danger-text" type="button" disabled={busy} aria-label="Delete entry" onClick={() => setDeleting(true)}><Trash2 size={20}/></button>}
            <button className={'button' + (prev?.running && timer ? ' secondary' : '')} value="save" disabled={busy}>
              {timer && !prev?.running ? <Play size={16}/> : <Check size={18}/>}
              {busy ? 'Saving…' : timer && !prev?.running ? 'Start timer' : prev ? 'Save changes' : 'Save ' + labels[kind].toLowerCase()}
            </button>
          </div>
        </>}
      </footer>
    </form>
  </Sheet>
}
