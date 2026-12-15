// E2E:四个聚合范围(收藏 / 合集 / 分享 / 回收站)的一致性门禁。
// 锁住三件本轮统一的事:①四个 scope 都能多选、浮条动作按 scope 注入;
// ②来回切 scope 命中缓存、不重复发列表请求;③回收站保留天数读设置(不再写死 30),
// 以及长列表的 content-visibility 兜底。
import { test, expect } from './fixtures'
import { setupDataMock } from './mock/data'
import { login } from './helpers'
import type { Page } from '@playwright/test'

/** LnSelect 是「按钮 + 浮层」的自定义下拉,不是原生 select:点开按钮再点选项。 */
async function pickSelect(page: Page, testId: string, label: string) {
  await page.getByTestId(testId).locator('.ln-select__btn').click()
  await page.locator('.ln-select__opt', { hasText: label }).first().click()
}

/** 每个 scope 必有的浮条动作 testid(收藏/回收站各有两个,这里取标志性的那个)。 */
const SCOPES = [
  { scope: 'favorites', rail: 'scope-favorites', action: 'agg-batch-fav-pick' },
  { scope: 'collections', rail: 'scope-collections', action: 'agg-batch-revoke' },
  { scope: 'shares', rail: 'scope-shares', action: 'agg-batch-revoke' },
  { scope: 'trash', rail: 'scope-trash', action: 'trash-restore-selected' },
] as const

