import { useEffect, useEffectEvent, useState, useSyncExternalStore } from 'react'
import { BarChart3, BookOpen, Check, CloudOff, FileText, House, Moon, Plus, RefreshCw, Ruler, Sun, UsersRound } from 'lucide-react'
import { isRunning, kinds, type Baby, type Entry, type EntryInput, type Kind } from '../shared/types.ts'
import { RequestError } from './api.ts'
import { readPairing, type Pairing } from '../shared/pairing.ts'
import { createSession } from './session.ts'
import { rememberTour, Tour, TourInvite } from './Tour.tsx'
import Welcome from './Welcome.tsx'
import Family from './Family.tsx'
import Notifications from './Notifications.tsx'
import { Sheet } from './ui.tsx'
import Insights from './Insights.tsx'
import EntryForm, { type Edit, type Save } from './EntryForm.tsx'
import { Journal, Picker, Today } from './Journal.tsx'

const nav = [
  ['today', 'Today', House], ['journal', 'Journal', BookOpen], ['trends', 'Trends', BarChart3],
  ['growth', 'Growth', Ruler], ['report', 'Report', FileText], ['family', 'Family', UsersRound],
] as const
type Page = typeof nav[number][0]
const isInsight = (p: Page) => p === 'growth' || p === 'report' || p === 'trends'

const demoOnly = import.meta.env.VITE_DEMO_ONLY === 'true'
const asset = (name: string) => import.meta.env.BASE_URL + name
const log = new URLSearchParams(location.hash.slice(1)).get('log')
const initialKind = kinds.find(k => k === log)
const initialDemo = demoOnly || location.hash === '#demo'
function takePairing() {
  const pairing = readPairing(location.href, location.origin)
  if (location.hash) history.replaceState(null, '', location.pathname)
  return pairing
}

function useTheme() {
  const [dark, setDark] = useState(() => {
    const pref = localStorage.getItem('appearance')
    return pref ? pref === 'dark' : matchMedia('(prefers-color-scheme: dark)').matches
  })
  useEffect(() => {
    document.documentElement.dataset.theme = dark ? 'dark' : 'light'
  }, [dark])
  return <button className="icon-btn theme-btn" aria-label={dark ? 'Use light mode' : 'Use night mode'} onClick={() => {
    localStorage.setItem('appearance', dark ? 'light' : 'dark'); setDark(!dark)
  }}>{dark ? <Sun size={20}/> : <Moon size={20}/>}</button>
}

