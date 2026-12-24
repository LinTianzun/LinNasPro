// Playwright E2E 配置。
// 全部通过 page.route() 拦截 /api/*,返回 fixture JSON —— 不需要启动 Go 后端。
// 浏览器通道:CI 使用 playwright install 装好的 chromium;本地 Windows 默认复用系统 Edge 免下载。
const envChannel = process.env.PLAYWRIGHT_CHANNEL
const channel = envChannel || (process.env.CI ? undefined : process.platform === 'win32' ? 'msedge' : undefined)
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
      name: 'chromium',
      use: { ...(channel ? { channel } : {}), ...devices['Desktop Chrome'] },
    },
  ],
})