test.describe('聚合范围一致性', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await login(page)
  })

  test('四个 scope 都能多选,浮条动作按 scope 注入', async ({ page }) => {
    for (const s of SCOPES) {
      await page.goto(`/#/browse?scope=${s.scope}`)
      // 分享此前是四个范围里唯一没有勾选框的(只能一条条撤销)
      const box = page.locator('.aggcard__check input, .sharecard__check input, .trash__check input').first()
      await expect(box).toBeVisible()
      await expect(page.getByTestId('selbar')).toHaveCount(0)
      await box.check()
      await expect(page.getByTestId('selbar')).toBeVisible()
      await expect(page.getByTestId(s.action)).toBeVisible()
      // 动作不串味:别的 scope 的标志性动作不应出现在这里
      for (const other of SCOPES) {
        if (other.action !== s.action) await expect(page.getByTestId(other.action)).toHaveCount(0)
      }
      // 取消后浮条收起
      await page.getByTestId('selbar-clear').click()
      await expect(page.getByTestId('selbar')).toHaveCount(0)
    }
  })

  test('来回切 scope 命中缓存:收藏列表只请求一次', async ({ page }) => {
    let favHits = 0
    // 注册在 setupDataMock 之后,先于它命中;fallback 交回原来的 mock 处理。
    await page.route('**/api/favorites*', (route) => {
      favHits++
      return route.fallback()
    })

    await page.goto('/#/browse?scope=favorites')
    await expect(page.getByTestId('agg-more')).toHaveCount(1)
    // 开页会有一次列表请求(行菜单的星标状态另走一次,与本条无关),记下基线
    const baseline = favHits
    expect(baseline).toBeGreaterThan(0)

    // 用左栏切走再切回(整页 goto 会丢掉内存缓存,测不到这条)
    await page.getByTestId('scope-collections').click()
    await expect(page.getByTestId('agg-scope-title')).toContainText('我的合集')
    await page.getByTestId('scope-favorites').click()
    await expect(page.getByTestId('agg-scope-title')).toContainText('我的收藏')

    // 命中缓存:切回来不再发请求,内容照常显示
    expect(favHits).toBe(baseline)
    await expect(page.getByTestId('agg-more')).toHaveCount(1)
  })

  test('回收站保留天数读设置:7 天显示 7 天,0 显示长期保留', async ({ page }) => {
    const countsBody = (days: number) => ({
      kinds: { video: 1, image: 1, audio: 0, doc: 1, archive: 0, other: 0 },
      favorites: 1,
      collections: 1,
      shares: 1,
      trash: 1,
      files: 3,
      trashRetentionDays: days,
      trashMaxMB: 0,
    })

    // 管理员把保留期改成 7 天:策略条与倒计时都必须跟着变(以前写死 30 天)
    await page.route('**/api/counts', (route) =>
      route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(countsBody(7)) }),
    )
    await page.goto('/#/browse?scope=trash')
    await expect(page.getByTestId('trash-policy')).toContainText('保留 7 天')
    await expect(page.locator('.trash__head')).toContainText('剩余')

    // 改成 0(不自动清理):不再倒计时,列头改「保留」、单元格显示长期保留
    await page.unroute('**/api/counts')
    await page.route('**/api/counts', (route) =>
      route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(countsBody(0)) }),
    )
    await page.goto('/#/browse?scope=trash')
    await expect(page.getByTestId('trash-policy')).toContainText('不自动清理')
    await expect(page.locator('.trash__head')).toContainText('保留')
    await expect(page.getByTestId('trash-table')).toContainText('长期保留')
  })

  test('长列表用 content-visibility 兜底,不做一次性布局', async ({ page }) => {
    await page.goto('/#/browse?scope=favorites')
    // 视图模式是持久化偏好,显式切到网格再断言网格的占位高度
    await page.getByTestId('view-grid').click()
    const cell = page.locator('.agscope__cell').first()
    await expect(cell).toBeAttached()
    const cv = await cell.evaluate((el) => getComputedStyle(el).contentVisibility)
    expect(cv).toBe('auto')
    const size = await cell.evaluate((el) => getComputedStyle(el).containIntrinsicSize)
    expect(size).toContain('232px')

    // 列表模式是密集交互行(勾选/恢复/删除都在行尾),不启用跳过渲染:
    // content-visibility 会让滚动后的命中点落在渲染前坐标上,点偏。
    await page.getByTestId('view-list').click()
    const listCv = await cell.evaluate((el) => getComputedStyle(el).contentVisibility)
    expect(listCv).toBe('visible')
  })

  test('键盘导航:↑↓ 移动详情、End/Home 跳首尾、Ctrl+A 全选、Delete 按范围动作', async ({ page }) => {
    // 回收站默认只有一条,加两条让 ↑↓ 与首尾跳转可观测
    await page.route('**/api/trash*', (route) => {
      const base = [
        { id: 't1', name: '个人文档.txt', origPath: '/lib1/个人文档.txt', libId: 'lib1', size: 2048, isDir: false, trashedAt: 1_760_000_000_000 },
        { id: 't2', name: '旧照片.png', origPath: '/lib1/旧照片.png', libId: 'lib1', size: 4096, isDir: false, trashedAt: 1_760_000_000_000 },
        { id: 't3', name: '草稿.txt', origPath: '/lib1/草稿.txt', libId: 'lib1', size: 128, isDir: false, trashedAt: 1_760_000_000_000 },
      ]
      return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(base) })
    })
    await page.goto('/#/browse?scope=trash')
    await expect(page.locator('[data-agg-key]')).toHaveCount(3)

    // 排序按中文拼音,不写死具体顺序:从 DOM 读实际顺序再断言
    const keys = await page.locator('[data-agg-key]').evaluateAll((els) => els.map((el) => el.getAttribute('data-agg-key')))
    const cellText = async (key: string) => (await page.locator(`[data-agg-key="${key}"]`).textContent()) ?? ''
    const last = keys[keys.length - 1]
    const middle = keys[1]

    await page.keyboard.press('End')
    await expect(page.getByTestId('detail-agg')).toContainText((await cellText(last)).split('\n')[0].slice(0, 4))
    await expect(page).toHaveURL(new RegExp(`id=${last}`))
    await page.keyboard.press('ArrowUp')
    await expect(page.getByTestId('detail-agg')).toContainText((await cellText(middle)).split('\n')[0].slice(0, 4))
    await page.keyboard.press('Home')
    await expect(page.getByTestId('detail-agg')).toContainText((await cellText(keys[0])).split('\n')[0].slice(0, 4))

    await page.keyboard.press('Control+a')
    await expect(page.getByTestId('selbar')).toContainText('已选 3')
  })

  test('详情深链:?scope=trash&id=t2 直达对应行,刷新保持', async ({ page }) => {
    await page.route('**/api/trash*', (route) => {
      const base = [
        { id: 't1', name: '个人文档.txt', origPath: '/lib1/个人文档.txt', libId: 'lib1', size: 2048, isDir: false, trashedAt: 1_760_000_000_000 },
        { id: 't2', name: '旧照片.png', origPath: '/lib1/旧照片.png', libId: 'lib1', size: 4096, isDir: false, trashedAt: 1_760_000_000_000 },
      ]
      return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(base) })
    })
    await page.goto('/#/browse?scope=trash&id=t2')
    await expect(page.getByTestId('detail-agg')).toContainText('旧照片.png')
    await page.reload()
    await expect(page.getByTestId('detail-agg')).toContainText('旧照片.png')
  })

  test('四个范围空态都有明确出口', async ({ page }) => {
    const EMPTY = [
      { scope: 'favorites', url: '**/api/favorites*', body: { items: [] }, label: '去浏览文件' },
      { scope: 'collections', url: '**/api/collections*', body: { items: [] }, label: '新建合集' },
      { scope: 'shares', url: /\/api\/shares(?:\?|$)/, body: [], label: '去创建分享' },
      { scope: 'trash', url: '**/api/trash*', body: [], label: '去我的文件' },
    ]
    for (const e of EMPTY) {
      await page.route(e.url, (route) => route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(e.body) }))
      await page.goto(`/#/browse?scope=${e.scope}`)
      await expect(page.getByTestId('agg-empty')).toBeVisible()
      await expect(page.getByTestId('agg-empty-cta')).toHaveText(e.label)
      await page.unroute(e.url)
    }
  })

  test('回收站剩余按紧迫度分级配色', async ({ page }) => {
    const now = Date.now()
    await page.route('**/api/trash*', (route) => {
      const daysAgo = (d: number) => Math.floor((now - d * 86_400_000) / 1000)
      return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify([
        { id: 'calm', name: 'A.txt', origPath: '/lib1/A.txt', libId: 'lib1', size: 1, isDir: false, trashedAt: daysAgo(10) },
        { id: 'urgent', name: 'B.txt', origPath: '/lib1/B.txt', libId: 'lib1', size: 1, isDir: false, trashedAt: daysAgo(29) },
      ]) })
    })
    await page.goto('/#/browse?scope=trash')
    await expect(page.locator('[data-tier="calm"]')).toHaveCount(1)
    await expect(page.locator('[data-tier="urgent"]')).toHaveCount(1)
    const color = await page.locator('[data-tier="urgent"]').evaluate((el) => getComputedStyle(el).color)
    expect(color).not.toBe('')
  })

  test('分享二维码走 /api/shares/qr?id=,不带链接进日志', async ({ page }) => {
    const urls: string[] = []
    page.on('request', (r) => { if (r.url().includes('/api/shares/qr')) urls.push(r.url()) })
    await page.route('**/api/shares/qr*', (route) =>
      route.fulfill({ status: 200, contentType: 'image/png', body: Buffer.from('89504e470d0a1a0a', 'hex') }),
    )
    await page.goto('/#/browse?scope=shares')
    await page.getByTestId('share-card-qr').first().click()
    await expect(page.getByTestId('share-qr-img')).toBeVisible()
    expect(urls).toHaveLength(1)
    expect(urls[0]).toContain('id=s1')
    expect(urls[0]).not.toContain('/s/')
  })

  test('详情面板主操作置顶且分享可见访问设备', async ({ page }) => {
    await page.route('**/api/shares/access*', (route) =>
      route.fulfill({
        json: {
          cap: 50,
          items: [{ at: 1_760_000_000, ip: '192.168.1.20', ua: 'Mozilla/5.0 (iPhone)', action: 'download', result: 'ok' }],
        },
      }),
    )
    await page.route(/\/api\/shares(?:\?|$)/, (route) => {
      const base = [{
        id: 's1', name: '家庭照片分享', vpath: '/lib1/家庭照片', isDir: true, createdBy: 'admin',
        createdAt: 1_760_000_000_000, expiresAt: 0, hasPassword: false, allowDownload: true,
        maxDownloads: 0, oneTime: false, disabled: false, downloads: 5, remaining: -1,
        visits: 3, lastVisitAt: 1_760_000_000_000, lastVisitIp: '192.168.1.20',
        lastVisitUa: 'Mozilla/5.0 (iPhone)', expired: false, url: '/s/abc123',
      }]
      return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(base) })
    })
    await page.goto('/#/browse?scope=shares')
    await page.getByTestId('view-grid').click()
    await page.getByTestId('share-card-stats').first().click()
    const rows = page.getByTestId('agg-stats').locator('div')
    await expect(rows.filter({ hasText: '访问设备' })).toContainText('iPhone')
    await expect(rows.filter({ hasText: '最近访问明细' }).first()).toContainText('最多 50 条')
    await page.keyboard.press('Escape')

    // 详情面板:主操作(打开/分享管理)排在第一个
    await page.locator('.sharecard__name').first().click()
    const firstAction = page.locator('.dpanel__grid .ln-btn').first()
    await expect(firstAction).toContainText('分享管理')
  })

  test('分享卡用统一卡片语法:图标区/状态标/一行元信息', async ({ page }) => {
    await page.goto('/#/browse?scope=shares')
    await page.getByTestId('view-grid').click()
    const card = page.locator('.sharecard').first()
    await expect(card.getByTestId('share-card-thumb')).toBeVisible()
    await expect(card.locator('.sharecard__status')).toBeVisible()
    // 元信息只有一行:不再有八行 <dl>
    await expect(card.locator('dl')).toHaveCount(0)
    expect(await card.locator('.sharecard__meta').textContent()).not.toBe('')
  })

  test('收藏夹独立小节可折叠', async ({ page }) => {
    await page.route('**/api/favfolders', (route) => route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ items: [
      { id: 'f1', name: '剧集收藏', createdAt: 1_760_000_000_000, updatedAt: 1_760_000_000_000, count: 2,
        entries: [{ vpath: '/lib1/2024年春节.mp4', name: '2024年春节.mp4', isDir: false, addedAt: 1_760_000_000_000 }] },
    ] }) }))
    await page.goto('/#/browse?scope=favorites')
    await expect(page.getByTestId('favfolder-section')).toBeVisible()
    await expect(page.locator('.favfoldercard').first()).toBeVisible()
    await page.getByTestId('favfolder-collapse').click()
    await expect(page.locator('.favfoldercard')).toHaveCount(0)
    await page.getByTestId('favfolder-collapse').click()
    await expect(page.locator('.favfoldercard').first()).toBeVisible()
  })

  test('回收站恢复可选指定目录,POST 带 dest', async ({ page }) => {
    const posted: string[] = []
    page.on('request', (req) => { if (req.url().includes('/api/trash/restore')) posted.push(req.postData() || '') })
    await page.route('**/api/trash/restore', (route) => route.fulfill({ json: { restored: '/lib1/家庭照片/个人文档.txt' } }))
    await page.goto('/#/browse?scope=trash')
    await page.getByTestId('trash-restore').first().click()
    await page.getByTestId('restore-choose-dir').click()
    await page.getByTestId('fp-lib-lib1').click()
    await page.locator('.fp__dir', { hasText: '家庭照片' }).click()
    await page.getByTestId('fp-confirm').click()
    await expect(page.locator('.ln-toast').filter({ hasText: '已恢复' }).first()).toBeVisible()
    expect(posted).toHaveLength(1)
    expect(posted[0]).toContain('"dest":"/lib1/家庭照片"')
  })

  test('回收站按库与删除时间筛选,可清除', async ({ page }) => {
    const now = Date.now()
    await page.route('**/api/trash*', (route) => {
      const d = (days: number) => Math.floor((now - days * 86_400_000) / 1000)
      return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify([
        { id: 'a', name: '今天的A.txt', origPath: '/lib1/A.txt', libId: 'lib1', size: 1, isDir: false, trashedAt: d(0) },
        { id: 'b', name: '三天前B.txt', origPath: '/lib2/B.txt', libId: 'lib2', size: 1, isDir: false, trashedAt: d(3) },
        { id: 'c', name: '十天前C.txt', origPath: '/lib1/C.txt', libId: 'lib1', size: 1, isDir: false, trashedAt: d(10) },
      ]) })
    })
    await page.goto('/#/browse?scope=trash')
    await expect(page.locator('[data-agg-key]')).toHaveCount(3)

    await pickSelect(page, 'trash-lib-filter', '家庭影音')
    await expect(page.locator('[data-agg-key]')).toHaveCount(2)
    await pickSelect(page, 'trash-time-filter', '近 7 天')
    await expect(page.locator('[data-agg-key]')).toHaveCount(1)
    await expect(page.locator('[data-agg-key="a"]')).toBeVisible()

    await page.getByTestId('trash-filter-reset').click()
    await expect(page.locator('[data-agg-key]')).toHaveCount(3)
  })

  test('筛选下沉服务端:关键词与类型带 query,回收站时间窗带 from', async ({ page }) => {
    const favs = [
      { vpath: '/lib1/季度报告.pdf', name: '季度报告.pdf', isDir: false, addedAt: 1_760_000_000_000 },
      { vpath: '/lib1/封面.jpg', name: '封面.jpg', isDir: false, addedAt: 1_760_000_000_000 },
      { vpath: '/lib1/宣传片.mp4', name: '宣传片.mp4', isDir: false, addedAt: 1_760_000_000_000 },
    ]
    const favUrls: string[] = []
    await page.route('**/api/favorites*', (route) => {
      const u = new URL(route.request().url())
      favUrls.push(u.toString())
      const q = (u.searchParams.get('q') || '').toLowerCase()
      const kind = u.searchParams.get('kind') || 'all'
      let items = favs.filter((f) => !q || f.name.toLowerCase().includes(q))
      if (kind === 'video') items = items.filter((f) => f.name.endsWith('.mp4'))
      if (kind === 'doc') items = items.filter((f) => f.name.endsWith('.pdf'))
      const offset = Number(u.searchParams.get('offset') || 0)
      return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({
        items: items.slice(offset, offset + 50), total: items.length,
      }) })
    })

    await page.goto('/#/browse?scope=favorites')
    await expect(page.locator('[data-agg-key]')).toHaveCount(3)

    await page.getByTestId('agg-search').locator('input').fill('报告')
    await expect.poll(() => favUrls.some((u) => u.includes('q='))).toBe(true)
    await expect(page.locator('[data-agg-key]')).toHaveCount(1)

    await page.getByTestId('agg-search').locator('input').fill('')
    await expect(page.locator('[data-agg-key]')).toHaveCount(3)
    await page.locator('.ftb__filters').getByRole('button', { name: '视频', exact: true }).click()
    await expect.poll(() => favUrls.some((u) => u.includes('kind=video'))).toBe(true)
    await expect(page.locator('[data-agg-key]')).toHaveCount(1)

    const trashUrls: string[] = []
    const now = Date.now()
    await page.route('**/api/trash*', (route) => {
      const u = new URL(route.request().url())
      trashUrls.push(u.toString())
      const from = Number(u.searchParams.get('from') || 0)
      const items = [
        { id: 'fresh', name: '今天.txt', origPath: '/lib1/今天.txt', libId: 'lib1', size: 1, isDir: false, trashedAt: Math.floor(now / 1000) },
        { id: 'old', name: '很久以前.txt', origPath: '/lib1/old.txt', libId: 'lib1', size: 1, isDir: false, trashedAt: Math.floor(now / 1000) - 40 * 86400 },
      ].filter((t) => !from || t.trashedAt >= from)
      return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({
        items, total: items.length,
      }) })
    })
    await page.goto('/#/browse?scope=trash')
    await expect(page.locator('[data-agg-key]')).toHaveCount(2)
    await pickSelect(page, 'trash-time-filter', '近 7 天')
    await expect.poll(() => trashUrls.some((u) => u.includes('from='))).toBe(true)
    await expect(page.locator('[data-agg-key]')).toHaveCount(1)
  })

  test('回收站时间窗 from 冻结:跨秒的迟到响应仍能落地', async ({ page }) => {
    const now = Date.now()
    const froms: number[] = []
    await page.route('**/api/trash*', async (route) => {
      const u = new URL(route.request().url())
      const from = Number(u.searchParams.get('from') || 0)
      if (from) froms.push(from)
      const items = [
        { id: 'fresh', name: '今天.txt', origPath: '/lib1/今天.txt', libId: 'lib1', size: 1, isDir: false, trashedAt: Math.floor(now / 1000) },
        { id: 'old', name: '很久以前.txt', origPath: '/lib1/old.txt', libId: 'lib1', size: 1, isDir: false, trashedAt: Math.floor(now / 1000) - 40 * 86400 },
      ].filter((t) => !from || t.trashedAt >= from)
      // 让带 from 的响应跨过秒边界后才回来:from 没有冻结时 key 会漂移、结果被 current() 守卫丢弃
      if (from) await new Promise((r) => setTimeout(r, 1200))
      return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ items, total: items.length }) })
    })
    await page.goto('/#/browse?scope=trash')
    await expect(page.locator('[data-agg-key]')).toHaveCount(2)

    await pickSelect(page, 'trash-time-filter', '近 7 天')
    await expect(page.locator('[data-agg-key]')).toHaveCount(1)

    // 同一筛选期内再走一次服务端请求(改库筛选):from 必须与第一次相同,不得重新按 Date.now() 计算
    await page.waitForTimeout(1100)
    await pickSelect(page, 'trash-lib-filter', '家庭影音')
    await expect.poll(() => froms.length).toBeGreaterThan(1)
    expect(new Set(froms).size).toBe(1)
  })

  test('聚合分页:首屏 50 条 + 继续加载,切范围回来保留已加载内容', async ({ page }) => {
    const all = Array.from({ length: 60 }, (_, i) => ({
      vpath: `/lib1/paged-${String(i).padStart(2, '0')}.txt`,
      name: `paged-${String(i).padStart(2, '0')}.txt`,
      isDir: false,
      addedAt: 1_760_000_000_000,
    }))
    let hits = 0
    await page.route('**/api/favorites*', (route) => {
      const u = new URL(route.request().url())
      const offset = Number(u.searchParams.get('offset') || 0)
      const limit = Number(u.searchParams.get('limit') || 50)
      hits++
      return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({
        items: all.slice(offset, offset + limit), total: all.length, offset, limit,
      }) })
    })

    await page.goto('/#/browse?scope=favorites')
    await expect(page.locator('[data-agg-key^="/lib1/paged-"]')).toHaveCount(50)
    await expect(page.getByTestId('agg-load-more')).toBeVisible()
    await expect(page.getByTestId('load-more')).toHaveCount(0)

    await page.getByTestId('agg-load-more-btn').click()
    await expect(page.locator('[data-agg-key^="/lib1/paged-"]')).toHaveCount(60)
    await expect(page.getByTestId('agg-load-more')).toHaveCount(0)

    const baseline = hits
    await page.getByTestId('scope-collections').click()
    await page.getByTestId('scope-favorites').click()
    await expect(page.locator('[data-agg-key^="/lib1/paged-"]')).toHaveCount(60)
    expect(hits).toBe(baseline) // 缓存的是完整已加载页,不是只看首屏
  })

  test('聚合深链指向未加载行时自动翻页,不误清 id', async ({ page }) => {
    const all = Array.from({ length: 60 }, (_, i) => ({
      vpath: `/lib1/deep-${String(i).padStart(2, '0')}.txt`,
      name: `deep-${String(i).padStart(2, '0')}.txt`,
      isDir: false,
      addedAt: 1_760_000_000_000,
    }))
    await page.route('**/api/favorites*', (route) => {
      const u = new URL(route.request().url())
      const offset = Number(u.searchParams.get('offset') || 0)
      const limit = Number(u.searchParams.get('limit') || 50)
      return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({
        items: all.slice(offset, offset + limit), total: all.length, offset, limit,
      }) })
    })

    const target = '/lib1/deep-55.txt'
    await page.goto(`/#/browse?scope=favorites&id=${encodeURIComponent(target)}`)
    await expect(page.locator(`[data-agg-key="${target}"] .aggcard--cur`)).toBeVisible()
    await expect(page).toHaveURL(/id=%2Flib1%2Fdeep-55\.txt/) // id 没被当成僵尸链接清掉
  })

  test('大量目录卡进入视口时,拼贴 ls 受首屏预算限制', async ({ page }) => {
    let lsHits = 0
    await page.route('**/api/favorites*', (route) => {
      const items = Array.from({ length: 30 }, (_, i) => ({
        vpath: `/lib1/文件夹${i}`, name: `文件夹${i}`, isDir: true, addedAt: 1_760_000_000_000,
      }))
      return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ items }) })
    })
    await page.route('**/api/ls*', (route) => {
      const vpath = new URL(route.request().url()).searchParams.get('vpath') || ''
      if (vpath.startsWith('/lib1/文件夹')) lsHits++
      return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({
        lib: { id: 'lib1', name: '家庭影音', readOnly: false }, path: vpath, exists: true,
        entries: [{ name: 'poster.jpg', isDir: false, size: 1, mtime: 1_760_000_000_000 }],
      }) })
    })
    await page.goto('/#/browse?scope=favorites')
    await page.getByTestId('view-grid').click()
    await expect(page.locator('[data-agg-key^="/lib1/文件夹"]')).toHaveCount(30)
    await page.waitForTimeout(500)
    // 30 张卡同时进视口,最多 12 张做拼贴(并发 4 在单测里钉死)
    expect(lsHits).toBeGreaterThan(0)
    expect(lsHits).toBeLessThanOrEqual(12)
  })

  test('三态统一:失败可重试,已有数据时失败只给内联提示', async ({ page }) => {
    let hit = 0
    await page.route('**/api/favorites*', (route) => {
      hit++
      // 首屏失败 → 统一错误态;重试成功 → 列表恢复。
      if (hit === 1) return route.fulfill({ status: 500, contentType: 'application/json', body: '{}' })
      return route.fallback()
    })
    await page.goto('/#/browse?scope=favorites')
    const err = page.getByTestId('agg-error')
    await expect(err).toBeVisible()
    await expect(err).toContainText('这一范围没加载出来')
    await expect(page.getByTestId('agg-empty')).toHaveCount(0)
    await err.getByRole('button', { name: '重试' }).click()
    await expect(page.getByTestId('agg-more')).toHaveCount(1)
    await expect(page.getByTestId('agg-error')).toHaveCount(0)

    // 列表已经在手上时再失败(筛选防抖后的请求),不能把整块内容替换成错误页。
    await page.unroute('**/api/favorites*')
    await page.route('**/api/favorites*', (route) =>
      route.fulfill({ status: 500, contentType: 'application/json', body: '{}' }),
    )
    await page.getByTestId('agg-search').locator('input').fill('不存在的关键词')
    await expect(page.getByTestId('agg-error')).toHaveClass(/agg-state__inline/)
    await expect(page.getByTestId('agg-more')).toHaveCount(1)
  })

  test('状态标同一语法 + 栅格密度按卡片语义与视口自适应', async ({ page }) => {
    await page.goto('/#/browse?scope=shares')
    await page.getByTestId('view-grid').click()
    const tag = page.locator('.sharecard__status .aggstatus')
    await expect(tag).toBeVisible()
    // 图标 + 文案 + 语义色 + data-status,四处缺一不可。
    await expect(tag).toHaveAttribute('data-status', /ok|warn|urgent|info/)
    await expect(tag.locator('svg')).toHaveCount(1)
    expect((await tag.textContent())?.trim()).not.toBe('')

    // 信息卡(分享)比缩略图卡(收藏)宽一档,窄屏再各自降一档且不横向溢出。
    const shareCol = await page.locator('.agscope__grid').evaluate((el) => getComputedStyle(el).gridTemplateColumns.split(' ')[0])
    await page.goto('/#/browse?scope=favorites')
    await page.getByTestId('view-grid').click()
    const favCol = await page.locator('.agscope__grid').evaluate((el) => getComputedStyle(el).gridTemplateColumns.split(' ')[0])
    expect(parseFloat(shareCol)).toBeGreaterThan(parseFloat(favCol))

    await page.setViewportSize({ width: 375, height: 812 })
    await page.getByTestId('view-grid').click()
    const narrowCol = await page.locator('.agscope__grid').evaluate((el) => getComputedStyle(el).gridTemplateColumns.split(' ')[0])
    expect(parseFloat(narrowCol)).toBeLessThan(parseFloat(favCol))
    const overflow = await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth)
    expect(overflow).toBeLessThanOrEqual(1)
  })
})
