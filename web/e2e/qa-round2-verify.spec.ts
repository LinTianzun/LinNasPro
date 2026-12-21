// QA 独立复验(第二轮):合集双击直达播放器 / 只进一级 / 视图切换 / 按类型工具栏 / 播放器布局与三态隔离。
// 刻意不复用工程师新增用例的断言:所有 fixture、顺序与判定都独立设计,能捕获实现回退。
import { test, expect, type Page } from './fixtures'
import { setupDataMock } from './mock/data'
import { login } from './helpers'

interface MediaItem {
  libId: string
  path: string
  name: string
  size: number
  modTime: number
  kind: string
}

const SERIES_DIR = '/lib1/动漫系列'
const EPISODES = ['第10集.mp4', '第01集.mp4', '第02集.mp4'] // 乱序喂入,验证自然排序
const COVER = '封面.jpg'
const DECOY = { path: '/lib1/诱饵目录/诱饵视频.mp4', name: '诱饵视频.mp4' }

function comboMeta(vpath: string, name: string, isDir: boolean, kind = isDir ? 'dir' : 'video') {
  return { vpath, name, isDir, kind, size: isDir ? 0 : 4096, modTime: 1707000000, libId: 'lib1', missing: false }
}

function lsItem(name: string, isDir = false) {
  return { name, isDir, size: isDir ? 0 : 4096, modTime: 1707000000 }
}

/** 独立 mock:合集 = 一个系列文件夹;目录里 3 集视频 + 1 张图片;媒体索引放一条异目录诱饵。 */
async function mockSeries(page: Page, opts: { dirExists?: () => boolean; dirEmpty?: () => boolean } = {}) {
  await page.route('**/api/collections/entries*', (route) =>
    route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({
        id: 'qa9',
        name: 'QA动漫合集',
        entries: [comboMeta(SERIES_DIR, '动漫系列', true)],
      }),
    }),
  )
  await page.route('**/api/ls*', (route) => {
    const vpath = new URL(route.request().url()).searchParams.get('vpath') || ''
    const exists = opts.dirExists ? opts.dirExists() : true
    const empty = opts.dirEmpty ? opts.dirEmpty() : false
    const entries = vpath === SERIES_DIR && exists && !empty ? [...EPISODES, COVER].map((n) => lsItem(n)) : []
    return route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({
        lib: { id: 'lib1', name: '家庭影音', path: 'D:\\Media\\Movies' },
        path: vpath,
        exists: vpath === SERIES_DIR ? exists : true,
        entries,
      }),
    })
  })
  await page.route(/\/api\/media\?/, (route) => {
    const body: MediaItem[] = [
      { libId: 'lib1', path: DECOY.path, name: DECOY.name, size: 4096, modTime: 1707000000, kind: 'video' },
    ]
    return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(body) })
  })
  await page.route('**/api/stream*', (route) =>
    route.fulfill({ status: 200, contentType: 'video/mp4', body: '' }),
  )
}

