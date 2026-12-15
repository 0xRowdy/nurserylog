import assert from 'node:assert/strict'
import { test } from 'node:test'
import { detectCsvSource, parseCsv, parseImportFiles } from '../shared/import.ts'
import { validateEntry } from '../server/validate.ts'
import type { EntryInput } from '../shared/types.ts'

const now = Date.UTC(2026, 6, 1, 12, 0, 0)

function assertAllValid(entries: EntryInput[]) {
  for (const entry of entries) {
    assert.doesNotThrow(() => validateEntry(entry as unknown as Record<string, unknown>, false), `Invalid entry: ${JSON.stringify(entry)}`)
  }
}

test('Huckleberry CSV parses polymorphic columns across all care categories and skips duplicates', () => {
  const csv = [
    'Type,Start,End,Duration,Start Condition,Start Location,End Condition,Notes',
    'Sleep,2026-06-20 09:00,2026-06-20 10:15,01:15,Drowsy,Crib,Happy,Good morning nap',
    'Feed,2026-06-20 08:00,2026-06-20 08:15,00:15,00:08R,Breast,00:07L,Great latch',
    'Feed,2026-06-20 11:00,2026-06-20 11:00,,Formula,Bottle,4oz,Finished all',
    'Feed,2026-06-20 13:00,2026-06-20 13:10,00:10,Breast Milk,Bottle,120ml,',
    'Solids,2026-06-20 12:00,2026-06-20 12:20,00:20,Avocado mash,High chair,Loved it,First taste',
    'Diaper,2026-06-20 10:30,,Yellow,Soft,,Both,Heavy diaper',
    'Pump,2026-06-20 07:00,2026-06-20 07:20,00:20,2.5oz L,,3oz R,Morning pump',
    'Growth,2026-06-20 14:00,,,10 lb 4 oz,22 in,38 cm,Pediatric check',
    'Meds,2026-06-20 15:00,,,2.5ml,Vitamin D,,Daily drops',
    'Temp,2026-06-20 16:00,,,98.6F,Axillary,,Normal',
    'Tummy Time,2026-06-20 16:30,2026-06-20 16:40,00:10,,,,Held head up well',
    'Sleep,2026-06-20 17:00,,,,,,Missing end time should be skipped',
  ].join('\n')

  const preview = parseImportFiles([{ name: 'huckleberry.csv', text: csv }], { units: 'us', now })
  assert.deepEqual(preview.detectedSources, ['huckleberry'])
  assert.equal(preview.entries.length, 11)
  assert.equal(preview.issues.length, 1)
  assert.match(preview.issues[0]!.reason, /duration|end time/i)
  assertAllValid(preview.entries)

  const byKind = (kind: EntryInput['kind']) => preview.entries.filter(e => e.kind === kind)
  const feeds = byKind('feed')
  assert.equal(feeds.length, 4)

  const nursing = feeds.find(f => f.method === 'nursing')!
  assert.equal(nursing.side, 'both')
  assert.equal((nursing.end! - nursing.start) / 60_000, 15)
  assert.match(nursing.note!, /Left 7m, Right 8m/)

  const formulaBottle = feeds.find(f => f.method === 'bottle' && f.milk === 'formula')!
  assert.equal(Math.round(formulaBottle.amountMl!), 118)

  const bmBottle = feeds.find(f => f.method === 'bottle' && f.milk === 'breast')!
  assert.equal(bmBottle.amountMl, 120)

  const solids = feeds.find(f => f.method === 'solids')!
  assert.equal(solids.food, 'Avocado mash')

  const diaper = byKind('diaper')[0]!
  assert.equal(diaper.diaper, 'both')
  assert.equal(diaper.color, 'Yellow')

  const pump = byKind('pump')[0]!
  assert.equal(pump.side, 'both')
  assert.equal(Math.round(pump.amountMl!), 163)

  const growth = byKind('growth')[0]!
  assert.equal(Math.round(growth.weightG!), 4649)
  assert.equal(growth.lengthCm, 55.88)
  assert.equal(growth.headCm, 38)

  const med = byKind('medicine')[0]!
  assert.equal(med.title, 'Vitamin D')
  assert.equal(med.dose, '2.5ml')

  const temp = byKind('temperature')[0]!
  assert.equal(temp.tempC, 37)

  const tummy = byKind('tummy')[0]!
  assert.equal((tummy.end! - tummy.start) / 60_000, 10)

  // Re-importing against existing entries skips every single entry as duplicate
  const second = parseImportFiles([{ name: 'huckleberry.csv', text: csv }], { units: 'us', existing: preview.entries, now })
  assert.equal(second.entries.length, 0)
  assert.equal(second.duplicates, 11)
})

