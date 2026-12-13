import { useState, type FormEvent } from 'react'
import { ArrowRight, ChevronLeft, LockKeyhole, UsersRound } from 'lucide-react'
import { api, message } from './api.ts'
import { BabyFields, babyFromForm, InstallHelp } from './ui.tsx'

export default function Welcome({ setup, code, onConnected, onDemo }: {
  setup: boolean, code: string, onConnected: () => Promise<void>, onDemo: () => void
}) {
  const [form, setForm] = useState(!!code)
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  async function connect(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const data = new FormData(event.currentTarget)
    setBusy(true)
    setError('')
    try {
      await api(setup ? 'setup' : 'join', 'POST', {
        code: String(data.get('code')).trim(), name: String(data.get('name')).trim(),
        ...(setup ? { baby: babyFromForm(data) } : {}),
      })
      await onConnected()
    } catch (e) { setError(message(e)) }
    finally { setBusy(false) }
  }
  return <main className={'welcome' + (form ? ' is-form' : '')}>
    <div className="welcome-art">
      <div className="wordmark"><img alt="" src="/icon.svg"/>OpenBabyBuddy</div>
      <img className="landscape" src="/night.svg" alt="" />
    </div>
    <section className="welcome-content">
      {form ? <>
        <button className="text-button back" disabled={busy} onClick={() => {setForm(false); setError('')}}><ChevronLeft size={18}/> Back</button>
        <h1>{setup ? 'Set up your family' : 'Connect this device'}</h1>
        <p>{setup ? 'Use the one-time setup code from your server.' : 'Enter the code from Family on a connected device. New caregivers also need a name.'}</p>
        <form className="stack" onSubmit={connect}>
          <label>{setup ? 'Setup code' : 'Invite or device code'}<input required name="code" defaultValue={code} autoComplete="one-time-code" placeholder="XXXX-XXXX-XXXX-XXXX" autoCapitalize="characters" maxLength={60} spellCheck={false} /></label>
          <label>Your name{!setup && <small> · New caregivers only</small>}<input name="name" required={setup} placeholder="What should we call you?" autoComplete="given-name" maxLength={60}/></label>
          {setup && <BabyFields/>}
          {error && <div className="error" role="alert">{error}</div>}
          <button disabled={busy} className="button">{busy ? 'Connecting…' : setup ? 'Create family log' : 'Connect device'}<ArrowRight size={18}/></button>
        </form>
        <InstallHelp/>
      </> : <>
        <h1>Baby care,<br/>together.</h1>
        <p>See when your baby last ate, slept, or had a diaper change. Keep one private log that both of you can update.</p>
        <div className="stack welcome-actions">
          <button className="button" onClick={() => setForm(true)}>{setup ? 'Set up your family' : 'Connect this device'}<ArrowRight size={19}/></button>
          <button className="button secondary" onClick={onDemo}><UsersRound size={19}/>Try a demo family</button>
        </div>
        <InstallHelp/>
        <div className="private"><LockKeyhole size={15}/> Family records stay on your server.</div>
      </>}
    </section>
  </main>
}
