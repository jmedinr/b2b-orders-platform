import { defineConfig } from '@playwright/test';

// Reports and traces go under one directory: /report (a bind mount) in the container, ./playwright-report locally.
const reportDir = process.env.E2E_REPORT_DIR ?? 'playwright-report';

export default defineConfig({
  testDir: 'src',
  testMatch: '**/*.spec.ts',
  outputDir: `${reportDir}/results`,
  // The order flow tests share one Kafka consumer per worker and every test uses unique ids: one worker keeps the
  // run simple and the broker load predictable. Tests do not depend on each other or on their order.
  workers: 1,
  fullyParallel: false,
  forbidOnly: true,
  retries: 0,
  timeout: 60_000,
  expect: { timeout: 5_000 },
  reporter: [
    ['list'],
    ['html', { outputFolder: `${reportDir}/html`, open: 'never' }],
  ],
  // API testing only (the `request` fixture): no browser is needed or installed.
  use: { trace: 'retain-on-failure' },
});
