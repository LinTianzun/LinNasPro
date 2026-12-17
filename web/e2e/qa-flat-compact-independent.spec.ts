// QA 独立复验:合集根视图展平 / 双击播单 / N+1 / 去重归一化,以及播放列表紧凑化与图片留白。
// 刻意不复用工程师与既有 QA 用例的 mock 数据与断言,全部独立设计以捕获实现回退。
import { test, expect, type Page } from './fixtures'
import { setupDataMock } from './mock/data'
import { login } from './helpers'

type Kind = 'video' | 'image' | 'audio'
type Hit = { libId: string; path: string; name: string; size: number; modTime: number; kind: Kind }

const hit = (path: string, name: string, kind: Kind = 'video'): Hit => ({
  libId: 'lib1',
  path,
  name,
  size: 4096,
  modTime: 1707000000,
  kind,
})

const dirMeta = (vpath: string, name: string) => ({
  vpath,
  name,
  isDir: true,
  size: 0,
  modTime: 1707000000,
  kind: 'dir',
  libId: 'lib1',
  missing: false,
})

const fileMeta = (vpath: string, name: string, extra: Record<string, unknown> = {}) => ({
  vpath,
  name,
  isDir: false,
  size: 4096,
  modTime: 1707000000,
  kind: 'video',
  libId: 'lib1',
  missing: false,
  ...extra,
})

/** 从 hash 路由解析深链 query,避免依赖页面内部状态。 */
function queryOf(url: string): URLSearchParams {
  const raw = new URL(url).hash.replace(/^#\/?/, '')
  return new URLSearchParams(raw.split('?')[1] || '')
}

/** 两个季文件夹,各 2 集;乱序喂入 10/01/02/11;另有直存特典 + 两条路径变体重复项。 */
const SEASON_A = '/lib1/第一季'
const SEASON_B = '/lib1/第二季'
const EP_A1 = `${SEASON_A}/第01集.mp4`
const EP_A2 = `${SEASON_A}/第02集.mp4`
const EP_B10 = `${SEASON_B}/第10集.mp4`
const EP_B11 = `${SEASON_B}/第11集.mp4`
const EP_BONUS = '/lib1/合集直存/特典.mp4'
const EXPECTED_FLAT = ['第01集.mp4', '第02集.mp4', '第10集.mp4', '第11集.mp4', '特典.mp4']
/** 展平按「合集条目顺序」分组铺开:第二季条目在前,组内自然序,直存垫底(2.5.40 拖拽排序语义)。 */
const EXPECTED_FLAT_GROUPED = ['第10集.mp4', '第11集.mp4', '第01集.mp4', '第02集.mp4', '特典.mp4']

interface FlatMockOptions {
  /** 合集条目;默认两个文件夹。可传函数以便测试中动态改写条目。 */
  entries?: Record<string, unknown>[] | (() => Record<string, unknown>[])
  /** video 类型的 media 命中;默认 4 集 + 特典 + 两条路径变体重复项。 */
  videoHits?: Hit[]
  /** media 请求计数回落:false 时返回空数组(触发 ls 降级路径)。 */
  indexCovered?: boolean
}

/** 注册展平合集所需 mock,并返回请求计数器(media/ls)。 */
async function mockFlatCombo(page: Page, opts: FlatMockOptions = {}) {
  const entriesOf =
    typeof opts.entries === 'function' ? opts.entries : () => opts.entries ?? [dirMeta(SEASON_B, '第二季'), dirMeta(SEASON_A, '第一季')]
  const videoHits =
    opts.videoHits ??
    [
      hit(EP_B10, '第10集.mp4'),
      hit(EP_A1, '第01集.mp4'),
      hit(EP_B11, '第11集.mp4'),
      hit(EP_A2, '第02集.mp4'),
      hit(EP_BONUS, '特典.mp4'),
      // 反斜杠 + 尾斜杠两种变体,必须与原始路径去重为同一条。
      hit('\\lib1\\第一季\\第01集.mp4\\', '第01集.mp4'),
      hit(`${SEASON_B}/第10集.mp4/`, '第10集.mp4'),
    ]
  const covered = opts.indexCovered !== false
  const counter = { media: 0, ls: 0 }
  page.on('request', (req) => {
    const u = new URL(req.url())
    if (u.pathname === '/api/collections/media') counter.media += 1
    if (u.pathname === '/api/ls') counter.ls += 1
  })

  await page.route('**/api/collections/entries*', (route) =>
    route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({ id: 'c1', name: 'QA独立合集', entries: entriesOf() }),
    }),
  )
  await page.route('**/api/collections/media*', (route) => {
    const u = new URL(route.request().url())
    const type = u.searchParams.get('type')
    const body = covered && type === 'video' ? videoHits : []
    return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(body) })
  })
  // 降级路径兜底:正常路径不该命中这里;命中也返回空,避免测试挂住。
  await page.route('**/api/ls*', (route) =>
    route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({ lib: { id: 'lib1', name: '家庭影音' }, path: '/', exists: true, entries: [] }),
    }),
  )
  await page.route(/\/api\/media\?/, (route) =>
    route.fulfill({ status: 200, contentType: 'application/json', body: '[]' }),
  )
  await page.route('**/api/stream*', (route) =>
    route.fulfill({ status: 200, contentType: 'video/mp4', body: '' }),
  )
  return counter
}

