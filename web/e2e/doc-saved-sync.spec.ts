// 书签 / 书单跨设备同步门禁:
// 1. 打开阅读器拉取远端快照(含 Web / Android 两种书签),本机新增与删除走 POST 推送;
// 2. 小说阅读空间打开时同步远端书签与书单并刷新统计。
import { readFileSync } from 'node:fs'
import { test, expect, type Page } from './fixtures'
import { setupDataMock } from './mock/data'
import { login } from './helpers'

const HIT = {
  libId: 'lib1',
  path: '/lib1/docs/测试小说.txt',
  name: '测试小说.txt',
  size: 4096,
  modTime: 1707000000,
  kind: 'doc',
}
const OTHER = '/lib1/docs/另一本.txt'

interface WireBookmark {
  id: string
  vpath: string
  name?: string
  page?: number
  pct?: number
  chapter?: number
  para?: number
  chapterTitle?: string
  snippet?: string
  platform?: string
  at: number
  deleted?: boolean
}
interface WireList {
  id: string
  name?: string
  createdAt: number
  updatedAt: number
  deleted?: boolean
  items?: Array<{ path: string; name?: string; size?: number; modTime?: number; page?: number; pct?: number; at?: number }>
}

function chapterText(no: number): string {
  return Array.from(
    { length: 30 },
    (_, i) => `第${no}章第${i + 1}段：风从山谷吹来，旧书页在灯下轻轻翻动，记录着这一段旅程。`,
  ).join('\n')
}

/** 注册有状态的 /api/doc/saved mock,返回状态与收到的 POST 请求。 */
async function mockSaved(page: Page): Promise<{ state: { bookmarks: WireBookmark[]; booklists: WireList[] }; posts: Array<{ bookmarks?: WireBookmark[]; booklists?: WireList[] }> }> {
  const state = {
    bookmarks: [
      { id: 'bm-web-1', vpath: OTHER, name: '另一本.txt', page: 2, pct: 35, platform: 'web', at: 1000 },
      {
        id: 'bm-android-1',
        vpath: OTHER,
        name: '另一本.txt',
        page: 0,
        pct: 60,
        chapter: 6,
        para: 3,
        chapterTitle: '第六十章 远行',
        snippet: 'Android 设备上记录的书签',
        platform: 'android',
        at: 1200,
      },
    ] as WireBookmark[],
    booklists: [
      {
        id: 'dl-remote-1',
        name: '远端书单',
        createdAt: 900,
        updatedAt: 900,
        items: [{ path: HIT.path, name: HIT.name, size: HIT.size, modTime: HIT.modTime, page: 1, pct: 10, at: 900 }],
      },
    ] as WireList[],
  }
  const posts: Array<{ bookmarks?: WireBookmark[]; booklists?: WireList[] }> = []
  await page.route('**/api/doc/saved', async (route) => {
    if (route.request().method() === 'GET') {
      await route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(state) })
      return
    }
    const body = (route.request().postDataJSON() || {}) as { bookmarks?: WireBookmark[]; booklists?: WireList[] }
    posts.push(body)
    for (const b of body.bookmarks || []) {
      const i = state.bookmarks.findIndex((x) => x.id === b.id)
      if (i >= 0) state.bookmarks[i] = b
      else state.bookmarks.push(b)
    }
    for (const l of body.booklists || []) {
      const i = state.booklists.findIndex((x) => x.id === l.id)
      if (i >= 0) state.booklists[i] = l
      else state.booklists.push(l)
    }
    await route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(state) })
  })
  return { state, posts }
}

async function mockDoc(page: Page): Promise<void> {
  await page.route(/\/api\/media\?/, (route) => {
    const u = new URL(route.request().url())
    const t = u.searchParams.get('type')
    const offset = Number(u.searchParams.get('offset') || 0)
    const limit = Number(u.searchParams.get('limit') || 50)
    const body = t === 'doc' ? [HIT].slice(offset, offset + limit) : []
    return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(body) })
  })
  await page.route('**/api/media/doc*', (route) =>
    route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({
        name: HIT.name,
        supported: true,
        format: 'txt',
        size: HIT.size,
        modTime: HIT.modTime,
        words: 2400,
        text: '',
        chapters: [
          { title: '第一卷 风起', text: '', level: 1 },
          { title: '第一章 初见', text: chapterText(1), level: 2 },
          { title: '第二章 重逢', text: chapterText(2), level: 2 },
        ],
      }),
    }),
  )
}

