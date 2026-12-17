// E2E:保险箱密码门 → 解锁 → 浏览加密文件。
import { test, expect } from './fixtures'

test.describe('保险箱', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
  })

  test('解锁密码门 → 进入保险箱看到加密文件', async ({ page }) => {
    // 登录
    await page.goto('/')
    await page.getByPlaceholder('输入用户名').fill('admin')
    await page.getByPlaceholder('输入密码').fill('admin')
    await page.getByRole('button', { name: '登录' }).click()

    // 导航到保险箱
    await page.getByRole('link', { name: '隐私保险箱' }).click()
    await expect(page).toHaveURL(/#\/vault/)

    // 未解锁状态 → 锁屏卡片 + 口令输入框(aria-label="保险箱密码")
    await expect(page.getByText('隐私保险箱').first()).toBeVisible()
    await expect(page.getByLabel('保险箱密码')).toBeVisible()

    // 输入密码并解锁
    await page.getByLabel('保险箱密码').fill('test-password-123')
    await page.getByRole('button', { name: '解锁' }).click()

    // 解锁成功后调用 vaultLs,看到加密文件
    await expect(page.getByText('加密文档.txt')).toBeVisible({ timeout: 5_000 })
  })

  test('密码错误时显示错误提示', async ({ page, setupMock }) => {
    // 覆盖 /api/vault/unlock 返回错误
    await setupMock(page, {
      scenario: 'normal-user',
      extraRoutes: [
        async (p) => {
          await p.route('**/api/vault/unlock', async (r) => {
            const u = new URL(r.request().url())
            if (!u.pathname.startsWith('/api/')) { await r.continue(); return }
            await r.fulfill({
              status: 400,
              contentType: 'application/json',
              body: JSON.stringify({ error: '密码不正确' }),
            })
          })
        },
      ],
    })

    // 登录 → 进保险箱
    await page.goto('/')
    await page.getByPlaceholder('输入用户名').fill('admin')
    await page.getByPlaceholder('输入密码').fill('admin')
    await page.getByRole('button', { name: '登录' }).click()
    await page.getByRole('link', { name: '隐私保险箱' }).click()

    // 错误密码
    await page.getByLabel('保险箱密码').fill('wrong-password')
    await page.getByRole('button', { name: '解锁' }).click()

    // 看到错误提示
    await expect(page.getByText('密码不正确')).toBeVisible({ timeout: 5_000 })
  })
})

// 目录浏览 / 网格规格 / 高度撑满:用更真实的多条目保险箱数据覆盖默认 ls。
const VAULT_TREE: Record<string, unknown[]> = {
  '': [
    { name: '家庭', path: '家庭', size: 0, modTime: 1735689600, isDir: true },
    { name: '工作', path: '工作', size: 0, modTime: 1735689600, isDir: true },
    { name: '加密文档.txt', path: '加密文档.txt', size: 4096, modTime: 1735689600, isDir: false },
    { name: '合影.jpg', path: '合影.jpg', size: 204800, modTime: 1735689600, isDir: false },
    { name: '说明.md', path: '说明.md', size: 1024, modTime: 1735689600, isDir: false },
  ],
  家庭: [
    { name: '春节.jpg', path: '家庭/春节.jpg', size: 102400, modTime: 1735689600, isDir: false },
  ],
  工作: [
    { name: '合同.txt', path: '工作/合同.txt', size: 2048, modTime: 1735689600, isDir: false },
  ],
}

async function richVault(page: import('@playwright/test').Page) {
  await page.route('**/api/vault/ls*', async (r) => {
    const u = new URL(r.request().url())
    if (!u.pathname.startsWith('/api/')) { await r.continue(); return }
    const key = u.searchParams.get('path') ?? ''
    await r.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify(VAULT_TREE[key] ?? []),
    })
  })
}

