import { gramsPerOz, mlPerOz, round } from './format.ts'
import type { Entry, EntryInput, Kind, Units } from './types.ts'

export type ImportSource =
  | 'auto'
  | 'huckleberry'
  | 'baby-connect'
  | 'sprout'
  | 'cubtale'
  | 'nara'
  | 'hatch'
  | 'baby-tracker'
  | 'baby-buddy'
  | 'generic'

export type SourceGuide = {
  id: ImportSource
  name: string
  formats: string
  exportSteps: string
  note?: string
}

export const importSources: readonly SourceGuide[] = [
  {
    id: 'auto',
    name: 'Auto-detect',
    formats: '.csv, .zip, or .json',
    exportSteps: 'Choose one or more exported CSV files, a ZIP archive of CSVs, or a Baby Buddy JSON export. NurseryLog will detect the app format automatically.',
  },
  {
    id: 'huckleberry',
    name: 'Huckleberry',
    formats: '.csv',
    exportSteps: 'Open the child profile in Huckleberry and choose “Export tracking data as CSV”. Huckleberry emails a download link that stays active for 24 hours.',
    note: 'Huckleberry exports local times without a time zone, so they are imported in your device’s current time zone.',
  },
  {
    id: 'baby-connect',
    name: 'Baby Connect',
    formats: '.csv',
    exportSteps: 'In the Baby Connect app or web dashboard, open Reports or Settings and email yourself a CSV export of your tracking history.',
  },
  {
    id: 'sprout',
    name: 'Sprout Baby',
    formats: '.csv or .zip',
    exportSteps: 'In Sprout Baby, open Tools or Medical → Create Doctor Report → Full Data Report (or Settings → Export Data) and email yourself the CSV file(s).',
    note: 'If Sprout emails separate files per category, you can select all of them at once.',
  },
  {
    id: 'cubtale',
    name: 'Cubtale',
    formats: '.csv',
    exportSteps: 'In Cubtale, open Reports → All Log Data and export your logs as a CSV file.',
    note: 'Cubtale currently requires a Cubtale Premium plan for raw CSV export (free accounts only export a summary PDF). If column names differ in your export, adjust them under Column mapping.',
  },
  {
    id: 'nara',
    name: 'Nara Baby',
    formats: '.csv',
    exportSteps: 'In Nara Baby, tap the child avatar on the Activity screen (or Account → Family → Child) and choose Export Data as CSV.',
  },
  {
    id: 'hatch',
    name: 'Hatch Baby',
    formats: '.csv',
    exportSteps: 'In the Hatch Baby / Hatch Grow app, open More → Share Hatch Baby → Export Your Baby’s Data and email yourself the CSV file.',
    note: 'Supports Hatch Grow exports with weight, length, feeding, pumping, diaper, sleep, and note records (including sectioned exports).',
  },
  {
    id: 'baby-tracker',
    name: 'Baby Tracker (Nighp)',
    formats: '.zip or multiple .csv',
    exportSteps: 'In Baby Tracker by Nighp Software, go to Settings → Export to CSV. Upload the exported ZIP file directly or select the individual category CSV files.',
  },
  {
    id: 'baby-buddy',
    name: 'Baby Buddy',
    formats: '.csv or .json',
    exportSteps: 'In Baby Buddy, export tables as CSV from Database Admin (Feedings, Sleep, Diaper Changes, Pumping, Growth, etc.) or export JSON from its REST API.',
  },
  {
    id: 'generic',
    name: 'Other CSV (Glow Baby, Baby Daybook, Talli…)',
    formats: '.csv or .zip',
    exportSteps: 'Export a CSV from Glow Baby, Baby Daybook, Talli, or any spreadsheet. NurseryLog maps standard columns automatically and lets you adjust column mapping before importing.',
  },
]

export type ImportFile = { name: string, text: string }

export type ColumnMap = {
  type?: string
  date?: string
  start?: string
  end?: string
  duration?: string
  subtype?: string
  amount?: string
  unit?: string
  side?: string
  detail?: string
  note?: string
  defaultKind?: Kind
}

export type ImportIssue = {
  file: string
  row: number
  reason: string
}

export type ImportPreview = {
  entries: EntryInput[]
  duplicates: number
  issues: ImportIssue[]
  detectedSources: Exclude<ImportSource, 'auto'>[]
  counts: Partial<Record<Kind, number>>
  dateRange?: { start: number, end: number }
  totalRows: number
  csvHeaders: string[]
  csvFileCount: number
  needsMapping: boolean
  children: string[]
  needsChildSelection: boolean
}

export type ParseOptions = {
  source?: ImportSource
  units: Units
  existing?: readonly Pick<Entry, 'kind' | 'start' | 'end' | 'method' | 'side' | 'milk' | 'amountMl' | 'food' | 'diaper' | 'color' | 'weightG' | 'lengthCm' | 'headCm' | 'tempC' | 'title' | 'dose' | 'note'>[]
  mapping?: ColumnMap
  child?: string
  now?: number
  makeId?: () => string
}

const minTimestamp = Date.UTC(1900, 0) + 1
const maxFutureStandard = (now: number) => now + 300_000
const maxFutureScheduled = Date.UTC(2100, 0)
const maxCsvColumns = 256
const maxCsvRows = 100_000
const maxRolloverMs = 16 * 3_600_000

export function entryFingerprint(e: Pick<EntryInput, 'kind' | 'start' | 'end' | 'method' | 'side' | 'milk' | 'amountMl' | 'food' | 'diaper' | 'color' | 'weightG' | 'lengthCm' | 'headCm' | 'tempC' | 'title' | 'dose' | 'note'>): string {
  const norm = (s?: string) => (s ?? '').trim().toLowerCase().replace(/\s+/g, ' ') || null
  const keepNote = e.kind === 'note' || e.kind === 'milestone' || e.kind === 'visit'
  return JSON.stringify([
    e.kind,
    e.start,
    e.end ?? null,
    e.method ?? null,
    e.side ?? null,
    e.milk ?? null,
    e.amountMl != null ? round(e.amountMl, 1) : null,
    norm(e.food),
    e.diaper ?? null,
    norm(e.color),
    e.weightG != null ? round(e.weightG, 1) : null,
    e.lengthCm != null ? round(e.lengthCm, 2) : null,
    e.headCm != null ? round(e.headCm, 2) : null,
    e.tempC != null ? round(e.tempC, 1) : null,
    norm(e.title),
    norm(e.dose),
    keepNote ? norm(e.note) : null,
  ])
}

function cleanText(value: unknown, limit: number): string | undefined {
  if (value === undefined || value === null) return undefined
  const text = String(value).replace(/\0/g, '').trim()
  if (!text) return undefined
  return text.length > limit ? text.slice(0, limit).trim() : text
}

function joinNotes(...parts: (string | undefined | false)[]): string | undefined {
  const seen = new Set<string>()
  const out: string[] = []
  for (const part of parts) {
    if (!part) continue
    const trimmed = part.replace(/\0/g, '').trim()
    if (!trimmed) continue
    const key = trimmed.toLowerCase()
    if (seen.has(key)) continue
    seen.add(key)
    out.push(trimmed)
  }
  return out.length ? cleanText(out.join(' · '), 4000) : undefined
}

function parseLocaleNumber(raw: string): number | undefined {
  const s = raw.trim()
  if (!s) return undefined
  // Thousands-separated number like "3,450" or "1,234.5"
  if (/^\d{1,3}(?:,\d{3})+(?:\.\d+)?$/.test(s)) {
    const n = Number(s.replaceAll(',', ''))
    return Number.isFinite(n) ? n : undefined
  }
  // Standard decimal with dot or European decimal comma (1-2 decimal places)
  if (/^\d+(?:\.\d+)?$/.test(s)) {
    const n = Number(s)
    return Number.isFinite(n) ? n : undefined
  }
  if (/^\d+,\d{1,2}$/.test(s)) {
    const n = Number(s.replace(',', '.'))
    return Number.isFinite(n) ? n : undefined
  }
  return undefined
}

function parseBool(v: unknown): boolean {
  if (typeof v === 'boolean') return v
  if (typeof v === 'number') return v === 1
  if (typeof v === 'string') return /^(1|true|yes|y)$/i.test(v.trim())
  return false
}

function detectDelimiter(sample: string): string {
  const firstLine = sample.replace(/^\uFEFF/, '').split(/\r?\n/).find(l => l.trim()) ?? ''
  let commas = 0, semis = 0, tabs = 0, inQuotes = false
  for (let i = 0; i < firstLine.length; i++) {
    const ch = firstLine[i]
    if (ch === '"') inQuotes = !inQuotes
    else if (!inQuotes) {
      if (ch === ',') commas++
      else if (ch === ';') semis++
      else if (ch === '\t') tabs++
    }
  }
  if (tabs > commas && tabs >= semis) return '\t'
  if (semis > commas && semis > tabs) return ';'
  return ','
}

export function parseCsv(input: string): { headers: string[], rows: Record<string, string>[], truncated?: boolean } {
  const text = input.replace(/^\uFEFF/, '')
  const delimiter = detectDelimiter(text)
  const records: string[][] = []
  let row: string[] = []
  let field = ''
  let inQuotes = false
  let truncated = false

  for (let i = 0; i < text.length; i++) {
    const ch = text[i]!
    if (inQuotes) {
      if (ch === '"') {
        if (text[i + 1] === '"') {
          field += '"'
          i++
        } else {
          inQuotes = false
        }
      } else {
        field += ch
      }
    } else if (ch === '"' && !field.trim().length) {
      field = ''
      inQuotes = true
    } else if (ch === delimiter) {
      if (row.length < maxCsvColumns) row.push(field)
      field = ''
    } else if (ch === '\r' || ch === '\n') {
      if (ch === '\r' && text[i + 1] === '\n') i++
      if (row.length < maxCsvColumns) row.push(field)
      if (row.some(cell => cell.trim() !== '')) {
        records.push(row)
        if (records.length > maxCsvRows + 2) {
          truncated = true
          break
        }
      }
      row = []
      field = ''
    } else {
      field += ch
    }
  }
  if (!truncated) {
    if (row.length < maxCsvColumns) row.push(field)
    if (row.some(cell => cell.trim() !== '')) records.push(row)
  }
  if (!records.length) return { headers: [], rows: [] }

  // Some exports prepend a single-column title banner line before the real header row.
  let headerIdx = 0
  if (records.length > 1 && records[0]!.length === 1 && records[1]!.length > 2) headerIdx = 1
  const rawHeaders = records[headerIdx]!.slice(0, maxCsvColumns).map(h => h.trim())
  const maxRowIdx = Math.min(records.length, headerIdx + 1 + maxCsvRows)
  // Trim empty trailing columns produced by exports with trailing commas (e.g. Hatch Baby).
  let colCount = rawHeaders.length
  while (colCount > 1 && !rawHeaders[colCount - 1]) {
    let anyData = false
    for (let r = headerIdx + 1; r < maxRowIdx; r++) {
      if (records[r]![colCount - 1]?.trim()) { anyData = true; break }
    }
    if (anyData) break
    colCount--
  }
  const counts = new Map<string, number>()
  const headers = rawHeaders.slice(0, colCount).map((h, i) => {
    const base = h || `Column ${i + 1}`
    const key = base.toLowerCase()
    const seen = (counts.get(key) ?? 0) + 1
    counts.set(key, seen)
    return seen > 1 ? `${base} (${seen})` : base
  })
  const rows: Record<string, string>[] = []
  for (let r = headerIdx + 1; r < maxRowIdx; r++) {
    const cells = records[r]!
    const obj: Record<string, string> = {}
    for (let c = 0; c < headers.length; c++) {
      const val = cells[c]?.trim() ?? ''
      if (val) obj[headers[c]!] = val
    }
    rows.push(obj)
  }
  return { headers, rows, truncated }
}

const normHeader = (h: string) => h.toLowerCase().replace(/[^a-z0-9]+/g, ' ').trim()

function findHeader(headers: string[], patterns: (string | RegExp)[]): string | undefined {
  for (const pattern of patterns) {
    const hit = headers.find(h => {
      const n = normHeader(h)
      return typeof pattern === 'string' ? n === pattern : pattern.test(n)
    })
    if (hit) return hit
  }
  return undefined
}