test('Baby Connect CSV parses Activity, Extra data, Quantity and multi-category logs', () => {
  const csv = [
    'Activity,Start Time,End Time,Duration (min),Quantity,Extra data,Text,Notes,Caregiver',
    'Sleep,2026-06-21 13:00,2026-06-21 14:30,90,,,Afternoon nap,Slept soundly,Alex',
    'Nursing,2026-06-21 08:00,2026-06-21 08:12,12,,Left,,Calm feed,Alex',
    'Bottle,2026-06-21 10:30,,,4.5,oz formula,,,Sam',
    'Diaper,2026-06-21 11:00,,,,Wet & Dirty,Yellow,,Sam',
    'Pump,2026-06-21 06:30,2026-06-21 06:45,15,150,ml both,,,Alex',
    'Weight,2026-06-21 09:00,,,5.2,kg,,,Alex',
    'Temperature,2026-06-21 12:00,,,37.2,C,,,Sam',
    'Medicine,2026-06-21 12:15,,,2 ml,Tylenol,,,Sam',
    'Vaccine,2026-06-21 15:00,,,,DTaP,,2-month visit,Alex',
    'Doctor Visit,2026-06-21 15:00,,,,Well-child check,,Growing well,Alex',
    'Milestone,2026-06-21 16:00,,,,First social smile,,Smiled at breakfast,Alex',
  ].join('\n')

  const preview = parseImportFiles([{ name: 'babyconnect_export.csv', text: csv }], { units: 'metric', now })
  assert.deepEqual(preview.detectedSources, ['baby-connect'])
  assert.equal(preview.entries.length, 11)
  assert.equal(preview.issues.length, 0)
  assertAllValid(preview.entries)

  const bottle = preview.entries.find(e => e.kind === 'feed' && e.method === 'bottle')!
  assert.equal(bottle.milk, 'formula')
  assert.equal(Math.round(bottle.amountMl!), 133)

  const nursing = preview.entries.find(e => e.kind === 'feed' && e.method === 'nursing')!
  assert.equal(nursing.side, 'left')

  const growth = preview.entries.find(e => e.kind === 'growth')!
  assert.equal(growth.weightG, 5200)

  const pump = preview.entries.find(e => e.kind === 'pump')!
  assert.equal(pump.amountMl, 150)
  assert.equal(pump.side, 'both')
})

