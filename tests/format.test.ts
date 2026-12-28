import assert from 'node:assert/strict'
import { test } from 'node:test'
import {
  duration, length, lengthFromDisplay, lengthToDisplay, lengthUnit,
  plural, reminderInterval, spokenDuration,
  temperature, temperatureFromDisplay, temperatureToDisplay, temperatureUnit,
  volume, volumeFromDisplay, volumeToDisplay, volumeUnit,
  weight, weightFromForm, weightToChart, weightToForm, weightUnit,
} from '../shared/format.ts'

test('volume, length, temperature and weight round-trip in US units without metric drift', () => {
  const prevMl = 88.7
  const shownOz = volumeToDisplay(prevMl, 'us')
  assert.equal(volumeFromDisplay(shownOz, 'us', prevMl), prevMl)
  assert.notEqual(volumeFromDisplay(shownOz + 0.5, 'us', prevMl), prevMl)
  assert.equal(volumeUnit('us'), 'fl oz')
  assert.equal(volumeUnit('metric'), 'ml')
  assert.equal(volume(100, 'metric'), '100 ml')

  const prevCm = 50.6
  const shownIn = lengthToDisplay(prevCm, 'us')
  assert.equal(lengthFromDisplay(shownIn, 'us', prevCm), prevCm)
  assert.equal(lengthUnit('us'), 'in')
  assert.equal(length(50.6, 'metric'), '50.6 cm')

  const prevC = 37.1
  const shownF = temperatureToDisplay(prevC, 'us')
  assert.equal(temperatureFromDisplay(shownF, 'us', prevC), prevC)
  assert.equal(temperatureFromDisplay(98.6, 'us'), 37)
  assert.equal(temperatureUnit('us'), '°F')
  assert.equal(temperature(37, 'us'), '98.6 °F')

  const prevG = 4265.3
  const usForm = weightToForm(prevG, 'us')
  assert.equal(weightFromForm(usForm, 'us', prevG), prevG)
  assert.equal(weightFromForm({ lb: 9, oz: 6.5 }, 'us'), 4266.6)
  assert.equal(weight(4266.6, 'us'), '9 lb 6.5 oz')
  assert.equal(weightFromForm({ kg: 4.2 }, 'metric'), 4200)
  assert.equal(weightFromForm({}, 'us'), undefined)
  assert.equal(weightUnit('us'), 'lb')
  assert.ok(weightToChart(4535.9237, 'us') > 9.99 && weightToChart(4535.9237, 'us') < 10.01)
  assert.equal(weightToChart(4500, 'metric'), 4.5)
})

test('a weight stays the same when its pounds and ounces are saved again', () => {
  for (let grams = 500; grams <= 12_000; grams++) {
    assert.equal(weightFromForm(weightToForm(grams, 'us'), 'us', grams), grams)
  }
  // An emptied zero is still the same weight. A third decimal is a change.
  assert.equal(weightFromForm({ oz: weightToForm(400, 'us').oz }, 'us', 400), 400)
  assert.notEqual(weightFromForm({ lb: 6, oz: 12.044 }, 'us', 3062.9), 3062.9)
})

test('durations, reminder intervals, and pluralization format consistently', () => {
  assert.equal(plural(1, 'bottle'), '1 bottle')
  assert.equal(plural(3, 'bottle'), '3 bottles')
  assert.equal(duration(0), '0m')
  assert.equal(duration(30_000), '<1m')
  assert.equal(duration(90 * 60_000), '1h 30m')
  assert.equal(spokenDuration(45), '45 min')
  assert.equal(spokenDuration(90), '1 h 30 min')
  assert.equal(reminderInterval(0), 'Off')
  assert.equal(reminderInterval(30), '30 min')
  assert.equal(reminderInterval(120), '2 hr')
  assert.equal(reminderInterval(150), '2 hr 30 min')
})
