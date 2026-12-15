import { useCallback, useEffect, useEffectEvent, useRef, useState } from 'react'
import { BarChart3, BookOpen, Check, CloudOff, FileText, House, Moon, Plus, RefreshCw, Ruler, Sun, UsersRound } from 'lucide-react'
import { kinds, type Baby, type Entry, type EntryInput, type Kind, type State } from '../shared/types.ts'
import { entryFingerprint } from '../shared/import.ts'
import { readPairing, type Pairing } from '../shared/pairing.ts'
import { api, message, RequestError, watchSession } from './api.ts'
import { demoState } from './demo.ts'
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

const log = new URLSearchParams(location.hash.slice(1)).get('log')
const initialKind = kinds.find(k => k === log)
const initialDemo = location.hash === '#demo'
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

const utf8 = new TextEncoder()
function batchEntries(entries: EntryInput[], maxCount = 2000, maxBytes = 6_000_000): EntryInput[][] {
  const batches: EntryInput[][] = []
  let current: EntryInput[] = []
  let bytes = 16
  for (const entry of entries) {
    const size = utf8.encode(JSON.stringify(entry)).byteLength + 1
    if (current.length && (current.length >= maxCount || bytes + size > maxBytes)) {
      batches.push(current)
      current = []
      bytes = 16
    }
    current.push(entry)
    bytes += size
  }
  if (current.length) batches.push(current)
  return batches
}

