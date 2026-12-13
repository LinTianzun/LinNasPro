// E2E:保险箱根层「存储库总览」——单击选中看详情、双击进入该库保险箱。
import { test, expect } from './fixtures'

/** 根层通用 mock:两张库卡(主根不可用)+ 设置接口给出库目录绝对路径 + ls 只有 lib1 有内容。 */
async function mockRoots(page: any) {
  await page.route('**/api/settings*', (r: any) =>
    r.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({
        vaultRoots: [
          { id: '', name: '保险箱', dir: 'D:/vault/default', exists: true },
          { id: 'lib1', name: '家庭影音', dir: 'E:/media/.linNasVault', exists: true },
        ],
      }),
    }),
  )
  await page.route('**/api/vault/roots*', (r: any) =>
    r.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({
        roots: [
          { id: '', libId: '', name: '保险箱', libName: '保险箱', usedBytes: 0, totalBytes: 0, freeBytes: 0, files: 0, available: false },
          { id: 'lib1', libId: 'lib1', name: '家庭影音', libName: '家庭影音', usedBytes: 2048 * 1024 * 1024, totalBytes: 10 * 1024 * 1024 * 1024, freeBytes: 8 * 1024 * 1024 * 1024, files: 3, available: true, writable: true },
        ],
      }),
    }),
  )
  await page.route('**/api/vault/ls*', (r: any) => {
    const pth = new URL(r.request().url()).searchParams.get('path') ?? ''
    const body = pth.startsWith('lib:lib1')
      ? [{ name: '加密视频.mp4', path: 'lib:lib1/加密视频.mp4', size: 1024, modTime: 1735689600, isDir: false, lib: 'lib1', libName: '家庭影音' }]
      : []
    return r.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(body) })
  })
}

async function unlockVault(page: any) {
  await page.goto('/')
  await page.getByPlaceholder('输入用户名').fill('admin')
  await page.getByPlaceholder('输入密码').fill('admin')
  await page.getByRole('button', { name: '登录' }).click()
  await page.getByRole('link', { name: '隐私保险箱' }).click()
  await page.getByLabel('保险箱密码').fill('test-password-123')
  await page.getByRole('button', { name: '解锁' }).click()
}