test('Sprout Baby unified and per-category CSVs parse overnight sleep, feeds, diapers and pumping', () => {
  const files = [
    {
      name: 'feeding.csv',
      text: [
        'Date,Time,Type,Subtype,Amount,Unit,DurationMinutes,Side,Notes',
        '2026-06-01,06:30:00,Breast,Nursing,,,14,Left,"Fell asleep near the end"',
        '2026-06-01,09:15:00,Bottle,Formula,4.0,oz,,,"Similac sensitive"',
        '2026-06-01,12:00:00,Solids,Puree,2.0,oz,,,"Avocado and banana"',
      ].join('\n'),
    },
    {
      name: 'sleep.csv',
      text: [
        'Date,StartTime,EndTime,DurationMinutes,SleepType,Location,Notes',
        '2026-06-01,19:30:00,06:00:00,630,Night,Crib,"Woke up once"',
      ].join('\n'),
    },
    {
      name: 'diaper.csv',
      text: [
        'Date,Time,Status,RashPresent,Notes',
        '2026-06-01,06:45:00,Mixed,True,"Applied cream"',
      ].join('\n'),
    },
    {
      name: 'pumping.csv',
      text: [
        'Date,StartTime,DurationMinutes,LeftAmount,RightAmount,TotalAmount,Unit,Notes',
        '2026-06-01,07:00:00,15,2.5,3.0,5.5,oz,"Electric pump"',
      ].join('\n'),
    },
  ]

  const preview = parseImportFiles(files, { units: 'us', now })
  assert.equal(preview.entries.length, 6)
  assert.equal(preview.issues.length, 0)
  assertAllValid(preview.entries)

  const sleep = preview.entries.find(e => e.kind === 'sleep')!
  assert.equal((sleep.end! - sleep.start) / 60_000, 630)

  const diaper = preview.entries.find(e => e.kind === 'diaper')!
  assert.equal(diaper.diaper, 'both')
  assert.match(diaper.note!, /Diaper rash/)

  const pump = preview.entries.find(e => e.kind === 'pump')!
  assert.equal(pump.side, 'both')
  assert.equal(Math.round(pump.amountMl!), 163)
})

test('Cubtale CSV parses standard headers and supports custom column mapping override', () => {
  const standardCsv = [
    'Category,Start Time,End Time,Duration,Amount,Unit,Details,Notes',
    'Sleep,2026-06-15 13:00,2026-06-15 14:00,60,,,Nap,In bassinet',
    'Bottle,2026-06-15 15:00,,,110,ml,Breast Milk,Took well',
    'Diaper,2026-06-15 15:30,,,,,Wet,Clean change',
  ].join('\n')
  const preview = parseImportFiles([{ name: 'cubtale_all_logs.csv', text: standardCsv }], { units: 'metric', now })
  assert.deepEqual(preview.detectedSources, ['cubtale'])
  assert.equal(preview.entries.length, 3)
  assertAllValid(preview.entries)

  // Custom / unfamiliar column names trigger needsMapping, and manual ColumnMap resolves them cleanly
  const customCsv = [
    'EventKind,WhenStarted,MinutesSpent,VolMl,Memo',
    'Sleep,2026-06-16 09:00,45,,Morning rest',
    'Bottle,2026-06-16 10:00,,90,Breast milk bottle',
  ].join('\n')
  const unmapped = parseImportFiles([{ name: 'cubtale_custom.csv', text: customCsv }], { units: 'metric', now })
  assert.equal(unmapped.needsMapping, true)
  assert.deepEqual(unmapped.csvHeaders, ['EventKind', 'WhenStarted', 'MinutesSpent', 'VolMl', 'Memo'])

  const mapped = parseImportFiles([{ name: 'cubtale_custom.csv', text: customCsv }], {
    units: 'metric',
    now,
    mapping: {
      type: 'EventKind',
      start: 'WhenStarted',
      duration: 'MinutesSpent',
      amount: 'VolMl',
      note: 'Memo',
    },
  })
  assert.equal(mapped.entries.length, 2)
  assert.equal(mapped.issues.length, 0)
  assertAllValid(mapped.entries)
})