export default function App() {
  const [now, setNow] = useState(Date.now)
  const [tour, setTour] = useState<number>()
  const [page, setPage] = useState<Page>('today')
  const [edit, setEdit] = useState<Edit>()
  const [picker, setPicker] = useState(false)
  const [notifications, setNotifications] = useState(false)
  const [toast, setToast] = useState('')
  const [pairing, setPairing] = useState<Pairing>()
  const theme = useTheme()

  const onReset = useEffectEvent(() => {
    setPairing(undefined); setEdit(undefined); setPicker(false); setToast('')
    setPage('today'); setTour(undefined); setNotifications(false); setNow(Date.now())
  })
  const onTick = useEffectEvent(() => setNow(Date.now()))
  const [session] = useState(() => createSession({
    demoOnly,
    onReset: () => onReset(),
    onTick: () => onTick(),
  }))
  const { phase, setup, state, connected, error } = useSyncExternalStore(session.subscribe, session.getSnapshot)
  const demo = phase === 'demo'

  function go(p: Page, step?: number) {
    setTour(step)
    setPage(p)
    if (step === undefined) window.scrollTo(0, 0)
  }

  async function boot(openInitialKind = false) {
    const landed = await session.boot()
    if (landed === 'live') {
      setPairing(undefined)
      if (openInitialKind && initialKind) setEdit({ kind: initialKind })
    }
  }

  // A phone may open a scanned link in a tab already showing the welcome screen.
  const openLink = useEffectEvent(() => {
    const next = takePairing()
    if (!next || phase === 'live' || phase === 'demo') return
    setPairing(next)
    void boot()
  })

  useEffect(() => {
    setPairing(takePairing())
    if (initialDemo) session.startDemo()
    else void boot(true)
    window.addEventListener('hashchange', openLink)
    return () => {
      window.removeEventListener('hashchange', openLink)
      session.dispose()
    }
  }, [session])

  useEffect(() => {
    if (!state) return
    const clock = setInterval(() => setNow(Date.now()), state.newborn.enabled || state.entries.some(isRunning) ? 1000 : 15_000)
    return () => clearInterval(clock)
  }, [state])

  useEffect(() => {
    if (!toast) return
    const timer = setTimeout(() => setToast(''), toast.length > 50 ? 6000 : 2700)
    return () => clearTimeout(timer)
  }, [toast])

  if (phase === 'boot') return <main className="loading"><img src={asset('icon.svg')} width={72} alt=""/>
    <h1>NurseryLog</h1>{error ? <><p role="alert">{error}</p><button className="button" onClick={() => void boot()}>Retry connection</button></> : <p role="status">Connecting…</p>}</main>
  if (phase === 'welcome' || !state) return <><Welcome setup={setup} initialPairing={pairing} request={session.request}
    onDemo={() => session.startDemo()}
    onConnected={async () => { await session.connect(); setPairing(undefined) }}/>{toast && <div role="status" className="toast"><Check size={17}/>{toast}</div>}</>

  function startTour() {
    if (!demo) rememberTour(state!.me.id)
    go('today', 0)
  }
  const guide = tour !== undefined && <Tour index={tour} owner={state.me.owner} demo={demo} move={go} stop={() => setTour(undefined)}/>
  const invite = !demo && tour === undefined && <TourInvite member={state.me.id} start={startTour}/>
  const onEdit = (entry: Entry) => setEdit({ kind: entry.kind, entry })
  function onAdd(kind: Kind) {
    setPicker(false)
    setEdit({ kind, entry: state!.entries.find(e => e.kind === kind && isRunning(e)) })
  }
  const save: Save = async (input, previous, remove) => {
    await session.saveEntry(input, previous, remove)
    setEdit(undefined); setNow(Date.now())
    setToast(remove ? 'Entry deleted' : isRunning(input) ? 'Timer running' : previous ? 'Entry updated' : 'Entry saved')
  }
  const onProfile = async (baby: Baby) => {
    await session.updateBaby(baby)
    setToast('Profile saved')
  }
  const onNewborn = async (enabled: boolean) => {
    await session.setNewborn(enabled)
    setToast(enabled ? 'Newborn mode is on' : 'Newborn mode is off')
  }
  const onImport = async (incoming: EntryInput[]) => {
    try {
      const { imported, skipped } = await session.importEntries(incoming)
      setNow(Date.now())
      setToast(imported
        ? `Imported ${imported} ${imported === 1 ? 'entry' : 'entries'}${skipped ? ` · ${skipped} duplicate${skipped === 1 ? '' : 's'} skipped` : ''}`
        : 'All entries were already in your journal')
      return { imported, skipped }
    } catch (e) {
      if (e instanceof RequestError && e.status === 401 && e.message.startsWith('Session expired after saving')) {
        setToast(e.message)
      }
      throw e
    }
  }
  const shared = { state, now, onEdit, onAdd, photoUrl: session.photoUrl, openPicker: () => setPicker(true) }
  const openNotifications = () => setNotifications(true)
  const needsAlerts = !demo && (!state.pushEnabled || !('Notification' in window) || Notification.permission !== 'granted')
  const status = demo ? 'Demo' : connected ? 'Synced' : 'Reconnecting'
  const brand = <div className="wordmark"><img src={asset('icon.svg')} alt=""/>NurseryLog</div>
  return <div className="app-shell">
    <aside className="sidebar">
      {brand}
      <nav aria-label="Main">{nav.map(([key,label,Icon]) =>
        <button key={key} className={key} aria-current={key === page ? 'page' : undefined} onClick={() => go(key)}><Icon size={21}/>{label}</button>)}</nav>
      <div className="sidebar-bottom">
        <button className="me" onClick={() => go('family')}><span className="family-avatar">{state.me.name.slice(0,1)}</span><span>{state.me.name}<small>{status}</small></span></button>
        {theme}
      </div>
    </aside>
    <div className="mobile-head">{brand}<span className="connection">{demo ? null : connected ? <Check size={15}/> : <CloudOff size={15}/>}{status}</span>{theme}</div>
    <main className="main-content">
      {demo && <aside className="demo-notice"><span>Demo family · Changes are temporary</span><button onClick={() => void session.logout()}>Exit demo</button></aside>}
      {!demo && (!connected || error) && <div className="sync-error" role="alert">
        <CloudOff size={20}/> <span>Updates paused. Your log may be out of date.</span>
        <button className="text-button" onClick={() => void session.refresh()}><RefreshCw size={15}/>Retry</button>
      </div>}
      {isInsight(page) && <nav aria-label="Insights" className="insight-nav">
        {nav.filter(([key]) => isInsight(key)).map(([key,label]) =>
          <button key={key} aria-current={page === key ? 'page' : undefined} onClick={() => go(key)}>{label}</button>)}
      </nav>}
      {page === 'today' ? <Today {...shared} setupAlerts={needsAlerts ? openNotifications : undefined} invite={invite} handoffGuide={tour === 0 && guide} quickGuide={tour === 1 && guide} journal={() => go('journal')} trends={() => go('trends')}/> :
        page === 'journal' ? <Journal {...shared} guide={guide}/> :
        page === 'family' ? <Family guide={guide} startTour={startTour} state={state} now={now} demo={demo} request={session.request} report={() => go('report')}
          onProfile={onProfile} onNewborn={onNewborn} onImport={onImport} onNotifications={openNotifications} onLogout={session.logout} onRevoke={session.revokeMember}/> :
        <>{guide}<Insights {...shared} view={page}/></>}
    </main>
    <nav aria-label="Mobile navigation" className="mobile-nav">
      {nav.filter(([key]) => key !== 'growth' && key !== 'report').map(([key,label,Icon]) =>
        <button key={key} aria-current={page === key || (key === 'trends' && isInsight(page)) ? 'page' : undefined}
          onClick={() => go(key)}><Icon size={22}/>{label}</button>)}
      <button className="log-btn" aria-label="Log activity" onClick={shared.openPicker}><Plus size={26}/></button>
    </nav>
    {picker && <Picker onAdd={onAdd} close={() => setPicker(false)}/>}
    {notifications && <Sheet title="Notifications" onClose={() => {setNotifications(false); void session.refresh()}}>
      <Notifications newborn={state.newborn.enabled} request={session.request}/>
    </Sheet>}
    {edit && <EntryForm edit={edit} state={state} now={now} save={save} close={() => setEdit(undefined)} photoUrl={session.photoUrl}/>}
    {toast && <div role="status" className="toast"><Check size={17}/>{toast}</div>}
  </div>
}