type Phase = 'boot' | 'welcome' | 'live' | 'demo'
export default function App() {
  const [state, setState] = useState<State>()
  const [phase, setPhase] = useState<Phase>('boot')
  const [setup, setSetup] = useState(false)
  const [error, setError] = useState('')
  const [connected, setConnected] = useState(false)
  const [now, setNow] = useState(Date.now)
  const [tour, setTour] = useState<number>()
  const [page, setPage] = useState<Page>('today')
  const [edit, setEdit] = useState<Edit>()
  const [picker, setPicker] = useState(false)
  const [notifications, setNotifications] = useState(false)
  const [toast, setToast] = useState('')
  const [pairing, setPairing] = useState<Pairing>()
  const revision = useRef(-1)
  const generation = useRef(0)
  const photos = useRef(new Map<string,string>())
  const theme = useTheme()
  const demo = phase === 'demo'

  function go(p: Page, step?: number) {
    setTour(step)
    setPage(p)
    if (step === undefined) window.scrollTo(0, 0)
  }

  function clear() {
    generation.current++
    revision.current = -1
    photos.current.clear()
    setState(undefined); setPairing(undefined); setEdit(undefined); setPicker(false); setToast(''); setConnected(false)
    setPage('today'); setTour(undefined); setNotifications(false); setPhase('boot')
  }

  function setSnapshot(next: State) {
    if (next.revision < revision.current) return
    revision.current = next.revision
    setState(next); setError(''); setConnected(true)
  }

  const refresh = useCallback(async () => {
    const at = generation.current
    try {
      const next = await api<State>('state')
      if (generation.current === at) setSnapshot(next)
    } catch (e) {
      if (generation.current !== at) return
      setConnected(false)
      setError(message(e))
    }
  }, [])

  function startDemo() {
    clear()
    setNow(Date.now()); setState(demoState(Date.now())); setError(''); setPhase('demo')
  }

  async function boot() {
    const at = ++generation.current
    setError('')
    try {
      const status = await api<{setup: boolean}>('status')
      if (generation.current !== at) return
      setSetup(status.setup)
      if (status.setup) {setPhase('welcome');return}
      try {
        const next = await api<State>('state')
        if (generation.current !== at) return
        setPairing(undefined); setSnapshot(next); setPhase('live')
        if (initialKind) setEdit({kind:initialKind})
      } catch (e) {
        if (e instanceof RequestError && e.status === 401) setPhase('welcome')
        else throw e
      }
    } catch (e) { if (generation.current === at) setError(message(e)) }
  }

  // A phone may open a scanned link in a tab already showing the welcome screen.
  const openLink = useEffectEvent(() => {
    const next = takePairing()
    if (!next || phase === 'live' || phase === 'demo') return
    setPairing(next)
    setPhase('boot')
    void boot()
  })
  useEffect(() => {
    setPairing(takePairing())
    if (initialDemo) startDemo()
    else void boot()
    window.addEventListener('hashchange', openLink)
    return () => window.removeEventListener('hashchange', openLink)
  }, [])
  useEffect(() => {
    if (!state) return
    const clock = setInterval(() => setNow(Date.now()), state.newborn.enabled || state.entries.some(e => e.running) ? 1000 : 15_000)
    return () => clearInterval(clock)
  }, [state])

  useEffect(() => {
    if (phase !== 'live') return
    const stopWatching = watchSession(() => {
      clear(); setSetup(false); setPhase('welcome')
    })
    const stream = new EventSource('/api/obb/stream')
    stream.onmessage = e => {
      if (Number(e.data) !== revision.current) void refresh()
      else {setConnected(true); setError('')}
    }
    stream.onerror = () => { setConnected(false); void refresh() }
    const resume = () => {
      if (!document.hidden) { setNow(Date.now()); void refresh() }
    }
    const offline = () => setConnected(false)
    window.addEventListener('offline', offline)
    window.addEventListener('online', resume)
    window.addEventListener('pageshow', resume)
    document.addEventListener('visibilitychange', resume)
    const fallback = setInterval(() => {
      if (stream.readyState !== EventSource.OPEN || !navigator.onLine) resume()
    }, 20_000)
    return () => {
      stopWatching(); stream.close(); clearInterval(fallback)
      window.removeEventListener('offline', offline); window.removeEventListener('online', resume)
      window.removeEventListener('pageshow', resume); document.removeEventListener('visibilitychange', resume)
    }
  }, [phase, refresh])

  useEffect(() => {
    if (!toast) return
    const timer = setTimeout(() => setToast(''), toast.length > 50 ? 6000 : 2700)
    return () => clearTimeout(timer)
  }, [toast])

  if (phase === 'boot') return <main className="loading"><img src="/icon.svg" width={72} alt=""/>
    <h1>OpenBabyBuddy</h1>{error ? <><p role="alert">{error}</p><button className="button" onClick={boot}>Retry connection</button></> : <p role="status">Connecting…</p>}</main>
  if (phase === 'welcome' || !state) return <><Welcome setup={setup} initialPairing={pairing} onDemo={startDemo} onConnected={async () => {
    setPairing(undefined); const next = await api<State>('state'); setSnapshot(next); setPhase('live')
  }}/>{toast && <div role="status" className="toast"><Check size={17}/>{toast}</div>}</>

  function startTour() {
    if (!demo) rememberTour(state!.me.id)
    go('today', 0)
  }
  const guide = tour !== undefined && <Tour index={tour} owner={state.me.owner} demo={demo} move={go} stop={() => setTour(undefined)}/>
  const invite = !demo && tour === undefined && <TourInvite member={state.me.id} start={startTour}/>
  const onEdit = (entry: Entry) => setEdit({kind:entry.kind, entry})
  function onAdd(kind: Kind) {
    setPicker(false)
    setEdit({kind, entry: state!.entries.find(e => e.kind === kind && e.running)})
  }
  const save: Save = async (input, previous, remove) => {
    if (demo) {
      const {photo, newbornEnabled, ...data} = input
      if (photo) photos.current.set(input.id, photo)
      if (photo === null || remove) photos.current.delete(input.id)
      const entries = state.entries.filter(e => e.id !== input.id)
      if (!remove) entries.push({...data, author: previous?.author ?? state.me.id, updatedBy: state.me.id,
        version: (previous?.version ?? 0) + 1, hasPhoto: photos.current.has(input.id)})
      entries.sort((a,b) => b.start-a.start)
      const newborn = { ...state.newborn, ...entries.find(e => e.kind === 'feed')?.nextFeed,
        enabled: newbornEnabled ?? state.newborn.enabled }
      setState({...state, entries, newborn})
    } else {
      if (remove) await api('entries/' + input.id, 'DELETE', {version: previous?.version})
      else if (previous) await api('entries/' + input.id, 'PUT', {...input, version: previous.version})
      else await api('entries', 'POST', input)
      await refresh()
    }
    setEdit(undefined); setNow(Date.now())
    setToast(remove ? 'Entry deleted' : input.running ? 'Timer running' : previous ? 'Entry updated' : 'Entry saved')
  }
  const onProfile = async (baby: Baby) => {
    if (demo) setState({...state,baby})
    else {await api('baby', 'PUT', baby); await refresh()}
    setToast('Profile saved')
  }
  const onNewborn = async (enabled: boolean) => {
    if (demo) setState({...state,newborn:{...state.newborn,enabled}})
    else {await api('newborn', 'PUT', {enabled}); await refresh()}
    setToast(enabled ? 'Newborn mode is on' : 'Newborn mode is off')
  }
  const onImport = async (incoming: EntryInput[]) => {
    let imported = 0
    let skipped = 0
    if (demo) {
      const seen = new Set(state.entries.map(entryFingerprint))
      const added: Entry[] = []
      for (const item of incoming) {
        const fp = entryFingerprint(item)
        if (seen.has(fp)) { skipped++; continue }
        seen.add(fp)
        added.push({ ...item, author: state.me.id, updatedBy: state.me.id, version: 1, hasPhoto: false })
        imported++
      }
      const entries = [...state.entries, ...added].sort((a, b) => b.start - a.start)
      setState({ ...state, entries })
    } else {
      const batches = batchEntries(incoming)
      try {
        for (const batch of batches) {
          const res = await api<{ imported: number, skipped: number }>('entries/import', 'POST', { entries: batch })
          imported += res.imported
          skipped += res.skipped
        }
      } catch (e) {
        if (e instanceof RequestError && e.status === 401) {
          if (imported > 0) {
            setToast(`Session expired after saving ${imported} of ${incoming.length} entries. Sign in again to import the rest.`)
          }
          throw e
        }
        if (imported > 0) {
          await refresh()
          throw new Error(`Saved ${imported} of ${incoming.length} entries before an error occurred (${message(e)}). Retry to import the rest — saved entries will be skipped automatically.`)
        }
        throw e
      }
      await refresh()
    }
    setNow(Date.now())
    setToast(imported
      ? `Imported ${imported} ${imported === 1 ? 'entry' : 'entries'}${skipped ? ` · ${skipped} duplicate${skipped === 1 ? '' : 's'} skipped` : ''}`
      : 'All entries were already in your journal')
    return { imported, skipped }
  }
  const onLogout = async () => {
    if (!demo) await api('logout', 'POST')
    clear(); await boot()
  }
  const photoUrl = (e: Entry) => demo ? photos.current.get(e.id) || '' : '/api/obb/entries/' + e.id + '/photo?v=' + e.version
  const shared = {state, now, onEdit, onAdd, photoUrl, openPicker: () => setPicker(true)}
  const openNotifications = () => setNotifications(true)
  const needsAlerts = !demo && (!state.pushEnabled || !('Notification' in window) || Notification.permission !== 'granted')
  const status = demo ? 'Demo' : connected ? 'Synced' : 'Reconnecting'
  const brand = <div className="wordmark"><img src="/icon.svg" alt=""/>OpenBabyBuddy</div>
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
      {demo && <aside className="demo-notice"><span>Demo family · Changes are temporary</span><button onClick={onLogout}>Exit demo</button></aside>}
      {!demo && (!connected || error) && <div className="sync-error" role="alert">
        <CloudOff size={20}/> <span>Updates paused. Your log may be out of date.</span>
        <button className="text-button" onClick={refresh}><RefreshCw size={15}/>Retry</button>
      </div>}
      {isInsight(page) && <nav aria-label="Insights" className="insight-nav">
        {nav.filter(([key]) => isInsight(key)).map(([key,label]) =>
          <button key={key} aria-current={page === key ? 'page' : undefined} onClick={() => go(key)}>{label}</button>)}
      </nav>}
      {page === 'today' ? <Today {...shared} setupAlerts={needsAlerts ? openNotifications : undefined} invite={invite} handoffGuide={tour === 0 && guide} quickGuide={tour === 1 && guide} journal={() => go('journal')} trends={() => go('trends')}/> :
        page === 'journal' ? <Journal {...shared} guide={guide}/> :
        page === 'family' ? <Family guide={guide} startTour={startTour} state={state} now={now} demo={demo} report={() => go('report')}
          onProfile={onProfile} onNewborn={onNewborn} onImport={onImport} onNotifications={openNotifications} onLogout={onLogout} onRefresh={refresh}/> :
        <>{guide}<Insights {...shared} view={page}/></>}
    </main>
    <nav aria-label="Mobile navigation" className="mobile-nav">
      {nav.filter(([key]) => key !== 'growth' && key !== 'report').map(([key,label,Icon]) =>
        <button key={key} aria-current={page === key || (key === 'trends' && isInsight(page)) ? 'page' : undefined}
          onClick={() => go(key)}><Icon size={22}/>{label}</button>)}
      <button className="log-btn" aria-label="Log activity" onClick={shared.openPicker}><Plus size={26}/></button>
    </nav>
    {picker && <Picker onAdd={onAdd} close={() => setPicker(false)}/>}
    {notifications && <Sheet title="Notifications" onClose={() => {setNotifications(false); void refresh()}}>
      <Notifications newborn={state.newborn.enabled}/>
    </Sheet>}
    {edit && <EntryForm edit={edit} state={state} now={now} save={save} close={() => setEdit(undefined)} photoUrl={photoUrl}/>}
    {toast && <div role="status" className="toast"><Check size={17}/>{toast}</div>}
  </div>
}
