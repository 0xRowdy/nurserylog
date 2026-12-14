export const kinds = ['feed', 'diaper', 'sleep', 'pump', 'growth', 'milestone', 'visit', 'vaccine', 'medicine', 'temperature', 'note', 'tummy'] as const
export type Kind = typeof kinds[number]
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
export type Entry = Omit<EntryInput, 'photo'> & {
  author: string
  updatedBy: string
  version: number
  hasPhoto: boolean
}
export type State = {
  baby: Baby
  newborn: NewbornMode
  pushEnabled: boolean
  me: Member
  members: Member[]
  entries: Entry[]
  revision: number
}
