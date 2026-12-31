import type { Units } from './types.ts'

export const mlPerOz = 29.5735295625
export const gramsPerOz = 28.349523125
const cmPerIn = 2.54

export const round = (n: number, places = 1) => Number(n.toFixed(places))
export const plural = (n: number, unit: string) => `${n} ${unit}${n === 1 ? '' : 's'}`

export const volumeUnit = (units: Units) => units === 'us' ? 'fl oz' : 'ml'
export const weightUnit = (units: Units) => units === 'us' ? 'lb' : 'kg'
export const lengthUnit = (units: Units) => units === 'us' ? 'in' : 'cm'
export const temperatureUnit = (units: Units) => units === 'us' ? '°F' : '°C'

export function volumeToDisplay(ml: number, units: Units, places: number | null = 2) {
  const value = ml / (units === 'us' ? mlPerOz : 1)
  return places == null ? value : round(value, places)
}

export function volumeFromDisplay(value: number, units: Units, previousMl?: number) {
  if (previousMl != null && value === volumeToDisplay(previousMl, units)) return previousMl
  return round(value * (units === 'us' ? mlPerOz : 1), 3)
}

export function weightToChart(g: number, units: Units) {
  return g / (units === 'us' ? gramsPerOz * 16 : 1000)
}

export function weightToForm(g: number, units: Units): { lb?: number, oz?: number, kg?: number } {
  if (units === 'metric') return { kg: g / 1000 }
  const imperialOz = round(g / gramsPerOz, 2)
  return { lb: Math.floor(imperialOz / 16), oz: round(imperialOz % 16, 2) }
}

export function weightFromForm(
  input: { lb?: number, oz?: number, kg?: number },
  units: Units,
  previousG?: number,
): number | undefined {
  if (units === 'us') {
    if (input.lb == null && input.oz == null) return undefined
    const lb = input.lb || 0
    const oz = input.oz || 0
    if (previousG != null) {
      // Added up, pounds and ounces can miss the stored weight by a rounding error.
      const shown = weightToForm(previousG, units)
      if (lb === shown.lb && oz === shown.oz) return previousG
    }
    return round((lb * 16 + oz) * gramsPerOz, 2)
  }
  if (input.kg == null) return undefined
  if (previousG != null && input.kg === previousG / 1000) return previousG
  return round(input.kg * 1000, 2)
}

export function lengthToDisplay(cm: number, units: Units, places: number | null = 2) {
  const value = cm / (units === 'us' ? cmPerIn : 1)
  return places == null ? value : round(value, places)
}

export function lengthFromDisplay(value: number, units: Units, previousCm?: number) {
  if (previousCm != null && value === lengthToDisplay(previousCm, units)) return previousCm
  return round(value * (units === 'us' ? cmPerIn : 1), 3)
}

export function temperatureToDisplay(c: number, units: Units) {
  return round(units === 'us' ? c * 1.8 + 32 : c, 2)
}

export function temperatureFromDisplay(value: number, units: Units, previousC?: number) {
  if (previousC != null && value === temperatureToDisplay(previousC, units)) return previousC
  return round(units === 'us' ? (value - 32) / 1.8 : value, 3)
}

export function weight(g: number, units: Units) {
  if (units === 'metric') return round(g / 1000, 3) + ' kg'
  const oz = round(g / gramsPerOz)
  return Math.floor(oz / 16) + ' lb ' + round(oz % 16) + ' oz'
}

export function volume(ml: number, units: Units) {
  return units === 'metric' ? round(ml) + ' ml' : round(ml / mlPerOz, 2) + ' fl oz'
}

export function length(cm: number, units: Units) {
  return units === 'metric' ? round(cm, 2) + ' cm' : round(cm / cmPerIn, 2) + ' in'
}

export function temperature(c: number, units: Units) {
  return units === 'metric' ? round(c) + ' °C' : round(c * 1.8 + 32) + ' °F'
}

export function duration(ms: number) {
  if (ms < 60_000) return ms > 0 ? '<1m' : '0m'
  const minutes = Math.floor(ms / 60_000)
  return [minutes >= 60 && Math.floor(minutes / 60) + 'h', minutes % 60 && minutes % 60 + 'm'].filter(Boolean).join(' ')
}

export function spokenDuration(minutes: number) {
  return minutes >= 60 ? `${Math.floor(minutes / 60)} h ${minutes % 60} min` : `${minutes} min`
}

export function reminderInterval(minutes: number) {
  if (!minutes) return 'Off'
  const hours = Math.floor(minutes / 60)
  return [hours ? hours + ' hr' : '', minutes % 60 ? `${minutes % 60} min` : ''].filter(Boolean).join(' ')
}

export function elapsed(ms: number) {
  const seconds = Math.max(0, Math.floor(ms / 1000))
  return [Math.floor(seconds / 3600), Math.floor(seconds / 60) % 60, seconds % 60]
    .map(n => String(n).padStart(2, '0')).join(':')
}

const clock = new Intl.DateTimeFormat(undefined, { hour: 'numeric', minute: '2-digit' })
const shortDateFormatter = new Intl.DateTimeFormat(undefined, { month: 'short', day: 'numeric' })
const fullDateFormatter = new Intl.DateTimeFormat(undefined, { month: 'short', day: 'numeric', year: 'numeric' })

export const time = (ms: number) => clock.format(ms)
export const shortDate = (ms: number) => shortDateFormatter.format(ms)
export const fullDate = (ms: number) => fullDateFormatter.format(ms)

export function localDateTime(ms: number) {
  return new Date(ms - new Date(ms).getTimezoneOffset() * 60_000).toISOString().slice(0, 16)
}

export const dateKey = (ms: number) => localDateTime(ms).slice(0, 10)

export function age(birth: string, now: number) {
  const days = Math.floor((Date.parse(dateKey(now)) - Date.parse(birth)) / 86_400_000)
  if (days < 1) return 'Born today'
  if (days < 14) return plural(days, 'day') + ' old'
  if (days < 84) return plural(Math.floor(days / 7), 'week') + ' old'
  const d = new Date(now)
  const b = new Date(birth + 'T12:00')
  const months = (d.getFullYear() - b.getFullYear()) * 12 + d.getMonth() - b.getMonth() - Number(d.getDate() < b.getDate())
  return plural(months, 'month') + ' old'
}
