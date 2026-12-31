import { existsSync } from 'node:fs';
import { defineConfig } from '@playwright/test';

// The cloud build machine has its own browser. Elsewhere, run `npx playwright install chromium`.
const installed = '/opt/pw-browsers/chromium';
export default defineConfig({
  testDir: 'test/browser',
  fullyParallel: true,
  workers: 4,
  timeout: 30_000,
  forbidOnly: !!process.env.CI,
  use: { actionTimeout: 5_000, navigationTimeout: 10_000, viewport: { width: 1440, height: 900 }, launchOptions: existsSync(installed) ? { executablePath: installed } : {} },
});