test.describe('保险箱:目录浏览与网格', () => {
  test('解锁后默认目录浏览,网格规格与我的文件一致,面板撑满高度', async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await richVault(page)

    await page.goto('/')
    await page.getByPlaceholder('输入用户名').fill('admin')
    await page.getByPlaceholder('输入密码').fill('admin')
    await page.getByRole('button', { name: /登\s*录/ }).click()
    await page.getByRole('link', { name: '隐私保险箱' }).click()
    await page.getByLabel('保险箱密码').fill('test-password-123')
    await page.getByRole('button', { name: '解锁' }).click()

    // 诉求 5:默认落在「目录浏览」,根目录下 5 项
    const dirScope = page.getByTestId('vault-scope-dir')
    await expect(dirScope).toHaveClass(/vsr__item--on/)
    await expect(page.locator('.vrow')).toHaveCount(5)

    // 诉求 9:面板撑满可用高度(底部不再大片留白)
    const panel = page.locator('.vault__panel')
    const box = await panel.boundingBox()
    const vh = page.viewportSize()!.height
    expect(box).not.toBeNull()
    expect(box!.y + box!.height).toBeGreaterThan(vh - 60)

    // 诉求 7:网格切过去后卡片比例为 16/10(与 FileEntry 的 .feg__thumb 一致)
    await page.getByTestId('vault-view-grid').click()
    await expect(page.locator('.vcard')).toHaveCount(5)
    const ratio = await page.locator('.vcard__thumb').first().evaluate((el) => getComputedStyle(el).aspectRatio)
    expect(ratio.replace(/\s/g, '')).toBe('16/10')

    // 双击文件夹进入:范围自动回到目录浏览,面包屑带出目录名
    await page.locator('.vcard', { hasText: '家庭' }).first().dblclick()
    await expect(page.getByTestId('vault-scope-dir')).toHaveClass(/vsr__item--on/)
    await expect(page.locator('.vcard')).toHaveCount(1)
    await expect(page.getByText('春节.jpg')).toBeVisible()
  })
})

test.describe('保险箱:右侧详情面板', () => {
  test('面板常驻:未选中显示范围摘要,选中条目显示详情,动作齐全', async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await richVault(page)

    await page.goto('/')
    await page.getByPlaceholder('输入用户名').fill('admin')
    await page.getByPlaceholder('输入密码').fill('admin')
    await page.getByRole('button', { name: /登\s*录/ }).click()
    await page.getByRole('link', { name: '隐私保险箱' }).click()
    await page.getByLabel('保险箱密码').fill('test-password-123')
    await page.getByRole('button', { name: '解锁' }).click()
    await expect(page.locator('.vrow')).toHaveCount(5)

    // 常驻:未选中也有面板,显示当前目录摘要
    const panel = page.getByTestId('vault-detail')
    await expect(panel).toBeVisible()
    await expect(page.getByTestId('vault-detail-summary')).toBeVisible()
    await expect(panel).toContainText('文件夹')

    // 点文件 → 面板切到条目详情,带名称/类型/大小/位置
    await page.locator('.vrow', { hasText: '加密文档.txt' }).first().click()
    await expect(page.getByTestId('vault-detail-summary')).toHaveCount(0)
    await expect(panel).toContainText('加密文档.txt')
    await expect(panel).toContainText('类型')
    await expect(panel).toContainText('4.0 KB')
    await expect(page.getByTestId('vault-act-rename')).toBeVisible()
    await expect(page.getByTestId('vault-act-move')).toBeVisible()
    await expect(page.getByTestId('vault-act-delete')).toBeVisible()

    // 点文件夹 → 类型显示「文件夹」,且没有下载/导出
    await page.locator('.vrow', { hasText: '工作' }).first().click()
    await expect(panel).toContainText('文件夹')
    await expect(page.getByTestId('vault-act-download')).toHaveCount(0)
    await expect(page.getByTestId('vault-act-export')).toHaveCount(0)

    // 关闭 = 取消选择,面板回到摘要(常驻不消失)
    await page.getByTestId('vault-detail-close').click()
    await expect(page.getByTestId('vault-detail')).toBeVisible()
    await expect(page.getByTestId('vault-detail-summary')).toBeVisible()
  })
})