test.describe('媒体文档书签 / 书单跨设备同步', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await login(page)
  })

  test('阅读器拉取远端书签与书单,本机新增 / 删除会推送', async ({ page }) => {
    const { posts } = await mockSaved(page)
    await mockDoc(page)
    await page.goto('/#/media?type=doc')
    await page.getByTestId('media-card').first().click()
    await expect(page.getByTestId('media-doc-reader')).toBeVisible()

    // 远端书单包含当前文档:顶部书单按钮高亮计数;当前文档本身没有书签。
    await expect(page.getByTestId('doc-booklist-btn')).toContainText('书单 · 1')
    await expect(page.getByTestId('doc-booklist-btn')).toHaveClass(/dr__on/)
    await expect(page.getByRole('button', { name: '书签 · 0' })).toBeVisible()

    // 侧栏列出远端 Web / Android 两种书签:Android 来源显示章节标题 + 百分比。
    await page.getByRole('button', { name: '书签 2' }).click()
    await expect(page.getByText('另一本.txt').first()).toBeVisible()
    await expect(page.getByText('第 2 页 · 35%')).toBeVisible()
    await expect(page.getByText('第六十章 远行 · 60%')).toBeVisible()

    // 本机新增当前页书签 → 防抖后 POST 携带新增书签。
    await page.getByRole('button', { name: '书签 · 0' }).click()
    await expect(page.getByRole('button', { name: '已加书签 · P.1' })).toBeVisible()
    const addedId = await expect
      .poll(() => posts.flatMap((p) => p.bookmarks || []).find((b) => b.page === 1 && b.vpath === HIT.path && !b.deleted)?.id)
      .not.toBeUndefined()
    void addedId
    const added = posts.flatMap((p) => p.bookmarks || []).find((b) => b.page === 1 && b.vpath === HIT.path && !b.deleted)!
    expect(added.platform).toBe('web')

    // 再点一次移除 → POST 携带同 id 的删除墓碑。
    await page.getByRole('button', { name: '已加书签 · P.1' }).click()
    await expect(page.getByRole('button', { name: '书签 · 0' })).toBeVisible()
    await expect
      .poll(() => posts.flatMap((p) => p.bookmarks || []).some((b) => b.id === added.id && b.deleted === true))
      .toBe(true)
  })

  test('小说阅读空间打开时同步远端书签与书单并展示', async ({ page }) => {
    const { state } = await mockSaved(page)
    // 书架统计按当前媒体库文档聚合,把远端书签挂到当前文档上验证展示。
    state.bookmarks.forEach((b) => { b.vpath = HIT.path; b.name = HIT.name })
    await mockDoc(page)
    await page.goto('/#/media?type=doc')
    await page.getByTestId('media-doc-shelf').click()
    const shelf = page.getByTestId('doc-shelf')
    await expect(shelf).toBeVisible()
    await expect(shelf).toContainText('2 个书签')
    await expect(shelf).toContainText('1 个书单')
    await expect(shelf.getByRole('button', { name: '远端书单' })).toBeVisible()
  })

  test('小说阅读空间补全全量文档并合并跨设备阅读进度', async ({ page }) => {
    await mockSaved(page)
    const all = Array.from({ length: 101 }, (_, i) => ({
      libId: 'lib1',
      path: `/lib1/docs/书${i + 1}.txt`,
      name: `书${i + 1}.txt`,
      size: 4096 + i,
      modTime: 1707000000 + i,
      kind: 'doc',
    }))
    await page.route(/\/api\/media\?/, (route) => {
      const u = new URL(route.request().url())
      if (u.searchParams.get('type') !== 'doc') {
        return route.fulfill({ status: 200, contentType: 'application/json', body: '[]' })
      }
      const offset = Number(u.searchParams.get('offset') || 0)
      const limit = Number(u.searchParams.get('limit') || 50)
      return route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify(all.slice(offset, offset + limit)),
      })
    })
    // Android 端读到了第 101 本;Web 媒体页首页只加载前 100 本,书架打开后应补全并展示云端进度。
    await page.route('**/api/doc/progress**', (route) => {
      const u = new URL(route.request().url())
      if (route.request().method() === 'GET' && !u.searchParams.get('vpath')) {
        return route.fulfill({
          status: 200,
          contentType: 'application/json',
          body: JSON.stringify({
            items: [{
              vpath: all[100].path,
              chapter: 4,
              para: 2,
              page: 0,
              pct: 37,
              chapterTitle: '第五章 远行',
              mode: 'Vertical',
              platform: 'android',
              at: Date.now(),
            }],
          }),
        })
      }
      return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ found: false, ok: true, accepted: true }) })
    })
    await page.goto('/#/media?type=doc')
    await page.getByTestId('media-doc-shelf').click()
    const shelf = page.getByTestId('doc-shelf')
    await expect(shelf).toBeVisible()
    await expect(shelf).toContainText('101 篇文档')
    await expect(shelf.locator('.ds__hero')).toContainText('书101.txt')
    await expect(shelf.locator('.ds__hero')).toContainText('已读 37%')
    await expect(shelf).toContainText('书101.txt')
  })

  test('书架书单管理:新建 / 重命名 / 加文档 / 移出 / 导出 JSON', async ({ page }) => {
    const { posts } = await mockSaved(page)
    await mockDoc(page)
    const second = {
      libId: 'lib1',
      path: OTHER,
      name: '另一本.txt',
      size: 2048,
      modTime: 1707000000,
      kind: 'doc',
    }
    await page.route(/\/api\/media\?/, (route) => {
      const u = new URL(route.request().url())
      if (u.searchParams.get('type') !== 'doc') {
        return route.fulfill({ status: 200, contentType: 'application/json', body: '[]' })
      }
      const offset = Number(u.searchParams.get('offset') || 0)
      const limit = Number(u.searchParams.get('limit') || 50)
      return route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify([HIT, second].slice(offset, offset + limit)),
      })
    })
    await page.goto('/#/media?type=doc')
    await page.getByTestId('media-doc-shelf').click()
    const shelf = page.getByTestId('doc-shelf')
    await expect(shelf).toBeVisible()
    await shelf.getByTestId('doc-shelf-manage').click()
    const mgr = page.getByTestId('doc-shelf-manager')
    await expect(mgr).toBeVisible()

    // 新建书单(自动选中)
    await mgr.getByTestId('doc-shelf-newlist').fill('我的玄幻')
    await mgr.getByTestId('doc-shelf-create').click()
    await expect(mgr.getByTestId('doc-shelf-pick').filter({ hasText: '我的玄幻' })).toBeVisible()

    // 重命名
    await mgr.getByTestId('doc-shelf-rename').last().click()
    await mgr.getByTestId('doc-shelf-rename-input').fill('玄幻精选')
    await mgr.getByTestId('doc-shelf-rename-save').click()
    await expect(mgr.getByTestId('doc-shelf-pick').filter({ hasText: '玄幻精选' })).toBeVisible()

    // 加入一本 → 书单条目出现,候选自动隐藏该书
    await mgr.getByTestId('doc-shelf-add').filter({ hasText: '测试小说.txt' }).click()
    await expect(mgr.locator('.ds__mgr-doc')).toContainText('测试小说.txt')
    await expect(mgr.getByTestId('doc-shelf-add').filter({ hasText: '测试小说.txt' })).toHaveCount(0)
    await expect
      .poll(() => posts.flatMap((p) => p.booklists || []).some((l) => !l.deleted && l.name === '玄幻精选' && (l.items || []).some((i) => i.path === HIT.path)))
      .toBe(true)

    // 选中书单 chip → 网格只展示书单内文档;此时打开管理面板,候选仍应来自全量库
    await shelf.locator('.ds__listchip').filter({ hasText: '玄幻精选' }).click()
    await expect(shelf.locator('.ds__card')).toHaveCount(1)
    await expect(mgr.getByTestId('doc-shelf-add').filter({ hasText: '另一本.txt' })).toBeVisible()

    // 移出文档
    await mgr.getByTestId('doc-shelf-remove').first().click()
    await expect(mgr.getByTestId('doc-shelf-add').filter({ hasText: '测试小说.txt' })).toBeVisible()

    // 导出 JSON 下载,内容与 Web 导入协议同形
    const downloadPromise = page.waitForEvent('download')
    await page.getByTestId('doc-shelf-export-json').click()
    const download = await downloadPromise
    expect(download.suggestedFilename()).toMatch(/^linNasPro-doc-saved-\d{8}\.json$/)
    const exported = JSON.parse(readFileSync(await download.path(), 'utf8')) as { booklists: Array<{ name: string }>; bookmarks: unknown[] }
    expect(exported.booklists.some((l) => l.name === '玄幻精选')).toBe(true)
    expect(Array.isArray(exported.bookmarks)).toBe(true)
  })
})