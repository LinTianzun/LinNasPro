// Playwright E2E 配置。
// 全部通过 page.route() 拦截 /api/*,返回 fixture JSON —— 不需要启动 Go 后端。
// dev server 由 Playwright 自动拉起 Vite(5173);用 Edge channel 避免再下载浏览器二进制。
import { defineConfig, devices } from '@playwright/test'

const baseURL = process.env.PLAYWRIGHT_BASE_URL ?? 'http://localhost:5173/ui/'

export default defineConfig({
  testDir: './e2e',
  timeout: 15_000,
  expect: { timeout: 5_000 },
  fullyParallel: true,
  retries: 0,
  workers: 1, // 串行:fixture 在单例 context 里拦截,并发会互相污染
  reporter: 'list',
  use: {
    baseURL,
    trace: 'on-first-retry',
    video: 'retain-on-failure',
  },
  webServer: {
    command: 'npx vite --port 5173 --host 0.0.0.0',
    url: 'http://localhost:5173/ui/',
    reuseExistingServer: !process.env.CI,
    timeout: 45_000,
    env: { BROWSER: 'none' },
  },
  projects: [
    {
      name: 'edge',
      use: { channel: 'msedge', ...devices['Desktop Chrome'] },
    },
  ],
})
