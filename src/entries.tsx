import { Baby, BedDouble, BookHeart, Droplets, Footprints, HeartPulse, Milk, MoonStar, Pill, Ruler, StickyNote, Syringe, Thermometer } from 'lucide-react'
import type { Entry, Kind, Units } from '../shared/types.ts'
import { duration, length, temperature, volume, weight } from '../shared/format.ts'

export const labels: Record<Kind, string> = {
  feed: 'Feed', diaper: 'Diaper', sleep: 'Sleep', pump: 'Pump', growth: 'Growth',
  milestone: 'Milestone', visit: 'Doctor visit', vaccine: 'Vaccine',
  medicine: 'Medicine', temperature: 'Temperature', note: 'Note', tummy: 'Tummy time',
}

export const capitalize = (s: string) => s.charAt(0).toUpperCase() + s.slice(1)

export function CareIcon({ kind, size = 22 }: {kind: Kind, size?: number}) {
  const Icon = { feed: Milk, diaper: Baby, sleep: MoonStar, pump: Droplets, growth: Ruler, milestone: BookHeart,
    note: StickyNote, tummy: Footprints, visit: HeartPulse, vaccine: Syringe, medicine: Pill, temperature: Thermometer }[kind] ?? BedDouble
  if (kind !== 'diaper' && kind !== 'feed') return <Icon size={size} aria-hidden />
  return <svg aria-hidden width={size} height={size} viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round">
    {kind === 'diaper' ? <>
      <path d="M2.5 5.5a1 1 0 0 1 1-1h17a1 1 0 0 1 1 1V10A9.5 9.5 0 0 1 12 19.5 9.5 9.5 0 0 1 2.5 10Z"/>
      <path d="M3 11.5q6 0 7 7.5m11-7.5q-6 0-7 7.5M3 8h4m10 0h4"/>
    </> : <g transform="rotate(33 12 12)">
      <path d="M7 10h10v9a3 3 0 0 1-3 3h-4a3 3 0 0 1-3-3Zm0-3h10v3H7zm2-1q0-2 1.5-2V2a1.5 1.5 0 0 1 3 0v2Q15 4 15 6m-8 8h4m-4 4h3"/>
    </g>}
  </svg>
}

export function summary(e: Entry, units: Units): [string, string] {
  const span = 'end' in e && e.end ? duration(e.end - e.start) : ''
  const sideLabel = (side?: 'left' | 'right' | 'both') => side === 'both' ? 'Both sides' : side ? capitalize(side) : ''
  const join = (...items: (string | undefined | false)[]) => items.filter(Boolean).join(' · ')
  switch (e.kind) {
    case 'feed':
      if (e.method === 'nursing') return ['Nursing', join(sideLabel(e.side), span)]
      if (e.method === 'solids') return ['Solids', join(e.food, span)]
      return ['Bottle', join(e.amountMl != null ? volume(e.amountMl, units) : '', e.milk === 'breast' ? 'Breast milk' : e.milk && capitalize(e.milk), span)]
    case 'diaper': return ['Diaper', join(e.diaper === 'both' ? 'Wet & dirty' : capitalize(e.diaper || ''), e.color)]
    case 'sleep': return ['Sleep', span]
    case 'pump': return ['Pumping', join(e.amountMl != null ? volume(e.amountMl, units) : '', span, sideLabel(e.side))]
    case 'growth': return ['Growth', join(e.weightG ? weight(e.weightG, units) : '', e.lengthCm ? length(e.lengthCm, units) : '', e.headCm ? 'Head ' + length(e.headCm, units) : '')]
    case 'temperature': return ['Temperature', temperature(e.tempC!, units)]
    case 'tummy': return ['Tummy time', span]
    case 'medicine':
    case 'vaccine': return [labels[e.kind], join(e.title, e.dose)]
    default: return [labels[e.kind], e.title ?? '']
  }
}