function getField(row: Record<string, string>, headers: string[], patterns: (string | RegExp)[]): string {
  const key = findHeader(headers, patterns)
  return key ? (row[key] ?? '').trim() : ''
}

type DateOrder = 'mdy' | 'dmy'

function detectDateOrder(rows: readonly Record<string, string>[], headers: string[]): DateOrder {
  const dateHeaders = headers.filter(h => /date|start|end|time|day/i.test(h))
  const cols = dateHeaders.length ? dateHeaders : headers
  const sampleLimit = Math.min(rows.length, 500)
  let dmyVotes = 0
  let mdyVotes = 0
  for (let i = 0; i < sampleLimit; i++) {
    const row = rows[i]!
    for (const col of cols) {
      const val = row[col]
      if (!val) continue
      const m = val.match(/^(\d{1,2})[/-](\d{1,2})[/-](\d{2,4})\b/)
      if (!m) continue
      const a = Number(m[1]), b = Number(m[2])
      if (a > 12 && b <= 12) dmyVotes++
      else if (b > 12 && a <= 12) mdyVotes++
    }
  }
  if (dmyVotes > 0 && dmyVotes >= mdyVotes) return 'dmy'
  return 'mdy'
}

function parseTimestamp(raw: string, fallbackDate?: string, dateOrder: DateOrder = 'mdy'): number | undefined {
  let value = raw.trim()
  if (!value) return undefined

  // Pure Unix epoch: accept 10-digit seconds or 13-digit milliseconds in [1970, 2100)
  if (/^\d{10}(?:\.\d+)?$/.test(value)) {
    const sec = Number(value)
    if (Number.isFinite(sec) && sec >= 0 && sec < 4_102_444_800) return Math.round(sec * 1000)
    return undefined
  }
  if (/^\d{13}$/.test(value)) {
    const ms = Number(value)
    if (Number.isFinite(ms) && ms >= 0 && ms < 4_102_444_800_000) return ms
    return undefined
  }

  // Time-only value paired with a separate date string (e.g. "08:30 AM" + "2025-06-21")
  if (fallbackDate && /^\d{1,2}:\d{2}(?::\d{2})?(?:\s*[ap]\.?m\.?)?$/i.test(value)) {
    value = `${fallbackDate.trim()} ${value}`
  }

  // ISO with timezone (Z or ±HH:MM) — parse directly
  if (/^\d{4}-\d{2}-\d{2}[T ]\d{2}:\d{2}(?::\d{2}(?:\.\d+)?)?(?:Z|[+-]\d{2}:?\d{2})$/i.test(value)) {
    const parsed = Date.parse(value.replace(' ', 'T'))
    return Number.isFinite(parsed) ? Math.round(parsed) : undefined
  }

  // Naive ISO date/time: YYYY-MM-DD[ T]HH:MM[:SS][ AM/PM] -> local time
  const isoLocal = value.match(/^(\d{4})[-/](\d{1,2})[-/](\d{1,2})(?:[T,\s]+(\d{1,2}):(\d{2})(?::(\d{2}))?(?:\.\d+)?(?:\s*([ap])\.?m\.?)?)?$/i)
  if (isoLocal) {
    const [, y, m, d, hh, mm, ss, ap] = isoLocal
    return buildLocalDate(Number(y), Number(m), Number(d), hh, mm, ss, ap)
  }

  // Dotted European date: DD.MM.YYYY[ HH:MM[:SS][ AM/PM]]
  const dotted = value.match(/^(\d{1,2})\.(\d{1,2})\.(\d{2,4})(?:[,\s]+(\d{1,2}):(\d{2})(?::(\d{2}))?(?:\s*([ap])\.?m\.?)?)?$/i)
  if (dotted) {
    const [, d, m, yr, hh, mm, ss, ap] = dotted
    let year = Number(yr)
    if (year < 100) year += year >= 70 ? 1900 : 2000
    return buildLocalDate(year, Number(m), Number(d), hh, mm, ss, ap)
  }

  // Slash/dash dates: respect file-wide dateOrder (MM/DD/YYYY vs DD/MM/YYYY)
  const slash = value.match(/^(\d{1,2})[/-](\d{1,2})[/-](\d{2,4})(?:[,\s]+(\d{1,2}):(\d{2})(?::(\d{2}))?(?:\s*([ap])\.?m\.?)?)?$/i)
  if (slash) {
    const [, p1, p2, yr, hh, mm, ss, ap] = slash
    const a = Number(p1), b = Number(p2)
    let year = Number(yr)
    if (year < 100) year += year >= 70 ? 1900 : 2000
    let month = dateOrder === 'dmy' ? b : a
    let day = dateOrder === 'dmy' ? a : b
    if (month > 12 && day <= 12) [month, day] = [day, month]
    return buildLocalDate(year, month, day, hh, mm, ss, ap)
  }

  // Fallback to JS Date.parse only when an explicit 4-digit year is present
  if (/\b(?:19|20)\d{2}\b/.test(value)) {
    const fallback = Date.parse(value.replace(/\./g, ''))
    return Number.isFinite(fallback) ? Math.round(fallback) : undefined
  }
  return undefined
}

function buildLocalDate(year: number, month: number, day: number, hh?: string, mm?: string, ss?: string, ap?: string): number | undefined {
  let hour = hh ? Number(hh) : 12
  const minute = mm ? Number(mm) : 0
  const second = ss ? Number(ss) : 0
  if (ap) {
    const lower = ap.toLowerCase()
    if (lower === 'p' && hour < 12) hour += 12
    if (lower === 'a' && hour === 12) hour = 0
  }
  const dt = new Date(year, month - 1, day, hour, minute, second)
  if (dt.getFullYear() === year && dt.getMonth() === month - 1 && dt.getDate() === day) {
    return dt.getTime()
  }
  return undefined
}

function resolveEndTime(start: number, rawEnd: string, fallbackDate?: string, durationMs?: number, dateOrder: DateOrder = 'mdy'): number | undefined {
  const trimmedEnd = rawEnd.trim()
  let end = trimmedEnd ? parseTimestamp(trimmedEnd, fallbackDate, dateOrder) : undefined
  // Only roll over across midnight for time-only end strictly earlier than start (e.g. 19:30 -> 06:00).
  // Rebuild from calendar day + 1 so DST transitions stay accurate.
  if (end !== undefined && end < start && fallbackDate && /^\d{1,2}:\d{2}/.test(trimmedEnd)) {
    const d = new Date(end)
    const nextDay = new Date(d.getFullYear(), d.getMonth(), d.getDate() + 1, d.getHours(), d.getMinutes(), d.getSeconds(), d.getMilliseconds()).getTime()
    if (nextDay > start && nextDay - start <= maxRolloverMs) {
      end = nextDay
    } else {
      end = undefined
    }
  }
  if (end !== undefined && end > start) return end
  if (durationMs && durationMs > 0) return start + durationMs
  return undefined
}

function parseDurationMs(raw: string, headerHint = '', preferMinutesSeconds = false): number | undefined {
  const s = raw.trim()
  if (!s) return undefined

  // Explicit Huckleberry side-suffixed duration like "00:07R" or "00:07:30L"
  const sideTime = s.match(/^(\d{1,3}:\d{2}(?::\d{2})?)\s*[lr]$/i)
  const clean = sideTime ? sideTime[1]! : s

  // HH:MM:SS
  const hms = clean.match(/^(\d{1,3}):(\d{2}):(\d{2})$/)
  if (hms) {
    const ms = (Number(hms[1]) * 3600 + Number(hms[2]) * 60 + Number(hms[3])) * 1000
    return ms > 0 ? ms : undefined
  }
  // HH:MM (or MM:SS if header explicitly indicates mm:ss, or if preferMinutesSeconds and > 3h)
  const hm = clean.match(/^(\d{1,3}):(\d{2})$/)
  if (hm) {
    const a = Number(hm[1]), b = Number(hm[2])
    const hint = headerHint.toLowerCase()
    const asMinSec = /mm\s*:\s*ss|min.*sec/.test(hint) || (preferMinutesSeconds && a >= 3 && b < 60 && !sideTime)
    const ms = asMinSec ? (a * 60 + b) * 1000 : (a * 3600 + b * 60) * 1000
    return ms > 0 ? ms : undefined
  }

  // Human duration like "1h 25m", "45m", "1 hr 10 min", "90s", "15 minutes"
  const human = clean.match(/^(?:(\d+(?:\.\d+)?)\s*h(?:ours?|rs?)?\b)?\s*(?:(\d+(?:\.\d+)?)\s*m(?:in(?:utes?|s)?)?\b)?\s*(?:(\d+(?:\.\d+)?)\s*s(?:ec(?:onds?|s)?)?\b)?$/i)
  if (human && (human[1] || human[2] || human[3])) {
    const total = (Number(human[1] || 0) * 3600 + Number(human[2] || 0) * 60 + Number(human[3] || 0)) * 1000
    if (total > 0) return Math.round(total)
  }

  // Bare number — inspect header hint for seconds vs hours vs minutes (default minutes)
  const n = parseLocaleNumber(clean)
  if (n !== undefined && n > 0) {
    const hint = headerHint.toLowerCase()
    if (/\bsec(?:ond)?s?\b|\(s\)|\bs\b/.test(hint)) return Math.round(n * 1000)
    if (/\b(?:hrs?|hours?)\b|\(h\)/.test(hint)) return Math.round(n * 3_600_000)
    return Math.round(n * 60_000)
  }
  return undefined
}

function parseVolumeMl(raw: string, unitHint: string, defaultUnits: Units): number | undefined {
  const s = raw.trim()
  if (!s) return undefined

  const explicit = s.match(/(\d{1,3}(?:,\d{3})*(?:\.\d+)?|\d+(?:[.,]\d+)?)\s*(fl\.?\s*oz|oz|ounces?|ml|milliliters?|millilitres?)\b/i)
  if (explicit) {
    const n = parseLocaleNumber(explicit[1]!)
    if (n === undefined || n <= 0) return undefined
    const isOz = /\b(?:fl\.?\s*oz|oz|ounces?)\b/i.test(explicit[2]!)
    return round(isOz ? n * mlPerOz : n, 1)
  }

  const n = parseLocaleNumber(s)
  if (n === undefined || n <= 0) return undefined
  const hint = unitHint.toLowerCase()
  if (/\b(?:fl\.?\s*oz|oz|ounces?)\b|\(oz\)/.test(hint)) return round(n * mlPerOz, 1)
  if (/\b(?:ml|milliliters?|millilitres?)\b|\(ml\)/.test(hint)) return round(n, 1)
  return round(defaultUnits === 'us' ? n * mlPerOz : n, 1)
}

function parseWeightG(raw: string, unitHint: string, defaultUnits: Units): number | undefined {
  const s = raw.trim()
  if (!s) return undefined

  // Compound "10 lb 4 oz" or "10 lbs, 4.5 oz"
  const lbOz = s.match(/(\d+(?:\.\d+)?)\s*(?:lbs?|pounds?)\b[\s,]*(\d+(?:\.\d+)?)\s*(?:oz|ounces?)\b/i)
  if (lbOz) {
    const totalOz = Number(lbOz[1]) * 16 + Number(lbOz[2])
    return totalOz > 0 ? round(totalOz * gramsPerOz, 1) : undefined
  }
  const explicit = s.match(/(\d{1,3}(?:,\d{3})*(?:\.\d+)?|\d+(?:[.,]\d+)?)\s*(kg|kilograms?|g|grams?|lbs?|pounds?|oz|ounces?)\b/i)
  if (explicit) {
    const n = parseLocaleNumber(explicit[1]!)
    if (n === undefined || n <= 0) return undefined
    const u = explicit[2]!.toLowerCase()
    if (u.startsWith('kg') || u.startsWith('kilo')) return round(n * 1000, 1)
    if (u === 'g' || u.startsWith('gram')) return round(n, 1)
    if (u.startsWith('lb') || u.startsWith('pound')) return round(n * 16 * gramsPerOz, 1)
    return round(n * gramsPerOz, 1)
  }
  const n = parseLocaleNumber(s)
  if (n === undefined || n <= 0) return undefined
  const hint = unitHint.toLowerCase()
  if (/\b(?:kg|kilograms?)\b|\(kg\)/.test(hint)) return round(n * 1000, 1)
  if (/\b(?:g|grams?)\b|\(g\)/.test(hint)) return round(n, 1)
  if (/\b(?:lbs?|pounds?)\b|\(lbs?\)/.test(hint)) return round(n * 16 * gramsPerOz, 1)
  if (/\b(?:oz|ounces?)\b|\(oz\)/.test(hint)) return round(n * gramsPerOz, 1)
  if (defaultUnits === 'us') return round(n * 16 * gramsPerOz, 1)
  return round(n > 100 ? n : n * 1000, 1)
}

