// E2E:效率增强(#10 第一批)——删除撤销、批量进度。
// 全部 API 走 mock:鉴权/任务由 mock/server.ts,页面数据由 mock/data.ts。
import { test, expect } from './fixtures'
import { OVERVIEW as overview, setupDataMock } from './mock/data'
import { login } from './helpers'

/** 统一按仓库既有 mock 风格返回 JSON(fulfill 的 json 选项在当前 Playwright 版本下会抛错)。 */
const json = (route: any, body: unknown) =>
  route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(body) })

/** 回收站夹具:被删掉的「2024年春节.mp4」,用于撤销删除时找回。 */
const TRASHED = [
  {
    id: 't9',
    name: '2024年春节.mp4',
    origPath: '/lib1/2024年春节.mp4',
    libId: 'lib1',
    size: 1_258_291_200,
    modTime: 1_700_000_000,
    isDir: false,
    trashedAt: 1_700_000_000,
  },
]

test.describe('效率增强', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await login(page)
  })

  test('删除后可以从提示里撤销,按原路径回到原位', async ({ page }) => {
    const deletes: string[] = []
    const restores: { id: string; lib: string }[] = []
    await page.route('**/api/delete', async (r) => {
      deletes.push(JSON.stringify(r.request().postDataJSON()))
      await json(r, { ok: true })
    })
    await page.route('**/api/trash**', async (r) => {
      if (r.request().url().includes('/restore')) {
        restores.push(r.request().postDataJSON())
        await json(r, { restored: '/lib1/2024年春节.mp4' })
        return
      }
      await json(r, TRASHED)
    })

    await page.goto('/#/browse?lib=lib1')
    await expect(page.getByTestId('file-entry')).toHaveCount(3)

    // 行菜单 → 删除 → 确认
    const row = page.getByTestId('file-entry').filter({ hasText: '2024年春节.mp4' })
    await row.getByTestId('entry-more').click()
    await page.locator('.rowmenu__item', { hasText: '删除' }).click()
    await page.getByTestId('delete-confirm').click()

    await expect(page.locator('.ln-toast').filter({ hasText: '已删除 1 项' })).toBeVisible()
    expect(deletes).toHaveLength(1)

    // 撤销:提示上的动作按钮,点了才真的恢复
    await page.getByTestId('toast-action').click()
    await expect(page.locator('.ln-toast').filter({ hasText: '已撤销删除' })).toBeVisible()
    expect(restores).toEqual([{ id: 't9', lib: 'lib1' }])
  })

  test('多选删除时显示批量进度,完成后收起', async ({ page }) => {
    await page.route('**/api/delete', async (r) => {
      // 放慢一点,让进度条有可见的时间
      await new Promise((res) => setTimeout(res, 220))
      await json(r, { ok: true })
    })

    await page.goto('/#/browse?lib=lib1')
    await page.getByTestId('toolbar-select-all').click()
    await expect(page.getByTestId('selbar')).toContainText('已选 3/3')
    await page.getByTestId('selbar').getByRole('button', { name: '删除' }).click()
    await page.getByTestId('delete-confirm').click()

    const bar = page.getByTestId('batch-progress')
    await expect(bar).toBeVisible()
    await expect(bar).toContainText('删除')
    await expect(bar).toContainText('/3')
    // 全部完成后进度条收起,并给出可撤销的提示
    await expect(bar).toBeHidden({ timeout: 5000 })
    await expect(page.locator('.ln-toast').filter({ hasText: '已删除 3 项' })).toBeVisible()
  })
})