/** 进入合集 c1 根视图(聚合卡片双击)。 */
async function openComboRoot(page: Page): Promise<void> {
  await page.goto('/#/browse?scope=collections')
  await page.locator('.aggcard').first().dblclick()
  await expect(page.getByTestId('combo-root')).toBeVisible()
}

test.describe('QA 独立复验:合集根视图展平与双击播单', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await login(page)
  })

  test('两文件夹+乱序剧集+直存+重复路径:展平 5 集自然序,3 media/0 ls,双击播单恰好 5 条', async ({ page }) => {
    const counter = await mockFlatCombo(page)
    await openComboRoot(page)
    const flat = page.getByTestId('combo-flat-file')
    await expect(page.getByTestId('combo-flat-files')).toBeVisible()
    await expect(flat).toHaveCount(5)
    // 上层恰好两个文件夹,不含被展平的文件/重复项
    await expect(page.getByTestId('combo-entry')).toHaveCount(2)
    // displayOrder 用 zh-CN 自然序:第二季(er) 排在 第一季(yi) 前
    expect(await page.getByTestId('combo-entry').locator('.crow__nm').allTextContents()).toEqual([
      '第二季',
      '第一季',
    ])
    // 去重后按条目顺序分组:第二季条目在前 → 10/11,再第一季 → 01/02,最后直存特典;组内自然序。
    expect(await flat.locator('.crow__nm').allTextContents()).toEqual(EXPECTED_FLAT_GROUPED)
    // 视觉顺序:文件夹区在上,展平区在下
    const dirBox = (await page.getByTestId('combo-entry-body').boundingBox())!
    const flatBox = (await page.getByTestId('combo-flat-body').boundingBox())!
    expect(flatBox.y).toBeGreaterThan(dirBox.y)
    // N+1:索引覆盖时恰好 3 个 media 请求(video/image/audio),不应按文件夹打 ls
    expect(counter.media).toBe(3)
    expect(counter.ls).toBe(0)

    // 「文件夹」chip 隐藏展平区,切回全部恢复
    await page.getByTestId('combo-kind-dir').click()
    await expect(page.getByTestId('combo-flat-files')).toHaveCount(0)
    await page.getByTestId('combo-kind-all').click()
    await expect(flat).toHaveCount(5)

    // 双击第 02 集(非首条,验证高亮索引正确)
    await flat.filter({ hasText: '第02集.mp4' }).locator('.crow__main').dblclick({ delay: 20 })
    await expect(page).toHaveURL(/#\/media\?/)
    const q = queryOf(page.url())
    expect(q.get('type')).toBe('video')
    expect(q.get('play')).toBe(EP_A2)
    const payload = JSON.parse(q.get('list') || '[]') as { path: string; name: string }[]
    expect(payload).toHaveLength(5)
    expect(payload.map((x) => x.path)).toEqual([EP_B10, EP_B11, EP_A1, EP_A2, EP_BONUS])
    await expect(page.getByTestId('media-player-inline-video')).toBeVisible()
    const rows = page.getByTestId('media-playlist').locator('.med__listrow')
    await expect(rows).toHaveCount(5)
    expect(await rows.locator('.med__listrow-name').allTextContents()).toEqual(EXPECTED_FLAT_GROUPED)
    const active = page.getByTestId('media-playlist').locator('.med__listrow.on')
    await expect(active).toHaveCount(1)
    await expect(active).toContainText('第02集.mp4')
    await expect(active).toHaveAttribute('aria-current', 'true')
  })

  test('直存文件条目与 media 命中跨源去重:反斜杠变体不产生第六条', async ({ page }) => {
    const direct = fileMeta('\\lib1\\第一季\\第01集.mp4', '第01集.mp4')
    await mockFlatCombo(page, {
      entries: [dirMeta(SEASON_A, '第一季'), direct],
      videoHits: [hit(EP_A1, '第01集.mp4'), hit(EP_A2, '第02集.mp4')],
    })
    await openComboRoot(page)
    // 上层:1 文件夹 + 1 直存文件
    await expect(page.getByTestId('combo-entry')).toHaveCount(2)
    const flat = page.getByTestId('combo-flat-file')
    await expect(flat).toHaveCount(2)
    expect(await flat.locator('.crow__nm').allTextContents()).toEqual(['第01集.mp4', '第02集.mp4'])
    // 去重保留的 vpath 已归一为虚拟路径
    await expect(flat.first()).toHaveAttribute('data-vpath', EP_A1)
  })

  test('空合集与失效目录:不渲染展平空壳,失效条目被跳过', async ({ page }) => {
    let entries: Record<string, unknown>[] = []
    const counter = await mockFlatCombo(page, { entries: () => entries })
    await openComboRoot(page)
    await expect(page.getByTestId('combo-flat-files')).toHaveCount(0)
    await expect(page.getByTestId('combo-flat-loading')).toHaveCount(0)
    await expect(page.getByText('合集还是空的')).toBeVisible()
    // 无可用条目时不应发出展平请求
    expect(counter.media).toBe(0)
    expect(counter.ls).toBe(0)

    // 换成正常目录 + 一条失效文件条目:失效文件不混入展平区
    await mockFlatCombo(page, {
      entries: () => entries,
      videoHits: [hit(EP_B10, '第10集.mp4'), hit(EP_B11, '第11集.mp4')],
    })
    entries = [dirMeta(SEASON_B, '第二季'), fileMeta('/lib1/失效文件.mp4', '失效文件.mp4', { missing: true })]
    // 「刷新」已收进工具条右端 ⋯ 菜单,先展开再点(业务断言不变)。
    await page.getByTestId('combo-more').click()
    await page.getByTestId('combo-refresh').click()
    await expect(page.getByTestId('combo-entry')).toHaveCount(2)
    const flat = page.getByTestId('combo-flat-file')
    await expect(flat).toHaveCount(2)
    expect(await flat.locator('.crow__nm').allTextContents()).toEqual(['第10集.mp4', '第11集.mp4'])
    await expect(page.getByTestId('combo-flat-files')).not.toContainText('失效文件.mp4')
  })

  test('收藏夹不展平文件夹内容', async ({ page }) => {
    await page.route('**/api/favfolders*', (route) =>
      route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({ items: [{ id: 'ffq', name: 'QA收藏夹', createdAt: 1, updatedAt: 1, count: 1 }] }),
      }),
    )
    await page.route('**/api/favfolders/entries*', (route) =>
      route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({ id: 'ffq', name: 'QA收藏夹', entries: [dirMeta(SEASON_A, '第一季')] }),
      }),
    )
    await page.goto('/#/browse?scope=favorites')
    await page.getByTestId('favfolder-ffq').dblclick()
    await expect(page.getByTestId('combo-entry')).toHaveCount(1)
    await expect(page.getByTestId('combo-flat-files')).toHaveCount(0)
  })

  test('刷新使展平缓存失效:重新发出 3 个 media 请求', async ({ page }) => {
    const counter = await mockFlatCombo(page)
    await openComboRoot(page)
    await expect(page.getByTestId('combo-flat-file')).toHaveCount(5)
    expect(counter.media).toBe(3)
    // 「刷新」已收进工具条右端 ⋯ 菜单,先展开再点(业务断言不变)。
    await page.getByTestId('combo-more').click()
    await page.getByTestId('combo-refresh').click()
    await expect(page.getByTestId('combo-flat-file')).toHaveCount(5)
    // 刷新请求是异步发出的:DOM 里本来就有 5 项,不能拿旧内容当刷新完成;
    // 等请求计数器真正涨到 6 再断言,避免连续跑整份 spec 时偶发读到 3。
    await expect.poll(() => counter.media).toBe(6)
    expect(counter.ls).toBe(0)
  })

  test('索引未覆盖时降级按文件夹 ls,不出现每文件夹多次的 N+1', async ({ page }) => {
    const counter = await mockFlatCombo(page, { indexCovered: false, videoHits: [hit(EP_A1, '第01集.mp4')] })
    await openComboRoot(page)
    // media 仍发 3 个;两个文件夹各 1 次 ls(并发上限 4 内)。
    // 两个计数都是异步涨上来的(media 要等 ls 降级回来才发),必须 poll,不能读瞬时值。
    await expect.poll(() => counter.media).toBe(3)
    await expect.poll(() => counter.ls).toBe(2)
    expect(counter.ls).toBeLessThanOrEqual(2)
    await expect(page.getByTestId('combo-flat-files')).toHaveCount(0)
  })
})

