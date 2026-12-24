// 文档阅读器目录 / 滚动门禁：卷名、章节名与按索引跳转高亮。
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

function chapterText(no: number): string {
  return Array.from(
    { length: 30 },
    (_, i) => `第${no}章第${i + 1}段：风从山谷吹来，旧书页在灯下轻轻翻动，记录着这一段旅程。`,
  ).join('\n')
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

test.describe('媒体库文档阅读器', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await setupDataMock(page)
    await login(page)
  })

  test('卷项样式与点击章节按索引跳转高亮,页码随之变化', async ({ page }) => {
    await mockDoc(page)
    await page.goto('/#/media?type=doc')
    await page.getByTestId('media-card').first().click()
    await expect(page.getByTestId('media-doc-reader')).toBeVisible()
    // 宽屏默认展开左侧目录(不再需要每次点开)。
    await expect(page.getByTestId('doc-toc')).toBeVisible()

    // 卷项(level=1)走专属样式;章项仍为普通目录项。
    const vol = page.getByTestId('doc-toc-item-0')
    await expect(vol).toHaveClass(/dr__toc-item--vol/)
    const ch1 = page.getByTestId('doc-toc-item-1')
    const ch2 = page.getByTestId('doc-toc-item-2')
    await expect(ch1).toHaveClass(/dr__toc-item--on/)

    // 目录搜索：按章名过滤时保留所属卷标题，无匹配给出空态。
    const tocItems = page.locator('[data-testid^="doc-toc-item-"]')
    await page.getByTestId('doc-toc-search').fill('重逢')
    await expect(tocItems).toHaveCount(2)
    await expect(page.getByTestId('doc-toc-item-2')).toBeVisible()
    await expect(page.getByTestId('doc-toc-item-1')).toHaveCount(0)
    await expect(page.getByTestId('doc-toc')).toContainText('匹配 1 章')
    await page.getByTestId('doc-toc-search').fill('不存在的章节')
    await expect(page.getByTestId('doc-toc-empty')).toBeVisible()
    await page.getByTestId('doc-toc-search').fill('')
    await expect(tocItems).toHaveCount(3)

    // 正序 / 倒序：倒序时卷内章节反转，卷标题仍在组首。
    const order = page.getByTestId('doc-toc-order')
    await expect(order).toHaveText('正序')
    await order.click()
    await expect(order).toHaveText('倒序')
    await expect(tocItems.nth(0)).toHaveAttribute('data-testid', 'doc-toc-item-0')
    await expect(tocItems.nth(1)).toHaveAttribute('data-testid', 'doc-toc-item-2')
    await order.click()
    await expect(tocItems.nth(1)).toHaveAttribute('data-testid', 'doc-toc-item-1')

    // 外观：段距 / 版心 / 底色 / 字号切换立即作用到阅读区并持久化。
    const stage = page.getByTestId('doc-stage')
    await expect(page.getByTestId('doc-gap-btn')).toContainText('0.9em')
    await page.getByTestId('doc-gap-btn').click()
    await expect(page.getByTestId('doc-gap-btn')).toContainText('1.3em')
    await expect(stage).toHaveCSS('--dr-para-gap', '1.3em')
    await expect(page.getByTestId('doc-width-btn')).toContainText('标准')
    await page.getByTestId('doc-width-btn').click()
    await expect(page.getByTestId('doc-width-btn')).toContainText('宽')
    await expect(stage).toHaveCSS('--dr-page-w', '920px')
    await expect(page.getByTestId('doc-theme-btn')).toContainText('纸白')
    await page.getByTestId('doc-theme-btn').click()
    await expect(page.getByTestId('doc-theme-btn')).toContainText('护眼绿')
    await expect(stage).toHaveClass(/dr__stage--green/)
    await page.getByTitle('增大字号').click()
    await expect(stage).toHaveCSS('font-size', '17px')

    // 切到分页模式后目录点击应按索引跳页并同步高亮。
    await page.getByRole('button', { name: '分页', exact: true }).click()
    await expect(page.getByTestId('doc-paged')).toBeVisible()
    const ind = page.getByTestId('doc-page-indicator')
    await expect(ind).toContainText('1 / 2')
    // 目录保持展开时,键盘左右键仍可翻页。
    await page.keyboard.press('ArrowRight')
    await expect(ind).toContainText('2 / 2')
    await ch1.click()
    await expect(ind).toContainText('1 / 2')
    await ch2.click()
    await expect(ch2).toHaveClass(/dr__toc-item--on/)
    await expect(ch1).not.toHaveClass(/dr__toc-item--on/)
    await expect(ind).toContainText('2 / 2')

    // 阅读区本身不能出现横向溢出。
    const overflow = await page.getByTestId('doc-stage').evaluate((el) => el.scrollWidth - el.clientWidth)
    expect(overflow).toBeLessThanOrEqual(1)
  })

  test('听书朗读高亮 / 暂停 / 变速 / 关闭 与自动滚动 / 手动暂停', async ({ page }) => {
    await page.addInitScript(() => {
      const spoken: string[] = []
      let current: { onend?: () => void; onerror?: (e: { error: string }) => void } | null = null
      let timer = 0
      let paused = false
      const synth = {
        speaking: false,
        paused: false,
        getVoices: () => [{ name: '测试音色', lang: 'zh-CN', voiceURI: 'test-zh' }],
        addEventListener: () => {},
        removeEventListener: () => {},
        speak(u: { text: string; onend?: () => void; onerror?: (e: { error: string }) => void }) {
          current = u
          spoken.push(u.text)
          ;(window as unknown as { __spoken: string[] }).__spoken = spoken
          // 朗读回调给足时间:全量并行跑 e2e 时机器负载高,过短(原 120ms)会在
          // 「暂停 / 变速 / 上一段下一段」断言之间提前触发 onend 自动跳段,导致偶发假红。
          timer = window.setTimeout(() => { synth.speaking = false; if (!paused) u.onend?.() }, 800)
        },
        cancel() { window.clearTimeout(timer); current = null; synth.speaking = false },
        pause() { paused = true; synth.paused = true; window.clearTimeout(timer) },
        resume() {
          paused = false
          synth.paused = false
          const u = current
          if (u) timer = window.setTimeout(() => { synth.speaking = false; u.onend?.() }, 800)
        },
      }
      Object.defineProperty(window, 'speechSynthesis', { value: synth, configurable: true })
      class FakeUtterance {
        text: string
        lang = ''
        rate = 1
        voice: unknown = null
        onend: (() => void) | null = null
        onerror: ((e: { error: string }) => void) | null = null
        constructor(text: string) { this.text = text }
      }
      ;(window as unknown as { SpeechSynthesisUtterance: unknown }).SpeechSynthesisUtterance = FakeUtterance
    })
    await mockDoc(page)
    await page.goto('/#/media?type=doc')
    await page.getByTestId('media-card').first().click()
    await expect(page.getByTestId('media-doc-reader')).toBeVisible()
    const stage = page.getByTestId('doc-stage')
    await expect(stage).toBeVisible()

    // 自动滚动:按像素/秒推进,手动滚轮立即暂停。
    const scrollSpeed = page.getByTestId('doc-autoscroll-speed')
    await expect(scrollSpeed).toHaveCount(0)
    await page.getByTestId('doc-autoscroll-btn').click()
    await expect(page.getByTestId('doc-autoscroll-btn')).toHaveText(/暂停滚动/)
    await expect(scrollSpeed).toBeVisible()
    const beforeSpeed = await scrollSpeed.textContent()
    await scrollSpeed.click()
    await expect(scrollSpeed).not.toHaveText(beforeSpeed || '')
    await expect.poll(() => stage.evaluate((el) => el.scrollTop), { timeout: 4000 }).toBeGreaterThan(4)
    await stage.hover()
    await page.mouse.wheel(0, 120)
    await expect(page.getByTestId('doc-autoscroll-btn')).toHaveText(/自动滚动/)
    await expect(scrollSpeed).toHaveCount(0)

    // 听书:开始后高亮当前段,暂停 / 继续 / 变速 / 关闭都闭环。
    await page.getByTestId('doc-tts-btn').click()
    const bar = page.getByTestId('doc-tts-bar')
    await expect(bar).toBeVisible()
    await expect(bar).toContainText('正在朗读')
    await expect(page.locator('.dr__tts-active').first()).toBeVisible()
    await page.waitForFunction(() => ((window as unknown as { __spoken?: string[] }).__spoken || []).length > 0)
    await page.getByTestId('doc-tts-play').click()
    await expect(bar).toContainText('已暂停')
    await page.getByTestId('doc-tts-play').click()
    await expect(bar).toContainText('正在朗读')
    await expect(page.getByTestId('doc-tts-rate')).toHaveText(/1×/)
    await page.getByTestId('doc-tts-rate').click()
    await expect(page.getByTestId('doc-tts-rate')).toHaveText(/1\.2×/)
    // 上一段 / 下一段与定时关闭：段号随跳转变化，定时按钮进入倒计时。
    const label = bar.locator('.dr__tts-info small')
    const before = await label.textContent()
    await page.getByTestId('doc-tts-next').click()
    await expect(label).not.toHaveText(before || '')
    await expect(page.locator('.dr__tts-active').first()).toBeVisible()
    await page.getByTestId('doc-tts-prev').click()
    await expect(label).toHaveText(before || '')
    const sleep = page.getByTestId('doc-tts-sleep')
    await expect(sleep).toHaveText('定时')
    await sleep.click()
    await expect(sleep).toContainText(/定时 1[45]:\d\d/)
    await sleep.click()
    await expect(sleep).toContainText(/定时 (29|30):\d\d/)
    await sleep.click()
    await sleep.click()
    await expect(sleep).toHaveText('定时')
    await page.getByTestId('doc-tts-close').click()
    await expect(bar).toHaveCount(0)
    await expect(page.locator('.dr__tts-active')).toHaveCount(0)
  })

  test('EPUB 内嵌图片按资源接口渲染,图注不进入正文段落', async ({ page }) => {
    const PNG =
      'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+9pL0AAAAASUVORK5CYII='
    const docRequests: string[] = []
    const assetRequests: string[] = []
    await page.route(/\/api\/media\?/, (route) => {
      const u = new URL(route.request().url())
      const t = u.searchParams.get('type')
      const body = t === 'doc' ? [HIT] : []
      return route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(body) })
    })
    await page.route('**/api/media/doc*', (route) => {
      if (route.request().url().includes('/api/media/doc/asset')) return route.fallback()
      docRequests.push(route.request().url())
      return route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify({
          name: '插图.epub',
          supported: true,
          format: 'epub',
          size: 8192,
          modTime: HIT.modTime,
          words: 120,
          text: '',
          chapters: [
            {
              title: '第一章 卷首插图',
              level: 2,
              text: '开场白段落。\n[[img:pic1-abc123]]\n插图后的段落。',
            },
          ],
        }),
      })
    })
    // 在通用文档路由之后注册,优先命中资源接口
    await page.route('**/api/media/doc/asset*', (route) => {
      assetRequests.push(route.request().url())
      return route.fulfill({ status: 200, contentType: 'image/png', body: Buffer.from(PNG, 'base64') })
    })
    await page.goto('/#/media?type=doc')
    await page.getByTestId('media-card').first().click()
    await expect(page.getByTestId('media-doc-reader')).toBeVisible()
    const fig = page.locator('.dr__fig img')
    await expect(fig).toBeVisible()
    await expect.poll(() => fig.evaluate((el) => (el as HTMLImageElement).naturalWidth)).toBeGreaterThan(0)
    const src = await fig.getAttribute('src')
    expect(src).toContain('/api/media/doc/asset')
    expect(src).toContain('id=pic1-abc123')
    expect(docRequests.some((u) => u.includes('assets=1'))).toBe(true)
    expect(assetRequests.length).toBeGreaterThan(0)
    // 占位标记不会被当成正文渲染出来
    await expect(page.getByTestId('doc-stage')).not.toContainText('[[img:')
  })
})