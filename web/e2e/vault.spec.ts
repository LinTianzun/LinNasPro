// E2E:保险箱密码门 → 解锁 → 浏览加密文件。
import { test, expect } from './fixtures'

test.describe('保险箱', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
  })

  test('解锁密码门 → 进入保险箱看到加密文件', async ({ page }) => {
    // 登录
    await page.goto('/')
    await page.getByPlaceholder('输入用户名').fill('admin')
    await page.getByPlaceholder('输入密码').fill('admin')
    await page.getByRole('button', { name: '登 录' }).click()

    // 导航到保险箱
    await page.getByRole('link', { name: '隐私保险箱' }).click()
    await expect(page).toHaveURL(/#\/vault/)

    // 未解锁状态 → 锁屏卡片 + 口令输入框(aria-label="保险箱密码")
    await expect(page.getByText('隐私保险箱').first()).toBeVisible()
    await expect(page.getByLabel('保险箱密码')).toBeVisible()

    // 输入密码并解锁
    await page.getByLabel('保险箱密码').fill('test-password-123')
    await page.getByRole('button', { name: '解锁' }).click()

    // 解锁成功后调用 vaultLs,看到加密文件
    await expect(page.getByText('加密文档.txt')).toBeVisible({ timeout: 5_000 })
  })

  test('密码错误时显示错误提示', async ({ page, setupMock }) => {
    // 覆盖 /api/vault/unlock 返回错误
    await setupMock(page, {
      scenario: 'normal-user',
      extraRoutes: [
        async (p) => {
          await p.route('**/api/vault/unlock', async (r) => {
            const u = new URL(r.request().url())
            if (!u.pathname.startsWith('/api/')) { await r.continue(); return }
            await r.fulfill({
              status: 400,
              contentType: 'application/json',
              body: JSON.stringify({ error: '密码不正确' }),
            })
          })
        },
      ],
    })

    // 登录 → 进保险箱
    await page.goto('/')
    await page.getByPlaceholder('输入用户名').fill('admin')
    await page.getByPlaceholder('输入密码').fill('admin')
    await page.getByRole('button', { name: '登 录' }).click()
    await page.getByRole('link', { name: '隐私保险箱' }).click()

    // 错误密码
    await page.getByLabel('保险箱密码').fill('wrong-password')
    await page.getByRole('button', { name: '解锁' }).click()

    // 看到错误提示
    await expect(page.getByText('密码不正确')).toBeVisible({ timeout: 5_000 })
  })
})

// 目录浏览 / 网格规格 / 高度撑满:用更真实的多条目保险箱数据覆盖默认 ls。
const VAULT_TREE: Record<string, unknown[]> = {
  '': [
    { name: '家庭', path: '家庭', size: 0, modTime: 1735689600, isDir: true },
    { name: '工作', path: '工作', size: 0, modTime: 1735689600, isDir: true },
    { name: '加密文档.txt', path: '加密文档.txt', size: 4096, modTime: 1735689600, isDir: false },
    { name: '合影.jpg', path: '合影.jpg', size: 204800, modTime: 1735689600, isDir: false },
    { name: '说明.md', path: '说明.md', size: 1024, modTime: 1735689600, isDir: false },
  ],
  家庭: [
    { name: '春节.jpg', path: '家庭/春节.jpg', size: 102400, modTime: 1735689600, isDir: false },
  ],
  工作: [
    { name: '合同.txt', path: '工作/合同.txt', size: 2048, modTime: 1735689600, isDir: false },
  ],
}

async function richVault(page: import('@playwright/test').Page) {
  await page.route('**/api/vault/ls*', async (r) => {
    const u = new URL(r.request().url())
    if (!u.pathname.startsWith('/api/')) { await r.continue(); return }
    const key = u.searchParams.get('path') ?? ''
    await r.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify(VAULT_TREE[key] ?? []),
    })
  })
}

test.describe('保险箱:目录浏览与网格', () => {
  test('解锁后默认目录浏览,网格规格与我的文件一致,面板撑满高度', async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await richVault(page)

    await page.goto('/')
    await page.getByPlaceholder('输入用户名').fill('admin')
    await page.getByPlaceholder('输入密码').fill('admin')
    await page.getByRole('button', { name: /登\s*录/ }).click()
    await page.getByRole('link', { name: '隐私保险箱' }).click()
    await page.getByLabel('保险箱密码').fill('test-password-123')
    await page.getByRole('button', { name: '解锁' }).click()

    // 诉求 5:默认落在「目录浏览」,根目录下 5 项
    const dirScope = page.getByTestId('vault-scope-dir')
    await expect(dirScope).toHaveClass(/vsr__item--on/)
    await expect(page.locator('.vrow')).toHaveCount(5)

    // 诉求 9:面板撑满可用高度(底部不再大片留白)
    const panel = page.locator('.vault__panel')
    const box = await panel.boundingBox()
    const vh = page.viewportSize()!.height
    expect(box).not.toBeNull()
    expect(box!.y + box!.height).toBeGreaterThan(vh - 60)

    // 诉求 7:网格切过去后卡片比例为 16/10(与 FileEntry 的 .feg__thumb 一致)
    await page.getByTestId('vault-view-grid').click()
    await expect(page.locator('.vcard')).toHaveCount(5)
    const ratio = await page.locator('.vcard__thumb').first().evaluate((el) => getComputedStyle(el).aspectRatio)
    expect(ratio.replace(/\s/g, '')).toBe('16/10')

    // 双击文件夹进入:范围自动回到目录浏览,面包屑带出目录名
    await page.locator('.vcard', { hasText: '家庭' }).first().dblclick()
    await expect(page.getByTestId('vault-scope-dir')).toHaveClass(/vsr__item--on/)
    await expect(page.locator('.vcard')).toHaveCount(1)
    await expect(page.getByText('春节.jpg')).toBeVisible()
  })
})
