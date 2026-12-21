import assert from 'node:assert/strict'
import { test } from 'node:test'
import {
  defaultNewborn, effectiveNewborn, finalizeFeedSchedule,
  isReminderDue, nextFeedAt, prepareFeedWrite, reminderDueAt,
} from '../shared/newborn.ts'
import type { FeedEntryInput } from '../shared/types.ts'

const min = 60_000

test('prepareFeedWrite inherits prior timing for older clients and applies family defaults when enabled', () => {
  const stored = { enabled: true, from: 'start' as const, minutes: 150 }
  const existing: FeedEntryInput = {
    id: 'f1', kind: 'feed', method: 'bottle', amountMl: 60, start: 1000,
    nextFeed: { from: 'end', minutes: 135 },
  }
  // An older client editing without sending nextFeed keeps the entry's existing timing.
  const preparedEdit = prepareFeedWrite({
    entry: { id: 'f1', kind: 'feed', method: 'bottle', amountMl: 60, start: 1000 },
    stored,
    previous: existing,
    priorLatest: existing,
  })
  assert.deepEqual(preparedEdit.entry.nextFeed, { from: 'end', minutes: 135 })
  assert.equal(preparedEdit.settingsToSave, undefined)

  // A shortcut feed logged while newborn mode is on inherits the active schedule.
  const preparedShortcut = prepareFeedWrite({
    entry: { id: 'f2', kind: 'feed', method: 'bottle', amountMl: 90, start: 2000 },
    stored,
    priorLatest: existing,
  })
  assert.deepEqual(preparedShortcut.entry.nextFeed, { from: 'end', minutes: 135 })

  // Explicitly toggling newborn mode returns settingsToSave even if not the latest feed.
  const toggled = prepareFeedWrite({
    entry: { id: 'f0', kind: 'feed', method: 'bottle', amountMl: 60, start: 500 },
    stored: defaultNewborn,
    newbornEnabled: true,
  })
  assert.deepEqual(toggled.settingsToSave, { enabled: true, from: 'start', minutes: 120 })
  assert.deepEqual(toggled.entry.nextFeed, { from: 'start', minutes: 120 })
})

test('finalizeFeedSchedule backfills a pre-newborn feed so deleting the newer feed restores its deadline', () => {
  const stored = { enabled: true, from: 'start' as const, minutes: 120 }
  const preNewborn: FeedEntryInput = { id: 'old', kind: 'feed', method: 'bottle', amountMl: 60, start: 1000 }
  const newest: FeedEntryInput = {
    id: 'new', kind: 'feed', method: 'bottle', amountMl: 60, start: 2000,
    nextFeed: { from: 'end', minutes: 90 },
  }
  const finalized = finalizeFeedSchedule({ entry: newest, stored, priorLatest: preNewborn, isNewest: true })
  assert.deepEqual(finalized.backfillPriorFeed?.nextFeed, { from: 'start', minutes: 120 })
  assert.deepEqual(finalized.settingsToSave, { enabled: true, from: 'end', minutes: 90 })
  // If newest is later deleted, effectiveNewborn falls back to the backfilled prior feed.
  assert.deepEqual(effectiveNewborn(finalized.settingsToSave!, finalized.backfillPriorFeed), { enabled: true, from: 'start', minutes: 120 })

  // An earlier feed does not replace the family default or backfill anything.
  const earlier = finalizeFeedSchedule({ entry: newest, stored, priorLatest: preNewborn, isNewest: false })
  assert.deepEqual(earlier, {})
})

test('nextFeedAt and reminderDueAt enforce newborn precedence, running timers, and grace windows', () => {
  const start = 10_000_000
  assert.equal(nextFeedAt({ from: 'end', minutes: 120 }, { start, running: true }), undefined)
  assert.equal(nextFeedAt({ from: 'start', minutes: 120 }, { start, running: true }), start + 120 * min)
  assert.equal(nextFeedAt({ from: 'end', minutes: 90 }, { start, end: start + 15 * min }), start + 105 * min)

  const sharedDue = reminderDueAt({
    kind: 'feed',
    newborn: { enabled: true, due: start + 120 * min },
    lastCare: { start, end: null, running: false },
    deviceMinutes: 30,
  })
  assert.equal(sharedDue, start + 120 * min)

  const personalDiaperDue = reminderDueAt({
    kind: 'diaper',
    newborn: { enabled: true, due: start + 120 * min },
    lastCare: { start, end: null, running: false },
    deviceMinutes: 60,
  })
  assert.equal(personalDiaperDue, start + 60 * min)

  assert.equal(reminderDueAt({
    kind: 'feed',
    newborn: { enabled: false },
    lastCare: { start, end: null, running: true },
    deviceMinutes: 30,
  }), undefined)

  assert.equal(isReminderDue(start + 60 * min, start, start + 60 * min), true)
  assert.equal(isReminderDue(start + 60 * min, start + 60 * min, start + 61 * min), false)
  assert.equal(isReminderDue(start + 60 * min, start, start + 76 * min), false)
})
