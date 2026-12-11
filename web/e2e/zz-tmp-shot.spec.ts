// 临时截图脚本(用后即删),用于人工核对下钻工具条两行。
import { test } from './fixtures'
import { setupDataMock } from './mock/data'

test('tmp: combo drill screenshots', async ({ page, setupMock }) => {
  await page.setViewportSize({ width: 1440, height: 900 })
  await setupMock(page, { scenario: 'normal-user' })
  await setupDataMock(page)
  await page.route('**/api/favfolders/entries*', (route) =>
    route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({
        id: 'ff1',
        name: '旅行照片',
        entries: [
          { vpath: '/lib1/2024年春节.mp4', name: '2024年春节.mp4', isDir: false, size: 100, modTime: 1, kind: 'video', libId: 'lib1', missing: false },
          { vpath: '/lib1/家庭照片', name: '家庭照片', isDir: true, size: 0, modTime: 1, kind: 'dir', libId: 'lib1', missing: false },
        ],
      }),
    }),
  )
  await page.route('**/api/favfolders', (route) =>
    route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({ items: [{ id: 'ff1', name: '旅行照片', createdAt: 1, updatedAt: 2, entries: [{ vpath: '/lib1/2024年春节.mp4', name: '2024年春节.mp4', isDir: false, addedAt: 1 }] }] }),
    }),
  )
  await page.goto('/')
  await page.getByPlaceholder('输入用户名').fill('admin')
  await page.getByPlaceholder('输入密码').fill('admin')
  await page.getByRole('button', { name: '登录' }).click()
  await page.goto('/#/browse?scope=favorites')
  await page.getByTestId('favfolder-ff1').dblclick()
  await page.getByTestId('agg-combo').waitFor()
  await page.screenshot({ path: 'tmp-combo-full.png' })
  await page.screenshot({ path: 'tmp-combo-top.png', clip: { x: 200, y: 60, width: 700, height: 130 } })
})
