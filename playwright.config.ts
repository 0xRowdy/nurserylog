import { defineConfig, devices } from '@playwright/test'

export default defineConfig({
  testDir: './tests/e2e',
  // Each run empties this folder. The native apps keep their results beside it.
  outputDir: './test-results/web',
  globalSetup: './tests/e2e/build.ts',
  timeout: 45_000,
  use: { actionTimeout: 7000, locale: 'en-US', trace: 'retain-on-failure' },
  projects: [
    { name: 'chromium', use: { ...devices['Pixel 7'] } },
    { name: 'webkit', use: { ...devices['iPhone 15'] } }
  ]
})
