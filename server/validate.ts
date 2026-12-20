import { entryLimits, kinds, plannedKinds, timedKinds } from '../shared/types.ts'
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

export function validateEntry(input: Record<string, unknown>, retainingPhoto: boolean): { entry: EntryInput, photo: Buffer | null | undefined } {
  const kind = option(input.kind, kinds, 'an activity')
  const { id, running, end, start } = input
  check(typeof id === 'string' && /^[\da-f]{8}-(?:[\da-f]{4}-){3}[\da-f]{12}$/i.test(id), 'Invalid entry ID.')
  const latest = (plannedKinds as readonly string[]).includes(kind) ? Date.UTC(2100, 0) : Date.now() + entryLimits.serverFutureSlackMs
  const timestamp = (v: unknown) => {
    check(Number.isSafeInteger(v), 'Check the date and time.')
    return number(v, 'the date and time', latest, Date.UTC(1900, 0))
  }
  const startTime = timestamp(start)
  if (input.newbornEnabled !== undefined) {
    check(kind === 'feed' && typeof input.newbornEnabled === 'boolean', 'Invalid newborn mode setting.')
  }
  let nextFeed: { from: 'start' | 'end', minutes: number } | undefined
  if (input.nextFeed !== undefined) {
    const { from, minutes } = object(input.nextFeed)
    check(kind === 'feed' && Number.isSafeInteger(minutes), 'Choose a whole number of minutes for the next feed.')
    nextFeed = {
      from: option(from, ['start', 'end'], 'when to start counting'),
      minutes: number(minutes, `the time until the next feed (1–${entryLimits.maxFeedIntervalMinutes} minutes)`, entryLimits.maxFeedIntervalMinutes)
    }
  }
  check(running === undefined || typeof running === 'boolean', 'Invalid timer state.')
  const timer: { running?: boolean, end?: number } = {}
  if (running || end !== undefined) {
    check((timedKinds as readonly string[]).includes(kind), 'This activity has no timer.')
    if (running) {
      check(end === undefined, 'A running timer cannot have an end time.')
      timer.running = true
    } else {
      timer.end = timestamp(end)
      check(timer.end > startTime, 'End time must be after start time.')
    }
  }
  function text(key: 'note' | 'title' | 'dose' | 'color' | 'food') {
    const value = input[key]
    if (value !== undefined && value !== '') return required(value, key, key === 'note' ? entryLimits.maxNote : entryLimits.maxText)
    return undefined
  }
  const note = text('note')
  const title = text('title')
  const photo = input.photo == null ? input.photo : jpeg(input.photo)
  const timed = Boolean(timer.running || timer.end !== undefined)
  const base = { id, start: startTime, ...(note !== undefined ? { note } : {}), ...(title !== undefined ? { title } : {}) }

  let entry: EntryInput
  switch (kind) {
    case 'feed': {
      const method = option(input.method, ['nursing', 'bottle', 'solids'], 'a feeding method')
      const feed: Extract<EntryInput, { kind: 'feed' }> = { ...base, ...timer, kind, method, ...(nextFeed ? { nextFeed } : {}) }
      if (method === 'nursing') {
        feed.side = option(input.side, ['left', 'right', 'both'], 'a side')
        check(timed, 'Enter a nursing duration or start the timer.')
      } else if (method === 'bottle') {
        feed.amountMl = number(input.amountMl, 'the bottle amount', 5000)
        if (input.milk !== undefined) feed.milk = option(input.milk, ['breast', 'formula', 'mixed', 'other'], 'a milk type')
      } else {
        feed.food = required(input.food, 'a food', entryLimits.maxText)
      }
      entry = feed
      break
    }
    case 'diaper': {
      const color = text('color')
      entry = { ...base, kind, diaper: option(input.diaper, ['wet', 'dirty', 'both', 'dry'], 'a diaper type'), ...(color !== undefined ? { color } : {}) }
      break
    }
    case 'sleep':
    case 'tummy':
      check(timed, 'Enter a duration or start the timer.')
      entry = { ...base, ...timer, kind }
      break
    case 'pump': {
      const pump: Extract<EntryInput, { kind: 'pump' }> = { ...base, ...timer, kind }
      if (input.side !== undefined) pump.side = option(input.side, ['left', 'right', 'both'], 'a side')
      if (input.amountMl !== undefined) pump.amountMl = number(input.amountMl, 'the pumped amount', 5000)
      check(timed || pump.amountMl, 'Enter a pumping amount or duration.')
      entry = pump
      break
    }
    case 'growth': {
      const growth: Extract<EntryInput, { kind: 'growth' }> = { ...base, kind }
      if (input.weightG !== undefined) growth.weightG = number(input.weightG, 'the weight', 250_000)
      if (input.lengthCm !== undefined) growth.lengthCm = number(input.lengthCm, 'the length', 300)
      if (input.headCm !== undefined) growth.headCm = number(input.headCm, 'the head size', 150)
      check(growth.weightG || growth.lengthCm || growth.headCm, 'Enter at least one measurement.')
      entry = growth
      break
    }
    case 'temperature':
      entry = { ...base, kind, tempC: number(input.tempC, 'the temperature', 55, 10) }
      break
    case 'medicine':
    case 'vaccine': {
      check(title, 'Enter a name.')
      const dose = text('dose')
      entry = { ...base, kind, title, ...(dose !== undefined ? { dose } : {}) }
      break
    }
    case 'milestone':
    case 'visit':
    case 'note':
      check(title || note || photo || retainingPhoto, 'Enter a title or note, or add a photo.')
      entry = { ...base, kind }
      break
  }
  return { entry, photo }
}