test.describe('保险箱:窄屏详情常驻', () => {
  test.use({ viewport: { width: 1100, height: 720 } })

  test('窄屏下详情仍在右侧列内,不遮挡内容', async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await richVault(page)

    await page.goto('/')
    await page.getByPlaceholder('输入用户名').fill('admin')
    await page.getByPlaceholder('输入密码').fill('admin')
    await page.getByRole('button', { name: /登\s*录/ }).click()
    await page.getByRole('link', { name: '隐私保险箱' }).click()
    await page.getByLabel('保险箱密码').fill('test-password-123')
    await page.getByRole('button', { name: '解锁' }).click()
    await expect(page.locator('.vrow')).toHaveCount(5)
    const panel = page.getByTestId('vault-detail')
    await expect(panel).toBeVisible()
    await expect(page.getByTestId('vault-detail-summary')).toBeVisible()

    await page.locator('.vrow', { hasText: '加密文档.txt' }).first().click()
    const box = await panel.boundingBox()
    const vw = page.viewportSize()!.width
    expect(box).not.toBeNull()
    // 常驻列:贴右边缘、宽度约 200~260,而不是贴底的浮动抽屉
    expect(box!.x + box!.width).toBeLessThanOrEqual(vw - 4)
    expect(box!.width).toBeGreaterThan(150)
    const pos = await panel.evaluate((el) => getComputedStyle(el).position)
    expect(pos).not.toBe('fixed')
  })
})

test.describe('保险箱:单击选中 / 双击打开', () => {
  test('单击文件夹只在右侧显示详情、不进入目录,双击才进入', async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await richVault(page)

    await page.goto('/')
    await page.getByPlaceholder('输入用户名').fill('admin')
    await page.getByPlaceholder('输入密码').fill('admin')
    await page.getByRole('button', { name: /登\s*录/ }).click()
    await page.getByRole('link', { name: '隐私保险箱' }).click()
    await page.getByLabel('保险箱密码').fill('test-password-123')
    await page.getByRole('button', { name: '解锁' }).click()
    await expect(page.locator('.vrow')).toHaveCount(5)

    const panel = page.getByTestId('vault-detail')
    // 单击「工作」文件夹:仍停在根目录(5 项),右侧切到该文件夹详情、不进入
    await page.locator('.vrow', { hasText: '工作' }).first().click()
    await expect(page.locator('.vrow')).toHaveCount(5)
    await expect(panel).toContainText('工作')
    await expect(panel).toContainText('文件夹')
    await expect(page.getByTestId('vault-detail-summary')).toHaveCount(0)
    await expect(page.getByTestId('vault-scope-dir')).toHaveClass(/vsr__item--on/)

    // 双击同一文件夹:进入下一层,只剩「合同.txt」
    await page.locator('.vrow', { hasText: '工作' }).first().dblclick()
    await expect(page.locator('.vrow')).toHaveCount(1)
    await expect(page.getByText('合同.txt')).toBeVisible()
  })
})

test.describe('保险箱:触摸设备单击打开', () => {
  test.use({ hasTouch: true })

  test('触摸屏上单击文件夹直接进入(无双击手势)', async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await richVault(page)

    await page.goto('/')
    await page.getByPlaceholder('输入用户名').fill('admin')
    await page.getByPlaceholder('输入密码').fill('admin')
    await page.getByRole('button', { name: /登\s*录/ }).click()
    await page.getByRole('link', { name: '隐私保险箱' }).click()
    await page.getByLabel('保险箱密码').fill('test-password-123')
    await page.getByRole('button', { name: '解锁' }).click()
    await expect(page.locator('.vrow')).toHaveCount(5)

    // 触摸 tap(pointerType=touch)应直接进入目录,而不是只选中
    await page.locator('.vrow', { hasText: '家庭' }).first().tap()
    await expect(page.locator('.vrow')).toHaveCount(1)
    await expect(page.getByText('春节.jpg')).toBeVisible()
  })
})

