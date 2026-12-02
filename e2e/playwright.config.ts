import { defineConfig, devices } from '@playwright/test'

// Each test starts its own packaged server (see support/fixtures.ts), so no webServer entry here.
export default defineConfig({
  testDir: './tests',
  fullyParallel: false,
  workers: 1,
  timeout: 120_000,
  expect: { timeout: 15_000 },
  reporter: [['list']],
  use: {
    ...devices['Desktop Chrome'],
    browserName: 'chromium',
    trace: 'retain-on-failure',
  },
})
