import type { Units } from './types.ts'

export const mlPerOz = 29.5735295625
export const gramsPerOz = 28.349523125
export const round = (n: number, places = 1) => Number(n.toFixed(places))

export function weight(g: number, units: Units) {
  if (units === 'metric') return round(g / 1000, 3) + ' kg'
  const oz = round(g / gramsPerOz)
  return Math.floor(oz / 16) + ' lb ' + round(oz % 16) + ' oz'
}

export function volume(ml: number, units: Units) {
  return units === 'metric' ? round(ml) + ' ml' : round(ml / mlPerOz, 2) + ' fl oz'
}

export function length(cm: number, units: Units) {
  return units === 'metric' ? round(cm, 2) + ' cm' : round(cm / 2.54, 2) + ' in'
}

export function temperature(c: number, units: Units) {
  return units === 'metric' ? round(c) + ' °C' : round(c * 1.8 + 32) + ' °F'
}

export function duration(ms: number) {
  if (ms < 60_000) return ms > 0 ? '<1m' : '0m'
  const minutes = Math.floor(ms / 60_000)
  return [minutes >= 60 && Math.floor(minutes / 60) + 'h', minutes % 60 && minutes % 60 + 'm'].filter(Boolean).join(' ')
}

export function elapsed(ms: number) {
  const seconds = Math.max(0, Math.floor(ms / 1000))
  return [Math.floor(seconds / 3600), Math.floor(seconds / 60) % 60, seconds % 60]
    .map(n => String(n).padStart(2, '0')).join(':')
}

const clock = new Intl.DateTimeFormat(undefined, { hour: 'numeric', minute: '2-digit' })
export const time = (ms: number) => clock.format(ms)
export const shortDate = (ms: number) => new Date(ms).toLocaleDateString(undefined, { month: 'short', day: 'numeric' })

export function localDateTime(ms: number) {
  return new Date(ms - new Date(ms).getTimezoneOffset() * 60_000).toISOString().slice(0, 16)
}

export const dateKey = (ms: number) => localDateTime(ms).slice(0, 10)

export function age(birth: string, now: number) {
  const days = Math.floor((Date.parse(dateKey(now)) - Date.parse(birth)) / 86_400_000)
  const plural = (n: number, unit: string) => n + ' ' + unit + (n === 1 ? '' : 's')
  if (days < 1) return 'Born today'
  if (days < 14) return plural(days, 'day') + ' old'
  if (days < 84) return plural(Math.floor(days / 7), 'week') + ' old'
  const d = new Date(now)
  const b = new Date(birth + 'T12:00')
  const months = (d.getFullYear() - b.getFullYear()) * 12 + d.getMonth() - b.getMonth() - Number(d.getDate() < b.getDate())
  return plural(months, 'month') + ' old'
}
