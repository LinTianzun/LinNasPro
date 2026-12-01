// Playwright fixture 扩展:test.extend() 自动注入 setupMock 辅助。
// 用法:
//   import { test } from './fixtures'
//   test('foo', async ({ page, setupMock }) => {
//     await setupMock(page, { scenario: 'fresh-install' })
//     await page.goto('/')
//   })
import { test as base } from '@playwright/test'
import { setupMock as _setupMock, type MockOpts } from './mock/server'

type MyFixtures = {
  setupMock: (page: Parameters<typeof _setupMock>[0], opts?: MockOpts) => Promise<void>
}

export const test = base.extend<MyFixtures>({
  setupMock: async ({}, use) => {
    await use(async (page, opts) => {
      await _setupMock(page, opts)
    })
  },
})

export { expect } from '@playwright/test'
