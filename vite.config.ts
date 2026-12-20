import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'
import { readFileSync } from 'node:fs'
import { zipSync } from 'fflate'

export default defineConfig({
  base: process.env.VITE_BASE || '/',
  plugins: [react(), {
    name: 'home-assistant-download',
    generateBundle() {
      const folder = 'custom_components/openbabybuddy/'
      const files = ['__init__.py','config_flow.py','manifest.json','translations/en.json','sensor.py','binary_sensor.py','button.py']
      const source = zipSync(Object.fromEntries(files.map(file =>
        [folder + file, readFileSync('home-assistant/' + folder + file)])))
      this.emitFile({type:'asset', fileName:'OpenBabyBuddy-Home-Assistant.zip', source})
    }
  }],
  server: { proxy: { '/api': 'http://127.0.0.1:9182' } },
  build: { target: 'es2022' },
})
