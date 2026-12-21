import { useState, type FormEvent } from 'react'
import { Camera, Check, Play, Square, Trash2, X } from 'lucide-react'
import { entryLimits, plannedKinds, type Entry, type FeedEntry, type FeedTiming, type Kind, type LogEntryInput, type State } from '../shared/types.ts'
import { feedTiming, isEarlierFeed, nextFeedAt } from '../shared/newborn.ts'
import {
  elapsed, lengthFromDisplay, lengthToDisplay, lengthUnit, localDateTime,
  temperatureFromDisplay, temperatureToDisplay, temperatureUnit,
  volumeFromDisplay, volumeToDisplay, volumeUnit, weightFromForm, weightToForm,
} from '../shared/format.ts'
import { labels } from './entries.tsx'
import { Choices, Sheet } from './ui.tsx'
import { message } from './api.ts'
import { FeedSchedule } from './Newborn.tsx'

export type Edit = { kind: Kind, entry?: Entry }
export type Save = (input: LogEntryInput, previous?: Entry, remove?: boolean) => Promise<void>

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
  const prevFeed = prev?.kind === 'feed' ? prev : undefined
  const prevDiaper = prev?.kind === 'diaper' ? prev : undefined
  const prevPump = prev?.kind === 'pump' ? prev : undefined
  const prevGrowth = prev?.kind === 'growth' ? prev : undefined
  const prevTemp = prev?.kind === 'temperature' ? prev : undefined
  const prevRunning = prev && 'running' in prev ? prev.running : undefined
  const prevEnd = prev && 'end' in prev ? prev.end : undefined
  const prevAmountMl = prevFeed?.amountMl ?? prevPump?.amountMl
  const prevSide = prevFeed?.side ?? prevPump?.side
  const prevTitle = prev && 'title' in prev ? prev.title : undefined
  const prevDose = prev && 'dose' in prev ? prev.dose : undefined

  const [id] = useState(() => prev?.id ?? crypto.randomUUID())
  const [method, setMethod] = useState<NonNullable<Entry['method']>>(prevFeed?.method ?? 'nursing')
  const [side, setSide] = useState<'left' | 'right' | 'both'>(prevSide ?? (kind === 'pump' ? 'both' : 'left'))
  const [diaper, setDiaper] = useState<'wet' | 'dirty' | 'both' | 'dry'>(prevDiaper?.diaper ?? 'wet')
  const [mode, setMode] = useState<'timer' | 'manual' | 'amount'>(prev ? prevRunning ? 'timer' : prevEnd ? 'manual' : 'amount' : 'timer')
  const [started] = useState(() => prev?.start ?? Date.now())
  const [startText, setStartText] = useState(localDateTime(started))
  const [endText, setEndText] = useState(localDateTime(prevEnd ?? Date.now()))
  const [enable, setEnable] = useState<boolean>()
  const [timing, setTiming] = useState<FeedTiming>()
  const [optionalEnd, setOptionalEnd] = useState(prevFeed?.end && prevFeed.method !== 'nursing' ? localDateTime(prevFeed.end) : '')
  const newborn = enable ?? state.newborn.enabled
  const plan = timing ?? prevFeed?.nextFeed ?? feedTiming(state.newborn)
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
  const showEnd = kind === 'feed' && !timed && ((newborn && plan.from === 'end') || !!prevEnd || !!optionalEnd)
  const endTime = manual ? endText : showEnd ? optionalEnd : ''
  const end = endTime ? prevEnd && endTime === localDateTime(prevEnd) ? prevEnd : new Date(endTime).getTime() : undefined
  const titleKey = kind in titles ? kind as keyof typeof titles : null
  const photoSrc = photo === undefined && prev?.hasPhoto ? photoUrl(prev) : photo
  const weightDefaults = prevGrowth?.weightG != null ? weightToForm(prevGrowth.weightG, units) : {}
  const amountValue = prevAmountMl == null ? undefined : volumeToDisplay(prevAmountMl, units)
  const measure = (v?: number) => v == null ? undefined : lengthToDisplay(v, units)
  const temp = prevTemp?.tempC != null ? temperatureToDisplay(prevTemp.tempC, units) : undefined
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
    const submitter = (event.nativeEvent as SubmitEvent).submitter as HTMLButtonElement | null
    setBusy(true)
    setError('')
    try {
      if (submitter?.value === 'delete' && prev) {
        await save({ ...prev } as LogEntryInput, prev, true)
        return
      }
      const running = timer && submitter?.value !== 'stop' ? true : undefined
      const resolvedEnd = end != null ? end : (timer && submitter?.value === 'stop' ? Date.now() : undefined)
      const allowsFuture = (plannedKinds as readonly string[]).includes(kind)
      if (!Number.isFinite(start) || (start > Date.now() + entryLimits.plannedThresholdMs && !allowsFuture)) {
        throw new Error('Choose a time that has already passed.')
      }
      if (resolvedEnd != null && (resolvedEnd <= start || resolvedEnd > Date.now() + entryLimits.plannedThresholdMs)) {
        throw new Error('End time must be after the start and no later than now.')
      }
      const base = { id, start, note: field('note'), photo }
      const timingFields = { ...(running ? { running } : {}), ...(resolvedEnd != null ? { end: resolvedEnd } : {}) }
      let input: LogEntryInput
      switch (kind) {
        case 'feed': {
          const amount = bottle ? num('amount') : undefined
          const amountMl = amount != null ? volumeFromDisplay(amount, units, prevAmountMl) : undefined
          if (bottle && !amountMl) throw new Error('Enter the amount of milk.')
          input = {
            ...base, ...timingFields, kind, method,
            // A retry must include the same explicit choice even after live sync.
            ...(enable !== undefined ? { newbornEnabled: enable } : {}),
            ...(newborn ? { nextFeed: plan } : {}),
            ...(nursing ? { side } : {}),
            ...(bottle ? { amountMl, milk: field('milk') as FeedEntry['milk'] } : {}),
            ...(method === 'solids' ? { food: field('food') } : {}),
          }
          break
        }
        case 'pump': {
          const amount = num('amount')
          const amountMl = amount != null ? volumeFromDisplay(amount, units, prevAmountMl) : undefined
          if (mode === 'amount' && !amountMl) throw new Error('Enter the amount of milk.')
          input = { ...base, ...timingFields, kind, side, ...(amountMl != null ? { amountMl } : {}) }
          break
        }
        case 'sleep':
        case 'tummy':
          input = { ...base, ...timingFields, kind }
          break
        case 'diaper':
          input = { ...base, kind, diaper, color: field('color') }
          break
        case 'growth': {
          const weightG = weightFromForm({ lb: num('lb'), oz: num('oz'), kg: num('kg') }, units, prevGrowth?.weightG)
          const rawLength = num('lengthCm')
          const rawHead = num('headCm')
          const lengthCm = rawLength != null ? lengthFromDisplay(rawLength, units, prevGrowth?.lengthCm) : undefined
          const headCm = rawHead != null ? lengthFromDisplay(rawHead, units, prevGrowth?.headCm) : undefined
          if (!weightG && !lengthCm && !headCm) throw new Error('Add at least one measurement.')
          input = { ...base, kind, weightG, lengthCm, headCm }
          break
        }
        case 'temperature':
          input = { ...base, kind, tempC: temperatureFromDisplay(num('temp')!, units, prevTemp?.tempC) }
          break
        case 'medicine':
        case 'vaccine': {
          const title = field('title')
          if (!title && !base.note && !photoSrc) throw new Error('Add a title, note, or photo.')
          input = { ...base, kind, title: title ?? '', dose: field('dose') }
          break
        }
        case 'milestone':
        case 'visit':
        case 'note': {
          const title = field('title')
          if (!title && !base.note && !photoSrc) throw new Error('Add a title, note, or photo.')
          input = { ...base, kind, title }
          break
        }
      }
      await save(input, prev)
    } catch (e) { setError(message(e)) }
    finally { setBusy(false) }
  }
  return <Sheet title={(prev ? 'Edit ' : 'Log ') + labels[kind].toLowerCase()} onClose={close} busy={busy}>
    <form onSubmit={submit} className="stack entry-form">
      {prev && <small>Logged by {author}{wasEdited && ' · Last edited by ' + changedBy}</small>}
      {prevRunning && prev && <div className="timer-display">Timer running <b>{elapsed(now - prev.start)}</b></div>}
      {kind === 'feed' && <Choices title="Feeding method" value={method} options={[['nursing','Nursing'],['bottle','Bottle'],['solids','Solids']]}
        onChange={method => { setMethod(method); if (method === 'nursing' && mode === 'amount') setMode('timer') }}/>}
      {kind === 'feed' && <FeedSchedule enabled={newborn} setEnabled={setEnable} timing={plan} setTiming={setTiming}
        due={nextFeedAt(plan,{ start, end, running: timer })} now={now}
        earlier={isEarlierFeed(state.entries, id, start)}/>}
      {(nursing || pump) && <Choices title="Side" options={[['left','Left'],['right','Right'],['both','Both']]} value={side} onChange={setSide}/>}
      {timed && <Choices title="Timing" options={pump ? [['timer', 'Timer'], ['manual','Start & end'], ['amount','Amount only']] : [['timer','Timer'],['manual','Start & end']]} value={mode} onChange={changeMode}/>}
      {bottle && <label>Milk<select name="milk" defaultValue={prevFeed?.milk ?? 'breast'}>
        <option value="breast">Breast milk</option><option value="formula">Formula</option><option value="mixed">Mixed</option><option value="other">Other</option>
      </select></label>}
      {(pump || bottle) && <NumberField name="amount" label={'Amount (' + volumeUnit(units) + ')' + (pump && mode !== 'amount' ? ' · Optional' : '')} value={amountValue} required={bottle || mode === 'amount'} min="0.001"/>}
      {kind === 'feed' && method === 'solids' && <label>Food and amount<input name="food" defaultValue={prevFeed?.food} placeholder="Avocado, 2 teaspoons" required maxLength={entryLimits.maxText}/></label>}
      {kind === 'diaper' && <>
        <Choices title="Diaper type" options={[['wet','Wet'],['dirty','Dirty'],['both','Both'],['dry','Dry']]} value={diaper} onChange={setDiaper}/>
        {(diaper === 'both' || diaper === 'dirty') && <label>Stool color · Optional<input name="color" defaultValue={prevDiaper?.color} maxLength={entryLimits.maxText}/></label>}
      </>}
      {kind === 'growth' && <>
        {us ? <div className="fields">
          <NumberField name="lb" label="Weight (lb)" value={weightDefaults.lb}/>
          <NumberField name="oz" label="Plus ounces" value={weightDefaults.oz} max={15.999}/>
        </div> : <NumberField name="kg" label="Weight (kg)" value={weightDefaults.kg}/>}
        <div className="fields">
          <NumberField name="lengthCm" label={'Length (' + lengthUnit(units) + ')'} value={measure(prevGrowth?.lengthCm)}/>
          <NumberField name="headCm" label={'Head circumference (' + lengthUnit(units) + ')'} value={measure(prevGrowth?.headCm)}/>
        </div>
      </>}
      {kind === 'temperature' && <NumberField name="temp" label={'Temperature (' + temperatureUnit(units) + ')'} required value={temp}/>}
      {titleKey && <label>{titles[titleKey]}<input name="title" maxLength={entryLimits.maxText} required={kind === 'vaccine' || kind === 'medicine'} defaultValue={prevTitle}/></label>}
      {(kind === 'vaccine' || kind === 'medicine') && <label>Dose · Optional<input name="dose" maxLength={entryLimits.maxText} defaultValue={prevDose}/></label>}
      <label>{timed && mode !== 'amount' ? 'Start' : 'Date and time'}
        <input type="datetime-local" value={startText} onChange={e => setStartText(e.target.value)} required/>
      </label>
      {manual && <label>End<input type="datetime-local" value={endText} onChange={e => setEndText(e.target.value)} required/></label>}
      {showEnd && <label>End time · Optional<input type="datetime-local" value={optionalEnd} onChange={e => setOptionalEnd(e.target.value)}/>
        {newborn && plan.from === 'end' && <small>Leave blank to count from the logged time.</small>}
      </label>}
      <label>Notes<textarea name="note" rows={2} maxLength={entryLimits.maxNote} defaultValue={prev?.note} placeholder="Anything to remember?"/></label>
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
          {timer && prevRunning && <button className="button" value="stop" disabled={busy}><Square size={16}/>Stop & save</button>}
          <div className="actions">
            {prev && <button className="icon-btn danger-text" type="button" disabled={busy} aria-label="Delete entry" onClick={() => setDeleting(true)}><Trash2 size={20}/></button>}
            <button className={'button' + (prevRunning && timer ? ' secondary' : '')} value="save" disabled={busy}>
              {timer && !prevRunning ? <Play size={16}/> : <Check size={18}/>}
              {busy ? 'Saving…' : timer && !prevRunning ? 'Start timer' : prev ? 'Save changes' : 'Save ' + labels[kind].toLowerCase()}
            </button>
          </div>
        </>}
      </footer>
    </form>
  </Sheet>
}
