// E2E:批 ③「操作闭环」——目录内搜索、类型页键盘导航、批量失败逐项重试、移动/复制撤销。
// 这四项此前只有实现与类型检查,没有门禁;这里把用户可见的闭环逐条钉住。
import { test, expect } from './fixtures'
import { setupDataMock } from './mock/data'
import { login } from './helpers'

/** 统一按仓库既有 mock 风格返回 JSON(fulfill 的 json 选项在当前 Playwright 版本下会抛错)。 */
const json = (route: any, body: unknown) =>
  route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(body) })

/** 类型页夹具:三条视频,顺序即键盘光标的期望顺序。 */
const HITS = [
  { libId: 'lib1', libName: '家庭影音', vpath: '/lib1/a.mp4', name: 'a.mp4', size: 1000, modTime: 1_700_000_100, kind: 'video', dir: '/lib1' },
  { libId: 'lib1', libName: '家庭影音', vpath: '/lib1/b.mp4', name: 'b.mp4', size: 2000, modTime: 1_700_000_200, kind: 'video', dir: '/lib1' },
  { libId: 'lib1', libName: '家庭影音', vpath: '/lib1/c.mp4', name: 'c.mp4', size: 3000, modTime: 1_700_000_300, kind: 'video', dir: '/lib1' },
]