test('列表列头排序:点同一列切方向,换列给默认方向', async ({ page, setupMock }) => {
  await setupMock(page, { scenario: 'normal-user' })
  await setupDataMock(page)
  await login(page)
  await page.goto('/#/browse?lib=lib1')

  const rows = page.getByTestId('file-entry')
  await expect(rows).toHaveCount(3)

  // 默认按名称升序
  await expect(page.getByTestId('sort-name')).toHaveAttribute('data-sort', 'asc')

  // 换到大小:默认降序(大的在前),目录仍然排首位
  await page.getByTestId('sort-size').click()
  await expect(page.getByTestId('sort-size')).toHaveAttribute('data-sort', 'desc')
  await expect(page.getByTestId('sort-name')).not.toHaveAttribute('data-sort', /asc|desc/)
  await expect(rows.nth(1)).toContainText('2024年春节.mp4')
  await expect(rows.nth(2)).toContainText('个人文档.txt')

  // 再点同一列:切回升序
  await page.getByTestId('sort-size').click()
  await expect(page.getByTestId('sort-size')).toHaveAttribute('data-sort', 'asc')
  await expect(rows.nth(1)).toContainText('个人文档.txt')
  await expect(rows.nth(2)).toContainText('2024年春节.mp4')
})

test('Ctrl+L 路径跳转:同库换目录、跨库带出库名、Esc 取消', async ({ page, setupMock }) => {
  await setupMock(page, { scenario: 'normal-user' })
  await setupDataMock(page)
  await login(page)
  await page.goto('/#/browse?lib=lib1')
  await expect(page.getByTestId('file-entry').first()).toBeVisible()

  // 同库跳子目录
  await page.keyboard.press('Control+l')
  await expect(page.getByTestId('path-jump')).toBeVisible()
  await page.getByTestId('path-jump-input').fill('/lib1/家庭照片')
  await page.getByTestId('path-jump-input').press('Enter')
  await expect(page.getByTestId('breadcrumb')).toContainText('家庭照片')
  await expect(page.getByTestId('path-jump')).toHaveCount(0)

  // 跨库:换成 lib2,面包屑出现库名
  await page.getByTestId('breadcrumb').click()
  await page.keyboard.press('Control+l')
  await page.getByTestId('path-jump-input').fill('/lib2')
  await page.getByTestId('path-jump-input').press('Enter')
  await expect(page.getByTestId('breadcrumb')).toContainText('照片归档')
  await expect(page).toHaveURL(/scope=lib%3Alib2|lib=lib2/)

  // Esc 取消不跳转
  await page.keyboard.press('Control+l')
  await page.getByTestId('path-jump-input').fill('/lib1/家庭影音')
  await page.getByTestId('path-jump-input').press('Escape')
  await expect(page.getByTestId('path-jump')).toHaveCount(0)
  await expect(page.getByTestId('breadcrumb')).toContainText('照片归档')
})

/** 选一个与 lib1 现有文件重名的文件塞进隐藏 input。 */
async function pickDuplicate(page: import('@playwright/test').Page) {
  await page.locator('input[type="file"]').setInputFiles({
    name: '个人文档.txt',
    mimeType: 'text/plain',
    buffer: Buffer.from('duplicate'),
  })
}

test('上传同名文件:默认自动改名,提示新名字并正常上传', async ({ page, setupMock }) => {
  await setupMock(page, { scenario: 'normal-user' })
  await setupDataMock(page)
  await login(page)
  await page.goto('/#/browse?lib=lib1')
  await expect(page.getByTestId('file-entry').first()).toBeVisible()

  await pickDuplicate(page)
  await expect(page.getByTestId('upload-conflict')).toBeVisible()
  await expect(page.getByTestId('upload-conflict')).toContainText('个人文档.txt')

  await page.getByTestId('conflict-mode-rename').check()
  await page.getByTestId('conflict-go').click()

  await expect(page.locator('.ln-toast').filter({ hasText: '个人文档 (1).txt' })).toBeVisible()
  await expect(page.locator('.tctask')).toHaveCount(1)
})

test('上传同名文件:可选跳过,不上传也不覆盖', async ({ page, setupMock }) => {
  await setupMock(page, { scenario: 'normal-user' })
  await setupDataMock(page)
  await login(page)
  await page.goto('/#/browse?lib=lib1')
  await expect(page.getByTestId('file-entry').first()).toBeVisible()

  await pickDuplicate(page)
  await page.getByTestId('upload-conflict').waitFor()
  await page.getByTestId('conflict-mode-skip').check()
  await page.getByTestId('conflict-go').click()

  await expect(page.locator('.ln-toast').filter({ hasText: '已跳过 1 个同名文件' })).toBeVisible()
  await expect(page.locator('.tctask')).toHaveCount(0)
})