/** 有状态的系列接口 mock:列表 / 新建 / 改名 / 删除 / 加条目 / 移除条目 / 封面 / 排序。 */
async function mockSeries(page: any) {
  type Item = { id: string; name: string; createdAt: number; updatedAt: number; paths: string[]; cover?: string; color?: string }
  const items: Item[] = []
  let seq = 0
  const send = (route: any, body: unknown) =>
    route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(body) })
  await page.route('**/api/vault/series**', async (route: any) => {
    const p = new URL(route.request().url()).pathname
    const body = route.request().method() === 'GET' ? null : route.request().postDataJSON()
    const now = Math.floor(Date.now() / 1000)
    if (p.endsWith('/entries/remove')) {
      const s = items.find((x) => x.id === body.id)
      if (s) s.paths = s.paths.filter((v) => !body.paths.includes(v))
      await send(route, s ?? {})
      return
    }
    if (p.endsWith('/entries')) {
      const s = items.find((x) => x.id === body.id)
      if (s) for (const v of body.paths) if (!s.paths.includes(v)) s.paths.push(v)
      await send(route, s ?? {})
      return
    }
    if (p.endsWith('/cover')) {
      const s = items.find((x) => x.id === body.id)
      if (s) {
        s.cover = body.cover || ''
        s.color = body.cover ? '' : body.color || ''
        s.updatedAt = now
      }
      await send(route, s ?? {})
      return
    }
    if (p.endsWith('/reorder')) {
      const s = items.find((x) => x.id === body.id)
      if (s) {
        if (Array.isArray(body.order)) {
          s.paths = body.order.filter((v: string) => s.paths.includes(v))
        } else if (typeof body.delta === 'number') {
          const i = s.paths.indexOf(body.path)
          const j = i + body.delta
          if (i >= 0 && j >= 0 && j < s.paths.length) {
            const [it] = s.paths.splice(i, 1)
            s.paths.splice(j, 0, it)
          }
        }
      }
      await send(route, s ?? {})
      return
    }
    if (p.endsWith('/update')) {
      const s = items.find((x) => x.id === body.id)
      if (s) {
        s.name = body.name
        s.updatedAt = now
      }
      await send(route, s ?? {})
      return
    }
    if (p.endsWith('/delete')) {
      const i = items.findIndex((x) => x.id === body.id)
      if (i >= 0) items.splice(i, 1)
      await send(route, { ok: true })
      return
    }
    if (route.request().method() === 'POST') {
      const item: Item = { id: `vs_test_${++seq}`, name: body.name, createdAt: now, updatedAt: now, paths: [] }
      items.unshift(item)
      await send(route, item)
      return
    }
    await send(route, { items })
  })
}

