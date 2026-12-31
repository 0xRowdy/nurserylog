import type { Entry, Kind, Units } from './types.ts'
import { duration, length, temperature, volume, weight } from './format.ts'

// Shared with the native apps through apps/contract fixtures.
export const labels: Record<Kind, string> = {
  feed: 'Feed', diaper: 'Diaper', sleep: 'Sleep', pump: 'Pump', growth: 'Growth',
  milestone: 'Milestone', visit: 'Doctor visit', vaccine: 'Vaccine',
  medicine: 'Medicine', temperature: 'Temperature', note: 'Note', tummy: 'Tummy time',
}

export const capitalize = (s: string) => s.charAt(0).toUpperCase() + s.slice(1)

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

export function since(t: number, now: number) {
  const minutes = Math.floor((now - t) / 60_000)
  if (minutes < 1) return 'Just now'
  if (minutes >= 1440) return Math.floor(minutes / 1440) + 'd ago'
  return duration(now - t) + ' ago'
}