test('Nara Baby wide prefixed CSV parses all activity categories accurately', () => {
  const headers = [
    'Profile Name', 'Type', 'Start Date/time', 'Start Date/time (Epoch)', 'Note',
    '[Breastfeed] Left Duration (Seconds)', '[Breastfeed] Right Duration (Seconds)',
    '[Bottle] Volume', '[Bottle] Unit', '[Bottle] Type',
    '[Sleep] Duration (Seconds)',
    '[Diaper] Type', '[Diaper] Color',
    '[Pump] Left Volume', '[Pump] Right Volume', '[Pump] Unit',
    '[Growth] Weight', '[Growth] Height', '[Growth] Head Circumference',
    '[Temperature] Temperature',
  ]
  const row = (fields: Record<string, string>) => headers.map(h => fields[h] ?? '').join(',')
  const csv = [
    headers.join(','),
    row({ 'Profile Name': 'Sam', Type: 'Breastfeed', 'Start Date/time': '2026-06-10 08:00:00', 'Start Date/time (Epoch)': '1781078400', Note: 'Morning feed', '[Breastfeed] Left Duration (Seconds)': '420', '[Breastfeed] Right Duration (Seconds)': '480' }),
    row({ 'Profile Name': 'Sam', Type: 'Bottle', 'Start Date/time': '2026-06-10 11:00:00', 'Start Date/time (Epoch)': '1781089200', Note: 'Warm bottle', '[Bottle] Volume': '120', '[Bottle] Unit': 'ml', '[Bottle] Type': 'Formula' }),
    row({ 'Profile Name': 'Sam', Type: 'Sleep', 'Start Date/time': '2026-06-10 12:30:00', 'Start Date/time (Epoch)': '1781094600', Note: 'Nap', '[Sleep] Duration (Seconds)': '3600' }),
    row({ 'Profile Name': 'Sam', Type: 'Diaper', 'Start Date/time': '2026-06-10 13:45:00', 'Start Date/time (Epoch)': '1781099100', '[Diaper] Type': 'Dirty', '[Diaper] Color': 'Mustard' }),
    row({ 'Profile Name': 'Sam', Type: 'Pump', 'Start Date/time': '2026-06-10 15:00:00', 'Start Date/time (Epoch)': '1781103600', '[Pump] Left Volume': '60', '[Pump] Right Volume': '75', '[Pump] Unit': 'ml' }),
    row({ 'Profile Name': 'Sam', Type: 'Growth', 'Start Date/time': '2026-06-10 16:00:00', 'Start Date/time (Epoch)': '1781107200', '[Growth] Weight': '4.8 kg', '[Growth] Height': '55 cm', '[Growth] Head Circumference': '37.5 cm' }),
    row({ 'Profile Name': 'Sam', Type: 'Temperature', 'Start Date/time': '2026-06-10 17:00:00', 'Start Date/time (Epoch)': '1781110800', '[Temperature] Temperature': '36.9 C' }),
  ].join('\n')

  const preview = parseImportFiles([{ name: 'nara_export.csv', text: csv }], { units: 'metric', now })
  assert.deepEqual(preview.detectedSources, ['nara'])
  assert.equal(preview.entries.length, 7)
  assert.equal(preview.issues.length, 0)
  assertAllValid(preview.entries)

  const nursing = preview.entries.find(e => e.kind === 'feed' && e.method === 'nursing')!
  assert.equal(nursing.side, 'both')
  assert.equal((nursing.end! - nursing.start) / 1000, 900)

  const pump = preview.entries.find(e => e.kind === 'pump')!
  assert.equal(pump.amountMl, 135)
  assert.equal(pump.side, 'both')

  const growth = preview.entries.find(e => e.kind === 'growth')!
  assert.equal(growth.weightG, 4800)
  assert.equal(growth.lengthCm, 55)
  assert.equal(growth.headCm, 37.5)
})