/** 60 项媒体列表 mock:尊重分页,避免无限滚动把同一页重复追加。 */
async function mockMedia(page: Page, kind: Kind, count: number) {
  await page.route(/\/api\/media\?/, (route) => {
    const u = new URL(route.request().url())
    const t = u.searchParams.get('type')
    const offset = Number(u.searchParams.get('offset') || 0)
    const limit = Number(u.searchParams.get('limit') || count)
    const hits = Array.from({ length: count }, (_, i) => {
      const n = String(i + 1).padStart(2, '0')
      return hit(`/lib1/backup/${kind === 'video' ? `第${n}集.mp4` : kind === 'image' ? `IMG_${n}.jpg` : `音轨_${n}.mp3`}`,
        kind === 'video' ? `第${n}集.mp4` : kind === 'image' ? `IMG_${n}.jpg` : `音轨_${n}.mp3`, kind)
    })
    return route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify(t === kind ? hits.slice(offset, offset + limit) : []),
    })
  })
  await page.route('**/api/stream*', (route) =>
    route.fulfill({ status: 200, contentType: 'video/mp4', body: '' }),
  )
}

test.describe('QA 独立复验:播放列表紧凑化与图片留白', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await page.setViewportSize({ width: 1440, height: 900 })
    await login(page)
  })

  test('60 项视频:行高 ≤36、文件与父目录同行、容器内部滚动、整页不被拉长', async ({ page }) => {
    await mockMedia(page, 'video', 60)
    await page.goto('/#/media?type=video')
    await page.getByTestId('media-play-page').click()
    await expect(page.getByTestId('media-player-inline-video')).toBeVisible()
    const list = page.getByTestId('media-playlist')
    const rows = list.locator('.med__listrow')
    await expect(rows).toHaveCount(60)

    const rowBox = (await rows.first().boundingBox())!
    expect(rowBox.height).toBeLessThanOrEqual(36)
    expect(rowBox.height).toBeGreaterThanOrEqual(28)
    const nameBox = (await rows.first().locator('.med__listrow-name').boundingBox())!
    const folderBox = (await rows.first().locator('.med__listrow-folder').boundingBox())!
    expect(Math.abs(nameBox.y - folderBox.y)).toBeLessThan(8)
    await expect(rows.first()).toContainText('backup')

    const metrics = await list.evaluate((el) => ({
      client: el.clientHeight,
      scroll: el.scrollHeight,
      overflowY: getComputedStyle(el).overflowY,
    }))
    expect(['auto', 'scroll']).toContain(metrics.overflowY)
    expect(metrics.scroll).toBeGreaterThan(metrics.client)
    expect(metrics.client).toBeLessThanOrEqual(620)

    // 左右两卡等高,页面不因 60 项播单被拉长
    const left = (await page.locator('.med__player-card').first().boundingBox())!
    const right = (await page.locator('aside.med__side').first().boundingBox())!
    expect(Math.abs(left.height - right.height)).toBeLessThan(3)
    const bodyHeight = await page.evaluate(() => document.body.scrollHeight)
    expect(bodyHeight).toBeLessThan(1400)

    // 高亮唯一 + 自动滚进视野
    await rows.nth(59).click()
    await expect(rows.nth(59)).toHaveClass(/on/)
    await expect(list.locator('.med__listrow.on')).toHaveCount(1)
  })

  test('图片查看器:无 short 空壳、行高 ≤36、列表贴侧卡底部、高亮与自动滚动仍在', async ({ page }) => {
    await mockMedia(page, 'image', 60)
    await page.goto('/#/media?type=image')
    await page.getByTestId('media-play-page').click()
    await expect(page.getByTestId('media-viewer-inline')).toBeVisible()
    const list = page.getByTestId('media-image-list')
    await expect(list).not.toHaveClass(/med__listrows--short/)
    await expect(list.locator('.med__listrow')).toHaveCount(60)
    const rowBox = (await list.locator('.med__listrow').first().boundingBox())!
    expect(rowBox.height).toBeLessThanOrEqual(36)

    const gap = await list.evaluate((el) => {
      const side = el.closest('.med__side') as HTMLElement | null
      return side ? side.getBoundingClientRect().bottom - el.getBoundingClientRect().bottom : Number.POSITIVE_INFINITY
    })
    expect(gap).toBeGreaterThanOrEqual(0)
    expect(gap).toBeLessThan(40)
    const metrics = await list.evaluate((el) => ({ client: el.clientHeight, scroll: el.scrollHeight }))
    expect(metrics.scroll).toBeGreaterThan(metrics.client)

    const left = (await page.locator('.med__player-card').first().boundingBox())!
    const right = (await page.locator('aside.med__side').first().boundingBox())!
    expect(Math.abs(left.height - right.height)).toBeLessThan(3)

    await list.locator('.med__listrow').nth(59).click()
    await expect(list.locator('.med__listrow.on')).toHaveCount(1)
    await expect(list.locator('.med__listrow').nth(59)).toHaveClass(/on/)
  })

  test('三态隔离:视频→图片→音乐,每屏只显示本类型内容', async ({ page }) => {
    const names = { video: 'QA独立视频.mp4', image: 'QA独立图片.jpg', audio: 'QA独立音乐.mp3' }
    await page.route(/\/api\/media\?/, (route) => {
      const t = new URL(route.request().url()).searchParams.get('type') as Kind | null
      const body = t && t in names ? [hit(`/lib1/${names[t]}`, names[t], t)] : []
      return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(body) })
    })
    await page.goto('/#/media?type=video')
    await page.getByTestId('media-play-page').click()
    await expect(page.getByTestId('media-player-inline-video')).toBeVisible()
    await expect(page.getByTestId('media-playlist')).toContainText(names.video)
    await expect(page.getByTestId('media-playlist')).not.toContainText(names.image)

    const types = page.locator('.med__seg').first()
    await types.getByRole('button', { name: '图片' }).click()
    await expect(page.getByTestId('media-viewer-inline')).toBeVisible()
    await expect(page.getByTestId('media-player-inline-video')).toHaveCount(0)
    await expect(page.getByTestId('media-image-list')).toContainText(names.image)
    await expect(page.locator('.med__play')).not.toContainText(names.video)

    await types.getByRole('button', { name: '音乐' }).click()
    await expect(page.getByTestId('media-viewer-inline')).toHaveCount(0)
    await expect(page.getByTestId('media-player-inline')).toBeVisible()
    await expect(page.getByTestId('media-player-inline-video')).toHaveCount(0)
  })
})
