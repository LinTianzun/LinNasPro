// E2E:目录静默同步失败时不能把正在看的列表换成整页错误态。
// 只给用户一条轻提示,下一次成功自动清掉。
import { test, expect } from './fixtures'
import { setupDataMock, OVERVIEW } from './mock/data'
import { login } from './helpers'

const json = (route: any, body: unknown) =>
  route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(body) })

const ENTRIES = [
  { name: '甲.txt', size: 10, isDir: false, mtime: 1_760_000_000_000 },
  { name: '乙.txt', size: 20, isDir: false, mtime: 1_760_000_000_000 },
]

/** 浏览器里模拟「切回前台」:可见性是只读属性,只能覆盖 getter 再派事件。 */
async function backToForeground(page: any) {
  await page.evaluate(() => {
    Object.defineProperty(document, 'visibilityState', { configurable: true, get: () => 'visible' })
    document.dispatchEvent(new Event('visibilitychange'))
  })
}

test('静默同步失败保留列表并给轻提示,恢复后提示消失', async ({ page, setupMock }) => {
  await setupMock(page, { scenario: 'normal-user' })
  await setupDataMock(page)
  let lsCalls = 0
  let offline = true
  await page.route('**/api/ls*', async (route: any) => {
    lsCalls++
    if (!offline) {
      const url = new URL(route.request().url())
      const vpath = url.searchParams.get('vpath') || '/lib1'
      const libId = vpath.split('/')[1] || 'lib1'
      const lib = OVERVIEW.libs.find((l) => l.id === libId) ?? OVERVIEW.libs[0]
      await json(route, {
        lib: { id: lib.id, name: lib.name, path: lib.path, readOnly: false },
        path: vpath,
        exists: true,
        entries: ENTRIES,
      })
      return
    }
    if (lsCalls === 1) {
      await json(route, {
        lib: { id: 'lib1', name: '家庭影音', path: 'D:\\Media\\Movies', readOnly: false },
        path: '/lib1',
        exists: true,
        entries: ENTRIES,
      })
      return
    }
    await route.abort('failed')
  })
  await login(page)
  await page.goto('/#/browse?lib=lib1')
  await expect(page.getByTestId('file-entry')).toHaveCount(2)
  await expect(page.getByTestId('browse-sync-warning')).toHaveCount(0)

  await backToForeground(page)
  await expect(page.getByTestId('browse-sync-warning')).toBeVisible()
  await expect(page.getByTestId('file-entry')).toHaveCount(2)
  await expect(page.getByText('目录读取失败')).toHaveCount(0)

  offline = false
  await backToForeground(page)
  await expect(page.getByTestId('browse-sync-warning')).toHaveCount(0)
  await expect(page.getByTestId('file-entry')).toHaveCount(2)
})
