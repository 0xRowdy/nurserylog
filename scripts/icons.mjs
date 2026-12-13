import { Resvg } from '@resvg/resvg-js'
import { readFileSync, writeFileSync } from 'node:fs'

const original = readFileSync('assets/icon.svg', 'utf8')
writeFileSync('public/icon.svg', original)
for (const size of [180, 192, 512]) {
  const name = size === 180 ? 'apple-touch-icon' : 'icon-' + size
  const icon = new Resvg(original.replace('rx="122"', ''), { fitTo: { mode: 'width', value: size } })
  writeFileSync('public/' + name + '.png', icon.render().asPng())
}