/** 从 hash 路由取出深链 query。 */
function deepLinkQuery(page: string): URLSearchParams {
  const hash = new URL(page).hash.replace(/^#\/?/, '')
  return new URLSearchParams(hash.split('?')[1] || '')
}

test.describe('QA 第二轮:合集双击直达播放闭环', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await login(page)
  })

  test('文件夹双击只进一级;视频 chip 剩 3 集;双击剧集深链进播放器,播单=同目录 3 集且可下一集', async ({ page }) => {
    await mockSeries(page)
    await page.goto('/#/browse?scope=collections')
    await page.locator('.aggcard').first().dblclick()
    await expect(page.getByTestId('combo-title')).toContainText('QA动漫合集')

    // 双击文件夹:只进一级,路径不能叠加,不能误开图片/视频
    await page.getByTestId('combo-entry').first().locator('.crow__main').dblclick({ delay: 20 })
    const head = page.getByTestId('combo-dir-head')
    await expect(head).toContainText(SERIES_DIR)
    await expect(head).not.toContainText(`${SERIES_DIR}/动漫系列`)
    await expect(page.getByTestId('combo-dir-entry')).toHaveCount(4)
    await expect(page).toHaveURL(/#\/browse\?scope=collections/)

    // 分类 chip:视频 3 条、图片 1 条;切回全部时文件夹在上且选集自然序
    await page.getByTestId('combo-kind-video').click()
    const videos = page.getByTestId('combo-dir-entry')
    await expect(videos).toHaveCount(3)
    await expect(page.getByTestId('combo-dir-body')).not.toContainText(COVER)
    await page.getByTestId('combo-kind-image').click()
    await expect(page.getByTestId('combo-dir-entry')).toHaveCount(1)
    await expect(page.getByTestId('combo-dir-entry')).toContainText(COVER)
    await page.getByTestId('combo-kind-all').click()
    const names = await page.getByTestId('combo-dir-entry').locator('.crow__nm').allTextContents()
    expect(names).toEqual(['第01集.mp4', '第02集.mp4', '第10集.mp4', COVER])

    // 双击第 01 集:emit → BrowseView 路由 → MediaView openDeepLink 全链路
    await page.getByTestId('combo-dir-entry').filter({ hasText: '第01集.mp4' }).locator('.crow__main').dblclick({ delay: 20 })
    await expect(page).toHaveURL(/#\/media\?type=video/)
    const q = deepLinkQuery(page.url())
    expect(q.get('play')).toBe(`${SERIES_DIR}/第01集.mp4`)
    const payload = JSON.parse(q.get('list') || '[]') as { path: string; name: string }[]
    expect(payload).toHaveLength(3)
    expect(payload.every((x) => x.path.startsWith(`${SERIES_DIR}/`))).toBe(true)
    expect(payload.map((x) => x.name)).toEqual(['第01集.mp4', '第02集.mp4', '第10集.mp4'])

    await expect(page.getByTestId('media-player-inline-video')).toBeVisible()
    await expect(page.getByTestId('media-inline-video')).toBeVisible()
    const rows = page.getByTestId('media-playlist').locator('.med__listrow')
    await expect(rows).toHaveCount(3)
    await expect(page.getByTestId('media-playlist')).not.toContainText(DECOY.name)
    const active = page.getByTestId('media-playlist').locator('.med__listrow.on')
    await expect(active).toHaveCount(1)
    await expect(active).toContainText('第01集.mp4')
    await expect(active).toHaveAttribute('aria-current', 'true')

    // 下一集:高亮唯一且切换,不残留上一集
    await page.getByTestId('media-vid-next').click()
    await expect(active).toHaveCount(1)
    await expect(active).toContainText('第02集.mp4')
    await expect(page.getByTestId('media-playlist')).not.toContainText(DECOY.name)
  })

  test('快速双击 / 单击后立即双击:目录栈不重复 push、路径不叠加、不误开文件', async ({ page }) => {
    const lsTargets: string[] = []
    await mockSeries(page)
    await page.route('**/api/ls*', (route) => {
      const vpath = new URL(route.request().url()).searchParams.get('vpath') || ''
      lsTargets.push(vpath)
      return route.fallback()
    })
    await page.goto('/#/browse?scope=collections')
    await page.locator('.aggcard').first().dblclick()
    const folder = page.getByTestId('combo-entry').first().locator('.crow__main')

    // ① 快速双击(delay=0)
    await folder.dblclick()
    await expect(page.getByTestId('combo-dir-head')).toContainText(SERIES_DIR)
    await expect(page.getByTestId('combo-dir-head')).not.toContainText(`${SERIES_DIR}/动漫系列`)
    expect(lsTargets.filter((p) => p === SERIES_DIR)).toHaveLength(1)
    expect(lsTargets.filter((p) => p === `${SERIES_DIR}/动漫系列`)).toHaveLength(0)

    // ② 返回根后单击 → 刚渲染就再双击同一行,不能叠加出二级目录
    await page.getByTestId('combo-dir-root').click()
    await expect(page.getByTestId('combo-entry')).toHaveCount(1)
    await folder.click()
    await folder.dblclick({ delay: 10 })
    await expect(page.getByTestId('combo-dir-head')).toContainText(SERIES_DIR)
    await expect(page.getByTestId('combo-dir-head')).not.toContainText(`${SERIES_DIR}/动漫系列`)
    await expect(page).toHaveURL(/#\/browse\?scope=collections/)
    await expect(page.getByTestId('media-player-inline-video')).toHaveCount(0)
    expect(lsTargets.filter((p) => p === `${SERIES_DIR}/动漫系列`)).toHaveLength(0)
    expect(lsTargets.filter((p) => p === `${SERIES_DIR}/封面.jpg`)).toHaveLength(0)
  })

  test('空目录与路径失效空态互斥;分类筛选跨下钻/返回保留', async ({ page }) => {
    let exists = true
    let empty = true
    await mockSeries(page, { dirExists: () => exists, dirEmpty: () => empty })
    await page.goto('/#/browse?scope=collections')
    await page.locator('.aggcard').first().dblclick()
    await page.getByTestId('combo-entry').first().locator('.crow__main').dblclick({ delay: 10 })
    await expect(page.getByText('这个文件夹是空的')).toBeVisible()
    await expect(page.getByText('路径已失效')).toHaveCount(0)

    // 下钻里选「视频」→ 返回上级 → 再进来仍是视频态
    await page.getByTestId('combo-kind-video').click()
    await expect(page.getByText('这个分类下没有内容')).toBeVisible()
    await page.getByTestId('combo-dir-up').click()
    await expect(page.getByTestId('combo-kind-video')).toHaveClass(/on/)
    // 切到「文件夹」chip:根目录仍能看见系列文件夹,再进去验证筛选态没被清掉
    await page.getByTestId('combo-kind-dir').click()
    await expect(page.getByTestId('combo-entry')).toHaveCount(1)
    await page.getByTestId('combo-entry').first().locator('.crow__main').dblclick({ delay: 10 })
    await expect(page.getByTestId('combo-kind-dir')).toHaveClass(/on/)
    await page.getByTestId('combo-kind-all').click()

    empty = false
    exists = false
    await page.getByTestId('combo-dir-root').click()
    await page.getByTestId('combo-entry').first().locator('.crow__main').dblclick({ delay: 10 })
    await expect(page.getByText('路径已失效')).toBeVisible()
    await expect(page.getByText('这个文件夹是空的')).toHaveCount(0)
  })
})

test.describe('QA 第二轮:视图切换真生效', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await login(page)
  })

  test('回收站:data-mode / 表头 / DOM 排布三者随按钮一起变', async ({ page }) => {
    await page.goto('/#/browse?scope=trash')
    const row = page.locator('.trash__row').first()
    await expect(row).toBeVisible()
    await expect(page.getByTestId('view-list')).toHaveClass(/on/)
    await expect(row).toHaveAttribute('data-mode', 'list')
    await expect(page.locator('.trash__head')).toBeVisible()
    const listLayout = await page.locator('.agscope__grid').first().evaluate((el) => {
      const cs = getComputedStyle(el)
      return { display: cs.display, columns: cs.gridTemplateColumns }
    })

    await page.getByTestId('view-grid').click()
    await expect(row).toHaveAttribute('data-mode', 'grid')
    await expect(page.locator('.trash__head')).toHaveCount(0)
    await expect(page.locator('.agscope__grid')).not.toHaveClass(/agscope__grid--list/)
    const gridLayout = await page.locator('.agscope__grid').first().evaluate((el) => {
      const cs = getComputedStyle(el)
      return { display: cs.display, columns: cs.gridTemplateColumns }
    })
    expect(gridLayout.display).toBe('grid')
    expect(gridLayout.columns).not.toBe(listLayout.columns)
    await expect(page.getByTestId('trash-restore')).toBeVisible()
    await expect(page.getByTestId('trash-purge')).toBeVisible()

    await page.getByTestId('view-list').click()
    await expect(row).toHaveAttribute('data-mode', 'list')
    await expect(page.locator('.trash__head')).toBeVisible()
    await expect(page.locator('.agscope__grid')).toHaveClass(/agscope__grid--list/)
  })

  test('收藏夹下钻:工具栏切换真的改 combo__body--grid class 与布局', async ({ page }) => {
    await page.route('**/api/favfolders*', (route) =>
      route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({
          items: [{ id: 'ff9', name: 'QA收藏夹', createdAt: 1, updatedAt: 1, count: 2 }],
        }),
      }),
    )
    await page.route('**/api/favfolders/entries*', (route) =>
      route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({
          id: 'ff9',
          name: 'QA收藏夹',
          entries: [comboMeta('/lib1/第01集.mp4', '第01集.mp4', false), comboMeta('/lib1/第02集.mp4', '第02集.mp4', false)],
        }),
      }),
    )
    await page.goto('/#/browse?scope=favorites')
    await page.getByTestId('favfolder-ff9').dblclick()
    await expect(page.getByTestId('agg-combo')).toBeVisible()
    const body = page.getByTestId('combo-entry-body')
    await expect(body).toBeVisible()
    await expect(page.getByTestId('view-list')).toBeVisible()
    await expect(page.getByTestId('view-grid')).toBeVisible()
    await expect(body).not.toHaveClass(/combo__body--grid/)
    const listDisplay = await body.evaluate((el) => getComputedStyle(el).display)

    await page.getByTestId('view-grid').click()
    await expect(body).toHaveClass(/combo__body--grid/)
    const gridDisplay = await body.evaluate((el) => getComputedStyle(el).display)
    expect(gridDisplay).not.toBe(listDisplay)

    await page.getByTestId('view-list').click()
    await expect(body).not.toHaveClass(/combo__body--grid/)
    await expect(page.getByTestId('combo-entry')).toHaveCount(2)
  })
})

