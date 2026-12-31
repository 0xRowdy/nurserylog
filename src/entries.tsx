import { Baby, BedDouble, BookHeart, Droplets, Footprints, HeartPulse, Milk, MoonStar, Pill, Ruler, StickyNote, Syringe, Thermometer } from 'lucide-react'
import type { Kind } from '../shared/types.ts'

export { capitalize, labels, summary } from '../shared/summary.ts'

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
