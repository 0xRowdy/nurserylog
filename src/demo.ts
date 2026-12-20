import type { DistributeOmit, Entry, EntryInput, State } from '../shared/types.ts'
import { dateKey } from '../shared/format.ts'
import { localDay } from '../shared/analytics.ts'
import { defaultNewborn } from '../shared/newborn.ts'

export function demoState(now: number): State {
  const members = [{id: '1', name: 'Sam', owner: true}, {id: '2', name: 'Alex', owner: false}]
  const entries: Entry[] = []
  function add(ago: number, data: DistributeOmit<EntryInput, 'id' | 'start' | 'photo'>, minutes?: number) {
    const author = entries.length % 3 ? '1' : '2'
    const start = now - ago * 60_000
    entries.push({ id: crypto.randomUUID(), author, updatedBy: author, version: 1, start,
      ...(minutes ? {end: start + minutes * 60_000} : {}), ...data, hasPhoto: false } as Entry)
  }
  for (let i = 0; i < 7; ++i) {
    const day = 1440 * i
    for (let j = 0; j < 8; ++j) {
      const mins = day + j * 180
      add(mins + 109, {kind: 'sleep'}, 68 + (i + j * 3) % 25)
      add(mins + 11, j % 2 ? {kind: 'feed', method:'nursing', side: j % 4 === 1 ? 'left' : 'right'} :
        {kind: 'feed', method: 'bottle', milk: 'breast', amountMl: 74 + (i + j) % 4 * 5}, j % 2 ? 9 : undefined)
      if (j !== 5) add(mins + 27, {kind:'diaper', diaper: j % 3 ? 'wet' : 'both'})
    }
    add(day + 151, {kind:'pump', side:'both', amountMl: 88 + i}, 15)
  }
  add(6, {kind:'note', note:'Fresh bottles are on the top shelf.'})
  add(185, {kind:'milestone', title:'First walk outside', note:'Slept most of the way around the park.'})
  add(1580, {kind:'visit', title:'Well-baby checkup', note:'Bring the growth chart next time.'})
  for (let week = 0; week < 5; ++week) {
    add(1590 + week * 7 * 1440, {kind:'growth', weightG: 4490 - 195 * week, lengthCm: 55 - week, headCm: 37 - .65 * week})
  }
  return { baby: {name: 'Riley', birthDate: dateKey(localDay(now, -37)), units: 'us'}, members, me: members[0],
    entries: entries.sort((a,b) => b.start - a.start), newborn: defaultNewborn, pushEnabled: false, revision: 0 }
}