test('上传同名文件:记住选择后不再弹窗', async ({ page, setupMock }) => {
  await setupMock(page, { scenario: 'normal-user' })
  await setupDataMock(page)
  await login(page)
  await page.goto('/#/browse?lib=lib1')
  await expect(page.getByTestId('file-entry').first()).toBeVisible()

  await pickDuplicate(page)
  await page.getByTestId('upload-conflict').waitFor()
  await page.getByTestId('conflict-mode-rename').check()
  await page.getByTestId('conflict-remember').check()
  await page.getByTestId('conflict-go').click()
  await expect(page.locator('.tctask')).toHaveCount(1)

  await pickDuplicate(page)
  await expect(page.getByTestId('upload-conflict')).toHaveCount(0)
  await expect(page.locator('.tctask')).toHaveCount(2)
})

test('最近访问:记录打开过的目录,可一键跳回与清空', async ({ page, setupMock }) => {
  await setupMock(page, { scenario: 'normal-user' })
  await setupDataMock(page)
  await login(page)
  await page.goto('/#/browse?lib=lib1')
  await expect(page.getByTestId('file-entry').first()).toBeVisible()

  // 先去一个子目录,让历史里有两级
  await page.keyboard.press('Control+l')
  await page.getByTestId('path-jump-input').fill('/lib1/家庭照片')
  await page.getByTestId('path-jump-input').press('Enter')
  await expect(page.getByTestId('breadcrumb')).toContainText('家庭照片')

  await page.getByTestId('recent-btn').click()
  await expect(page.getByTestId('recent-pop')).toBeVisible()
  const items = page.getByTestId('recent-item')
  await expect(items).toHaveCount(2)
  await expect(items.nth(0)).toContainText('家庭影音 / 家庭照片')
  await expect(items.nth(1)).toContainText('家庭影音')

  // 点库根那条跳回去
  await items.nth(1).click()
  await expect(page.getByTestId('recent-pop')).toHaveCount(0)
  await expect(page.getByTestId('breadcrumb')).not.toContainText('家庭照片')

  // 清空
  await page.getByTestId('recent-btn').click()
  await page.getByTestId('recent-clear').click()
  await page.getByTestId('recent-btn').click()
  await expect(page.getByTestId('recent-pop')).toContainText('还没有访问记录')
})

test('左栏拖拽:拖到库做移动,拖到回收站先确认再删除', async ({ page, setupMock }) => {
  await setupMock(page, { scenario: 'normal-user' })
  await setupDataMock(page)
  await login(page)
  const moves: unknown[] = []
  await page.route('**/api/move', async (r) => {
    moves.push(r.request().postDataJSON())
    await json(r, { ok: true, count: 1, errors: [] })
  })
  const deletes: unknown[] = []
  await page.route('**/api/delete', async (r) => {
    deletes.push(r.request().postDataJSON())
    await json(r, { ok: true })
  })

  await page.goto('/#/browse?lib=lib1')
  await expect(page.getByTestId('file-entry')).toHaveCount(3)
  // 先进子目录:库根不能「拖回库根」
  await page.keyboard.press('Control+l')
  await page.getByTestId('path-jump-input').fill('/lib1/家庭照片')
  await page.getByTestId('path-jump-input').press('Enter')
  await expect(page.getByTestId('breadcrumb')).toContainText('家庭照片')

  // 拖到左栏的库 → 移动到该库根
  await page
    .getByTestId('file-entry')
    .filter({ hasText: '个人文档.txt' })
    .first()
    .dragTo(page.getByTestId('scope-lib-lib1'))
  await expect(page.locator('.ln-toast').last()).toContainText('已移动 1 项到「家庭影音」')
  expect(moves).toEqual([{ vpaths: ['/lib1/家庭照片/个人文档.txt'], dest: '/lib1' }])

  // 拖到回收站 → 确认后才发删除请求
  await page
    .getByTestId('file-entry')
    .filter({ hasText: '2024年春节.mp4' })
    .first()
    .dragTo(page.getByTestId('scope-trash'))
  await expect(page.getByTestId('confirm-ok')).toBeVisible()
  expect(deletes).toHaveLength(0)
  await page.getByTestId('confirm-ok').click()
  await expect(page.locator('.ln-toast').last()).toContainText('已删除 1 项(进回收站)')
  expect(deletes[0]).toMatchObject({ vpath: '/lib1/家庭照片/2024年春节.mp4' })

  // 拖到左栏「我的收藏」→ 直接加入收藏
  const favs: unknown[] = []
  await page.route('**/api/favorites*', async (r) => {
    if (r.request().method() === 'POST') favs.push(r.request().postDataJSON())
    await json(r, { items: [] })
  })
  await page
    .getByTestId('file-entry')
    .filter({ hasText: '个人文档.txt' })
    .first()
    .dragTo(page.getByTestId('scope-favorites'))
  await expect(page.locator('.ln-toast').last()).toContainText('已收藏 1 项')
  expect(favs[0]).toEqual({ vpath: '/lib1/家庭照片/个人文档.txt' })
})

