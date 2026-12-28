import { useEffect, useMemo, useState, type FormEvent } from 'react'
import encodeQR from 'qr'
import { AlarmClock, Baby as BabyIcon, Bell, Check, ChevronRight, Compass, Download, HardDrive, HouseWifi, RefreshCw, FileText, Link2, LogOut, Pencil, Share, ShieldCheck, Upload, UserPlus, Watch } from 'lucide-react'
import type { Baby, BackupStatus, EntryInput, Member, State } from '../shared/types.ts'
import { age, duration } from '../shared/format.ts'
import { pairingLink } from '../shared/pairing.ts'
import { message, type ApiRequest } from './api.ts'
import ImportSheet from './Import.tsx'
import { BabyFields, babyFromForm, CopyValue, InstallHelp, Sheet } from './ui.tsx'

type Action = 'home' | 'backups' | 'newborn' | 'import' | 'caregiver' | 'device' | 'shortcuts' | 'profile' | 'revoke' | 'logout'
type Invite = {code: string, expiresAt: number}

function ConnectionToken({home = false, request}: {home?:boolean, request: ApiRequest}) {
  const endpoint = home ? 'home-assistant' : 'shortcut-token'
  const [active, setActive] = useState<boolean>()
  const [lastContact, setLastContact] = useState<number>()
  const [token, setToken] = useState('')
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const [confirm, setConfirm] = useState<'POST'|'DELETE'>()
  useEffect(() => { void update('GET') }, [])
  async function update(method: 'GET' | 'POST' | 'DELETE') {
    if (method !== 'GET' && active && method !== confirm) { setConfirm(method); return }
    setError(''); setBusy(true)
    try {
      const result = await request<{active?:boolean, token?:string, lastContact?:number}>(endpoint, method)
      if (method !== 'GET') setToken(result.token ?? '')
      setActive(result.active ?? !!result.token)
      setLastContact(result.lastContact)
      setConfirm(undefined)
    } catch (e) { setError(message(e)) }
    finally { setBusy(false) }
  }
  return <>
    {home && active && <div className="connection-status">
      <span role="status">{lastContact ? 'Last contact · ' + new Date(lastContact).toLocaleString(undefined,{dateStyle:'medium',timeStyle:'short'}) : 'Waiting for Home Assistant'}</span>
      <button className="icon-btn" aria-label="Refresh connection status" disabled={busy} onClick={() => update('GET')}><RefreshCw size={17}/></button>
    </div>}
    <CopyValue title={home ? 'Server address' : '1. Server address'} value={location.origin}/>
    {token && <><CopyValue title={home ? 'Home Assistant token' : '2. Personal token'} value={token} secret/><small>Copy this now. You won’t be able to view it again.</small></>}
    {confirm ? <>
      <p>{home ? 'This will disconnect Home Assistant from your log.' : 'This will disconnect any shortcuts using your existing token.'}</p>
      <div className="fields"><button className="button secondary" disabled={busy} onClick={() => setConfirm(undefined)}>Cancel</button>
        <button className="button danger" disabled={busy} onClick={() => update(confirm)}>{confirm === 'DELETE' ? 'Revoke token' : 'Replace token'}</button></div>
    </> : <>
      {!token && <button className="button" disabled={active === undefined || busy} onClick={() => update('POST')}>{active ? 'Replace existing token' : home ? 'Generate Home Assistant token' : '2. Generate personal token'}</button>}
      {active && <button className="text-button danger-text" disabled={busy} onClick={() => update('DELETE')}>Revoke token</button>}
    </>}
    {error && <><div role="alert" className="error">{error}</div>
      <button className="text-button" onClick={() => update('GET')}>Check connection again</button></>}
  </>
}

function HomeAssistantSettings({request}: {request: ApiRequest}) {
  return <div className="stack prose home-settings">
    <p>Show care times on your dashboard. Buttons log care and run timers under your name.</p>
    <a href="/NurseryLog-Home-Assistant.zip" download className="button secondary"><Download size={18}/>Download integration</a>
    <ol>
      <li>Unzip into your Home Assistant config folder so it contains <code>custom_components/nurserylog</code>.</li>
      <li>Restart Home Assistant. In <strong>Settings → Devices &amp; services → Add integration</strong>, choose NurseryLog.</li>
      <li>Paste the address and token below. For a bottle button, enter its size in mL.</li>
    </ol>
    <ConnectionToken home request={request}/>
    <small>Keep the token private. Home Assistant can save care times in its history. It can’t read names, notes or photos.</small>
  </div>
}

