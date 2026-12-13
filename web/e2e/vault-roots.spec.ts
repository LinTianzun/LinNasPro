// E2E:保险箱根层「存储库总览」——先选存储库,再进该库的保险箱。
import { test, expect } from './fixtures'

test.describe('保险箱存储库总览', () => {
  test('根层显示存储库卡片,点库进入后再看文件', async ({ page, setupMock }) => {
    await setupMock(page, {
      scenario: 'normal-user',
      extraRoutes: [
        async (p) => {
          await p.route('**/api/vault/roots*', async (r) => {
            await r.fulfill({
              status: 200,
              contentType: 'application/json',
              body: JSON.stringify({
                roots: [
                  { id: '', libId: '', name: '保险箱', libName: '保险箱', usedBytes: 0, totalBytes: 0, freeBytes: 0, files: 0, available: false },
                  { id: 'lib1', libId: 'lib1', name: '家庭影音', libName: '家庭影音', usedBytes: 2048 * 1024 * 1024, totalBytes: 10 * 1024 * 1024 * 1024, freeBytes: 8 * 1024 * 1024 * 1024, files: 3, available: true },
                ],
              }),
            })
          })
          await p.route('**/api/vault/ls*', async (r) => {
            const u = new URL(r.request().url())
            const pth = u.searchParams.get('path') ?? ''
            const body = pth.startsWith('lib:lib1')
              ? [{ name: '加密视频.mp4', path: 'lib:lib1/加密视频.mp4', size: 1024, modTime: 1735689600, isDir: false, lib: 'lib1', libName: '家庭影音' }]
              : []
            await r.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(body) })
          })
        },
      ],
    })

    await page.goto('/')
    await page.getByPlaceholder('输入用户名').fill('admin')
    await page.getByPlaceholder('输入密码').fill('admin')
    await page.getByRole('button', { name: '登录' }).click()
    await page.getByRole('link', { name: '隐私保险箱' }).click()
    await page.getByLabel('保险箱密码').fill('test-password-123')
    await page.getByRole('button', { name: '解锁' }).click()

    // 根层:两张库卡片,容量文案是「保险箱已占用 X / 共 Y」
    const card = page.getByTestId('vault-root-lib1')
    await expect(card).toBeVisible({ timeout: 5_000 })
    await expect(card).toContainText('家庭影音')
    await expect(card).toContainText('保险箱已占用')
    await expect(card).toContainText('3 个文件')
    await expect(page.getByTestId('vault-root-primary')).toBeVisible()

    // 总览支持列表 / 网格切换:两种模式都保留 vault-roots 容器,列表模式右侧显示可用状态
    const roots = page.getByTestId('vault-roots')
    await page.getByTestId('vault-view-list').click()
    await expect(roots).toHaveClass(/vroots--list/)
    await expect(card).toContainText('可用')
    await page.getByTestId('vault-view-grid').click()
    await expect(roots).toHaveClass(/vroots--grid/)
    // 切回列表,便于按行操作「更多」菜单
    await page.getByTestId('vault-view-list').click()

    // 点进该库 → 只列这个库的保险箱内容
    await card.click()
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
