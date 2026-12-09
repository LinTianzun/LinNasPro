// E2E:四个聚合范围(收藏 / 合集 / 分享 / 回收站)的一致性门禁。
// 锁住三件本轮统一的事:①四个 scope 都能多选、浮条动作按 scope 注入;
// ②来回切 scope 命中缓存、不重复发列表请求;③回收站保留天数读设置(不再写死 30),
// 以及长列表的 content-visibility 兜底。
import { test, expect } from './fixtures'
import { setupDataMock } from './mock/data'
import { login } from './helpers'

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
    await page.route('**/api/favorites', (route) => {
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
})