function formatBytes(bytes: number) {
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(bytes < 10_240 ? 1 : 0)} KB`
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`
}

function BackupSettings({request}: {request: ApiRequest}) {
  const [status, setStatus] = useState<BackupStatus>()
  const [pending, setPending] = useState<'load' | 'save'>()
  const busy = !!pending
  const [error, setError] = useState('')
  const formatTime = (ms: number) => new Date(ms).toLocaleString(undefined, {dateStyle:'medium', timeStyle:'short'})
  async function load() {
    setError(''); setPending('load')
    try { setStatus(await request<BackupStatus>('backups')) }
    catch (e) { setError(message(e)) }
    finally { setPending(undefined) }
  }
  async function runNow() {
    setError(''); setPending('save')
    try { setStatus(await request<BackupStatus>('backups', 'POST')) }
    catch (e) {
      setError(message(e))
      try { setStatus(await request<BackupStatus>('backups')) } catch {}
    } finally { setPending(undefined) }
  }
  useEffect(() => { void load() }, [])
  const destinationNote = !status ? '' :
    status.configured && !status.destinationReady ? 'Configured backup folder is not mounted or writable.' :
    status.configured && status.separateDevice ? 'Saved to a separate disk or mount.' :
    status.configured ? 'Saved to BACKUP_DIR on the same disk as the live journal.' :
    'Saved on the same disk as the live journal. Mount a second disk or NAS with BACKUP_DIR for drive-failure recovery.'
  const failureMessage = error || (status?.lastError
    ? `${status.lastError}${status.lastFailureAt ? ` (${formatTime(status.lastFailureAt)})` : ''}` : '')
  return <div className="stack prose backup-settings">
    <p>Verified SQLite snapshots include all care records and photos so you can recover after a drive failure.</p>
    {status && <div className="backup-summary">
      <div className="connection-status">
        <span role="status">{status.lastSuccessAt ? 'Last backup · ' + formatTime(status.lastSuccessAt) : 'No backup saved yet'}</span>
        <button className="icon-btn" aria-label="Refresh backup status" disabled={busy} onClick={() => void load()}><RefreshCw size={17}/></button>
      </div>
      {(status.lastSizeBytes !== null || status.snapshotCount > 0) && <p className="backup-meta">
        {status.lastSizeBytes !== null ? `${formatBytes(status.lastSizeBytes)} · ` : ''}
        {status.snapshotCount} {status.snapshotCount === 1 ? 'daily copy' : 'daily copies'} kept
      </p>}
      <p className="backup-meta">{destinationNote}</p>
      <p className="backup-meta">{status.schedule
        ? `Runs nightly at ${status.schedule} server time · keeps ${status.retentionDays} ${status.retentionDays === 1 ? 'day' : 'days'}`
        : 'Automatic nightly backups are off on this server.'}</p>
    </div>}
    {failureMessage && <div role="alert" className="error">{failureMessage}</div>}
    {!status && error && <button className="button secondary" onClick={() => void load()}>Try again</button>}
    <button className="button" disabled={!status || busy} onClick={() => void runNow()}>{pending === 'save' ? 'Backing up…' : 'Back up now'}</button>
    <a href="/api/nl/backups/download" download className="button secondary"><Download size={18}/>Download backup (.sqlite)</a>
    <small>Snapshots remove sign-in sessions, invitations, shortcut and Home Assistant tokens, and push keys. The database file is not encrypted — store copies on private, encrypted storage.</small>
  </div>
}

function ShortcutSettings({request}: {request: ApiRequest}) {
  return <div className="stack prose">
    <p>Log care hands-free with Siri or use the Baby Care shortcut on Apple Watch. Run “Check status” first. Your device needs a connection to this private server.</p>
    <p>The shortcut can read recent care and write entries as you. Its token is visible in Shortcuts and may sync via iCloud. Siri may send voice requests to Apple.</p>
    <ConnectionToken request={request}/>
    <a href="/Baby%20Care.shortcut" download className="button secondary"><Watch size={18}/>3. Download Baby Care</a>
    <p>Open the download in Shortcuts and paste the address and token when asked. Say “Siri, Baby Care” and choose an action. Use milliliters for milk, grams for weight and centimeters for length and head size.</p>
    <p>Enable Show on Apple Watch in the shortcut’s details. If your watch can’t reach Tailscale, run it on your connected iPhone.</p>
  </div>
}