test.describe('保险箱存储库总览', () => {
  test('单击选中看详情、双击进入该库保险箱', async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user', extraRoutes: [(p) => mockRoots(p)] })

    await unlockVault(page)

    // 根层:两张库卡片,容量文案是「保险箱已占用 X / 共 Y」
    const card = page.getByTestId('vault-root-lib1')
    await expect(card).toBeVisible({ timeout: 5_000 })
    await expect(card).toContainText('家庭影音')
    await expect(card).toContainText('保险箱已占用')
    await expect(card).toContainText('3 个文件')
    await expect(page.getByTestId('vault-root-primary')).toBeVisible()

    const roots = page.getByTestId('vault-roots')
    const detail = page.getByTestId('vault-root-detail')

    // 单击「默认保险箱」:右侧详情出现,但仍停留在总览(不入库)
    await page.getByTestId('vault-root-primary').click()
    await expect(detail).toBeVisible()
    await expect(roots).toBeVisible()
    await expect(detail).toContainText('默认保险箱')
    await expect(page.getByTestId('vault-root-detail-status')).toContainText('不可用')
    await expect(page.getByTestId('vault-root-detail-dir')).toContainText('D:/vault/default')
    // 不可用时给出原因文案,容量 / 比例 / 可写性都显示「—」
    await expect(page.getByTestId('vault-root-detail-reason')).toContainText('无法访问')
    await expect(page.getByTestId('vault-root-detail-total')).toContainText('—')
    await expect(page.getByTestId('vault-root-detail-pct')).toContainText('—')
    await expect(page.getByTestId('vault-root-detail-writable')).toContainText('—')
    // 不可用存储库的「打开保险箱」禁用
    await expect(page.getByTestId('vault-root-open')).toBeDisabled()

    // 单击「家庭影音」:详情更新为它的用量 / 文件数 / 容量 / 比例 / 目录,仍在总览
    await card.click()
    await expect(roots).toBeVisible()
    await expect(detail).toContainText('家庭影音')
    await expect(page.getByTestId('vault-root-detail-status')).toContainText('可用')
    await expect(page.getByTestId('vault-root-detail-files')).toContainText('3 个文件')
    await expect(page.getByTestId('vault-root-detail-used')).toContainText('2')
    await expect(page.getByTestId('vault-root-detail-total')).toContainText('10')
    await expect(page.getByTestId('vault-root-detail-pct')).toContainText('20%')
    await expect(page.getByTestId('vault-root-detail-writable')).toContainText('可写')
    await expect(page.getByTestId('vault-root-detail-usage')).toContainText('保险箱已占用')
    await expect(page.getByTestId('vault-root-detail-dir')).toContainText('E:/media/.linNasVault')
    await expect(page.getByTestId('vault-root-open')).toBeEnabled()
    // 单击选中时卡片带 is-sel 描边态
    await expect(card).toHaveClass(/is-sel/)

    // 总览支持列表 / 网格切换:两种模式都保留 vault-roots 容器,列表模式右侧显示可用状态
    await page.getByTestId('vault-view-list').click()
    await expect(roots).toHaveClass(/vroots--list/)
    await expect(card).toContainText('可用')
    await page.getByTestId('vault-view-grid').click()
    await expect(roots).toHaveClass(/vroots--grid/)
    // 切回列表,便于按行操作「更多」菜单
    await page.getByTestId('vault-view-list').click()

    // 双击该库 → 进入,只列这个库的保险箱内容
    await card.dblclick()
    await expect(page.getByTestId('vault-primary-head')).toHaveCount(0)
    await expect(page.getByText('加密视频.mp4')).toBeVisible({ timeout: 5_000 })

    // 移动/复制弹窗:顶部「各存储库保险箱」快捷入口可直接把目标设为某个库根(跨库)
    await page.locator('.vrow__more').first().click()
    await page.getByRole('button', { name: '移动到…' }).click()
    await expect(page.getByTestId('vault-pick-roots')).toBeVisible()
    await page.getByTestId('vault-pick-root-lib1').click()
    await expect(page.locator('.vault__pickpath')).toContainText('家庭影音')
    await page.getByRole('button', { name: '取消' }).click()

    // 面包屑包含最外层存储库:保险箱 › 家庭影音,且可点「保险箱」回根总览
    const crumbs = page.getByTestId('breadcrumb')
    await expect(crumbs).toContainText('保险箱')
    await expect(crumbs).toContainText('家庭影音')
    await crumbs.getByRole('button', { name: '保险箱' }).click()
    await expect(page.getByTestId('vault-roots')).toBeVisible()
  })
})

test.describe('保险箱存储库总览:键盘导航', () => {
  test('↑↓ 移动选中并同步右侧详情,Enter 进入', async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user', extraRoutes: [(p) => mockRoots(p)] })
    await unlockVault(page)

    const card = page.getByTestId('vault-root-lib1')
    const detail = page.getByTestId('vault-root-detail')
    const roots = page.getByTestId('vault-roots')
    await expect(card).toBeVisible({ timeout: 5_000 })
    await expect(roots).toBeVisible()

    // ↓ 从「未选中」落到第一张(默认保险箱),右侧详情同步
    await page.keyboard.press('ArrowDown')
    await expect(detail).toContainText('默认保险箱')
    // 再 ↓ 到「家庭影音」,选中态高亮 + 详情同步
    await page.keyboard.press('ArrowDown')
    await expect(detail).toContainText('家庭影音')
    await expect(card).toHaveClass(/is-sel/)
    // ↑ 回到默认保险箱
    await page.keyboard.press('ArrowUp')
    await expect(detail).toContainText('默认保险箱')
    await expect(card).not.toHaveClass(/is-sel/)

    // 再 ↓ 选回「家庭影音」,Enter 进入该库保险箱
    await page.keyboard.press('ArrowDown')
    await expect(detail).toContainText('家庭影音')
    await page.keyboard.press('Enter')
    await expect(page.getByText('加密视频.mp4')).toBeVisible({ timeout: 5_000 })
    await expect(roots).toHaveCount(0)
  })
})

test.describe('保险箱存储库总览:触摸单击即进入', () => {
  test.use({ hasTouch: true })

  test('触摸屏上单击存储库卡直接进入(无双击手势)', async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user', extraRoutes: [(p) => mockRoots(p)] })
    await unlockVault(page)

    const card = page.getByTestId('vault-root-lib1')
    await expect(card).toBeVisible({ timeout: 5_000 })
    // 触摸 tap(pointerType=touch)应直接进入该库保险箱,而不是只选中
    await card.tap()
    await expect(page.getByText('加密视频.mp4')).toBeVisible({ timeout: 5_000 })
    await expect(page.getByTestId('vault-roots')).toHaveCount(0)
  })
})