test('Baby Tracker (Nighp) multi-file CSVs infer categories from filenames and unit headers', () => {
  const files = [
    { name: 'Robin_sleep.csv', text: 'Baby,Time,Duration(minutes),Note\nRobin,6/18/2026 9:00 AM,55,Good nap' },
    { name: 'Robin_diaper.csv', text: 'Baby,Time,Status,Note\nRobin,6/18/2026 10:05 AM,Wet,Light' },
    { name: 'Robin_nursing.csv', text: 'Baby,Time,Left duration(min),Right duration(min),Note\nRobin,6/18/2026 7:30 AM,10,0,Left only' },
    { name: 'Robin_formula.csv', text: 'Baby,Time,Quantity(oz),Note\nRobin,6/18/2026 11:30 AM,3.5,Finished' },
    { name: 'Robin_pumped.csv', text: 'Baby,Time,Duration(minutes),Quantity(ml),Note\nRobin,6/18/2026 6:00 AM,15,120,' },
    { name: '__MACOSX/._Robin_sleep.csv', text: 'ignored macOS metadata' },
  ]

  const preview = parseImportFiles(files, { units: 'us', now })
  assert.deepEqual(preview.detectedSources, ['baby-tracker'])
  assert.equal(preview.entries.length, 5)
  assert.equal(preview.issues.length, 0)
  assertAllValid(preview.entries)

  const nursing = preview.entries.find(e => e.kind === 'feed' && e.method === 'nursing')!
  assert.equal(nursing.side, 'left')
  assert.equal((nursing.end! - nursing.start) / 60_000, 10)

  const formula = preview.entries.find(e => e.kind === 'feed' && e.method === 'bottle')!
  assert.equal(formula.milk, 'formula')
  assert.equal(Math.round(formula.amountMl!), 104)

  const pump = preview.entries.find(e => e.kind === 'pump')!
  assert.equal(pump.amountMl, 120)
})

test('Baby Buddy Django CSV and REST API JSON exports parse cleanly', () => {
  const csvFiles = [
    {
      name: 'feedings.csv',
      text: 'child,start,end,duration,type,method,amount,notes\nRobin,2026-06-12T08:00:00Z,2026-06-12T08:15:00Z,00:15:00,breast milk,both breasts,,Happy\nRobin,2026-06-12T11:00:00Z,2026-06-12T11:10:00Z,00:10:00,formula,bottle,100,',
    },
    {
      name: 'changes.csv',
      text: 'child,time,wet,solid,color,amount,notes\nRobin,2026-06-12T09:00:00Z,True,True,yellow,,',
    },
    {
      name: 'sleep.csv',
      text: 'child,start,end,duration,nap,notes\nRobin,2026-06-12T09:30:00Z,2026-06-12T10:30:00Z,01:00:00,True,Crib',
    },
    {
      name: 'weight.csv',
      text: 'child,date,weight,notes\nRobin,2026-06-12,4.9,Home scale',
    },
  ]

  const csvPreview = parseImportFiles(csvFiles, { units: 'metric', now })
  assert.deepEqual(csvPreview.detectedSources, ['baby-buddy'])
  assert.equal(csvPreview.entries.length, 5)
  assert.equal(csvPreview.issues.length, 0)
  assertAllValid(csvPreview.entries)

  const jsonExport = JSON.stringify({
    feedings: [{ start: '2026-06-13T08:00:00Z', end: '2026-06-13T08:12:00Z', type: 'breast milk', method: 'right breast', notes: 'API feed' }],
    changes: [{ time: '2026-06-13T09:00:00Z', wet: true, solid: false, notes: '' }],
    tummy_times: [{ start: '2026-06-13T10:00:00Z', end: '2026-06-13T10:08:00Z', milestone: 'Lifted chest' }],
  })
  const jsonPreview = parseImportFiles([{ name: 'babybuddy.json', text: jsonExport }], { units: 'metric', now })
  assert.deepEqual(jsonPreview.detectedSources, ['baby-buddy'])
  assert.equal(jsonPreview.entries.length, 3)
  assert.equal(jsonPreview.issues.length, 0)
  assertAllValid(jsonPreview.entries)
})

test('CSV parser handles BOM, semicolons, quoted commas and embedded newlines', () => {
  const csv = '\uFEFFType;Start;End;Notes\r\nSleep;2026-06-14 13:00;2026-06-14 14:00;"Slept well;\nvery calm"\r\n'
  const { headers, rows } = parseCsv(csv)
  assert.deepEqual(headers, ['Type', 'Start', 'End', 'Notes'])
  assert.equal(rows.length, 1)
  assert.equal(rows[0]!.Notes, 'Slept well;\nvery calm')
  assert.equal(detectCsvSource(headers), 'generic')
})