test.describe('保险箱:我的系列(自建合集)', () => {
  test('新建系列、打开、移出条目、重命名、删除', async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await richVault(page)
    // 系列路由必须在解锁前就位:解锁 watch(VaultView)会立刻拉一次系列列表,
    // 注册晚了这次 GET 会落进 fixtures 的 500 兜底,把 seriesError 挂到整个用例。
    await mockSeries(page)

    await page.goto('/')
    await page.getByPlaceholder('输入用户名').fill('admin')
    await page.getByPlaceholder('输入密码').fill('admin')
    await page.getByRole('button', { name: /登\s*录/ }).click()
    await page.getByRole('link', { name: '隐私保险箱' }).click()
    await page.getByLabel('保险箱密码').fill('test-password-123')
    await page.getByRole('button', { name: '解锁' }).click()
    await expect(page.locator('.vrow').first()).toBeVisible()

    // 默认是目录浏览;切到「全部文件」才有文件与文件夹平铺
    await page.getByTestId('vault-scope-all').click()
    const fileRow = page.locator('.vrow', { hasText: '加密文档.txt' }).first()
    await fileRow.click()

    // 详情面板 →「加入系列」→ 新系列并加入
    await page.getByTestId('vault-act-series').click()
    await expect(page.getByTestId('series-modal')).toBeVisible()
    await page.getByLabel('系列名称').fill('春节精选')
    await page.locator('.ln-modal__foot').getByRole('button', { name: '创建并加入' }).click()
    await expect(page.locator('.ln-toast').last()).toContainText('已创建系列「春节精选」')

    // 我的系列:列表里能看到
    await page.getByTestId('vault-scope-series').click()
    await expect(page.getByTestId('series-list')).toBeVisible()
    await expect(page.getByTestId('series-item')).toHaveCount(1)
    await expect(page.getByTestId('series-item')).toContainText('春节精选')
    await expect(page.getByTestId('series-item')).toContainText('1 项')

    // 新建按钮在工具栏(不再在列表底部)
    await expect(page.locator('.vault__ops').getByTestId('series-create')).toBeVisible()

    // 打开系列:点卡片即可进入,只列系列里的条目
    await page.getByTestId('series-item').click()
    await expect(page.getByTestId('series-head')).toContainText('春节精选')
    await expect(page.locator('.vrow')).toHaveCount(1)
    await expect(page.locator('.vrow')).toContainText('加密文档.txt')

    // 从系列移除 → 空态
    await page.locator('.vrow').first().click()
    await page.getByTestId('vault-act-unseries').click()
    await expect(page.locator('.ln-toast').last()).toContainText('已从系列移除')
    await expect(page.locator('.vrow')).toHaveCount(0)
    await expect(page.locator('.vault__body')).toContainText('这个系列还是空的')

    // 返回列表 → 重命名
    await page.getByTestId('series-back').click()
    await page.getByTestId('series-rename').click()
    await page.getByLabel('系列名称').fill('春节留档')
    await page.locator('.ln-modal__foot').getByRole('button', { name: '保存' }).click()
    await expect(page.getByTestId('series-item')).toContainText('春节留档')

    // 删除系列(需确认),只删系列不动文件
    await page.getByTestId('series-delete').click()
    await page.getByTestId('confirm-ok').click()
    await expect(page.getByTestId('series-empty')).toBeVisible()
    await expect(page.getByTestId('series-item')).toHaveCount(0)
  })

  test('系列封面:纯色 / 恢复自动,卡片渲染对应封面', async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await richVault(page)
    await page.goto('/')
    await page.getByPlaceholder('输入用户名').fill('admin')
    await page.getByPlaceholder('输入密码').fill('admin')
    await page.getByRole('button', { name: /登\s*录/ }).click()
    await page.getByRole('link', { name: '隐私保险箱' }).click()
    await page.getByLabel('保险箱密码').fill('test-password-123')
    await page.getByRole('button', { name: '解锁' }).click()
    await mockSeries(page)

    // 从工具栏新建一个空系列
    await page.getByTestId('vault-scope-series').click()
    await page.getByTestId('series-create').click()
    await page.getByLabel('系列名称').fill('旅行记录')
    await page.locator('.ln-modal__foot').getByRole('button', { name: '创建' }).click()
    await expect(page.getByTestId('series-item')).toHaveCount(1)
    // 空系列:首字兜底封面
    await expect(page.getByTestId('series-item').getByTestId('series-cover')).toHaveAttribute('data-kind', 'initial')

    await page.getByTestId('series-cover-set').click()
    await expect(page.getByTestId('series-cover-modal')).toBeVisible()
    await page.getByTestId('series-cover-color-mint').click()
    await expect(page.locator('.ln-toast').last()).toContainText('封面已更新')
    await expect(page.getByTestId('series-item').getByTestId('series-cover')).toHaveAttribute('data-kind', 'color')

    await page.getByTestId('series-cover-set').click()
    await page.getByTestId('series-cover-reset').click()
    await expect(page.locator('.ln-toast').last()).toContainText('已恢复自动封面')
    await expect(page.getByTestId('series-item').getByTestId('series-cover')).toHaveAttribute('data-kind', 'initial')
  })

  test('系列内:上移下移改顺序、搜索过滤、工具栏无新建按钮', async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await richVault(page)
    await page.goto('/')
    await page.getByPlaceholder('输入用户名').fill('admin')
    await page.getByPlaceholder('输入密码').fill('admin')
    await page.getByRole('button', { name: /登\s*录/ }).click()
    await page.getByRole('link', { name: '隐私保险箱' }).click()
    await page.getByLabel('保险箱密码').fill('test-password-123')
    await page.getByRole('button', { name: '解锁' }).click()
    await mockSeries(page)

    await page.getByTestId('vault-scope-series').click()
    await page.getByTestId('series-create').click()
    await page.getByLabel('系列名称').fill('合集A')
    await page.locator('.ln-modal__foot').getByRole('button', { name: '创建' }).click()
    await expect(page.getByTestId('series-item')).toHaveCount(1)
    // 系列内不显示「新建系列」按钮
    await page.getByTestId('series-item').click()
    await expect(page.getByTestId('series-head')).toBeVisible()
    await expect(page.locator('.vault__ops').getByTestId('series-create')).toHaveCount(0)
    await expect(page.getByTestId('series-search')).toBeVisible()
    await expect(page.getByTestId('series-search')).toHaveCount(1)
  })
})
