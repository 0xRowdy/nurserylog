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

export type EntryInput = {
  id: string
  kind: Kind
  start: number
  end?: number
  running?: boolean
  note?: string
  method?: 'nursing' | 'bottle' | 'solids'
  nextFeed?: FeedTiming
  side?: 'left' | 'right' | 'both'
  milk?: 'breast' | 'formula' | 'mixed' | 'other'
  amountMl?: number
  food?: string
  diaper?: 'wet' | 'dirty' | 'both' | 'dry'
  color?: string
  weightG?: number
  lengthCm?: number
  headCm?: number
  title?: string
  dose?: string
  tempC?: number
  photo?: string | null
}

export type EntryMeta = {
  author: string
  updatedBy: string
  version: number
  hasPhoto: boolean
}
export type DistributeOmit<T, K extends PropertyKey> = T extends unknown ? Omit<T, K> : never
export type Entry = Omit<EntryInput, 'photo'> & EntryMeta
export type FeedEntryInput = EntryInput & { kind: 'feed' }
export type FeedEntry = Entry & { kind: 'feed' }
export type GrowthEntry = Entry & { kind: 'growth' }
export type LogEntryInput = EntryInput & { newbornEnabled?: boolean }

export const isRunning = (entry: Entry | EntryInput): boolean => !!entry.running

export type State = {
  baby: Baby
  newborn: NewbornMode
  pushEnabled: boolean
  me: Member
  members: Member[]
  entries: Entry[]
  revision: number
}

export type BackupStatus = {
  configured: boolean
  separateDevice: boolean
  destinationReady: boolean
  schedule: string | null
  retentionDays: number
  running: boolean
  lastAttemptAt: number | null
  lastSuccessAt: number | null
  lastFailureAt: number | null
  lastError: string | null
  lastSizeBytes: number | null
  snapshotCount: number
}