test.describe('批次C 面包屑与空间校验', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await login(page)
  })

  test('面包屑箭头可以展开同级目录并直接跳过去', async ({ page }) => {
    const dir = { isDir: true, size: 0, modTime: 1_735_689_600 }
    const file = { isDir: false, size: 1_258_291_200, modTime: 1_735_689_600 }
    // 自定义 /api/ls:根目录放两个兄弟目录,子目录放一个文件
    await page.route('**/api/ls*', async (r) => {
      const vpath = new URL(r.request().url()).searchParams.get('vpath') ?? ''
      const body = {
        lib: { id: 'lib1', name: '家庭影音', path: 'D:\\Media', readOnly: false, offline: false },
        path: vpath,
        exists: true,
        entries:
          vpath === '/lib1'
            ? [
                { name: '家庭照片', ...dir },
                { name: '旅行记录', ...dir },
                { name: '2024年春节.mp4', ...file },
              ]
            : [{ name: '2024年春节.mp4', ...file }],
      }
      await json(r, body)
    })
    await page.goto('/ui/#/browse?lib=lib1')
    await expect(page.getByTestId('breadcrumb')).toContainText('家庭影音')
    await page.getByTestId('file-entry').filter({ hasText: '家庭照片' }).first().dblclick()
    await expect(page.getByTestId('breadcrumb')).toContainText('家庭照片')

    await page.getByTestId('crumb-caret-1').click()
    await expect(page.getByTestId('crumb-menu')).toBeVisible()
    await page.getByTestId('crumb-jump-旅行记录').click()
    await expect(page.getByTestId('crumb-menu')).toHaveCount(0)
    await expect(page.getByTestId('breadcrumb')).toContainText('旅行记录')
  })

  test('复制到空间不足的目标库时先确认,确认后才真正发出请求', async ({ page }) => {
    // 目标库几乎没空间:10MB 剩余 vs 1.17GB 文件
    await page.route('**/api/overview', async (r) => {
      const body = JSON.parse(JSON.stringify(overview))
      body.libs[1].freeMB = 10
      await json(r, body)
    })
    const copies: unknown[] = []
    await page.route('**/api/copy', async (r) => {
      copies.push(r.request().postDataJSON())
      await json(r, { ok: true, count: 1, errors: [] })
    })
    await page.goto('/ui/#/browse?lib=lib1')
    await page
      .getByTestId('file-entry')
      .filter({ hasText: '2024年春节.mp4' })
      .first()
      .getByTestId('entry-check')
      .click()
    await page.getByTestId('selbar').getByRole('button', { name: '复制' }).click()
    await page.getByTestId('fp-lib-lib2').click()
    await page.getByTestId('fp-confirm').click()

    await expect(page.getByTestId('confirm-ok')).toBeVisible()
    await expect(page.locator('.ln-modal__panel').last()).toContainText('目标空间可能不足')
    expect(copies).toHaveLength(0)
    await page.getByTestId('confirm-ok').click()
    await expect.poll(() => copies.length).toBe(1)
  })
})
