import { kinds } from '../shared/types.ts'
import type { Baby, EntryInput } from '../shared/types.ts'

export class ApiError extends Error {
  status: number
  constructor(status: number, message: string) {
    super(message)
    this.status = status
  }
}

export function check(valid: unknown, message: string, status = 400): asserts valid {
  if (!valid) throw new ApiError(status, message)
}

export function object(value: unknown): Record<string, unknown> {
  check(value && typeof value === 'object' && !Array.isArray(value), 'Expected a JSON object.')
  return value as Record<string, unknown>
}

export function required(value: unknown, label: string, limit = 60): string {
  check(typeof value === 'string' && value.trim(), `Enter ${label}.`)
  check(value.trim().length <= limit && !value.includes('\0'), `Use up to ${limit} characters for ${label}.`)
  return value.trim()
}

function option<const T extends string>(value: unknown, choices: readonly T[], label: string): T {
  check(choices.some(choice => choice === value), `Choose ${label}.`)
  return value as T
}

export function babyProfile(input: unknown): Baby {
  const { name, birthDate, units } = object(input)
  check(typeof birthDate === 'string' && /^\d{4}-\d\d-\d\d$/.test(birthDate)
    && Date.parse(birthDate) >= Date.UTC(1900, 0) && Date.parse(birthDate) <= Date.now() + 14 * 3600_000
    && new Date(birthDate).toISOString().slice(0, 10) === birthDate, 'Enter a valid birth date.')
  return { name: required(name, 'a baby name'), birthDate, units: option(units, ['us', 'metric'], 'display units') }
}

function number(value: unknown, label: string, max: number, min = 0): number {
  check(typeof value === 'number' && Number.isFinite(value) && value > min && value <= max, `Check ${label}.`)
  return value
}

function jpeg(value: unknown): Buffer {
  const prefix = 'data:image/jpeg;base64,'
  check(typeof value === 'string' && value.startsWith(prefix), 'Choose a JPEG photo.')
  const encoded = value.slice(prefix.length)
  const image = Buffer.from(encoded, 'base64')
  check(image.length <= 3 * 1024 * 1024, 'Photos must be under 3 MB.', 413)
  check(image.length > 10 && image.toString('base64') === encoded && image[0] === 255 && image[1] === 216
    && image[2] === 255 && image.at(-2) === 255 && image.at(-1) === 217, 'Choose a valid JPEG photo.')
  return image
}

export function validateEntry(input: Record<string, unknown>, retainingPhoto: boolean) {
  const kind = option(input.kind, kinds, 'an activity')
  const { id, running, end, start } = input
  check(typeof id === 'string' && /^[\da-f]{8}-(?:[\da-f]{4}-){3}[\da-f]{12}$/i.test(id), 'Invalid entry ID.')
  const latest = kind === 'visit' || kind === 'vaccine' ? Date.UTC(2100, 0) : Date.now() + 300_000
  const timestamp = (v: unknown) => {
    check(Number.isSafeInteger(v), 'Check the date and time.')
    return number(v, 'the date and time', latest, Date.UTC(1900, 0))
  }
  const entry: EntryInput = { id, kind, start: timestamp(start) }
  if (input.newbornEnabled !== undefined) {
    check(kind === 'feed' && typeof input.newbornEnabled === 'boolean', 'Invalid newborn mode setting.')
  }
  if (input.nextFeed !== undefined) {
    const { from, minutes } = object(input.nextFeed)
    check(kind === 'feed' && Number.isSafeInteger(minutes), 'Choose a whole number of minutes for the next feed.')
    entry.nextFeed = {
      from: option(from, ['start', 'end'], 'when to start counting'),
      minutes: number(minutes, 'the time until the next feed (1–1440 minutes)', 1440)
    }
  }
  check(running === undefined || typeof running === 'boolean', 'Invalid timer state.')
  if (running || end !== undefined) {
    check(['sleep', 'tummy', 'pump', 'feed'].includes(kind), 'This activity has no timer.')
    if (running) {
      check(end === undefined, 'A running timer cannot have an end time.')
      entry.running = true
    } else {
      entry.end = timestamp(end)
      check(entry.end > entry.start, 'End time must be after start time.')
    }
  }
  function text(key: 'note' | 'title' | 'dose' | 'color' | 'food') {
    const value = input[key]
    if (value !== undefined && value !== '') entry[key] = required(value, key, key === 'note' ? 4000 : 200)
  }
  text('note')
  text('title')
  const photo = input.photo == null ? input.photo : jpeg(input.photo)
  const timed = entry.running || entry.end !== undefined
  switch (kind) {
    case 'feed':
      entry.method = option(input.method, ['nursing', 'bottle', 'solids'], 'a feeding method')
      if (entry.method === 'nursing') {
        entry.side = option(input.side, ['left', 'right', 'both'], 'a side')
        check(timed, 'Enter a nursing duration or start the timer.')
      } else if (entry.method === 'bottle') {
        entry.amountMl = number(input.amountMl, 'the bottle amount', 5000)
        if (input.milk !== undefined) entry.milk = option(input.milk, ['breast', 'formula', 'mixed', 'other'], 'a milk type')
      } else {
        entry.food = required(input.food, 'a food', 200)
      }
      break
    case 'diaper':
      entry.diaper = option(input.diaper, ['wet', 'dirty', 'both', 'dry'], 'a diaper type')
      text('color')
      break
    case 'sleep':
    case 'tummy':
      check(timed, 'Enter a duration or start the timer.')
      break
    case 'pump':
      if (input.side !== undefined) entry.side = option(input.side, ['left', 'right', 'both'], 'a side')
      if (input.amountMl !== undefined) entry.amountMl = number(input.amountMl, 'the pumped amount', 5000)
      check(timed || entry.amountMl, 'Enter a pumping amount or duration.')
      break
    case 'growth':
      if (input.weightG !== undefined) entry.weightG = number(input.weightG, 'the weight', 250_000)
      if (input.lengthCm !== undefined) entry.lengthCm = number(input.lengthCm, 'the length', 300)
      if (input.headCm !== undefined) entry.headCm = number(input.headCm, 'the head size', 150)
      check(entry.weightG || entry.lengthCm || entry.headCm, 'Enter at least one measurement.')
      break
    case 'temperature':
      entry.tempC = number(input.tempC, 'the temperature', 55, 10)
      break
    case 'medicine':
    case 'vaccine':
      check(entry.title, 'Enter a name.')
      text('dose')
      break
    case 'milestone':
    case 'visit':
    case 'note':
      check(entry.title || entry.note || photo || retainingPhoto, 'Enter a title or note, or add a photo.')
      break
  }
  return { entry, photo }
}
