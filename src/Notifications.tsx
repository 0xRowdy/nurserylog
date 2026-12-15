import { useEffect, useState } from 'react'
import { Bell, Check } from 'lucide-react'
import { reminderMinutes, type Preferences, type PushSettings } from '../shared/notifications.ts'
import { api, message, RequestError } from './api.ts'
import { InstallHelp } from './ui.tsx'

const defaults: Preferences = { updates:true, feed:0, diaper:0 }

function keyBytes(key: string) {
  return Uint8Array.from(atob(key.replaceAll('-', '+').replaceAll('_', '/')), c => c.charCodeAt(0))
}

function sameKey(subscription: PushSubscription, key: string) {
  const current = subscription.options.applicationServerKey
  if (!current) return false
  const bytes = new Uint8Array(current)
  return keyBytes(key).every((byte, index) => bytes[index] === byte)
}

function interval(minutes: number) {
  if (!minutes) return 'Off'
  const hours = Math.floor(minutes / 60)
  return [hours ? hours + ' hr' : '', minutes % 60 ? '30 min' : ''].filter(Boolean).join(' ')
}

export default function Notifications({ newborn }: { newborn: boolean }) {
  const ios = /iPhone|iPad|iPod/.test(navigator.userAgent) || (navigator.platform === 'MacIntel' && navigator.maxTouchPoints > 1)
  const installed = matchMedia('(display-mode: standalone)').matches || ('standalone' in navigator && navigator.standalone)
  const needsInstall = ios && !installed
  const supported = window.isSecureContext && 'Notification' in window && 'serviceWorker' in navigator && 'PushManager' in window
  const [settings, setSettings] = useState<PushSettings>()
  const [prefs, setPrefs] = useState(defaults)
  const [manager, setManager] = useState<PushManager>()
  const [connected, setConnected] = useState(false)
  const [pending, setPending] = useState<'save' | 'off' | 'test'>()
  const busy = !!pending
  const [error, setError] = useState('')
  const [status, setStatus] = useState('')

  async function load() {
    setError('')
    try {
      const data = await api<PushSettings>('push')
      setSettings(data)
      setPrefs(data.preferences ?? defaults)
      if (!supported || needsInstall) return
      // First launch can race worker activation. A failed install never resolves ready.
      const registration = await Promise.race([
        navigator.serviceWorker.ready,
        new Promise<undefined>(resolve => setTimeout(resolve, 5000))
      ])
      if (!registration?.active || !registration.pushManager) {
        setError('The app is still getting ready. Reload the page and try again.')
        return
      }
      setManager(registration.pushManager)
      const sub = await registration.pushManager.getSubscription()
      setConnected(!!data.preferences && !!sub && sameKey(sub, data.publicKey) && Notification.permission === 'granted')
    } catch (e) { setError(message(e)) }
  }
  useEffect(() => { void load() }, [])

  async function change(action: 'save' | 'off' | 'test') {
    if (busy || !settings) return
    setPending(action); setError(''); setStatus('')
    try {
      if (action === 'off') {
        setSettings(await api<PushSettings>('push','DELETE'))
        setConnected(false)
        setStatus('Notifications are off on this device.')
        // The server no longer has the endpoint, even if the browser is offline.
        await manager?.getSubscription().then(sub => sub?.unsubscribe()).catch(() => {})
      } else if (action === 'test') {
        await api('push/test','POST')
        setStatus('Test sent. Check notifications on this device.')
      } else if (manager) {
        if (Notification.permission !== 'granted' && await Notification.requestPermission() !== 'granted') {
          setError('Permission wasn’t granted. Allow notifications for OpenBabyBuddy in your device or browser settings.')
          return
        }
        let subscription = await manager.getSubscription()
        if (subscription && !sameKey(subscription, settings.publicKey)) {
          await subscription.unsubscribe()
          subscription = null
        }
        subscription ??= await manager.subscribe({userVisibleOnly:true, applicationServerKey:keyBytes(settings.publicKey)})
        const next = await api<PushSettings>('push','PUT',{subscription, preferences:prefs})
        setSettings(next); setConnected(true)
        setStatus(connected ? 'Notification settings saved.' : 'Notifications are on for this device.')
      }
    } catch (e) {
      if (action === 'test') await load()
      setError(e instanceof RequestError ? message(e) : 'This device couldn’t connect to its push service. Check permissions and your internet connection, then try again.')
    } finally { setPending(undefined) }
  }

  const denied = supported && Notification.permission === 'denied'
  const selected = newborn || prefs.updates || prefs.feed || prefs.diaper
  return <div className="stack prose notifications">
    {needsInstall ? <>
      <p>On iPhone and iPad, open OpenBabyBuddy from your Home Screen to turn on notifications. You’ll need iOS or iPadOS 16.4 or later.</p>
      <InstallHelp/>
    </> : !supported ? <p>{window.isSecureContext ? 'This browser doesn’t support push notifications. Try the installed app or a current browser with Web Push.' : 'Open your private HTTPS address to use notifications.'}</p> :
      denied ? <p>Notifications are blocked. Allow them for OpenBabyBuddy in your device or browser settings, then reopen this screen.</p> :
      manager && settings ? <>
        <p>Get alerts here even when the app is closed. Your browser’s push service sees your server address by default. Alerts omit names, notes and photos.</p>
        {settings.preferences && !connected && <p role="status">This device needs to reconnect to receive alerts.</p>}
        <label className="notify-updates">
          <input type="checkbox" checked={prefs.updates} disabled={busy} onChange={e => setPrefs({...prefs, updates:e.target.checked})}/>
          Other caregivers’ updates
        </label>
        <fieldset className="reminders" disabled={busy}>
          <legend>{newborn ? 'Newborn mode' : 'Optional reminders'}</legend>
          <p>{newborn ? 'Every phone with notifications on gets the shared feed reminder. Your personal feed interval resumes when newborn mode is off.' :
            'Get one alert after the latest feed or diaper change. Each timer resets with the next entry of that kind.'}</p>
          <div className="fields">{(['feed','diaper'] as const).map(kind => !(newborn && kind === 'feed') &&
            <label key={kind}>{kind === 'feed' ? 'After a feed' : 'After a diaper'}
              <select value={prefs[kind]} onChange={e => setPrefs({...prefs, [kind]:Number(e.target.value)})}>
                {reminderMinutes.map(m => <option value={m} key={m}>{interval(m)}</option>)}
              </select>
            </label>)}</div>
          <small>Delivery can be delayed. Use a separate alarm for time-sensitive care.</small>
        </fieldset>
        {!selected && <p>{connected && settings.preferences && !settings.preferences.updates && !settings.preferences.feed && !settings.preferences.diaper
          ? 'Newborn mode is off. This device won’t get alerts until you choose one or newborn mode is on again.'
          : 'Choose at least one alert to ' + (connected ? 'save changes.' : 'turn on notifications.')}</p>}
        <button className="button" disabled={busy || !selected} onClick={() => change('save')}>
          {connected ? <Check size={19}/> : <Bell size={19}/>}
          {pending === 'save' ? 'Saving…' : connected ? 'Save changes' : settings.preferences ? 'Reconnect notifications' : 'Turn on notifications'}
        </button>
        {connected && <button className="button secondary" disabled={busy} onClick={() => change('test')}>{pending === 'test' ? 'Sending…' : 'Send a test notification'}</button>}
      </> : !error && <p role="status">Checking this device…</p>}
    {status && <p role="status">{status}</p>}
    {error && <div role="alert" className="error">{error}</div>}
    {error && !manager && <button className="button secondary" onClick={load}>Try again</button>}
    {settings?.preferences && <button className="text-button danger-text" disabled={busy} onClick={() => change('off')}>{pending === 'off' ? 'Turning off…' : 'Turn off on this device'}</button>}
  </div>
}
