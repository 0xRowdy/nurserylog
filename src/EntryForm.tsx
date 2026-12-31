import { useEffect, useRef, useState, type ChangeEvent } from 'react'
import { flushSync } from 'react-dom'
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

const wholeMinute = (ms: number) => Math.floor(ms / 60_000) * 60_000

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

function NumberField({ label, ...input }: { label: string } & React.ComponentProps<'input'>) {
  return <label>{label}<input type="number" inputMode="decimal" min="0" step="any" placeholder="0" {...input}/></label>
}

/** The time in a field. An unchanged one is exactly what it was, also in the hour that repeats when clocks go back. */
function instant(text: string, shown: (number | undefined)[]) {
  const same = shown.find(ms => ms != null && localDateTime(ms) === text)
  if (same != null) return same
  const first = new Date(text).getTime()
  const repeated = first + 3_600_000
  return Number.isFinite(first) && localDateTime(repeated) === text && repeated <= Date.now() ? repeated : first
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
  // Only a new entry starts with the usual choices. An older one may have been stored without them.
  const [method, setMethod] = useState(prev ? prevFeed?.method : 'nursing')
  const [side, setSide] = useState(prev ? prevSide : kind === 'pump' ? 'both' : 'left')
  const [diaper, setDiaper] = useState(prev ? prevDiaper?.diaper : 'wet')
  const [mode, setMode] = useState<'timer' | 'manual' | 'amount'>(prev ? prevRunning ? 'timer' : prevEnd != null ? 'manual' : 'amount' : 'timer')
  const [started] = useState(() => prev?.start ?? Date.now())
  // What the person picked. A new timer starts now, so its start is kept apart from that of care that is over.
  const [timerStart, setTimerStart] = useState<string>()
  const [pastStart, setPastStart] = useState<string>()
  const [suggestedEnd] = useState(() => prevEnd ?? wholeMinute(Date.now()))
  const [endText, setEndText] = useState(localDateTime(suggestedEnd))
  const [enable, setEnable] = useState<boolean>()
  const [timing, setTiming] = useState<FeedTiming>()
  const [optionalEnd, setOptionalEnd] = useState(prevFeed?.end != null ? localDateTime(prevFeed.end) : '')
  const newborn = enable ?? state.newborn.enabled
  // A retry sends the same schedule again, so the form keeps showing that one.
  const [sentPlan, setSentPlan] = useState<FeedTiming>()
  const givenPlan = sentPlan ?? prevFeed?.nextFeed ?? feedTiming(state.newborn)
  const plan = timing ?? givenPlan
  const [photo, setPhoto] = useState<string | null>()
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [asking, setAsking] = useState<'leave' | 'delete'>()
  const formRef = useRef<HTMLFormElement>(null)
  const keepRef = useRef<HTMLButtonElement>(null)
  const saveRef = useRef<HTMLButtonElement>(null)
  const opened = useRef('')
  const sent = useRef<{ content: string, input: LogEntryInput }>(undefined)
  const [units] = useState(state.baby.units)
  const amountShown = prevAmountMl == null ? '' : String(volumeToDisplay(prevAmountMl, units))
  // These fields come and go with the choices above them. What was typed is there again when they come back.
  const [typed, setTyped] = useState({
    amount: amountShown, milk: prev ? prevFeed?.milk ?? '' : 'breast', food: prevFeed?.food ?? '', color: prevDiaper?.color ?? '',
  })
  const bind = (name: keyof typeof typed) => ({
    name, value: typed[name], onChange: (e: ChangeEvent<HTMLInputElement | HTMLSelectElement>) => setTyped({ ...typed, [name]: e.target.value }),
  })
  const us = units === 'us'
  const pump = kind === 'pump'
  const nursing = kind === 'feed' && method === 'nursing'
  const bottle = kind === 'feed' && method === 'bottle'
  // A running feed keeps its timer whatever the method.
  const hasTimer = (m: typeof method) => m === 'nursing' || !!prevRunning
  const timed = kind === 'feed' ? hasTimer(method) : pump || kind === 'sleep' || kind === 'tummy'
  const manual = timed && mode === 'manual'
  const timer = timed && mode === 'timer'
  const startsNow = timer && !prev
  const usualStart = mode === 'manual' && !prev ? wholeMinute(started) - (kind === 'sleep' ? 60 : 10) * 60_000 : started
  const givenStart = (!startsNow && timerStart) || localDateTime(usualStart)
  const startText = (startsNow ? timerStart : pastStart) ?? givenStart
  const start = instant(startText, [usualStart, started])
  const showEnd = kind === 'feed' && !timed && ((newborn && plan.from === 'end') || prevEnd != null || !!optionalEnd)
  const endTime = manual ? endText : showEnd ? optionalEnd : ''
  const end = endTime ? instant(endTime, [suggestedEnd]) : undefined
  const showColor = diaper === 'both' || diaper === 'dirty' || (!!prevDiaper?.color && diaper === prevDiaper.diaper)
  const titleKey = kind in titles ? kind as keyof typeof titles : null
  const photoSrc = photo === undefined && prev?.hasPhoto ? photoUrl(prev) : photo
  const weightDefaults = prevGrowth?.weightG != null ? weightToForm(prevGrowth.weightG, units) : {}
  const measure = (v?: number) => v == null ? undefined : lengthToDisplay(v, units)
  const temp = prevTemp?.tempC != null ? temperatureToDisplay(prevTemp.tempC, units) : undefined
  const author = state.members.find(m => m.id === prev?.author)?.name
  const wasEdited = prev && prev.updatedBy !== prev.author
  const changedBy = state.members.find(m => m.id === prev?.updatedBy)?.name

  function entered() {
    const form = formRef.current!
    // An unfinished number such as "12e" reads as empty.
    const unfinished = [...form.querySelectorAll('input')].some(input => input.validity.badInput)
    return JSON.stringify([method, side, diaper, timed && mode, startText, timerStart, pastStart, timed ? endText : optionalEnd,
      enable, timing, typed, photo, [...new FormData(form)], unfinished])
  }
  useEffect(() => { opened.current = entered() }, [])
  function leave() {
    if (entered() === opened.current) return close()
    setAsking('leave')
    keepRef.current?.focus()
  }
  function keepEditing() {
    flushSync(() => setAsking(undefined))
    saveRef.current?.focus()
  }

  // The end time moves along between a timer's end and the optional end of other feeds.
  function changeMethod(next: typeof method) {
    setMethod(next)
    if (hasTimer(next) === timed) return
    if (timed) setOptionalEnd(manual ? endText : '')
    else if (optionalEnd) {
      setMode('manual')
      setEndText(optionalEnd)
      // The start on the form belongs to this end.
      if (!prev && mode !== 'manual') setPastStart(startText)
    } else setMode('timer')
  }

  function toInput(action: 'save' | 'stop'): LogEntryInput {
    const form = new FormData(formRef.current!)
    const field = (key: string) => String(form.get(key) ?? '').trim() || undefined
    const num = (key: string) => field(key) ? Number(field(key)) : undefined
    // Fields change line breaks. Text the person left alone stays as it was stored.
    const text = (key: string, stored = '') => {
      const shown = stored.replace(/\r\n?|\n/g, key === 'note' ? '\n' : '').trim()
      return stored && field(key) === shown ? stored : field(key)
    }
    const running = timer && action !== 'stop' ? true : undefined
    const resolvedEnd = end != null ? end : (timer && action === 'stop' ? Date.now() : undefined)
    const allowsFuture = (plannedKinds as readonly string[]).includes(kind)
    // An unchanged time may come from a phone whose clock runs ahead.
    const isLate = (ms: number, stored?: number) => ms !== stored && ms > Date.now() + entryLimits.plannedThresholdMs
    if (!Number.isFinite(start) || (isLate(start, prev?.start) && !allowsFuture)) {
      throw new Error('Choose a time that has already passed.')
    }
    if (resolvedEnd != null && (resolvedEnd <= start || isLate(resolvedEnd, prevEnd))) {
      throw new Error('End time must be after the start and no later than now.')
    }
    if (nursing && !side) throw new Error('Choose a side.')
    const title = titleKey ? text('title', prevTitle) : prevTitle
    const base = { id, start, title, note: text('note', prev?.note), photo }
    const timingFields = { ...(running ? { running } : {}), ...(resolvedEnd != null ? { end: resolvedEnd } : {}) }
    switch (kind) {
      case 'feed': {
        const amount = bottle ? num('amount') : undefined
        const amountMl = amount != null ? volumeFromDisplay(amount, units, prevAmountMl) : undefined
        if (bottle && !amountMl) throw new Error('Enter the amount of milk.')
        return {
          ...base, ...timingFields, kind, method,
          // Without a choice here, the server uses the feed's own schedule or the family's current one, which may
          // be newer than what this form shows.
          ...(enable !== undefined ? { newbornEnabled: enable } : {}),
          ...(newborn && (enable || timing || sentPlan) ? { nextFeed: plan } : {}),
          ...(nursing ? { side } : {}),
          ...(bottle ? { amountMl, milk: field('milk') as FeedEntry['milk'] } : {}),
          ...(method === 'solids' ? { food: text('food', prevFeed?.food) } : {}),
        }
      }
      case 'pump': {
        const amount = num('amount')
        const amountMl = amount != null ? volumeFromDisplay(amount, units, prevAmountMl) : undefined
        if (mode === 'amount' && !amountMl) throw new Error('Enter the amount of milk.')
        return { ...base, ...timingFields, kind, side, ...(amountMl != null ? { amountMl } : {}) }
      }
      case 'sleep':
      case 'tummy':
        return { ...base, ...timingFields, kind }
      case 'diaper':
        return { ...base, kind, diaper, color: text('color', prevDiaper?.color) }
      case 'growth': {
        const weightG = weightFromForm({ lb: num('lb'), oz: num('oz'), kg: num('kg') }, units, prevGrowth?.weightG)
        const rawLength = num('lengthCm')
        const rawHead = num('headCm')
        const lengthCm = rawLength != null ? lengthFromDisplay(rawLength, units, prevGrowth?.lengthCm) : undefined
        const headCm = rawHead != null ? lengthFromDisplay(rawHead, units, prevGrowth?.headCm) : undefined
        if (!weightG && !lengthCm && !headCm) throw new Error('Add at least one measurement.')
        return { ...base, kind, weightG, lengthCm, headCm }
      }
      case 'temperature':
        return { ...base, kind, tempC: temperatureFromDisplay(num('temp')!, units, prevTemp?.tempC) }
      case 'medicine':
      case 'vaccine': {
        if (!title && !base.note && !photoSrc) throw new Error('Add a title, note, or photo.')
        return { ...base, kind, title: title ?? '', dose: text('dose', prevDose) }
      }
      case 'milestone':
      case 'visit':
      case 'note': {
        if (!title && !base.note && !photoSrc) throw new Error('Add a title, note, or photo.')
        return { ...base, kind }
      }
    }
  }

  async function submit(action: 'save' | 'stop' | 'delete') {
    const focused = document.activeElement
    // Safari lets typing go on in a field that has the focus when its form turns inert.
    if (focused instanceof HTMLElement) focused.blur()
    // Taking the last error away first lets a screen reader announce the same one again.
    flushSync(() => { setBusy(true); setError('') })
    try {
      if (action === 'delete') {
        await save({ ...prev } as LogEntryInput, prev, true)
      } else {
        // When only the answer got lost, the server has the entry already and accepts nothing but an exact repetition.
        const content = action + entered()
        if (sent.current?.content !== content) sent.current = { content, input: toInput(action) }
        setSentPlan(sent.current.input.nextFeed)
        await save(sent.current.input, prev)
      }
    } catch (e) {
      flushSync(() => { setError(message(e)); setBusy(false) })
      // Safari doesn't focus a button that is clicked.
      const target = focused instanceof HTMLElement && formRef.current?.contains(focused) ? focused : keepRef.current ?? saveRef.current
      target?.focus()
    }
  }

  return <Sheet title={(prev ? 'Edit ' : 'Log ') + labels[kind].toLowerCase()} onClose={leave} busy={busy}>
    <form ref={formRef} inert={busy} className="stack entry-form" onSubmit={e => {
      e.preventDefault()
      if (!asking) void submit('save')
    }} onChange={() => setAsking(undefined)} onClick={e => {
      // Going back to the fields answers the question.
      if (!(e.target as Element).closest('.sheet-actions')) setAsking(undefined)
    }}>
      {prev && <small>Logged by {author}{wasEdited && ' · Last edited by ' + changedBy}</small>}
      {prevRunning && prev && <div className="timer-display">Timer running <b>{elapsed(now - prev.start)}</b></div>}
      {kind === 'feed' && <Choices title="Feeding method" value={method} options={[['nursing','Nursing'],['bottle','Bottle'],['solids','Solids']]} onChange={changeMethod}/>}
      {kind === 'feed' && <FeedSchedule enabled={newborn} timing={plan}
        setEnabled={on => setEnable(on === state.newborn.enabled ? undefined : on)}
        setTiming={next => setTiming(next.from === givenPlan.from && next.minutes === givenPlan.minutes ? undefined : next)}
        due={nextFeedAt(plan,{ start, end, running: timer })} now={now}
        earlier={isEarlierFeed(state.entries, id, start)}/>}
      {(nursing || pump) && <Choices title="Side" options={[['left','Left'],['right','Right'],['both','Both']]} value={side} onChange={setSide}/>}
      {timed && <Choices title="Timing" options={pump ? [['timer', 'Timer'], ['manual','Start & end'], ['amount','Amount only']] : [['timer','Timer'],['manual','Start & end']]} value={mode} onChange={setMode}/>}
      {bottle && <label>Milk<select {...bind('milk')}>
        {prevFeed && !prevFeed.milk && <option value="">Not recorded</option>}
        <option value="breast">Breast milk</option><option value="formula">Formula</option><option value="mixed">Mixed</option><option value="other">Other</option>
      </select></label>}
      {(pump || bottle) && <NumberField {...bind('amount')} label={'Amount (' + volumeUnit(units) + ')' + (pump && mode !== 'amount' ? ' · Optional' : '')} required={bottle || mode === 'amount'}
        // A stored drop can show as 0 in larger units. Left alone, it stays.
        min={typed.amount === amountShown ? 0 : 0.001}/>}
      {kind === 'feed' && method === 'solids' && <label>Food and amount<input {...bind('food')} placeholder="Avocado, 2 teaspoons" required maxLength={entryLimits.maxText}/></label>}
      {kind === 'diaper' && <>
        <Choices title="Diaper type" options={[['wet','Wet'],['dirty','Dirty'],['both','Both'],['dry','Dry']]} value={diaper} onChange={setDiaper}/>
        {showColor && <label>Stool color · Optional<input {...bind('color')} maxLength={entryLimits.maxText}/></label>}
      </>}
      {kind === 'growth' && <>
        {us ? <div className="fields">
          <NumberField name="lb" label="Weight (lb)" defaultValue={weightDefaults.lb}/>
          <NumberField name="oz" label="Plus ounces" defaultValue={weightDefaults.oz} max={15.999}/>
        </div> : <NumberField name="kg" label="Weight (kg)" defaultValue={weightDefaults.kg}/>}
        <div className="fields">
          <NumberField name="lengthCm" label={'Length (' + lengthUnit(units) + ')'} defaultValue={measure(prevGrowth?.lengthCm)}/>
          <NumberField name="headCm" label={'Head circumference (' + lengthUnit(units) + ')'} defaultValue={measure(prevGrowth?.headCm)}/>
        </div>
      </>}
      {kind === 'temperature' && <NumberField name="temp" label={'Temperature (' + temperatureUnit(units) + ')'} required defaultValue={temp}/>}
      {titleKey && <label>{titles[titleKey]}<input name="title" maxLength={entryLimits.maxText} required={kind === 'vaccine' || kind === 'medicine'} defaultValue={prevTitle}/></label>}
      {(kind === 'vaccine' || kind === 'medicine') && <label>Dose · Optional<input name="dose" maxLength={entryLimits.maxText} defaultValue={prevDose}/></label>}
      <label>{timed && mode !== 'amount' ? 'Start' : 'Date and time'}
        <input type="datetime-local" value={startText} required
          onChange={e => (startsNow ? setTimerStart : setPastStart)(e.target.value === givenStart ? undefined : e.target.value)}/>
      </label>
      {manual && <label>End<input type="datetime-local" value={endText} onChange={e => setEndText(e.target.value)} required/></label>}
      {showEnd && <label>End time · Optional<input type="datetime-local" value={optionalEnd} onChange={e => setOptionalEnd(e.target.value)}/>
        {newborn && plan.from === 'end' && <small>Leave blank to count from the logged time.</small>}
      </label>}
      <label>Notes<textarea name="note" rows={2} maxLength={entryLimits.maxNote} defaultValue={prev?.note} placeholder="Anything to remember?"/></label>
      {(kind === 'milestone' || kind === 'note' || prev?.hasPhoto) && <>
        {photoSrc ? <div className="photo-preview">
          <img src={photoSrc} alt="Attached memory"/><button className="button secondary" type="button" disabled={busy} onClick={() => setPhoto(prev?.hasPhoto ? null : undefined)}><X size={16}/>Remove photo</button>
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
        {asking ? <>
          <p id="form-question">{asking === 'leave' ? 'Discard changes? What you entered here hasn’t been saved.' :
            'Delete this entry for everyone? This can’t be undone.'}</p>
          <div key={asking} className="fields">
            <button ref={keepRef} type="button" className="button secondary" autoFocus aria-describedby="form-question" onClick={keepEditing}>
              {asking === 'leave' ? 'Keep editing' : 'Keep entry'}</button>
            <button type="button" className="button danger" disabled={busy} aria-describedby="form-question"
              onClick={() => asking === 'leave' ? close() : submit('delete')}>{asking === 'leave' ? 'Discard' : 'Delete entry'}</button>
          </div>
        </> : <>
          {timer && prevRunning && <button className="button" type="button" disabled={busy}
            onClick={() => { if (formRef.current!.reportValidity()) void submit('stop') }}><Square size={16}/>Stop & save</button>}
          <div className="actions">
            {prev && <button className="icon-btn danger-text" type="button" disabled={busy} aria-label="Delete entry" onClick={() => setAsking('delete')}><Trash2 size={20}/></button>}
            <button ref={saveRef} className={'button' + (prevRunning && timer ? ' secondary' : '')} disabled={busy}>
              {timer && !prevRunning ? <Play size={16}/> : <Check size={18}/>}
              {busy ? 'Saving…' : timer && !prevRunning ? 'Start timer' : prev ? 'Save changes' : 'Save ' + labels[kind].toLowerCase()}
            </button>
          </div>
        </>}
      </footer>
    </form>
  </Sheet>
}