function parseLengthCm(raw: string, unitHint: string, defaultUnits: Units): number | undefined {
  const s = raw.trim()
  if (!s) return undefined

  const explicit = s.match(/(\d{1,3}(?:,\d{3})*(?:\.\d+)?|\d+(?:[.,]\d+)?)\s*(?:(cm|centimeters?|centimetres?|in(?:ches?)?)\b|(["″]))/i)
  if (explicit) {
    const n = parseLocaleNumber(explicit[1]!)
    if (n === undefined || n <= 0) return undefined
    const u = (explicit[2] ?? explicit[3] ?? '').toLowerCase()
    if (u.startsWith('cm') || u.startsWith('centi')) return round(n, 2)
    return round(n * 2.54, 2)
  }
  const n = parseLocaleNumber(s)
  if (n === undefined || n <= 0) return undefined
  const hint = unitHint.toLowerCase()
  if (/\b(?:cm|centimeters?|centimetres?)\b|\(cm\)/.test(hint)) return round(n, 2)
  if (/\b(?:in|inches?)\b|\(in\)/.test(hint)) return round(n * 2.54, 2)
  return round(defaultUnits === 'us' ? n * 2.54 : n, 2)
}

function parseTempC(raw: string, unitHint: string, defaultUnits: Units): number | undefined {
  const s = raw.trim()
  if (!s) return undefined
  const match = s.match(/^(\d+(?:[.,]\d+)?)\s*(?:°\s*([fc])|([fc]))?(?:\b|$)/i)
  if (!match) return undefined
  const n = parseLocaleNumber(match[1]!)
  if (n === undefined) return undefined
  const unit = (match[2] ?? match[3] ?? '').toLowerCase()
  const hint = unitHint.toLowerCase()
  let c: number
  if (unit === 'f' || (!unit && (/(?:°|\b)f\b|\(f\)|\bfahr/.test(hint) || (n > 55 && n <= 120)))) {
    c = (n - 32) / 1.8
  } else if (unit === 'c' || (!unit && (/(?:°|\b)c\b|\(c\)|\bcels/.test(hint) || (n > 10 && n <= 55)))) {
    c = n
  } else {
    c = defaultUnits === 'us' ? (n - 32) / 1.8 : n
  }
  c = round(c, 1)
  return c > 10 && c <= 55 ? c : undefined
}

function parseSide(text: string): 'left' | 'right' | 'both' | undefined {
  const lower = text.toLowerCase()
  const hasLeft = /\bleft\b|\bl\b|\bl\s*:|\d+:\d+\s*l\b/.test(lower)
  const hasRight = /\bright\b|\br\b|\br\s*:|\d+:\d+\s*r\b/.test(lower)
  if (/\bboth\b/.test(lower) || (hasLeft && hasRight)) return 'both'
  if (hasLeft) return 'left'
  if (hasRight) return 'right'
  return undefined
}

function parseMilk(text: string): 'breast' | 'formula' | 'mixed' | 'other' | undefined {
  const lower = text.toLowerCase()
  if (!lower.trim()) return undefined
  const hasBreast = /breast|expressed|pumped|\bbm\b|ebm|mother/.test(lower)
  const hasFormula = /formula|similac|enfamil|kendamil|bobbie|aptamil/.test(lower)
  if (/mix|combo|both|fortif/.test(lower) || (hasBreast && hasFormula)) return 'mixed'
  if (hasBreast) return 'breast'
  if (hasFormula) return 'formula'
  if (/water|cow|whole|milk|soy|oat|juice|pedialyte/.test(lower)) return 'other'
  return undefined
}

function parseDiaperStatus(text: string): 'wet' | 'dirty' | 'both' | 'dry' | undefined {
  const lower = text.toLowerCase()
  if (!lower.trim()) return undefined
  if (/\bboth\b|\bmixed\b|wet\s*[&+/]\s*(dirty|poo|poop|bm|soiled|solid)|pee\s*[&+/]\s*poo|pee\s+and\s+poo|dirty\s*[&+/]\s*wet/.test(lower)) return 'both'
  const wet = /\bwet\b|\bpee\b|\burine\b/.test(lower)
  const dirty = /\bdirty\b|\bpoo\b|\bpoop\b|\bbm\b|\bsoiled\b|\bsolid\b|\bstool\b|\bbowel\b/.test(lower)
  if (wet && dirty) return 'both'
  if (dirty) return 'dirty'
  if (wet) return 'wet'
  if (/\bdry\b|\bclean\b|\bnone\b/.test(lower)) return 'dry'
  return undefined
}

function parseDiaperColor(text: string): string | undefined {
  const match = text.match(/\b(yellow|mustard|green|brown|tan|black|red|white|orange|seedy|watery|runny|soft|firm|hard|mushy|pasty)\b/i)
  return match ? cleanText(match[0], 200) : undefined
}

function filenameCategoryStem(filename: string): string {
  const base = (filename.split('/').pop() ?? filename).replace(/\.[^.]+$/, '').toLowerCase()
  const idx = base.lastIndexOf('_')
  if (idx >= 0) {
    const tail = base.slice(idx + 1)
    if (tail === 'activity' && base.endsWith('_other_activity')) return 'other_activity'
    if (tail === 'time' && base.endsWith('_tummy_time')) return 'tummy_time'
    if (tail === 'times' && base.endsWith('_tummy_times')) return 'tummy_times'
    if (tail === 'circumference' && base.endsWith('_head_circumference')) return 'head_circumference'
    return tail
  }
  return base
}

function extractFilenameChild(filename: string): string | undefined {
  const base = (filename.split('/').pop() ?? filename).replace(/\.[^.]+$/, '')
  const match = base.match(/^(.+?)_(?:sleep|nap|diaper|nappy|nursing|breastfeed|formula|expressed|bottle|pumped|pump|solid|solids|growth|weight|height|length|head|medication|med|temperature|temp|vaccine|milestone|other_activity|tummy_time|tummy|note|notes|joy)$/i)
  if (!match) return undefined
  const prefix = match[1]!.trim()
  // Avoid generic prefixes like "baby_tracker" or "export"
  if (!prefix || /^(?:export|baby|baby_tracker|huckleberry|sprout|cubtale|nara|hatch|hatch_baby|hatchbaby|babyconnect|babybuddy)$/i.test(prefix)) return undefined
  return prefix
}

function classifyFromFilename(filename: string): { kind: Kind, method?: 'nursing' | 'bottle' | 'solids', diaper?: 'wet' | 'dirty' | 'both' | 'dry' } | undefined {
  const stem = filenameCategoryStem(filename)
  if (!stem) return undefined
  if (/tummy/.test(stem)) return { kind: 'tummy' }
  if (/sleep|nap/.test(stem)) return { kind: 'sleep' }
  if (/diaper|nappy|change/.test(stem)) return { kind: 'diaper' }
  if (/nurs|breast/.test(stem)) return { kind: 'feed', method: 'nursing' }
  if (/bottle|formula|expressed/.test(stem)) return { kind: 'feed', method: 'bottle' }
  if (/solid|food/.test(stem)) return { kind: 'feed', method: 'solids' }
  if (/feed/.test(stem)) return { kind: 'feed' }
  if (/pump/.test(stem)) return { kind: 'pump' }
  if (/growth|weight|height|length|head/.test(stem)) return { kind: 'growth' }
  if (/temp/.test(stem)) return { kind: 'temperature' }
  if (/^med|medication|medicine/.test(stem)) return { kind: 'medicine' }
  if (/vaccin|immun/.test(stem)) return { kind: 'vaccine' }
  if (/visit|doctor|pediatr/.test(stem)) return { kind: 'visit' }
  if (/milestone/.test(stem)) return { kind: 'milestone' }
  if (/note|diary|journal|other_activity/.test(stem)) return { kind: 'note' }
  return undefined
}

function classifyActivity(rawType: string, rawSubtype = '', filenameHint = ''): { kind: Kind, method?: 'nursing' | 'bottle' | 'solids', diaper?: 'wet' | 'dirty' | 'both' | 'dry' } | undefined {
  const type = rawType.toLowerCase().trim()
  const sub = rawSubtype.toLowerCase().trim()
  const combined = `${type} ${sub}`.trim()

  if (!type && filenameHint) {
    const fromFile = classifyFromFilename(filenameHint)
    if (fromFile) return fromFile
  }

  if (/tummy/.test(combined)) return { kind: 'tummy' }
  if (/\b(?:sleep|nap|bedtime)\b/.test(type)) return { kind: 'sleep' }
  if (/\bpump(?:ing|ed)?\b|\bexpressing\b/.test(type) && !/\bbottle\b/.test(type)) return { kind: 'pump' }
  if (/\b(?:diaper|nappy|potty|bm|poop|pee)\b|wet diaper|dirty diaper/.test(type)) {
    return { kind: 'diaper', diaper: parseDiaperStatus(combined) }
  }
  if (/\b(?:solids?|food|meal|puree)\b/.test(type)) return { kind: 'feed', method: 'solids' }
  if (/\b(?:bottle|formula|expressed)\b/.test(type)) return { kind: 'feed', method: 'bottle' }
  if (/\bnurs|\bbreast(?!\s*milk)/.test(type)) return { kind: 'feed', method: 'nursing' }
  if (/\b(?:feed|feeding|milk)\b/.test(type)) {
    if (/\b(?:solids?|food|puree)\b/.test(sub)) return { kind: 'feed', method: 'solids' }
    if (/\b(?:bottle|formula|expressed)\b|\bbreast\s*milk\b/.test(sub)) return { kind: 'feed', method: 'bottle' }
    if (/\bnurs|\bbreast(?!\s*milk)/.test(sub)) return { kind: 'feed', method: 'nursing' }
    return { kind: 'feed' }
  }
  // Check temperature BEFORE growth so "Forehead temp" never matches "head"
  if (/\b(?:temp|temperature|fever)\b/.test(type)) return { kind: 'temperature' }
  if (/\b(?:growth|weight|height|length|head|measure(?:ments?)?)\b/.test(type)) return { kind: 'growth' }
  if (/\b(?:vaccin\w*|immun\w*|shots?)\b/.test(type)) return { kind: 'vaccine' }
  if (/\b(?:meds?|medicine|medication|vitamins?|supplements?|drops?)\b/.test(type)) return { kind: 'medicine' }
  if (/\b(?:doctor|visits?|pediatr\w*|checkups?|appoint\w*)\b/.test(type)) return { kind: 'visit' }
  if (/\b(?:milestones?|first)\b/.test(type)) return { kind: 'milestone' }
  if (/\b(?:notes?|diary|journal|mood|bath|play|activit\w*|symptoms?|illness|other)\b/.test(type)) return { kind: 'note' }
  return undefined
}

function finalizeEntry(entry: EntryInput, now: number): { ok: true, entry: EntryInput } | { ok: false, reason: string } {
  const latest = entry.kind === 'visit' || entry.kind === 'vaccine' ? maxFutureScheduled : maxFutureStandard(now)
  if (!Number.isSafeInteger(entry.start) || entry.start < minTimestamp || entry.start > latest) {
    return { ok: false, reason: 'Invalid or future start timestamp.' }
  }
  if (entry.end !== undefined) {
    if (!['sleep', 'tummy', 'pump', 'feed'].includes(entry.kind)) {
      delete entry.end
    } else if (!Number.isSafeInteger(entry.end) || entry.end <= entry.start || entry.end > latest) {
      delete entry.end
    }
  }
  entry.note = cleanText(entry.note, 4000)
  entry.title = cleanText(entry.title, 200)
  entry.dose = cleanText(entry.dose, 200)
  entry.color = cleanText(entry.color, 200)
  entry.food = cleanText(entry.food, 200)

  switch (entry.kind) {
    case 'feed':
      if (entry.method === 'nursing') {
        entry.side ??= 'both'
        if (entry.end === undefined) return { ok: false, reason: 'Nursing entry is missing duration or end time.' }
      } else if (entry.method === 'bottle') {
        if (!entry.amountMl || entry.amountMl <= 0 || entry.amountMl > 5000) {
          return { ok: false, reason: 'Bottle entry is missing a valid volume (add an amount in ml/oz to import).' }
        }
      } else if (entry.method === 'solids') {
        if (!entry.food) return { ok: false, reason: 'Solids entry is missing a food name.' }
      } else {
        return { ok: false, reason: 'Could not determine feeding method.' }
      }
      break
    case 'diaper':
      if (!entry.diaper) return { ok: false, reason: 'Diaper entry is missing wet/dirty status.' }
      break
    case 'sleep':
    case 'tummy':
      if (entry.end === undefined) return { ok: false, reason: `${entry.kind === 'sleep' ? 'Sleep' : 'Tummy time'} entry is missing duration or end time.` }
      break
    case 'pump':
      if (entry.amountMl !== undefined && (entry.amountMl <= 0 || entry.amountMl > 5000)) delete entry.amountMl
      if (entry.end === undefined && !entry.amountMl) return { ok: false, reason: 'Pumping entry is missing duration and volume.' }
      break
    case 'growth':
      if (entry.weightG !== undefined && (entry.weightG <= 0 || entry.weightG > 250_000)) delete entry.weightG
      if (entry.lengthCm !== undefined && (entry.lengthCm <= 0 || entry.lengthCm > 300)) delete entry.lengthCm
      if (entry.headCm !== undefined && (entry.headCm <= 0 || entry.headCm > 150)) delete entry.headCm
      if (!entry.weightG && !entry.lengthCm && !entry.headCm) return { ok: false, reason: 'Growth entry has no valid weight, length or head measurement.' }
      break
    case 'temperature':
      if (entry.tempC === undefined || entry.tempC <= 10 || entry.tempC > 55) return { ok: false, reason: 'Temperature entry is missing a valid reading.' }
      break
    case 'medicine':
    case 'vaccine':
      if (!entry.title) return { ok: false, reason: `${entry.kind === 'medicine' ? 'Medicine' : 'Vaccine'} entry is missing a name.` }
      break
    case 'milestone':
    case 'visit':
    case 'note':
      if (!entry.title && !entry.note) return { ok: false, reason: 'Note entry is empty.' }
      break
  }

  const cleaned: Record<string, unknown> = {}
  for (const [k, v] of Object.entries(entry)) {
    if (v !== undefined) cleaned[k] = v
  }
  return { ok: true, entry: cleaned as EntryInput }
}

export function detectCsvSource(headers: string[], filename = ''): Exclude<ImportSource, 'auto'> {
  const norm = new Set(headers.map(normHeader))
  const file = filename.toLowerCase()

  // Huckleberry exact signature: Type, Start, End, Duration, Start Condition, Start Location, End Condition, Notes
  if (norm.has('type') && norm.has('start') && (norm.has('start condition') || norm.has('end condition') || norm.has('start location'))) {
    return 'huckleberry'
  }

  // Nara Baby wide signature: [Breastfeed] ..., [Sleep] ..., [Diaper] ..., or Start Date/time (Epoch)
  if (headers.some(h => /^\[(?:breastfeed|bottle|sleep|diaper|pump|growth|medicine|temperature|solids|tummy|vaccine|milestone)\]/i.test(h))
    || norm.has('start date time epoch') || (norm.has('profile name') && norm.has('created by caregiver'))) {
    return 'nara'
  }

  // Hatch Baby / Hatch Grow signature: Baby Name, Start Time, End Time, Activity, Amount, Percentile, Duration, Info, Notes
  if (norm.has('activity') && norm.has('start time')
    && ((norm.has('baby name') && norm.has('percentile'))
      || (norm.has('percentile') && norm.has('info'))
      || (/hatch/.test(file) && norm.has('info')))) {
    return 'hatch'
  }

  // Baby Connect signature: Activity + Start Time/Date + (Extra data | Duration min | Caregiver)
  if (norm.has('activity') && (norm.has('start time') || norm.has('date'))
    && (norm.has('extra data') || norm.has('duration min') || norm.has('caregiver'))) {
    return 'baby-connect'
  }

  // Baby Buddy Django admin CSV signature (single-table models: never has a generic Activity column)
  if (norm.has('child') && !norm.has('activity') && (
    (norm.has('wet') && norm.has('solid')) ||
    (norm.has('method') && norm.has('type') && norm.has('start')) ||
    (norm.has('nap') && norm.has('start')) ||
    (!norm.has('type') && (norm.has('head circumference') || norm.has('weight') || norm.has('height') || norm.has('temperature'))) ||
    (norm.has('start') && norm.has('milestone')) ||
    (!norm.has('type') && norm.has('time') && norm.has('note') && headers.length <= 5)
  )) {
    return 'baby-buddy'
  }

  // Baby Tracker (Nighp) signature: Baby + Time or Nighp category CSV filename
  if ((norm.has('baby') && norm.has('time')) || (/_(?:sleep|diaper|nursing|formula|expressed|pumped|solid|growth|medication|temperature|other_activity)\.csv$/i.test(file) && norm.has('time'))) {
    return 'baby-tracker'
  }

  // Sprout Baby signature (unified or per-category CSVs)
  if (/sprout/.test(file) || norm.has('durationminutes') || norm.has('sleeptype') || norm.has('rashpresent') || (norm.has('leftamount') && norm.has('rightamount'))) {
    return 'sprout'
  }

  if (/cubtale/.test(file)) return 'cubtale'

  return 'generic'
}

const isHuckleberrySideDuration = (token: string) => /^\d{1,3}:\d{2}(?::\d{2})?\s*[lr]$/i.test(token.trim())

function parseHuckleberryRow(row: Record<string, string>, headers: string[], units: Units, dateOrder: DateOrder, makeId: () => string): EntryInput | string {
  const typeRaw = getField(row, headers, ['type'])
  const startRaw = getField(row, headers, ['start'])
  const endRaw = getField(row, headers, ['end'])
  const durRaw = getField(row, headers, ['duration'])
  const startCond = getField(row, headers, ['start condition'])
  const startLoc = getField(row, headers, ['start location'])
  const endCond = getField(row, headers, ['end condition'])
  const notes = getField(row, headers, ['notes', 'note'])

  const start = parseTimestamp(startRaw, undefined, dateOrder)
  if (!start) return 'Missing or invalid Start timestamp.'
  const durationMs = parseDurationMs(durRaw, 'duration')
  const end = resolveEndTime(start, endRaw, undefined, durationMs, dateOrder)
  const type = typeRaw.toLowerCase().trim()

  if (type === 'sleep' || type === 'nap') {
    const note = joinNotes(startLoc && `Location: ${startLoc}`, startCond, endCond, notes)
    return { id: makeId(), kind: 'sleep', start, end, note }
  }

  if (type === 'feed' || type === 'feeding' || type === 'breastfeed' || type === 'nursing' || type === 'bottle') {
    const loc = startLoc.toLowerCase()
    const hasSideDur = isHuckleberrySideDuration(startCond) || isHuckleberrySideDuration(endCond)
    const isSolids = loc === 'solids' || loc === 'solid' || loc === 'food'
    const isBottle = !isSolids && !hasSideDur && (
      type === 'bottle' || loc === 'bottle'
      || (!!parseVolumeMl(endCond, '', units) && loc !== 'breast')
      || (!!parseVolumeMl(startCond, '', units) && loc !== 'breast')
    )

    if (isSolids) {
      const food = cleanText(startCond || notes, 200)
      return { id: makeId(), kind: 'feed', method: 'solids', start, end, food, note: joinNotes(endCond && `Reaction: ${endCond}`, notes !== food && notes) }
    }
    if (isBottle) {
      const amountMl = parseVolumeMl(endCond, '', units) ?? parseVolumeMl(startCond, '', units) ?? parseVolumeMl(durRaw, '', units)
      const milk = parseMilk(`${startCond} ${endCond}`)
      return { id: makeId(), kind: 'feed', method: 'bottle', start, end, amountMl, milk, note: cleanText(notes, 4000) }
    }

    // Nursing: parse side durations like "00:08R", "00:07L"
    const sideTokens = [startCond, endCond].filter(Boolean)
    let leftMs = 0, rightMs = 0
    for (const token of sideTokens) {
      if (!isHuckleberrySideDuration(token)) continue
      const dur = parseDurationMs(token) ?? 0
      if (/l$/i.test(token.trim())) leftMs += dur
      else if (/r$/i.test(token.trim())) rightMs += dur
    }
    const side: 'left' | 'right' | 'both' =
      leftMs > 0 && rightMs > 0 ? 'both'
      : leftMs > 0 ? 'left'
      : rightMs > 0 ? 'right'
      : parseSide(`${startCond} ${startLoc} ${endCond}`) ?? 'both'
    const nursingEnd = end ?? (leftMs + rightMs > 0 ? start + leftMs + rightMs : undefined)
    const sideDetail = (leftMs > 0 && rightMs > 0)
      ? `Left ${Math.round(leftMs / 60_000)}m, Right ${Math.round(rightMs / 60_000)}m`
      : undefined
    return { id: makeId(), kind: 'feed', method: 'nursing', start, end: nursingEnd, side, note: joinNotes(sideDetail, notes) }
  }

  if (type === 'solids' || type === 'solid' || type === 'food') {
    const food = cleanText(startCond || startLoc || notes, 200)
    return { id: makeId(), kind: 'feed', method: 'solids', start, end, food, note: joinNotes(endCond, notes !== food && notes) }
  }

  if (type === 'diaper') {
    // Parse status from structured condition/location columns first; only fall back to free-text Notes if empty.
    const diaper = parseDiaperStatus(`${endCond} ${startCond} ${startLoc}`) ?? parseDiaperStatus(notes)
    const color = parseDiaperColor(`${durRaw} ${startCond} ${endCond}`)
    const extra = joinNotes(
      startCond && !parseDiaperStatus(startCond) && startCond,
      durRaw && durRaw !== color && durRaw,
      notes,
    )
    return { id: makeId(), kind: 'diaper', start, diaper, color, note: extra }
  }

  if (type === 'pump' || type === 'pumping') {
    let totalMl = 0
    let leftMl = 0, rightMl = 0
    for (const field of [startCond, endCond, startLoc, durRaw]) {
      const vol = parseVolumeMl(field, '', units)
      if (!vol) continue
      if (/\bl\b|\bleft\b/i.test(field)) leftMl += vol
      else if (/\br\b|\bright\b/i.test(field)) rightMl += vol
      else totalMl = Math.max(totalMl, vol)
    }
    const amountMl = leftMl + rightMl > 0 ? round(leftMl + rightMl, 1) : (totalMl > 0 ? totalMl : undefined)
    const side = leftMl > 0 && rightMl > 0 ? 'both' : leftMl > 0 ? 'left' : rightMl > 0 ? 'right' : parseSide(`${startCond} ${startLoc} ${endCond}`)
    return { id: makeId(), kind: 'pump', start, end, amountMl, side, note: cleanText(notes, 4000) }
  }

  if (type === 'growth') {
    // Positional mapping: Start Condition = weight, Start Location = length/height, End Condition = head circumference
    const weightG = startCond ? parseWeightG(startCond, '', units) : undefined
    const lengthCm = startLoc ? parseLengthCm(startLoc, '', units) : undefined
    const headCm = endCond ? parseLengthCm(endCond, '', units) : undefined
    return { id: makeId(), kind: 'growth', start, weightG, lengthCm, headCm, note: cleanText(notes, 4000) }
  }

  if (type === 'meds' || type === 'medicine' || type === 'medication') {
    const title = cleanText(startLoc || startCond || notes, 200)
    const dose = startLoc ? cleanText(startCond || endCond, 200) : cleanText(endCond, 200)
    return { id: makeId(), kind: 'medicine', start, title, dose, note: cleanText(notes, 4000) }
  }

  if (type === 'temp' || type === 'temperature') {
    const tempC = parseTempC(startCond || endCond || durRaw, '', units)
    return { id: makeId(), kind: 'temperature', start, tempC, note: joinNotes(startLoc, notes) }
  }

  if (/tummy/.test(type) || (type === 'activities' && /tummy/i.test(`${startCond} ${startLoc} ${notes}`))) {
    return { id: makeId(), kind: 'tummy', start, end, note: cleanText(notes, 4000) }
  }

  const mapped = classifyActivity(typeRaw, startLoc)
  if (mapped?.kind === 'vaccine') {
    return { id: makeId(), kind: 'vaccine', start, title: cleanText(startLoc || startCond || notes || typeRaw, 200), dose: cleanText(endCond, 200), note: cleanText(notes, 4000) }
  }
  if (mapped?.kind === 'milestone' || mapped?.kind === 'visit' || mapped?.kind === 'note') {
    return { id: makeId(), kind: mapped.kind, start, title: cleanText(startLoc || startCond || typeRaw, 200), note: joinNotes(endCond, notes) }
  }

  const note = joinNotes(startLoc, startCond, endCond, notes)
  return { id: makeId(), kind: 'note', start, title: cleanText(typeRaw, 200), note }
}

function parseNaraRow(row: Record<string, string>, headers: string[], units: Units, dateOrder: DateOrder, makeId: () => string): EntryInput | string {
  const typeRaw = getField(row, headers, ['type', 'activity', 'category'])
  const epochRaw = getField(row, headers, ['start date time epoch', 'epoch'])
  const startRaw = getField(row, headers, ['start date time', 'local start time', 'start time', 'start', 'timestamp', 'date'])
  const endRaw = getField(row, headers, ['end date time', 'local end time', 'end time', 'end'])
  const noteRaw = getField(row, headers, ['note', 'notes'])

  const start = parseTimestamp(epochRaw, undefined, dateOrder) ?? parseTimestamp(startRaw, undefined, dateOrder)
  if (!start) return 'Missing or invalid start time.'

  const prefixed = (prefix: string, fieldPatterns: RegExp[]) => {
    const key = headers.find(h => {
      const m = h.match(/^\[([^\]]+)\]\s*(.+)$/)
      if (!m) return false
      if (m[1]!.toLowerCase() !== prefix.toLowerCase()) return false
      const rest = normHeader(m[2]!)
      return fieldPatterns.some(p => p.test(rest))
    })
    return key ? { header: key, value: (row[key] ?? '').trim() } : { header: '', value: '' }
  }

  const lower = typeRaw.toLowerCase().trim()

  if (/\bsleep\b|\bnap\b/.test(lower)) {
    const endField = prefixed('sleep', [/^end/, /stop/])
    const durField = prefixed('sleep', [/duration/])
    const durMs = parseDurationMs(durField.value || getField(row, headers, ['duration']), durField.header || 'seconds')
    const end = resolveEndTime(start, endField.value || endRaw, undefined, durMs, dateOrder)
    return { id: makeId(), kind: 'sleep', start, end, note: cleanText(noteRaw, 4000) }
  }

  // Check pump and bottle BEFORE breastfeed so "Breast Pump" and "Breast Milk Bottle" classify accurately
  if (/\bpump/.test(lower)) {
    const leftField = prefixed('pump', [/left.*(?:vol|amount)/, /^left$/])
    const rightField = prefixed('pump', [/right.*(?:vol|amount)/, /^right$/])
    const totalField = prefixed('pump', [/total.*(?:vol|amount)/, /^vol/, /^amount/])
    const unitField = prefixed('pump', [/unit/])
    const durField = prefixed('pump', [/duration/])
    const unitHint = unitField.value || totalField.header || getField(row, headers, ['unit'])
    const leftMl = parseVolumeMl(leftField.value, leftField.header || unitHint, units) ?? 0
    const rightMl = parseVolumeMl(rightField.value, rightField.header || unitHint, units) ?? 0
    const totalMl = parseVolumeMl(totalField.value || getField(row, headers, ['volume', 'amount']), unitHint, units)
    const amountMl = leftMl + rightMl > 0 ? round(leftMl + rightMl, 1) : totalMl
    const side = leftMl > 0 && rightMl > 0 ? 'both' : leftMl > 0 ? 'left' : rightMl > 0 ? 'right' : parseSide(getField(row, headers, ['side']))
    const durMs = parseDurationMs(durField.value || getField(row, headers, ['duration']), durField.header)
    const end = resolveEndTime(start, endRaw, undefined, durMs, dateOrder)
    return { id: makeId(), kind: 'pump', start, end, amountMl, side, note: cleanText(noteRaw, 4000) }
  }

  if (/\bbottle\b|\bformula\b/.test(lower)) {
    const volField = prefixed('bottle', [/vol/, /amount/, /quant/])
    const unitField = prefixed('bottle', [/unit/])
    const kindField = prefixed('bottle', [/type/, /milk/, /content/, /subtype/])
    const rawVol = volField.value || getField(row, headers, ['volume', 'amount', 'quantity'])
    const unitHint = unitField.value || volField.header || getField(row, headers, ['unit'])
    const amountMl = parseVolumeMl(rawVol, unitHint, units)
    const milk = parseMilk(`${kindField.value} ${getField(row, headers, ['subtype', 'detail', 'milk'])} ${typeRaw}`)
    return { id: makeId(), kind: 'feed', method: 'bottle', start, amountMl, milk, note: cleanText(noteRaw, 4000) }
  }

  if (/\bbreast|\bnurs/.test(lower)) {
    const leftField = prefixed('breastfeed', [/left.*dur/, /^left$/])
    const rightField = prefixed('breastfeed', [/right.*dur/, /^right$/])
    const totalField = prefixed('breastfeed', [/total.*dur/, /^duration/])
    const endField = prefixed('breastfeed', [/^end/])
    const leftMs = parseDurationMs(leftField.value, leftField.header) ?? 0
    const rightMs = parseDurationMs(rightField.value, rightField.header) ?? 0
    const totalMs = parseDurationMs(totalField.value || getField(row, headers, ['duration']), totalField.header) ?? (leftMs + rightMs)
    const end = resolveEndTime(start, endField.value || endRaw, undefined, totalMs, dateOrder)
    const sideField = getField(row, headers, ['side'])
    const side: 'left' | 'right' | 'both' =
      leftMs > 0 && rightMs > 0 ? 'both'
      : leftMs > 0 ? 'left'
      : rightMs > 0 ? 'right'
      : parseSide(sideField) ?? 'both'
    return { id: makeId(), kind: 'feed', method: 'nursing', start, end, side, note: cleanText(noteRaw, 4000) }
  }

  if (/\bsolid|\bfood/.test(lower)) {
    const foodField = prefixed('solids', [/food/, /item/, /name/])
    const food = cleanText(foodField.value || getField(row, headers, ['food', 'subtype', 'detail']) || noteRaw, 200)
    return { id: makeId(), kind: 'feed', method: 'solids', start, food, note: cleanText(noteRaw, 4000) }
  }

  if (/\bdiaper/.test(lower)) {
    const statusField = prefixed('diaper', [/type/, /status/, /kind/])
    const colorField = prefixed('diaper', [/color/, /colour/])
    const textureField = prefixed('diaper', [/texture/, /consist/])
    const diaper = parseDiaperStatus(statusField.value || getField(row, headers, ['subtype', 'detail', 'status']) || typeRaw)
    const color = cleanText(colorField.value, 200) ?? parseDiaperColor(`${textureField.value} ${noteRaw}`)
    return { id: makeId(), kind: 'diaper', start, diaper, color, note: joinNotes(textureField.value, noteRaw) }
  }

  if (/\btemp/.test(lower)) {
    const t = prefixed('temperature', [/temp/, /val/])
    return { id: makeId(), kind: 'temperature', start, tempC: parseTempC(t.value || getField(row, headers, ['temperature', 'amount', 'value']), t.header, units), note: cleanText(noteRaw, 4000) }
  }

  if (/\b(?:growth|weight|height|length|head)\b/.test(lower)) {
    const w = prefixed('growth', [/weight/])
    const h = prefixed('growth', [/height|length/])
    const hd = prefixed('growth', [/head/])
    const weightG = parseWeightG(w.value || getField(row, headers, ['weight']), w.header, units)
    const lengthCm = parseLengthCm(h.value || getField(row, headers, ['height', 'length']), h.header, units)
    const headCm = parseLengthCm(hd.value || getField(row, headers, ['head', 'head circumference']), hd.header, units)
    return { id: makeId(), kind: 'growth', start, weightG, lengthCm, headCm, note: cleanText(noteRaw, 4000) }
  }

  if (/\bmed/.test(lower)) {
    const nameField = prefixed('medicine', [/name/, /med/])
    const doseField = prefixed('medicine', [/dos/, /amount/])
    return { id: makeId(), kind: 'medicine', start, title: cleanText(nameField.value || getField(row, headers, ['subtype', 'detail', 'medicine']) || noteRaw, 200), dose: cleanText(doseField.value || getField(row, headers, ['dose', 'amount']), 200), note: cleanText(noteRaw, 4000) }
  }

  if (/\btummy/.test(lower)) {
    const durField = prefixed('tummy time', [/duration/])
    const durMs = parseDurationMs(durField.value || getField(row, headers, ['duration']), durField.header)
    return { id: makeId(), kind: 'tummy', start, end: resolveEndTime(start, endRaw, undefined, durMs, dateOrder), note: cleanText(noteRaw, 4000) }
  }

  if (/\bvaccin/.test(lower)) {
    const v = prefixed('vaccine', [/name/, /vaccin/])
    return { id: makeId(), kind: 'vaccine', start, title: cleanText(v.value || getField(row, headers, ['subtype', 'detail']) || noteRaw, 200), note: cleanText(noteRaw, 4000) }
  }

  if (/\bmilestone/.test(lower)) {
    const m = prefixed('milestone', [/title/, /name/, /milestone/])
    return { id: makeId(), kind: 'milestone', start, title: cleanText(m.value || getField(row, headers, ['subtype', 'detail']), 200), note: cleanText(noteRaw, 4000) }
  }

  return { id: makeId(), kind: 'note', start, title: cleanText(typeRaw, 200), note: cleanText(noteRaw, 4000) }
}

function isHatchSectionBanner(row: Record<string, string>, headers: string[]): boolean {
  if (Object.keys(row).length !== 1) return false
  const firstVal = (row[headers[0]!] ?? '').trim()
  return /^===\s*(?:BEGIN|END)\b.*===$/i.test(firstVal)
}

function parseHatchDurationMs(raw: string): number | undefined {
  const s = raw.trim()
  if (!s) return undefined
  // Hatch's numeric-only exports (e.g. "0.016667", "1.500000") store decimal hours
  const hint = /^\d+\.\d+$/.test(s) && Number(s) <= 24 ? 'hours' : 'minutes'
  return parseDurationMs(s, hint)
}

function parseHatchRow(row: Record<string, string>, headers: string[], units: Units, dateOrder: DateOrder, makeId: () => string): EntryInput | string {
  const activityRaw = getField(row, headers, ['activity', 'type', 'category'])
  const startRaw = getField(row, headers, ['start time', 'start', 'time', 'date'])
  const endRaw = getField(row, headers, ['end time', 'end'])
  const amountRaw = getField(row, headers, ['amount', 'quantity', 'volume', 'value'])
  const durRaw = getField(row, headers, ['duration'])
  const info = getField(row, headers, ['info', 'details', 'detail', 'subtype'])
  const notes = getField(row, headers, ['notes', 'note'])

  const start = parseTimestamp(startRaw, undefined, dateOrder)
  if (!start) return 'Missing or invalid Start Time.'

  const durMs = parseHatchDurationMs(durRaw)
  const end = resolveEndTime(start, endRaw, undefined, durMs, dateOrder)
  const act = activityRaw.toLowerCase().trim()

  if (act === 'weight') {
    const weightG = parseWeightG(amountRaw || info, '', units)
    return { id: makeId(), kind: 'growth', start, weightG, note: joinNotes(info, notes) }
  }

  if (act === 'length' || act === 'height') {
    const lengthCm = parseLengthCm(amountRaw || info, '', units)
    return { id: makeId(), kind: 'growth', start, lengthCm, note: joinNotes(info, notes) }
  }

  if (act === 'head' || act === 'head circumference') {
    const headCm = parseLengthCm(amountRaw || info, '', units)
    return { id: makeId(), kind: 'growth', start, headCm, note: joinNotes(info, notes) }
  }

  if (act === 'sleep' || act === 'nap') {
    return { id: makeId(), kind: 'sleep', start, end, note: joinNotes(info, notes) }
  }

  if (act === 'diaper' || act === 'diapers') {
    const diaper = parseDiaperStatus(info) ?? parseDiaperStatus(notes)
    const color = parseDiaperColor(`${info} ${notes}`)
    const isPureStatus = /^(?:wet|dirty|both|mixed|dry|clean|pee|poop|poo|bm|stool|wet\s*[&+/]\s*dirty|dirty\s*[&+/]\s*wet)$/i.test(info)
    return { id: makeId(), kind: 'diaper', start, diaper, color, note: joinNotes(info && !isPureStatus && info, notes) }
  }

  if (act === 'pump' || act === 'pumping') {
    const leftVolMatch = info.match(/\bleft\b\s*:?\s*(\d+(?:[.,]\d+)?\s*(?:fl\.?\s*oz|oz|ounces?|ml|milliliters?|millilitres?)\b)/i)
    const rightVolMatch = info.match(/\bright\b\s*:?\s*(\d+(?:[.,]\d+)?\s*(?:fl\.?\s*oz|oz|ounces?|ml|milliliters?|millilitres?)\b)/i)
    const leftMl = leftVolMatch ? (parseVolumeMl(leftVolMatch[1]!, '', units) ?? 0) : 0
    const rightMl = rightVolMatch ? (parseVolumeMl(rightVolMatch[1]!, '', units) ?? 0) : 0
    const infoHasVolUnit = /\b(?:fl\.?\s*oz|oz|ounces?|ml|milliliters?|millilitres?)\b/i.test(info)
    const amountMl = leftMl + rightMl > 0
      ? round(leftMl + rightMl, 1)
      : (parseVolumeMl(amountRaw, '', units) ?? (infoHasVolUnit ? parseVolumeMl(info, '', units) : undefined))
    const leftDurMatch = info.match(/\bleft\b\s*:?\s*(\d+(?:\.\d+)?\s*(?:h(?:ours?|rs?)?|m(?:in(?:utes?|s)?)?|s(?:ec(?:onds?|s)?)?)|\d{1,3}:\d{2}(?::\d{2})?)/i)
    const rightDurMatch = info.match(/\bright\b\s*:?\s*(\d+(?:\.\d+)?\s*(?:h(?:ours?|rs?)?|m(?:in(?:utes?|s)?)?|s(?:ec(?:onds?|s)?)?)|\d{1,3}:\d{2}(?::\d{2})?)/i)
    const leftMs = leftDurMatch ? (parseDurationMs(leftDurMatch[1]!) ?? 0) : 0
    const rightMs = rightDurMatch ? (parseDurationMs(rightDurMatch[1]!) ?? 0) : 0
    const pumpEnd = end ?? (leftMs + rightMs > 0 ? start + leftMs + rightMs : undefined)
    const side = leftMl > 0 && rightMl > 0 ? 'both'
      : leftMl > 0 ? 'left'
      : rightMl > 0 ? 'right'
      : leftMs > 0 && rightMs > 0 ? 'both'
      : leftMs > 0 ? 'left'
      : rightMs > 0 ? 'right'
      : parseSide(info)
    const isPureSide = /^(?:left|right|both)$/i.test(info)
    return { id: makeId(), kind: 'pump', start, end: pumpEnd, amountMl, side, note: joinNotes(info && !isPureSide && info, notes) }
  }

  if (act === 'feeding' || act === 'feed' || act === 'bottle' || act === 'nursing' || act === 'breastfeeding' || act === 'breast' || act === 'solids' || act === 'solid' || act === 'food') {
    if (act === 'solids' || act === 'solid' || act === 'food' || /\b(?:solids?|puree|food)\b/i.test(info)) {
      const food = cleanText(info && !/^solids?$/i.test(info) ? info : notes, 200)
      return { id: makeId(), kind: 'feed', method: 'solids', start, end, food, note: joinNotes(amountRaw, notes !== food && notes) }
    }

    const infoHasVolUnit = /\b(?:fl\.?\s*oz|oz|ounces?|ml|milliliters?|millilitres?)\b/i.test(info)
    const amountMl = parseVolumeMl(amountRaw, '', units) ?? ((act === 'bottle' || infoHasVolUnit) ? parseVolumeMl(info, '', units) : undefined)
    if (amountMl) {
      const milk = parseMilk(`${info} ${activityRaw} ${notes}`)
        ?? (/\b(?:left|right|breast|nursing)\b/i.test(`${info} ${activityRaw}`) ? 'breast' : undefined)
      const isPureMilk = /^(?:bottle|formula|breast\s*milk|breastmilk|bm|expressed|mixed)$/i.test(info)
      return { id: makeId(), kind: 'feed', method: 'bottle', start, end, amountMl, milk, note: joinNotes(info && !isPureMilk && info, notes) }
    }

    const leftDurMatch = info.match(/\bleft\b\s*:?\s*(\d+(?:\.\d+)?\s*(?:h(?:ours?|rs?)?|m(?:in(?:utes?|s)?)?|s(?:ec(?:onds?|s)?)?)|\d{1,3}:\d{2}(?::\d{2})?)/i)
    const rightDurMatch = info.match(/\bright\b\s*:?\s*(\d+(?:\.\d+)?\s*(?:h(?:ours?|rs?)?|m(?:in(?:utes?|s)?)?|s(?:ec(?:onds?|s)?)?)|\d{1,3}:\d{2}(?::\d{2})?)/i)
    const leftMs = leftDurMatch ? (parseDurationMs(leftDurMatch[1]!) ?? 0) : 0
    const rightMs = rightDurMatch ? (parseDurationMs(rightDurMatch[1]!) ?? 0) : 0
    const nursingEnd = end ?? (leftMs + rightMs > 0 ? start + leftMs + rightMs : undefined)
    const side: 'left' | 'right' | 'both' =
      leftMs > 0 && rightMs > 0 ? 'both'
      : leftMs > 0 ? 'left'
      : rightMs > 0 ? 'right'
      : parseSide(`${info} ${activityRaw}`) ?? 'both'
    const isPureSide = /^(?:left|right|both|breast|nursing|breastfeeding)$/i.test(info)
    return { id: makeId(), kind: 'feed', method: 'nursing', start, end: nursingEnd, side, note: joinNotes(info && !isPureSide && info, notes) }
  }

  const mapped = classifyActivity(activityRaw, info)
  if (mapped?.kind === 'tummy') {
    return { id: makeId(), kind: 'tummy', start, end, note: joinNotes(info, notes) }
  }
  if (mapped?.kind === 'temperature') {
    const tempC = parseTempC(amountRaw || info, '', units)
    return { id: makeId(), kind: 'temperature', start, tempC, note: joinNotes(info && !parseTempC(info, '', units) && info, notes) }
  }
  if (mapped?.kind === 'medicine') {
    const title = cleanText(info || notes, 200)
    return { id: makeId(), kind: 'medicine', start, title, dose: cleanText(amountRaw, 200), note: cleanText(notes !== title ? notes : '', 4000) }
  }
  if (mapped?.kind === 'vaccine') {
    const title = cleanText(info || notes || activityRaw, 200)
    return { id: makeId(), kind: 'vaccine', start, title, dose: cleanText(amountRaw, 200), note: cleanText(notes !== title ? notes : '', 4000) }
  }
  if (mapped?.kind === 'milestone' || mapped?.kind === 'visit' || mapped?.kind === 'note') {
    const title = cleanText(info || (activityRaw && !/^notes?$/i.test(activityRaw) ? activityRaw : ''), 200)
    return { id: makeId(), kind: mapped.kind, start, title, note: cleanText(notes, 4000) }
  }
  if (act === 'photo' || act === 'photos') {
    return { id: makeId(), kind: 'note', start, title: cleanText(info || (notes ? 'Photo' : ''), 200), note: cleanText(notes, 4000) }
  }

  return { id: makeId(), kind: 'note', start, title: cleanText(activityRaw || info, 200), note: joinNotes(amountRaw, info && info !== activityRaw && info, notes) }
}

function parseBabyBuddyRow(row: Record<string, string>, headers: string[], filename: string, units: Units, dateOrder: DateOrder, makeId: () => string): EntryInput | string {
  const norm = new Set(headers.map(normHeader))
  const note = cleanText(getField(row, headers, ['notes', 'note']), 4000)

  if (norm.has('wet') && norm.has('solid')) {
    const start = parseTimestamp(getField(row, headers, ['time', 'date']), undefined, dateOrder)
    if (!start) return 'Missing diaper timestamp.'
    const wet = parseBool(getField(row, headers, ['wet']))
    const solid = parseBool(getField(row, headers, ['solid']))
    const diaper: 'wet' | 'dirty' | 'both' | 'dry' = wet && solid ? 'both' : solid ? 'dirty' : wet ? 'wet' : 'dry'
    const color = cleanText(getField(row, headers, ['color']), 200)
    return { id: makeId(), kind: 'diaper', start, diaper, color, note }
  }

  if (norm.has('method') && norm.has('type')) {
    const start = parseTimestamp(getField(row, headers, ['start', 'time']), undefined, dateOrder)
    if (!start) return 'Missing feeding start time.'
    const end = resolveEndTime(start, getField(row, headers, ['end']), undefined, parseDurationMs(getField(row, headers, ['duration'])), dateOrder)
    const type = getField(row, headers, ['type']).toLowerCase()
    const method = getField(row, headers, ['method']).toLowerCase()
    const amountRaw = getField(row, headers, ['amount'])

    if (/solid/.test(type) || /parent fed|self fed/.test(method)) {
      return { id: makeId(), kind: 'feed', method: 'solids', start, end, food: cleanText(note || 'Solids', 200), note }
    }
    if (/left|right|both/.test(method) && !/bottle/.test(method)) {
      const side = parseSide(method) ?? 'both'
      return { id: makeId(), kind: 'feed', method: 'nursing', start, end, side, note }
    }
    const amountMl = parseVolumeMl(amountRaw, '', units)
    const milk = parseMilk(type)
    return { id: makeId(), kind: 'feed', method: 'bottle', start, end, amountMl, milk, note }
  }

  if (norm.has('nap') || /sleep/i.test(filenameCategoryStem(filename))) {
    const start = parseTimestamp(getField(row, headers, ['start', 'time']), undefined, dateOrder)
    if (!start) return 'Missing sleep start time.'
    const end = resolveEndTime(start, getField(row, headers, ['end']), undefined, parseDurationMs(getField(row, headers, ['duration'])), dateOrder)
    return { id: makeId(), kind: 'sleep', start, end, note }
  }

  if (norm.has('milestone') && norm.has('start')) {
    const start = parseTimestamp(getField(row, headers, ['start']), undefined, dateOrder)
    if (!start) return 'Missing tummy time start.'
    const end = resolveEndTime(start, getField(row, headers, ['end']), undefined, parseDurationMs(getField(row, headers, ['duration'])), dateOrder)
    return { id: makeId(), kind: 'tummy', start, end, note: joinNotes(getField(row, headers, ['milestone']), note) }
  }

  if (norm.has('temperature')) {
    const start = parseTimestamp(getField(row, headers, ['time', 'date']), undefined, dateOrder)
    if (!start) return 'Missing temperature time.'
    const key = findHeader(headers, ['temperature'])!
    return { id: makeId(), kind: 'temperature', start, tempC: parseTempC(row[key]!, key, units), note }
  }

  if (norm.has('weight') || norm.has('height') || norm.has('head circumference')) {
    const start = parseTimestamp(getField(row, headers, ['date', 'time', 'start']), undefined, dateOrder)
    if (!start) return 'Missing growth date.'
    const wKey = findHeader(headers, ['weight'])
    const hKey = findHeader(headers, ['height', 'length'])
    const hdKey = findHeader(headers, ['head circumference', 'head'])
    return {
      id: makeId(),
      kind: 'growth',
      start,
      weightG: wKey ? parseWeightG(row[wKey]!, wKey, units) : undefined,
      lengthCm: hKey ? parseLengthCm(row[hKey]!, hKey, units) : undefined,
      headCm: hdKey ? parseLengthCm(row[hdKey]!, hdKey, units) : undefined,
      note,
    }
  }

  if (/pump/i.test(filenameCategoryStem(filename)) || (norm.has('amount') && norm.has('start'))) {
    const start = parseTimestamp(getField(row, headers, ['start', 'time']), undefined, dateOrder)
    if (!start) return 'Missing pumping time.'
    const end = resolveEndTime(start, getField(row, headers, ['end']), undefined, parseDurationMs(getField(row, headers, ['duration'])), dateOrder)
    return { id: makeId(), kind: 'pump', start, end, amountMl: parseVolumeMl(getField(row, headers, ['amount']), '', units), note }
  }

  const start = parseTimestamp(getField(row, headers, ['time', 'date', 'start']), undefined, dateOrder)
  if (!start) return 'Missing note timestamp.'
  return { id: makeId(), kind: 'note', start, note }
}

function parseGenericOrAppRow(
  row: Record<string, string>,
  headers: string[],
  filename: string,
  units: Units,
  dateOrder: DateOrder,
  makeId: () => string,
  mapping?: ColumnMap,
): EntryInput | string {
  const pick = (mappedKey: string | undefined, patterns: (string | RegExp)[]) => {
    if (mappedKey && headers.includes(mappedKey)) return { header: mappedKey, value: (row[mappedKey] ?? '').trim() }
    const key = findHeader(headers, patterns)
    return key ? { header: key, value: (row[key] ?? '').trim() } : { header: '', value: '' }
  }

  const typeF = pick(mapping?.type, ['activity', 'type', 'category', 'event', 'event type', 'activity type'])
  const subtypeF = pick(mapping?.subtype, ['subtype', 'sub type', 'sleep type', 'sleeptype', 'status', 'diaper', 'milk', 'milk type', 'feed type', 'method', 'food'])
  const dateF = pick(mapping?.date, ['date', 'start date', 'day'])
  const startF = pick(mapping?.start, ['start time', 'starttime', 'start', 'time', 'timestamp', 'date time', 'datetime', 'logged at'])
  const endF = pick(mapping?.end, ['end time', 'endtime', 'end', 'stop time', 'finish time'])
  const durF = pick(mapping?.duration, [/^duration/, /duration.*min/, /duration.*sec/, 'length of time', 'elapsed'])
  const amountF = pick(mapping?.amount, [/^quantity/, /^amount/, /^volume/, 'totalamount', 'total amount', 'total volume', 'value', 'dose', 'dosage'])
  const unitF = pick(mapping?.unit, ['unit', 'units'])
  const sideF = pick(mapping?.side, ['side', 'breast', 'breast side'])
  const detailF = pick(mapping?.detail, ['extra data', 'text', 'details', 'detail', 'info', 'location', 'medicine', 'medication', 'vaccine', 'milestone', 'title'])
  const noteF = pick(mapping?.note, ['notes', 'note', 'comments', 'comment', 'memo', 'description'])

  const leftDurF = pick(undefined, [/left.*dur/, /^left\s*\(min/])
  const rightDurF = pick(undefined, [/right.*dur/, /^right\s*\(min/])
  const leftAmtF = pick(undefined, ['leftamount', /left.*(?:amount|vol|oz|ml)/])
  const rightAmtF = pick(undefined, ['rightamount', /right.*(?:amount|vol|oz|ml)/])
  const weightF = pick(undefined, [/^weight/])
  const lengthF = pick(undefined, [/^length/, /^height/])
  const headF = pick(undefined, [/^head/])
  const tempF = pick(undefined, [/^temp/])

  const start = startF.value
    ? parseTimestamp(startF.value, dateF.value || undefined, dateOrder)
    : parseTimestamp(dateF.value, undefined, dateOrder)
  if (!start) return 'Missing or invalid start date/time.'

  const leftDurMs = parseDurationMs(leftDurF.value, leftDurF.header) ?? 0
  const rightDurMs = parseDurationMs(rightDurF.value, rightDurF.header) ?? 0

  // Classify activity first so nursing/tummy can resolve MM:SS durations safely
  let classified = classifyActivity(typeF.value, subtypeF.value, filename)
  if (!classified && mapping?.defaultKind) {
    classified = { kind: mapping.defaultKind }
  }
  // Only fall back to column signatures when no explicit Activity/Type string was provided
  if (!classified && !typeF.value) {
    if (tempF.value) classified = { kind: 'temperature' }
    else if (weightF.value || lengthF.value || headF.value) classified = { kind: 'growth' }
    else if (leftAmtF.value || rightAmtF.value) classified = { kind: 'pump' }
    else if (leftDurF.value || rightDurF.value) classified = { kind: 'feed', method: 'nursing' }
    else if (subtypeF.value && /status|diaper|nappy/i.test(subtypeF.header) && parseDiaperStatus(subtypeF.value)) {
      classified = { kind: 'diaper', diaper: parseDiaperStatus(subtypeF.value) }
    } else if (durF.value && !amountF.value) {
      classified = { kind: 'sleep' }
    }
  }
  if (!classified) return `Unrecognized activity type${typeF.value ? ` (“${typeF.value}”)` : ''}.`

  const preferMinSec = classified.kind === 'tummy' || (classified.kind === 'feed' && classified.method === 'nursing')
  const durMs = parseDurationMs(durF.value, durF.header, preferMinSec) ?? (leftDurMs + rightDurMs > 0 ? leftDurMs + rightDurMs : undefined)
  const end = resolveEndTime(start, endF.value, dateF.value || undefined, durMs, dateOrder)
  // Keep free-text detailF OUT of unitHint unless it is a pure unit / Baby Connect "oz formula" prefix
  const detailUnitToken = detailF.value.match(/^(?:fl\.?\s*oz|oz|ounces?|ml|kg|g|lbs?|cm|in|°?[fc])\b/i)?.[0] ?? ''
  const unitHint = `${unitF.value} ${amountF.header} ${detailUnitToken}`.trim()

  const notes = joinNotes(
    detailF.value && detailF.value !== typeF.value && detailF.value !== subtypeF.value && detailF.value,
    noteF.value,
  )

  switch (classified.kind) {
    case 'sleep':
      return { id: makeId(), kind: 'sleep', start, end, note: joinNotes(subtypeF.value && !/^sleep$/i.test(subtypeF.value) && subtypeF.value, notes) }

    case 'tummy':
      return { id: makeId(), kind: 'tummy', start, end, note: notes }

    case 'diaper': {
      const status = classified.diaper
        ?? parseDiaperStatus(`${subtypeF.value} ${detailF.value} ${typeF.value}`)
        ?? parseDiaperStatus(noteF.value)
      const color = parseDiaperColor(`${detailF.value} ${subtypeF.value} ${noteF.value}`)
      const rash = getField(row, headers, ['rashpresent', 'rash'])
      const rashNote = parseBool(rash) ? 'Diaper rash noted' : undefined
      return { id: makeId(), kind: 'diaper', start, diaper: status, color, note: joinNotes(rashNote, notes) }
    }

    case 'feed': {
      let method = classified.method
      if (!method) {
        if (leftDurMs > 0 || rightDurMs > 0 || parseSide(`${sideF.value} ${detailF.value}`)) method = 'nursing'
        else if (parseVolumeMl(amountF.value, unitHint, units) || parseMilk(`${subtypeF.value} ${detailF.value} ${typeF.value}`)) method = 'bottle'
        else if (end) method = 'nursing'
        else method = 'solids'
      }
      if (method === 'nursing') {
        const side: 'left' | 'right' | 'both' =
          leftDurMs > 0 && rightDurMs > 0 ? 'both'
          : leftDurMs > 0 ? 'left'
          : rightDurMs > 0 ? 'right'
          : parseSide(`${sideF.value} ${detailF.value} ${subtypeF.value}`) ?? 'both'
        const sideSummary = leftDurMs > 0 && rightDurMs > 0
          ? `Left ${Math.round(leftDurMs / 60_000)}m, Right ${Math.round(rightDurMs / 60_000)}m`
          : undefined
        return { id: makeId(), kind: 'feed', method: 'nursing', start, end, side, note: joinNotes(sideSummary, notes) }
      }
      if (method === 'bottle') {
        const amountMl = parseVolumeMl(amountF.value, unitHint, units)
          ?? parseVolumeMl(detailF.value, unitF.value, units)
        const milk = parseMilk(`${subtypeF.value} ${typeF.value} ${detailF.value} ${filenameCategoryStem(filename)}`)
        return { id: makeId(), kind: 'feed', method: 'bottle', start, end, amountMl, milk, note: cleanText(noteF.value, 4000) }
      }
      const food = cleanText(subtypeF.value && !/^solids?$/i.test(subtypeF.value) ? subtypeF.value : (detailF.value || noteF.value), 200)
      return { id: makeId(), kind: 'feed', method: 'solids', start, end, food, note: joinNotes(amountF.value && `${amountF.value}${unitF.value ? ' ' + unitF.value : ''}`, noteF.value !== food && noteF.value) }
    }

    case 'pump': {
      const leftMl = parseVolumeMl(leftAmtF.value, `${unitF.value} ${leftAmtF.header}`, units) ?? 0
      const rightMl = parseVolumeMl(rightAmtF.value, `${unitF.value} ${rightAmtF.header}`, units) ?? 0
      const totalMl = parseVolumeMl(amountF.value, unitHint, units) ?? parseVolumeMl(detailF.value, unitF.value, units)
      const amountMl = leftMl + rightMl > 0 ? round(leftMl + rightMl, 1) : totalMl
      const side = leftMl > 0 && rightMl > 0 ? 'both' : leftMl > 0 ? 'left' : rightMl > 0 ? 'right' : parseSide(`${sideF.value} ${detailF.value}`)
      return { id: makeId(), kind: 'pump', start, end, amountMl, side, note: cleanText(noteF.value, 4000) }
    }

    case 'growth': {
      let weightG = parseWeightG(weightF.value, `${unitF.value} ${weightF.header}`, units)
      let lengthCm = parseLengthCm(lengthF.value, `${unitF.value} ${lengthF.header}`, units)
      let headCm = parseLengthCm(headF.value, `${unitF.value} ${headF.header}`, units)
      const typeLower = `${typeF.value} ${subtypeF.value}`.toLowerCase()
      if (!weightG && /\bweight\b/.test(typeLower)) weightG = parseWeightG(amountF.value || detailF.value, unitHint, units)
      if (!lengthCm && /\b(?:height|length)\b/.test(typeLower)) lengthCm = parseLengthCm(amountF.value || detailF.value, unitHint, units)
      if (!headCm && /\bhead\b/.test(typeLower)) headCm = parseLengthCm(amountF.value || detailF.value, unitHint, units)
      if (!weightG && !lengthCm && !headCm && amountF.value) {
        if (/\b(?:lbs?|oz|kg|g)\b/i.test(`${amountF.value} ${unitF.value}`)) weightG = parseWeightG(amountF.value, unitHint, units)
        else if (/\b(?:cm|in(?:ches?)?)\b|["″]/i.test(`${amountF.value} ${unitF.value}`)) lengthCm = parseLengthCm(amountF.value, unitHint, units)
      }
      return { id: makeId(), kind: 'growth', start, weightG, lengthCm, headCm, note: cleanText(noteF.value, 4000) }
    }

    case 'temperature': {
      const tempC = parseTempC(tempF.value || amountF.value || detailF.value, `${unitHint} ${tempF.header}`, units)
      return { id: makeId(), kind: 'temperature', start, tempC, note: cleanText(noteF.value, 4000) }
    }

    case 'medicine': {
      const title = cleanText(detailF.value || (subtypeF.value && !/^med/i.test(subtypeF.value) ? subtypeF.value : '') || noteF.value, 200)
      const dose = cleanText(amountF.value ? `${amountF.value}${unitF.value ? ' ' + unitF.value : ''}` : undefined, 200)
      return { id: makeId(), kind: 'medicine', start, title, dose, note: cleanText(noteF.value !== title ? noteF.value : '', 4000) }
    }

    case 'vaccine': {
      const title = cleanText(detailF.value || (subtypeF.value && !/^vacc/i.test(subtypeF.value) ? subtypeF.value : '') || noteF.value, 200)
      const dose = cleanText(amountF.value, 200)
      return { id: makeId(), kind: 'vaccine', start, title, dose, note: cleanText(noteF.value !== title ? noteF.value : '', 4000) }
    }

    case 'visit':
    case 'milestone':
    case 'note': {
      const title = cleanText(detailF.value || (typeF.value && !/^(note|diary|visit|milestone)$/i.test(typeF.value) ? typeF.value : ''), 200)
      return { id: makeId(), kind: classified.kind, start, title, note: cleanText(noteF.value, 4000) }
    }
  }
}

function parseBabyBuddyJsonRecords(
  data: unknown,
  filename: string,
  units: Units,
  makeId: () => string,
): { rows: { child?: string, result: EntryInput | string }[], total: number } {
  const rows: { child?: string, result: EntryInput | string }[] = []
  const convert = (item: Record<string, unknown>, categoryHint: string): { child?: string, result: EntryInput | string } => {
    const str = (v: unknown) => (v == null ? '' : String(v).trim())
    const childVal = item.child != null ? str(item.child) : undefined
    const note = cleanText(item.notes ?? item.note, 4000)

    const wrap = (result: EntryInput | string) => ({ child: childVal || undefined, result })

    if ('wet' in item || 'solid' in item || /change|diaper/i.test(categoryHint)) {
      const start = parseTimestamp(str(item.time ?? item.start))
      if (!start) return wrap('Missing diaper time.')
      const wet = parseBool(item.wet), solid = parseBool(item.solid)
      const diaper: 'wet' | 'dirty' | 'both' | 'dry' = wet && solid ? 'both' : solid ? 'dirty' : wet ? 'wet' : 'dry'
      return wrap({ id: makeId(), kind: 'diaper', start, diaper, color: cleanText(item.color, 200), note })
    }
    if ('method' in item && 'type' in item) {
      const start = parseTimestamp(str(item.start ?? item.time))
      if (!start) return wrap('Missing feeding start.')
      const end = resolveEndTime(start, str(item.end), undefined, parseDurationMs(str(item.duration)))
      const type = str(item.type).toLowerCase()
      const method = str(item.method).toLowerCase()
      if (/solid/.test(type) || /fed/.test(method)) {
        return wrap({ id: makeId(), kind: 'feed', method: 'solids', start, end, food: cleanText(note || 'Solids', 200), note })
      }
      if (/left|right|both/.test(method) && !/bottle/.test(method)) {
        return wrap({ id: makeId(), kind: 'feed', method: 'nursing', start, end, side: parseSide(method) ?? 'both', note })
      }
      return wrap({ id: makeId(), kind: 'feed', method: 'bottle', start, end, amountMl: parseVolumeMl(str(item.amount), '', units), milk: parseMilk(type), note })
    }
    if ('nap' in item || /sleep/i.test(categoryHint)) {
      const start = parseTimestamp(str(item.start))
      if (!start) return wrap('Missing sleep start.')
      const end = resolveEndTime(start, str(item.end), undefined, parseDurationMs(str(item.duration)))
      return wrap({ id: makeId(), kind: 'sleep', start, end, note })
    }
    if (('milestone' in item && 'start' in item) || /tummy/i.test(categoryHint)) {
      const start = parseTimestamp(str(item.start))
      if (!start) return wrap('Missing tummy time start.')
      const end = resolveEndTime(start, str(item.end), undefined, parseDurationMs(str(item.duration)))
      return wrap({ id: makeId(), kind: 'tummy', start, end, note: joinNotes(str(item.milestone), note) })
    }
    if ('temperature' in item) {
      const start = parseTimestamp(str(item.time ?? item.date))
      if (!start) return wrap('Missing temperature time.')
      return wrap({ id: makeId(), kind: 'temperature', start, tempC: parseTempC(str(item.temperature), '', units), note })
    }
    if ('weight' in item || 'height' in item || 'head_circumference' in item) {
      const start = parseTimestamp(str(item.date ?? item.time))
      if (!start) return wrap('Missing growth date.')
      return wrap({
        id: makeId(),
        kind: 'growth',
        start,
        weightG: item.weight != null ? parseWeightG(str(item.weight), '', units) : undefined,
        lengthCm: item.height != null ? parseLengthCm(str(item.height), '', units) : undefined,
        headCm: item.head_circumference != null ? parseLengthCm(str(item.head_circumference), '', units) : undefined,
        note,
      })
    }
    if (/pump/i.test(categoryHint) || ('amount' in item && 'start' in item)) {
      const start = parseTimestamp(str(item.start ?? item.time))
      if (!start) return wrap('Missing pumping time.')
      const end = resolveEndTime(start, str(item.end), undefined, parseDurationMs(str(item.duration)))
      return wrap({ id: makeId(), kind: 'pump', start, end, amountMl: parseVolumeMl(str(item.amount), '', units), note })
    }
    const start = parseTimestamp(str(item.time ?? item.date ?? item.start))
    if (!start) return wrap('Missing timestamp in JSON record.')
    return wrap({ id: makeId(), kind: 'note', start, note })
  }

  const walkArray = (arr: unknown[], hint: string) => {
    for (const item of arr) {
      if (item && typeof item === 'object' && !Array.isArray(item)) {
        rows.push(convert(item as Record<string, unknown>, hint))
      }
    }
  }

  if (Array.isArray(data)) {
    walkArray(data, filename)
  } else if (data && typeof data === 'object') {
    const obj = data as Record<string, unknown>
    if (Array.isArray(obj.results)) {
      walkArray(obj.results, filename)
    } else {
      for (const [key, val] of Object.entries(obj)) {
        if (Array.isArray(val)) walkArray(val, key)
      }
    }
  }
  return { rows, total: rows.length }
}

export function suggestColumnMap(headers: string[]): ColumnMap {
  return {
    type: findHeader(headers, ['activity', 'type', 'category', 'event', 'event type', 'activity type']),
    date: findHeader(headers, ['date', 'start date', 'day']),
    start: findHeader(headers, ['start time', 'starttime', 'start', 'time', 'timestamp', 'date time', 'datetime', 'start date time', 'local start time']),
    end: findHeader(headers, ['end time', 'endtime', 'end', 'stop time', 'end date time']),
    duration: findHeader(headers, [/^duration/, /duration.*min/, 'elapsed']),
    subtype: findHeader(headers, ['subtype', 'sub type', 'status', 'sleep type', 'sleeptype', 'milk', 'method', 'food']),
    amount: findHeader(headers, [/^quantity/, /^amount/, /^volume/, 'totalamount', 'total amount', 'value', 'dose']),
    unit: findHeader(headers, ['unit', 'units']),
    side: findHeader(headers, ['side', 'breast']),
    detail: findHeader(headers, ['extra data', 'text', 'details', 'detail', 'info', 'location', 'title']),
    note: findHeader(headers, ['notes', 'note', 'comments', 'comment', 'memo']),
  }
}

function sameHeaders(a: readonly string[], b: readonly string[]) {
  return a.length === b.length && a.every((v, i) => v === b[i])
}

export function parseImportFiles(files: readonly ImportFile[], options: ParseOptions): ImportPreview {
  const {
    source = 'auto',
    units,
    existing = [],
    mapping,
    child,
    now = Date.now(),
    makeId = () => crypto.randomUUID(),
  } = options

  const seen = new Set(existing.map(entryFingerprint))
  const entries: EntryInput[] = []
  const issues: ImportIssue[] = []
  const detectedSet = new Set<Exclude<ImportSource, 'auto'>>()
  const childrenSet = new Set<string>()
  const counts: Partial<Record<Kind, number>> = {}
  let duplicates = 0
  let totalRows = 0
  let csvHeaders: string[] = []
  let csvFileCount = 0
  let needsMapping = false

  type ParsedRecord = { file: string, row: number, child?: string, parsed: EntryInput | string }
  const parsedRecords: ParsedRecord[] = []

  for (const file of files) {
    const base = file.name.split('/').pop() ?? file.name
    if (!base || base.startsWith('.') || file.name.includes('__MACOSX/')) continue
    const trimmed = file.text.trim()
    if (!trimmed) continue

    const ext = base.includes('.') ? base.slice(base.lastIndexOf('.')).toLowerCase() : ''
    const isJson = ext === '.json' || (!ext && (trimmed.startsWith('{') || trimmed.startsWith('[')))
    if (isJson) {
      try {
        const parsedJson = JSON.parse(trimmed)
        detectedSet.add('baby-buddy')
        const { rows, total } = parseBabyBuddyJsonRecords(parsedJson, base, units, makeId)
        totalRows += total
        rows.forEach((r, idx) => {
          if (r.child) childrenSet.add(r.child)
          parsedRecords.push({ file: base, row: idx + 1, child: r.child, parsed: r.result })
        })
      } catch {
        issues.push({ file: base, row: 1, reason: 'Invalid JSON file.' })
      }
      continue
    }

    const { headers, rows, truncated } = parseCsv(file.text)
    if (!headers.length || !rows.length) continue
    csvFileCount++
    if (!csvHeaders.length) csvHeaders = headers
    totalRows += rows.length
    if (truncated) {
      issues.push({ file: base, row: maxCsvRows + 2, reason: `Only the first ${maxCsvRows.toLocaleString()} rows were read from this file.` })
    }

    const detected = source === 'auto' ? detectCsvSource(headers, base) : source
    detectedSet.add(detected)

    const hasCustomMap = !!mapping && Object.values(mapping).some(Boolean) && sameHeaders(headers, csvHeaders)
    const suggested = suggestColumnMap(headers)
    if (detected === 'generic' && !hasCustomMap && !suggested.start && !suggested.date) {
      needsMapping = true
    }

    const dateOrder = detectDateOrder(rows, headers)
    const childCol = findHeader(headers, ['profile name', 'child', 'child name', 'baby', 'baby name'])
    const fileChild = extractFilenameChild(base)

    for (let i = 0; i < rows.length; i++) {
      const row = rows[i]!
      if (detected === 'hatch' && isHatchSectionBanner(row, headers)) {
        totalRows--
        continue
      }
      const rowNum = i + 2
      const rowChild = (childCol ? row[childCol]?.trim() : '') || fileChild || undefined
      if (rowChild) childrenSet.add(rowChild)

      let parsed: EntryInput | string
      if (hasCustomMap) {
        parsed = parseGenericOrAppRow(row, headers, base, units, dateOrder, makeId, mapping)
      } else if (detected === 'huckleberry') {
        parsed = parseHuckleberryRow(row, headers, units, dateOrder, makeId)
      } else if (detected === 'nara') {
        parsed = parseNaraRow(row, headers, units, dateOrder, makeId)
      } else if (detected === 'hatch') {
        parsed = parseHatchRow(row, headers, units, dateOrder, makeId)
      } else if (detected === 'baby-buddy') {
        parsed = parseBabyBuddyRow(row, headers, base, units, dateOrder, makeId)
      } else {
        parsed = parseGenericOrAppRow(row, headers, base, units, dateOrder, makeId)
      }
      parsedRecords.push({ file: base, row: rowNum, child: rowChild, parsed })
    }
  }

  const children = [...childrenSet].sort((a, b) => a.localeCompare(b))
  const needsChildSelection = children.length > 1 && !child

  for (const record of parsedRecords) {
    if (child && child !== '__all__' && record.child && record.child !== child) continue
    if (typeof record.parsed === 'string') {
      issues.push({ file: record.file, row: record.row, reason: record.parsed })
      continue
    }
    const checked = finalizeEntry(record.parsed, now)
    if (!checked.ok) {
      issues.push({ file: record.file, row: record.row, reason: checked.reason })
      continue
    }
    const fp = entryFingerprint(checked.entry)
    if (seen.has(fp)) {
      duplicates++
      continue
    }
    seen.add(fp)
    entries.push(checked.entry)
    counts[checked.entry.kind] = (counts[checked.entry.kind] ?? 0) + 1
  }

  entries.sort((a, b) => b.start - a.start)
  const dateRange = entries.length
    ? { start: entries[entries.length - 1]!.start, end: entries[0]!.start }
    : undefined

  if (totalRows > 0 && entries.length === 0 && duplicates === 0 && csvHeaders.length > 0 && !needsChildSelection) {
    needsMapping = true
  }

  return {
    entries,
    duplicates,
    issues,
    detectedSources: [...detectedSet],
    counts,
    dateRange,
    totalRows,
    csvHeaders,
    csvFileCount,
    needsMapping,
    children,
    needsChildSelection,
  }
}
