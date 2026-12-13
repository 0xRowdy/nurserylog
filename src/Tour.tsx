import { useLayoutEffect, useRef, useState } from 'react'
import { ArrowRight, Check, Compass, X } from 'lucide-react'

const steps = [
  {page:'today', title:'See the latest care', text:'The last feed, diaper and sleep appear here. Tap an empty spot to log care or a time to review an entry.'},
  {page:'today', title:'Log care together', text:'Try a quick log below. Either caregiver can finish a timer. To practice, close the form without saving.'},
  {page:'journal', title:'Find a past entry', text:'Search a note or filter by date, activity or photo. Tap an entry to edit it. Changes sync to everyone’s journal.'},
  {page:'trends', title:'Look back over the week', text:'Choose a care metric and a date range to compare days. Growth tracks measurements, and Report prepares a summary for a visit.'},
  {page:'family', title:'Connect your family', text:''}
] as const

const key = (member: string) => 'obb:tour:v1:' + member
export function rememberTour(member: string) {
  localStorage.setItem(key(member), 'seen')
}

export function TourInvite({member, start}: {member:string, start:() => void}) {
  const [visible, setVisible] = useState(() => !localStorage.getItem(key(member)))
  if (!visible) return null
  return <div className="tour-invite">
    <button className="text-button" onClick={start}><Compass size={18}/>Take a tour</button>
    <button className="icon-btn" aria-label="Dismiss tour invitation" onClick={() => {rememberTour(member); setVisible(false)}}><X size={17}/></button>
  </div>
}

export function Tour({index, owner, demo, move, stop}: {
  index:number, owner:boolean, demo:boolean,
  move:(page:typeof steps[number]['page'], index?:number) => void, stop:() => void
}) {
  const current = steps[index]
  const heading = useRef<HTMLHeadingElement>(null)
  const last = index === steps.length - 1
  const family = demo ? 'In your own family log, you can link another device, choose notifications and share care with a second caregiver.' :
    (owner ? 'Invite a caregiver with a one-use QR code. ' : 'Use Link my device to sign in on another phone. ') +
    'In Tools, choose notifications for this device or replay this tour.'
  useLayoutEffect(() => {
    const title = heading.current!
    title.focus({preventScroll:true})
    if (index === 1 || last || window.innerHeight < 640) title.parentElement!.scrollIntoView({block:'start'})
    else window.scrollTo(0,0)
    function escape(event: KeyboardEvent) {
      if (event.key === 'Escape' && !document.querySelector('dialog[open]') && !event.defaultPrevented) stop()
    }
    document.addEventListener('keydown',escape)
    return () => document.removeEventListener('keydown',escape)
  }, [index])
  return <aside className="tour" aria-label="App tour">
    <h2 ref={heading} tabIndex={-1} aria-describedby="tour-text tour-progress">{current.title}</h2>
    <p id="tour-text">{current.text || family}</p>
    <div className="tour-controls">
      <span id="tour-progress">{index + 1} of {steps.length}</span>
      {!last && <button className="text-button" onClick={stop}>Skip tour</button>}
      {index > 0 && <button className="text-button" onClick={() => move(steps[index-1].page,index-1)}>Back</button>}
      {last ? <button className="button" onClick={() => move('today')}><Check size={18}/>Finish</button> :
        <button className="button" onClick={() => move(steps[index+1].page,index+1)}>Next<ArrowRight size={17}/></button>}
    </div>
  </aside>
}
