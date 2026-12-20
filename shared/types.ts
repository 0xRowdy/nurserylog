export const kinds = ['feed', 'diaper', 'sleep', 'pump', 'growth', 'milestone', 'visit', 'vaccine', 'medicine', 'temperature', 'note', 'tummy'] as const
export type Kind = typeof kinds[number]
export const timedKinds = ['sleep', 'tummy', 'pump', 'feed'] as const
export const plannedKinds = ['visit', 'vaccine'] as const
export const entryLimits = {
  maxNote: 4000,
  maxText: 200,
  maxFeedIntervalMinutes: 1440,
  plannedThresholdMs: 60_000,
  serverFutureSlackMs: 300_000,
} as const

export type Units = 'us' | 'metric'
export type Baby = { name: string, birthDate: string, units: Units }
export type Member = { id: string, name: string, owner: boolean, revoked?: boolean }
export type FeedTiming = { from: 'start' | 'end', minutes: number }
export type NewbornMode = FeedTiming & { enabled: boolean }

type EntryBase = {
  id: string
  start: number
  note?: string
  photo?: string | null
}
type TimedFields = {
  end?: number
  running?: boolean
}

export type FeedEntryInput = EntryBase & TimedFields & {
  kind: 'feed'
  method: 'nursing' | 'bottle' | 'solids'
  nextFeed?: FeedTiming
  side?: 'left' | 'right' | 'both'
  milk?: 'breast' | 'formula' | 'mixed' | 'other'
  amountMl?: number
  food?: string
  title?: string
}
export type DiaperEntryInput = EntryBase & {
  kind: 'diaper'
  diaper: 'wet' | 'dirty' | 'both' | 'dry'
  color?: string
  title?: string
}
export type SleepEntryInput = EntryBase & TimedFields & {
  kind: 'sleep'
  title?: string
}
export type TummyEntryInput = EntryBase & TimedFields & {
  kind: 'tummy'
  title?: string
}
export type PumpEntryInput = EntryBase & TimedFields & {
  kind: 'pump'
  side?: 'left' | 'right' | 'both'
  amountMl?: number
  title?: string
}
export type GrowthEntryInput = EntryBase & {
  kind: 'growth'
  weightG?: number
  lengthCm?: number
  headCm?: number
  title?: string
}
export type TemperatureEntryInput = EntryBase & {
  kind: 'temperature'
  tempC: number
  title?: string
}
export type MedicineEntryInput = EntryBase & {
  kind: 'medicine'
  title: string
  dose?: string
}
export type VaccineEntryInput = EntryBase & {
  kind: 'vaccine'
  title: string
  dose?: string
}
export type MilestoneEntryInput = EntryBase & {
  kind: 'milestone'
  title?: string
}
export type VisitEntryInput = EntryBase & {
  kind: 'visit'
  title?: string
}
export type NoteEntryInput = EntryBase & {
  kind: 'note'
  title?: string
}

export type EntryInput =
  | FeedEntryInput
  | DiaperEntryInput
  | SleepEntryInput
  | TummyEntryInput
  | PumpEntryInput
  | GrowthEntryInput
  | TemperatureEntryInput
  | MedicineEntryInput
  | VaccineEntryInput
  | MilestoneEntryInput
  | VisitEntryInput
  | NoteEntryInput

export type EntryMeta = {
  author: string
  updatedBy: string
  version: number
  hasPhoto: boolean
}
export type DistributeOmit<T, K extends PropertyKey> = T extends unknown ? Omit<T, K> : never
export type Entry = DistributeOmit<EntryInput, 'photo'> & EntryMeta
export type FeedEntry = Extract<Entry, { kind: 'feed' }>
export type GrowthEntry = Extract<Entry, { kind: 'growth' }>

export type LogEntryInput = EntryInput & { newbornEnabled?: boolean }

export const isRunning = (entry: Entry | EntryInput): boolean => 'running' in entry && !!entry.running

export type State = {
  baby: Baby
  newborn: NewbornMode
  pushEnabled: boolean
  me: Member
  members: Member[]
  entries: Entry[]
  revision: number
}
