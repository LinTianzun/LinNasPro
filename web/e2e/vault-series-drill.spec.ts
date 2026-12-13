// E2E:系列里的文件夹可以下钻看到真实文件(不依赖 walkVault 的 2000 项/深度上限);
// 分类按钮放在工具栏里。
import { test, expect } from './fixtures'

const SERIES_ID = 'sdr-1'

/** ls 只给根目录一个文件夹;文件夹里的文件只有直接 ls 这一层才拿得到。 */
async function mockVaultTree(page: any) {
  await page.route('**/api/vault/ls*', async (route: any) => {
    const u = new URL(route.request().url())
    const path = u.searchParams.get('path') ?? ''
    let body: unknown = []
    if (path === '') {
      body = [
        { name: '影片', path: '影片/', size: 0, modTime: 1735689600, isDir: true },
        { name: '加密文档.txt', path: '加密文档.txt', size: 4096, modTime: 1735689600, isDir: false },
      ]
    } else if (path === '影片/') {
      body = [
        { name: '第一集.mp4', path: '影片/第一集.mp4', size: 1024, modTime: 1735689600, isDir: false },
        { name: '第二集.mp4', path: '影片/第二集.mp4', size: 2048, modTime: 1735689600, isDir: false },
      ]
    }
    await route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(body) })
  })
}

/** 一个只含文件夹「影片/」的系列。 */
async function mockSeries(page: any) {
  const item = {
    id: SERIES_ID,
    name: '季度合集',
    createdAt: 1735689600,
    updatedAt: 1735689600,
    paths: ['影片/'],
    cover: '',
    color: '',
  }
  await page.route('**/api/vault/series**', async (route: any) => {
    const p = new URL(route.request().url()).pathname
    if (p.endsWith('/list') || route.request().method() === 'GET') {
      await route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ items: [item] }) })
      return
    }
    await route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(item) })
  })
}

async function enterVault(page: any) {
  await page.goto('/')
  await page.getByPlaceholder('输入用户名').fill('admin')
  await page.getByPlaceholder('输入密码').fill('admin')
  await page.getByRole('button', { name: /登\s*录/ }).click()
  await page.getByRole('link', { name: '隐私保险箱' }).click()
  await page.getByLabel('保险箱密码').fill('test-password-123')
  await page.getByRole('button', { name: '解锁' }).click()
  await expect(page.locator('.vrow').first()).toBeVisible()
}