export default function Family({state, now, demo, request, onProfile, onNewborn, onImport, onNotifications, onLogout, onRevoke, report, startTour, guide}: {
  state: State, now: number, demo: boolean, request: ApiRequest, onProfile: (b: Baby) => Promise<void>,
  onNewborn: (enabled: boolean) => Promise<void>,
  onImport: (entries: EntryInput[]) => Promise<{ imported: number, skipped: number }>,
  onNotifications: () => void,
  onLogout: () => Promise<void>, onRevoke: (id: string) => Promise<void>, report: () => void, startTour: () => void, guide?: React.ReactNode
}) {
  const {baby, me, members, newborn} = state
  const [action, setAction] = useState<Action>()
  const [target, setTarget] = useState<Member>()
  const [invite, setInvite] = useState<Invite>()
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const titles = {home:'Home Assistant', backups:'Backups', newborn:'Newborn mode', import:'Import data', caregiver: 'Invite a caregiver', device: 'Link my device', shortcuts: 'Siri & Apple Watch', profile:'Edit baby profile', revoke:'Remove caregiver', logout:'Sign out'}
  function open(a?: Action) { setAction(a);setInvite(undefined);setError('') }
  async function run(fn: () => Promise<void>) {
    setBusy(true); setError('')
    try { await fn() }
    catch (e) {setError(message(e))}
    finally {setBusy(false)}
  }
  async function createInvite(device: boolean) {
    open(device ? 'device' : 'caregiver')
    await run(async () => setInvite(await request<Invite>('invites', 'POST', {device})))
  }
  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const data = new FormData(event.currentTarget)
    void run(async () => {await onProfile(babyFromForm(data)); open()})
  }
  const link = invite ? pairingLink(location.origin, {kind: action === 'device' ? 'device' : 'caregiver', code:invite.code}) : ''
  const qr = useMemo(() => link && encodeQR(link, 'data-url', {border:4, scale:10}), [link])
  return <div className="family">
    <h1>Family</h1>
    <section>
      <div className="family-row"><span className="family-avatar"><BabyIcon size={24}/></span>
        <div><h2>{baby.name}</h2><p>{age(baby.birthDate, now)} · {baby.units === 'us' ? 'US' : 'Metric'} units</p></div>
        {me.owner && <button className="icon-btn" aria-label="Edit baby profile" onClick={() => open('profile')}><Pencil size={18}/></button>}
      </div>
    </section>
    {guide}
    <section>
      <h2>Caregivers</h2>
      {members.filter(m => !m.revoked).map(m => <div key={m.id} className="family-row">
        <span className="family-avatar">{m.name.slice(0,1).toUpperCase()}</span>
        <div><strong>{m.name}{m.id === me.id && ' (you)'}</strong><p>{m.owner ? 'Owner' : 'Caregiver'}</p></div>
        {me.owner && !m.owner && !demo && <button className="text-button danger-text" onClick={() => {setTarget(m);open('revoke')}}>Remove</button>}
      </div>)}
      {demo ? <p>Invites, device pairing and personal tokens are available in your private family log.</p> :
        <div className="group-actions">
          {me.owner && <button className="button" onClick={() => createInvite(false)}><UserPlus size={18}/>Invite caregiver</button>}
          <button className="button secondary" onClick={() => createInvite(true)}><Link2 size={18}/>Link my device</button>
        </div>}
    </section>
    <section>
      <h2>Tools</h2>
      <button className="menu-row" onClick={() => open('newborn')}><AlarmClock size={20}/>Newborn mode
        <small>{newborn.enabled ? 'On' : 'Off'}</small><ChevronRight/></button>
      {!demo && <button className="menu-row" onClick={onNotifications}><Bell size={20}/>Notifications<ChevronRight/></button>}
      {!demo && me.owner && <button className="menu-row" onClick={() => open('home')}><HouseWifi size={20}/>Home Assistant<ChevronRight/></button>}
      {!demo && me.owner && <button className="menu-row" onClick={() => open('backups')}><HardDrive size={20}/>Backups<ChevronRight/></button>}
      <button className="menu-row" onClick={report}><FileText size={20}/>Pediatrician report<ChevronRight/></button>
      <button className="menu-row" onClick={() => open('import')}><Upload size={20}/>Import from another app<ChevronRight/></button>
      {!demo && <button className="menu-row" onClick={() => open('shortcuts')}><Watch size={20}/>Siri & Apple Watch<ChevronRight/></button>}
      <button className="menu-row" onClick={startTour}><Compass size={20}/>App tour<ChevronRight/></button>
      <InstallHelp/>
    </section>
    <section className="prose">
      <h2><ShieldCheck size={21}/> Privacy</h2>
      <p>{demo ? 'This demo lives only in this tab. Leaving it clears all changes.' :
        'Your server stores the shared log and photos. Connected caregivers can view, edit, delete and print records. Only the owner can edit the baby profile or invite and remove other caregivers.'}</p>
      <button className="text-button danger-text" onClick={() => demo ? onLogout() : open('logout')}><LogOut size={18}/>{demo ? 'Exit demo' : 'Sign out of this device'}</button>
    </section>
    {action && <Sheet title={titles[action]} busy={busy} onClose={() => open()}>
      {action === 'shortcuts' && <ShortcutSettings request={request}/>}
      {action === 'newborn' && <div className="stack prose">
        <p>Everyone shares one countdown on Today. It counts <strong>{duration(newborn.minutes * 60_000)} from the {newborn.from}</strong> of the latest feed. You can change both choices each time you log a feed.</p>
        <p>If you’re tracking feeds while your baby regains birth weight, ask your clinician about the interval and when to stop. Turn this mode off here when you’re ready. Weight entries won’t turn it off.</p>
        {!demo && <p>Enable notifications on each phone for alerts. Delivery can be delayed, so use a separate alarm for time-sensitive care.</p>}
        <button className="button" disabled={busy} onClick={() => run(async () => {await onNewborn(!newborn.enabled);open()})}>
          Turn {newborn.enabled ? 'off' : 'on'} newborn mode</button>
        {!demo && <button className="button secondary" disabled={busy} onClick={() => {open();onNotifications()}}>Notification settings</button>}
      </div>}
      {action === 'home' && <HomeAssistantSettings request={request}/>}
      {action === 'backups' && <BackupSettings request={request}/>}
      {action === 'import' && <ImportSheet existing={state.entries} defaultUnits={baby.units} busy={busy} importError={error} onImport={async entries => {
        let result = { imported: 0, skipped: 0 }
        await run(async () => {
          result = await onImport(entries)
          open()
        })
        return result
      }}/>}
      {action === 'profile' && <form className="stack" onSubmit={submit}>
        <BabyFields baby={baby}/><button className="button" disabled={busy}><Check size={18}/>Save profile</button>
      </form>}
      {(action === 'device' || action === 'caregiver') && <div className="stack prose pairing">
        <p>{action === 'device' ? 'Scan with your other device to sign in as you. Keep this QR code private.' :
          'Ask the other caregiver to scan this QR code to view and edit the log, including photos.'}</p>
        {busy && <p role="status">Creating your QR code…</p>}
        {invite && <>
          <figure>
            <img className="pairing-qr" src={qr} alt={action === 'device' ? 'Device sign-in QR code' : 'Caregiver invitation QR code'}/>
            <figcaption>One use · Expires {new Date(invite.expiresAt).toLocaleString(undefined,{dateStyle:'medium',timeStyle:'short'})}</figcaption>
          </figure>
          <p>On your private network, use the phone’s camera or tap <strong>Connect this device</strong> in the app.</p>
          <details className="help">
            <summary>Can’t scan? Use a code or link</summary>
            <div className="stack">
              {typeof navigator.share === 'function' &&
                <button className="button secondary" onClick={async () => {
                  try { await navigator.share({ title:'NurseryLog', text:'One-time link for NurseryLog', url: link }) }
                  catch (e) { if (!(e instanceof DOMException && e.name === 'AbortError')) setError(message(e)) }
                }}><Share size={18}/>Share private link</button>}
              <CopyValue title="App address" value={location.origin}/>
              <CopyValue title="One-time code" value={invite.code}/>
              <CopyValue title="Private link with code" value={link}/>
            </div>
          </details>
        </>}
      </div>}
      {action === 'revoke' && <div className="stack prose">
        <p>Remove {target?.name} from every device and revoke their shortcut? Their past entries will stay in the log.</p>
        <button disabled={busy} className="button danger" onClick={() => run(async () => {
          if (target) await onRevoke(target.id); open()
        })}>Remove caregiver</button>
      </div>}
      {action === 'logout' && <div className="stack prose">
        <p>To reconnect, scan a QR code from another signed-in device or ask the owner for a new invitation. Owners can also recover access from the server.</p>
        <button disabled={busy} className="button danger" onClick={() => run(onLogout)}>Sign out</button>
      </div>}
      {error && action !== 'import' && <div className="error" role="alert">{error}</div>}
    </Sheet>}
  </div>
}