test.describe('QA 第二轮:按类型页工具栏几何', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await login(page)
  })

  test('页头为两行:首行面包屑+最近+视图段,次行工具条;窄屏保留详情入口', async ({ page }) => {
    await page.goto('/#/browse?scope=type:video')
    await expect(page.locator('.browse__head-l1')).toHaveCount(1)
    await expect(page.locator('.browse__head-l1')).toContainText('视频')
    const l1 = await page.locator('.browse__head-l1').boundingBox()
    const l2 = await page.locator('.browse__head-l2').boundingBox()
    expect(l1).not.toBeNull()
    expect(l2).not.toBeNull()
    expect(l1!.y).toBeLessThan(l2!.y)

    const recent = await page.getByTestId('recent-btn').boundingBox()
    const list = await page.getByTestId('view-list').boundingBox()
    const grid = await page.getByTestId('view-grid').boundingBox()
    expect(recent).not.toBeNull()
    expect(list).not.toBeNull()
    expect(grid).not.toBeNull()
    expect(list!.x).toBeGreaterThan(recent!.x)
    expect(grid!.x).toBeGreaterThan(recent!.x)
    expect(Math.abs(list!.y - recent!.y)).toBeLessThan(8)
    await expect(page.getByTestId('view-list')).toHaveCount(1)
    await expect(page.getByTestId('view-grid')).toHaveCount(1)

    await page.setViewportSize({ width: 900, height: 800 })
    await expect(page.getByTestId('detail-open')).toBeVisible()
    await page.getByTestId('detail-open').click()
    await expect(page.locator('.browse__recent--tool')).toBeVisible()
  })
})

