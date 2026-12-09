// E2E:重复文件扫描在详情栏靠下常驻,且三轮宽度下不横向溢出(用户诉求:位置放详情里靠下方)。
import { test, expect } from './fixtures'

const GROUPS = [
  {
    size: 400000,
    hash: 'h1',
    waste: 800000,
    files: [
      { path: 'big1.bin', name: 'big1.bin', size: 400000 },
      { path: 'big1_copy.bin', name: 'big1_copy.bin', size: 400000 },
      { path: '剧集A/big1 (1).bin', name: 'big1 (1).bin', size: 400000 },
    ],
  },
  {
    size: 120000,
    hash: 'h2',
    waste: 120000,
    files: [
      { path: 'other.mp4', name: 'other.mp4', size: 120000 },
      { path: '剧集A/other.mp4', name: 'other.mp4', size: 120000 },
    ],
  },
]

const TREE: Record<string, unknown[]> = {
  '': [
    { name: '剧集A', path: '剧集A', size: 0, modTime: 1735689600, isDir: true },
    { name: 'big1.bin', path: 'big1.bin', size: 400000, modTime: 1735689600, isDir: false },
    { name: 'big1_copy.bin', path: 'big1_copy.bin', size: 400000, modTime: 1735689600, isDir: false },
    { name: 'other.mp4', path: 'other.mp4', size: 120000, modTime: 1735689600, isDir: false },
  ],
}

async function mount(page: import('@playwright/test').Page, setupMock: any) {
  await setupMock(page, { scenario: 'normal-user' })
  await page.route('**/api/vault/ls*', async (r) => {
    const u = new URL(r.request().url())
    if (!u.pathname.startsWith('/api/')) { await r.continue(); return }
    await r.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(TREE[u.searchParams.get('path') ?? ''] ?? []) })
  })
  await page.route('**/api/vault/dupes*', async (r) => {
    const u = new URL(r.request().url())
    if (!u.pathname.startsWith('/api/')) { await r.continue(); return }
    await r.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({ current: '', done: true, error: '', files: 5, groups: GROUPS, running: false, scanned: 5, total: 5, startedAt: 1, finishedAt: 2 }),
    })
  })
  await page.goto('/')
  await page.getByPlaceholder('输入用户名').fill('admin')
  await page.getByPlaceholder('输入密码').fill('admin')
  await page.getByRole('button', { name: /登\s*录/ }).click()
  await page.goto('/#/vault')
  await page.getByLabel('保险箱密码').fill('test-password-123')
  await page.getByRole('button', { name: '解锁' }).click()
  await expect(page.locator('.vrow').first()).toBeVisible()
}

test.describe('保险箱:重复文件扫描位置', () => {
  test('入口在详情栏靠下,展开后列出重复组,不挤占文件列表', async ({ page, setupMock }) => {
    await mount(page, setupMock)
    const aside = page.locator('.vault__aside')
    await expect(aside.locator('[data-testid="vault-dupes-open"]')).toBeVisible()
    // 入口位于详情栏下半部
    const asideBox = (await aside.boundingBox())!
    const btnBox = (await aside.locator('[data-testid="vault-dupes-open"]').boundingBox())!
    expect(btnBox.y).toBeGreaterThan(asideBox.y + asideBox.height * 0.5)

    await aside.locator('[data-testid="vault-dupes-open"]').click()
    await expect(page.getByTestId('vault-dupes')).toBeVisible()
    await expect(page.locator('[data-testid="vault-dup-group"]')).toHaveCount(2)
    await expect(page.getByText('可释放 898 KB')).toBeVisible()
    // 扫描面板在详情栏内,不在文件列表区
    expect(await page.locator('.vault__aside [data-testid="vault-dupes"]').count()).toBe(1)
    expect(await page.locator('.vault__list [data-testid="vault-dupes"]').count()).toBe(0)
  })

  for (const [w, h] of [[768, 1024], [1366, 768], [2560, 1319]] as const) {
    test(`宽度 ${w}:展开扫描不出横向滚动`, async ({ page, setupMock }) => {
      await page.setViewportSize({ width: w, height: h })
      await mount(page, setupMock)
      await page.locator('[data-testid="vault-dupes-open"]').click()
      await expect(page.locator('[data-testid="vault-dup-group"]')).toHaveCount(2)
      const overflow = await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth)
      expect(overflow).toBeLessThanOrEqual(1)
    })
  }
})
