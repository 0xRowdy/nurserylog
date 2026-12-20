import { useState, type FormEvent } from 'react'
import { ArrowRight, ChevronLeft, LockKeyhole, ScanQrCode, UsersRound } from 'lucide-react'
import type { Pairing } from '../shared/pairing.ts'
import { message, type ApiRequest } from './api.ts'
import { BabyFields, babyFromForm, InstallHelp } from './ui.tsx'
import Scan from './Scan.tsx'

export default function Welcome({ setup, initialPairing, request, onConnected, onDemo }: {
  setup: boolean, initialPairing?: Pairing, request: ApiRequest, onConnected: () => Promise<void>, onDemo: () => void
}) {
  const mismatch = initialPairing && setup !== (initialPairing.kind === 'setup')
  const [pairing, setPairing] = useState(mismatch ? undefined : initialPairing)
  const [step, setStep] = useState<'welcome' | 'scan' | 'form'>(pairing ? 'form' : mismatch ? 'scan' : 'welcome')
  const [error, setError] = useState(mismatch ? 'This link no longer matches the server. Scan a new QR code.' : '')
  const [busy, setBusy] = useState(false)
  const needsName = setup || pairing?.kind === 'caregiver'
  const title = setup ? 'Set up your family' : 'Connect this device'
  function back() {
    setError('')
    setPairing(undefined)
    setStep(step === 'form' ? 'scan' : 'welcome')
  }
  async function connect(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const data = new FormData(event.currentTarget)
    setBusy(true)
    setError('')
    try {
      await request(setup ? 'setup' : 'join', 'POST', {
        code: pairing?.code ?? String(data.get('code')).trim(), name: String(data.get('name') ?? '').trim(),
        ...(setup ? { baby: babyFromForm(data) } : {}),
      })
      await onConnected()
    } catch (e) { setError(message(e)) }
    finally { setBusy(false) }
  }
  return <main className={'welcome' + (step !== 'welcome' ? ' is-form' : '')}>
    <div className="welcome-art">
      <div className="wordmark"><img alt="" src={import.meta.env.BASE_URL + 'icon.svg'}/>OpenBabyBuddy</div>
      <img className="landscape" src={import.meta.env.BASE_URL + 'night.svg'} alt="" />
    </div>
    <section className="welcome-content">
      {step === 'welcome' ? <>
        <h1>Baby care,<br/>together.</h1>
        <p>See when your baby last ate, slept, or had a diaper change. Keep one private log that both of you can update.</p>
        <div className="stack welcome-actions">
          <button className="button" onClick={() => setStep('scan')}><ScanQrCode size={20}/>{title}</button>
          <button className="button secondary" onClick={onDemo}><UsersRound size={19}/>Try a demo family</button>
        </div>
      </> : <>
        <button className="text-button back" disabled={busy} onClick={back}><ChevronLeft size={18}/> Back</button>
        <h1>{pairing?.kind === 'caregiver' ? 'Join the family log' : title}</h1>
        {step === 'scan' ? <>
          <p>{setup ? 'Scan the setup QR code from your server to create the first caregiver account.' :
            'On a connected phone, open Family and choose Invite caregiver or Link my device. Scan the QR code here.'}</p>
          {error && <div className="error" role="alert">{error}</div>}
          <Scan setup={setup} onRead={value => {setPairing(value); setError(''); setStep('form')}} onManual={() => {setError(''); setStep('form')}}/>
          <div className="private"><LockKeyhole size={15}/> Images stay on this device.</div>
          {setup && <details className="help"><summary>Where’s the setup QR code?</summary>
            <p>Use a private terminal on the server. For the Docker kit, run <code>docker exec openbabybuddy node server/index.ts pair</code>.</p>
            <p>From a source checkout, run <code>docker compose exec app node server/index.ts pair</code> for Compose or <code>npm run pair</code> for a local install.</p>
          </details>}
        </> : <>
          <p>{!pairing ? (setup ? 'Use the backup code shown below the setup QR code.' : 'Use the one-time code from Family or your server.') :
            pairing.kind === 'device' ? 'Only continue if you requested this link. This device will use your existing caregiver account.' :
            setup ? 'Add your name and your baby’s details to start your private log.' :
            'Use this invitation to share care updates with your family.'}</p>
          <form className="stack" onSubmit={connect}>
            {!pairing && <label>{setup ? 'Setup code' : 'Invite or device code'}<input required name="code" autoComplete="one-time-code" placeholder="XXXX-XXXX-XXXX-XXXX" autoCapitalize="characters" maxLength={60} spellCheck={false}/></label>}
            {pairing?.kind !== 'device' && <label>Your name{!needsName && <small> · New caregivers only</small>}<input name="name" required={needsName} placeholder="What should we call you?" autoComplete="given-name" maxLength={60}/></label>}
            {setup && <BabyFields/>}
            {error && <div className="error" role="alert">{error}</div>}
            <button disabled={busy} className="button">{busy ? 'Connecting…' : setup ? 'Create family log' : 'Connect device'}<ArrowRight size={18}/></button>
          </form>
        </>}
      </>}
      <InstallHelp/>
      {step === 'welcome' && <div className="private"><LockKeyhole size={15}/> Family records stay on your server.</div>}
    </section>
  </main>
}