test.describe('保险箱:系列内下钻', () => {
  test('系列里的文件夹点开后能看到里面的文件', async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await mockVaultTree(page)
    await mockSeries(page)

    await enterVault(page)

    await page.getByTestId('vault-scope-series').click()
    await expect(page.getByTestId('series-item')).toHaveCount(1)
    await page.getByTestId('series-item').click()

    // 系列根:只有一个文件夹
    await expect(page.locator('.vrow', { hasText: '影片' })).toHaveCount(1)
    await expect(page.getByText('这个系列还是空的')).toHaveCount(0)

    // 双击进文件夹:真实文件必须列出来(以前会被 flat 上限挡住,显示空态)
    await page.locator('.vrow', { hasText: '影片' }).first().dblclick()
    await expect(page.locator('.vrow', { hasText: '第一集.mp4' })).toBeVisible()
    await expect(page.locator('.vrow', { hasText: '第二集.mp4' })).toBeVisible()
    await expect(page.getByText('这个系列还是空的')).toHaveCount(0)

    // 上一级回到系列根
    await page.getByTestId('series-back').click()
    await expect(page.locator('.vrow', { hasText: '影片' })).toHaveCount(1)
  })

  test('重复进入同一个文件夹,文件仍在(对象引用不变也要重新加载)', async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await mockVaultTree(page)
    await mockSeries(page)

    await enterVault(page)
    await page.getByTestId('vault-scope-series').click()
    await page.getByTestId('series-item').click()
    const folder = page.locator('.vrow', { hasText: '影片' }).first()

    await folder.dblclick()
    await expect(page.locator('.vrow', { hasText: '第一集.mp4' })).toBeVisible()
    await expect(page.locator('.vrow', { hasText: '第二集.mp4' })).toBeVisible()

    await page.getByTestId('series-back').click()
    await expect(folder).toBeVisible()

    // 再进同一个目录:以前 watch 只盯 computed 的对象引用,push 同一个对象时不触发,
    // 上一次失败留下的 [] 就被当成「空文件夹」。
    await folder.dblclick()
    await expect(page.locator('.vrow', { hasText: '第一集.mp4' })).toBeVisible()
    await expect(page.locator('.vrow', { hasText: '第二集.mp4' })).toBeVisible()
    await expect(page.getByText('这个系列还是空的')).toHaveCount(0)
    await expect(page.getByTestId('series-drill-error')).toHaveCount(0)
  })

  test('快速连点:进文件夹 → 立刻返回 → 再进,最终文件仍可见', async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await mockVaultTree(page)
    await mockSeries(page)

    await enterVault(page)
    await page.getByTestId('vault-scope-series').click()
    await page.getByTestId('series-item').click()
    const folder = () => page.locator('.vrow', { hasText: '影片' }).first()

    // 中间不插入任何等待,连点由请求序号(后发覆盖先发)兜底
    await folder().dblclick()
    await page.getByTestId('series-back').click()
    await folder().dblclick()

    await expect(page.locator('.vrow', { hasText: '第一集.mp4' })).toBeVisible()
    await expect(page.locator('.vrow', { hasText: '第二集.mp4' })).toBeVisible()
    await expect(page.locator('.vault__drill-state')).toHaveCount(0)
  })

  test('系列内所有文件平铺区:根视图与下钻目录都在,分组计数正确', async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await mockVaultTree(page)
    await mockSeries(page)

    await enterVault(page)
    await page.getByTestId('vault-scope-series').click()
    await page.getByTestId('series-item').click()

    // 系列根:目录卡片区 + 平铺区(系列里的文件夹展开后的文件)
    await expect(page.locator('.vrow', { hasText: '影片' })).toBeVisible()
    await expect(page.getByTestId('series-flat-files')).toBeVisible()
    await expect(page.getByTestId('series-flat-files')).toContainText('系列内所有文件')
    await expect(page.locator('[data-testid="series-flat-file"]')).toHaveCount(2)

    // 切到网格:系列内所有文件也按网格卡渲染(视图切换不再只影响目录区)
    await page.getByTestId('vault-view-grid').click()
    await expect(page.locator('.sflat__grid [data-testid="series-flat-file"]')).toHaveCount(2)
    await expect(page.locator('.sflat__grid .vcard').first()).toBeVisible()
    await page.getByTestId('vault-view-list').click()

    // 下钻到目录里,平铺区依然在(合集下钻同款)
    await page.locator('.vrow', { hasText: '影片' }).first().dblclick()
    await expect(page.locator('.vrow', { hasText: '第一集.mp4' })).toBeVisible()
    await expect(page.getByTestId('series-flat-files')).toBeVisible()
    await expect(page.locator('[data-testid="series-flat-file"]')).toHaveCount(2)

    // 分类胶囊「文件夹」时,平铺区隐藏(与合集一致)
    await page.getByTestId('series-kind-dir').click()
    await expect(page.getByTestId('series-flat-files')).toHaveCount(0)
  })

  test('系列内单击文件不弹批量条,勾选框才弹', async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await mockVaultTree(page)
    await mockSeries(page)

    await enterVault(page)
    await page.getByTestId('vault-scope-series').click()
    await page.getByTestId('series-item').click()
    await page.locator('.vrow', { hasText: '影片' }).first().dblclick()
    await expect(page.locator('.vrow', { hasText: '第一集.mp4' })).toBeVisible()

    // 单击只定位(右侧详情 + 行高亮),不再顺手选中 —— 否则「点一下」就弹批量条。
    await page.locator('.vrow', { hasText: '第一集.mp4' }).click()
    await expect(page.locator('.vrow--on')).toHaveCount(1)
    await expect(page.getByTestId('selbar')).toHaveCount(0)

    // 勾选框才弹批量条
    await page.locator('.vrow', { hasText: '第一集.mp4' }).getByTestId('vault-toggle-select').click()
    await expect(page.getByTestId('selbar')).toContainText('已选 1/2')
  })

  test('系列内容分类按钮在工具栏里', async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await mockVaultTree(page)
    await mockSeries(page)

    await enterVault(page)
    await page.getByTestId('vault-scope-series').click()
    await page.getByTestId('series-item').click()

    for (const k of ['all', 'dir', 'video', 'image', 'audio']) {
      await expect(page.locator(`.vault__bar [data-testid="series-kind-${k}"]`)).toBeVisible()
    }
  })
})
