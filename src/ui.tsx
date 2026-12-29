import { useEffect, useRef, useState, type ReactNode } from 'react'
import { Check, Copy, X } from 'lucide-react'
import { dateKey } from '../shared/format.ts'
import type { Baby } from '../shared/types.ts'

export function Sheet({ title, onClose, children, busy = false }: {
  title: string, onClose: () => void, children: ReactNode, busy?: boolean
}) {
  const ref = useRef<HTMLDialogElement>(null)
  useEffect(() => {
    const element = ref.current!
    element.showModal()
    return () => element.close()
  }, [])
  return <dialog ref={ref} aria-labelledby="sheet-title" onCancel={e => {
    // A cancelled file picker inside the sheet sends this event too.
    if (e.target !== e.currentTarget) return
    e.preventDefault()
    if (!busy) onClose()
  }} onClose={() => {
    // Browsers let a second Escape or Back close a dialog without asking first.
    if (!ref.current || ref.current.open) return
    ref.current.showModal()
    if (!busy) onClose()
  }}>
    <header className="sheet-heading"><h2 id="sheet-title">{title}</h2>
      <button type="button" className="icon-btn" aria-label="Close" disabled={busy} onClick={onClose}><X /></button>
    </header>
    {children}
  </dialog>
}

export function Choices<T extends string>({ title, options, value, onChange }: {
  title: string, options: readonly (readonly [T, string])[], value?: T, onChange: (value: T) => void
}) {
  return <fieldset><legend>{title}</legend><div className="choices">
    {options.map(([k, label]) => <button key={k} type="button" aria-pressed={value === k} onClick={() => onChange(k)}>{label}</button>)}
  </div></fieldset>
}

export function BabyFields({ baby }: { baby?: Baby }) {
  return <>
    <label>Baby’s name<input name="baby" required maxLength={60} defaultValue={baby?.name} autoComplete="off" placeholder="A nickname works, too" /></label>
    <div className="fields">
      <label>Birth date<input name="birth" type="date" required defaultValue={baby?.birthDate} max={dateKey(Date.now())} min="1900-01-01" /></label>
      <label>Family units<select name="units" defaultValue={baby?.units ?? 'us'}>
        <option value="us">US · oz, lb, °F</option><option value="metric">Metric · ml, kg, °C</option>
      </select></label>
    </div>
  </>
}

export function babyFromForm(data: FormData): Baby {
  return {name: String(data.get('baby')).trim(), birthDate: String(data.get('birth')), units: data.get('units') === 'metric' ? 'metric' : 'us'}
}

export function CopyValue({ title, value, secret = false }: { title: string, value: string, secret?: boolean }) {
  const [result, setResult] = useState('')
  return <div className="copy-field"><label>{title}<span className="copy-row">
    <input aria-label={title} readOnly value={value} type={secret ? 'password' : 'text'} onFocus={e => e.target.select()} />
    <button type="button" className="button secondary" onClick={async () => {
      try { await navigator.clipboard.writeText(value); setResult('Copied') }
      catch { setResult('Select the text to copy it manually.') }
    }}>{result === 'Copied' ? <Check size={18}/> : <Copy size={18}/>} {result === 'Copied' ? 'Copied' : 'Copy'}</button>
  </span></label>{result && result !== 'Copied' && <small role="status">{result}</small>}</div>
}

export function InstallHelp() {
  return <details className="help"><summary>Install on your phone</summary>
    <p>Install before pairing so the home screen app keeps its own sign-in.</p>
    <p><strong>iPhone</strong> · In Safari, tap Share (under More on some phones), then View More if needed. Tap Add to Home Screen and leave Open as Web App on.</p>
    <p><strong>Android</strong> · In Chrome, open the menu and tap Add to Home screen, then Install.</p>
    <p>Open the new icon and scan the QR code from inside the app. Already signed in elsewhere? In Family, choose “Link my device” for a fresh QR code.</p>
  </details>
}