test.describe('QA 第二轮:播放器两卡等高与三态隔离', () => {
  const own = {
    video: { name: 'QA2视频.mp4', path: '/lib1/QA2视频.mp4', kind: 'video' },
    image: { name: 'QA2图片.jpg', path: '/lib1/QA2图片.jpg', kind: 'image' },
    audio: { name: 'QA2音乐.mp3', path: '/lib1/QA2音乐.mp3', kind: 'audio' },
  }
  const hit = (m: { name: string; path: string; kind: string }): MediaItem => ({
    libId: 'lib1', path: m.path, name: m.name, size: 1024, modTime: 1707000000, kind: m.kind,
  })

  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await page.route(/\/api\/media\?/, (route) => {
      const t = new URL(route.request().url()).searchParams.get('type')
      const m = t === 'video' ? own.video : t === 'image' ? own.image : t === 'audio' ? own.audio : null
      return route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify(m ? [hit(m)] : []),
      })
    })
    await login(page)
  })

  test('宽屏两卡高度差 <3px;视频→图片→音乐→视频每屏只显示本类型内容', async ({ page }) => {
    await page.setViewportSize({ width: 1440, height: 900 })
    await page.goto('/#/media?type=video')
    await page.getByTestId('media-play-page').click()
    await expect(page.getByTestId('media-player-inline-video')).toBeVisible()
    const left = await page.locator('.med__player-card').first().boundingBox()
    const right = await page.locator('aside.med__side').first().boundingBox()
    expect(left).not.toBeNull()
    expect(right).not.toBeNull()
    expect(Math.abs(left!.height - right!.height)).toBeLessThan(3)

    const types = page.locator('.med__seg').first()
    const stage = page.locator('.med__play')
    // ① 视频
    await expect(stage).toContainText(own.video.name)
    await expect(stage).not.toContainText(own.image.name)
    await expect(stage).not.toContainText(own.audio.name)
    await expect(page.getByTestId('media-viewer-inline')).toHaveCount(0)
    await expect(page.getByTestId('media-player-inline')).toHaveCount(0)

    // ② 图片
    await types.getByRole('button', { name: '图片' }).click()
    await expect(page.getByTestId('media-viewer-inline')).toBeVisible()
    await expect(page.getByTestId('media-player-inline-video')).toHaveCount(0)
    await expect(page.locator('.med__listrow-name')).toHaveText([own.image.name])
    // 图片查看器与视频播放器共用 .med__play 外壳,只能有一个且内容是图片自己的
    await expect(page.locator('.med__play')).toHaveCount(1)
    await expect(page.locator('.med__play')).toContainText(own.image.name)
    await expect(page.locator('.med__play')).not.toContainText(own.video.name)

    // ③ 音乐
    await types.getByRole('button', { name: '音乐' }).click()
    await expect(page.getByTestId('media-viewer-inline')).toHaveCount(0)
    await expect(page.getByTestId('media-player-inline')).toBeVisible()
    await expect(page.getByTestId('media-player-inline-video')).toHaveCount(0)
    // 音乐播放器标题去掉扩展名(与列表展示语言一致),用基名断言
    await expect(page.locator('.med__player')).toContainText(own.audio.name.replace(/\.mp3$/, ''))
    await expect(page.locator('.med__player')).not.toContainText(own.image.name)

    // ④ 回视频:播放器重开,列表只含自己的条目
    await types.getByRole('button', { name: '视频' }).click()
    await expect(page.getByTestId('media-player-inline-video')).toBeVisible()
    await expect(page.locator('.med__listrow-name')).toHaveText([own.video.name])
    await expect(stage).not.toContainText(own.audio.name)
    await expect(stage).not.toContainText(own.image.name)
  })
})