test.describe('操作闭环', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await login(page)
  })

  test('目录内搜索:命中即过滤、无命中给出口、换目录自动清空', async ({ page }) => {
    await page.goto('/#/browse?lib=lib1')
    await expect(page.getByTestId('file-entry')).toHaveCount(3)

    // 搜索框只在目录页出现,占位文案说明作用范围是「本目录」
    const box = page.getByTestId('dir-search')
    await expect(box).toBeVisible()
    await expect(box.locator('input')).toHaveAttribute('placeholder', '在本目录内搜索…')

    await box.locator('input').fill('春节')
    await expect(page.getByTestId('file-entry')).toHaveCount(1)
    await expect(page.getByTestId('file-entry').first()).toContainText('2024年春节.mp4')

    // 无命中:说清「搜的是什么、目录里一共几项」,并给一键清除
    await box.locator('input').fill('ZZZ不可能命中ZZZ')
    const empty = page.getByTestId('filter-empty')
    await expect(empty).toBeVisible()
    await expect(empty).toContainText('已搜索「ZZZ不可能命中ZZZ」')
    await expect(empty).toContainText('3 项')
    await page.getByTestId('clear-type-filter').click()
    await expect(page.getByTestId('file-entry')).toHaveCount(3)

    // 搜索词不跟着进下一个目录(否则进去就空,像是目录坏了)
    await box.locator('input').fill('家庭')
    await page.getByTestId('file-entry').filter({ hasText: '家庭照片' }).dblclick()
    await expect(page.getByTestId('breadcrumb')).toContainText('家庭照片')
    await expect(page.getByTestId('dir-search').locator('input')).toHaveValue('')
  })

  test('类型页键盘导航:↑↓ 落位、Home/End 到两端', async ({ page }) => {
    await page.route('**/api/files/by-kind*', async (r) =>
      json(r, { items: HITS, total: HITS.length, limit: 80, offset: 0, kind: 'video' }),
    )
    await page.goto('/#/browse?scope=type:video')
    const rows = page.locator('.tvrow')
    await expect(rows).toHaveCount(3)
    // 未落位时不该有光标(否则用户不知道选中了谁)
    await expect(page.locator('.tvrow.is-cur')).toHaveCount(0)

    // 首次按 ↓ 落在首项
    await page.keyboard.press('ArrowDown')
    await expect(page.locator('.tvrow.is-cur')).toHaveAttribute('data-type-vpath', '/lib1/a.mp4')
    await page.keyboard.press('ArrowDown')
    await expect(page.locator('.tvrow.is-cur')).toHaveAttribute('data-type-vpath', '/lib1/b.mp4')
    await page.keyboard.press('ArrowUp')
    await expect(page.locator('.tvrow.is-cur')).toHaveAttribute('data-type-vpath', '/lib1/a.mp4')

    await page.keyboard.press('End')
    await expect(page.locator('.tvrow.is-cur')).toHaveAttribute('data-type-vpath', '/lib1/c.mp4')
    await page.keyboard.press('Home')
    await expect(page.locator('.tvrow.is-cur')).toHaveAttribute('data-type-vpath', '/lib1/a.mp4')
  })

  test('类型页虚拟滚动:300 项只渲染可视窗口,End 能滚到最后一项', async ({ page }) => {
    // 大列表:300 条,超出 VIRTUAL_MIN(120)才启用虚拟滚动
    const many = Array.from({ length: 300 }, (_, i) => ({
      libId: 'lib1',
      libName: '家庭影音',
      vpath: `/lib1/v${String(i).padStart(3, '0')}.mp4`,
      name: `v${String(i).padStart(3, '0')}.mp4`,
      size: 1000 + i,
      modTime: 1_700_000_000 + i,
      kind: 'video',
      dir: '/lib1',
    }))
    await page.route('**/api/files/by-kind*', async (r) =>
      json(r, { items: many, total: many.length, limit: 80, offset: 0, kind: 'video' }),
    )
    await page.goto('/#/browse?scope=type:video')
    // 只渲染可视窗口(±overscan),不是 300 行
    const rows = page.locator('.tvrow')
    await expect(rows.first()).toBeVisible()
    const rendered = await rows.count()
    expect(rendered).toBeGreaterThan(0)
    expect(rendered).toBeLessThan(80)

    // 键盘 End:光标落到第 300 项,并且它真的被滚进视口(虚拟化后要先滚才能渲染)
    await page.keyboard.press('End')
    const last = page.locator('.tvrow.is-cur')
    await expect(last).toHaveAttribute('data-type-vpath', '/lib1/v299.mp4')
    await expect(last).toBeInViewport()
  })

  test('批量删除有失败项:进度条不收起,「重试失败项」只重跑失败的那条', async ({ page }) => {
    let failOnce = true
    const deletes: string[] = []
    await page.route('**/api/delete', async (r) => {
      const body = r.request().postDataJSON() as { vpath: string }
      deletes.push(body.vpath)
      if (body.vpath.endsWith('个人文档.txt') && failOnce) {
        failOnce = false
        await r.fulfill({ status: 500, contentType: 'application/json', body: JSON.stringify({ error: '磁盘忙' }) })
        return
      }
      await json(r, { ok: true })
    })

    await page.goto('/#/browse?lib=lib1')
    await page.getByTestId('toolbar-select-all').click()
    await expect(page.getByTestId('selbar')).toContainText('已选 3/3')
    await page.getByTestId('selbar').getByRole('button', { name: '删除' }).click()
    await page.getByTestId('delete-confirm').click()

    const bar = page.getByTestId('batch-progress')
    await expect(bar).toBeVisible()
    // 失败后留住进度条与失败清单,给出重试出口
    await expect(page.getByTestId('batch-retry')).toBeVisible()
    await expect(page.getByTestId('batch-dismiss')).toBeVisible()

    await page.getByTestId('batch-retry').click()
    await expect(bar).toBeHidden({ timeout: 5000 })
    // 只重跑失败项:成功过的两条没有第二次请求
    expect(deletes.filter((p) => p.endsWith('个人文档.txt'))).toHaveLength(2)
    expect(deletes.filter((p) => p.endsWith('2024年春节.mp4'))).toHaveLength(1)
    expect(deletes.filter((p) => p.endsWith('家庭照片'))).toHaveLength(1)
  })

  test('移动完成后可从提示撤销:副本按原目录搬回', async ({ page }) => {
    const moves: { vpaths: string[]; dest: string }[] = []
    await page.route('**/api/move', async (r) => {
      const body = r.request().postDataJSON() as { vpaths: string[]; dest: string }
      moves.push(body)
      await json(r, { ok: true, count: body.vpaths.length, errors: [] })
    })

    await page.goto('/#/browse?lib=lib1')
    await page.getByTestId('file-entry').filter({ hasText: '个人文档.txt' }).getByTestId('entry-check').click()
    await page.getByTestId('selbar').getByRole('button', { name: '移动' }).click()
    await page.getByTestId('fp-lib-lib2').click()
    await page.getByTestId('fp-confirm').click()

    await expect(page.locator('.ln-toast').filter({ hasText: '移动完成:1 项' })).toBeVisible()
    expect(moves).toHaveLength(1)
    expect(moves[0]).toEqual({ vpaths: ['/lib1/个人文档.txt'], dest: '/lib2' })

    // 撤销:把目标目录里的这份按原目录搬回,而不是重新勾选再操作一遍
    await page.getByTestId('toast-action').click()
    await expect.poll(() => moves.length).toBe(2)
    expect(moves[1]).toEqual({ vpaths: ['/lib2/个人文档.txt'], dest: '/lib1' })
    await expect(page.locator('.ln-toast').filter({ hasText: '已撤销移动' })).toBeVisible()
  })
})
