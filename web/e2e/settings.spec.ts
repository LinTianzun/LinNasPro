// E2E:系统设置(方案 A 骨架)—— 左侧分组导航 / 搜索 / 切页与锚点滚动 / 未保存保存条。
// mock 里 /api/settings 用有状态对象,POST 后 GET 返回新值,才能断言「保存后保存条消失」。
import { createHash } from 'node:crypto'
import { test, expect, type Page } from './fixtures'
import { login } from './helpers'

interface MockSettings {
  version: string
  serverName: string
  port: number
  host: string
  dataDir: string
  tokenSet: boolean
  libCount: number
  goos: string
  goarch: string
  ffmpeg: boolean
  vaultDir: string
  serverNow: number
  idleLockMinutes: number
  multiUser: boolean
  userCount: number
  trashRetentionDays: number
  transcodeCacheMB: number
  indexRefreshSeconds: number
  spaceWarnPercent: number
  spaceCriticalPercent: number
  spaceQuotaMB: number
  spaceMaxFileMB: number
  spaceRetentionDays: number
  maxFileMB: number
  backupEnabled: boolean
  backupTarget: string
  backupIntervalHours: number
  backupKeep: number
  backupPasswordSet: boolean
  index: { fileCount: number }
  vaultExists: boolean
}

function initialSettings(): MockSettings {
  return {
    version: '2.2.0',
    serverName: '测试机',
    port: 52780,
    host: '0.0.0.0',
    dataDir: 'D:\\linnas-data',
    tokenSet: true,
    libCount: 1,
    goos: 'windows',
    goarch: 'amd64',
    ffmpeg: true,
    vaultDir: 'D:\\linnas-data\\vault',
    serverNow: 1700000000,
    idleLockMinutes: 10080,
    multiUser: true,
    userCount: 1,
    trashRetentionDays: 30,
    transcodeCacheMB: 2048,
    indexRefreshSeconds: 600,
    spaceWarnPercent: 10,
    spaceCriticalPercent: 5,
    spaceQuotaMB: 0,
    spaceMaxFileMB: 0,
    spaceRetentionDays: 0,
    maxFileMB: 10240,
    backupEnabled: false,
    backupTarget: '',
    backupIntervalHours: 24,
    backupKeep: 7,
    backupPasswordSet: false,
    index: { fileCount: 538 },
    vaultExists: false,
  }
}

/** 设置页依赖的若干个端点:有状态 settings + 几个空列表。 */
async function mockSettings(page: Page): Promise<{ patches: Record<string, unknown>[]; state: MockSettings }> {
  const state = initialSettings()
  const patches: Record<string, unknown>[] = []
  await page.route('**/api/settings', async (route) => {
    if (route.request().method() === 'POST') {
      const body = route.request().postDataJSON() as Record<string, unknown>
      patches.push(body)
      Object.assign(state, body)
      await route.fulfill({ json: { ok: true } })
      return
    }
    await route.fulfill({ json: state })
  })
  await page.route('**/api/wol', (route) => route.fulfill({ json: [] }))
  await page.route('**/api/space/status', (route) =>
    route.fulfill({ json: { messageCount: 0, unread: 0, bytes: 0, quotaMB: 0 } }),
  )
  await page.route('**/api/system/backup/status', (route) =>
    route.fulfill({
      json: {
        enabled: false,
        target: '',
        hasPassword: true,
        lastRun: null,
        health: 'ok',
        archiveCount: 2,
        archiveBytes: 1024 * 1024,
      },
    }),
  )
  await page.route('**/api/users', (route) => route.fulfill({ json: [] }))
  // 系统信息页的「检查更新」默认已是最新；单测可在之后注册更具体的路由覆盖。
  await page.route('**/api/app/server-version*', (route) =>
    route.fulfill({
      json: {
        currentVersion: '2.2.0',
        latestVersion: '2.2.0',
        hasUpdate: false,
        source: 'local',
        checkedAt: 1766563200,
      },
    }),
  )
  return { patches, state }
}

test.describe('系统设置(方案 A 骨架)', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await mockSettings(page)
    await login(page)
  })

  test('移动端首张分节保持展开,其余收起', async ({ page }) => {
    // 之前 ≤900px 全部默认折叠,进去是一片只有标题的空白页。
    await page.setViewportSize({ width: 430, height: 860 })
    await page.goto('/#/settings')
    const secs = page.locator('.set__sec')
    await expect(secs.first()).toBeVisible()
    await expect(secs.first()).toHaveClass(/set__sec--open/)
    // 首张展开后,它的内容直接可见(以前进去是一片只有标题的空白)
    await expect(page.getByPlaceholder('例如:林知雨的NAS')).toBeVisible()
    // 有多张时,第二张之后默认收起,避免整页过长
    if ((await secs.count()) > 1) {
      await expect(secs.nth(1)).not.toHaveClass(/set__sec--open/)
    }
  })

  test('左侧分组导航存在,点击切换面板页', async ({ page }) => {
    await page.goto('/#/settings')
    await expect(page.getByTestId('settings-nav')).toBeVisible()
    // 四个分组标题都在
    for (const title of ['通用', '存储', '访问', '系统']) {
      await expect(page.getByTestId('settings-nav').getByText(title, { exact: true }).first()).toBeVisible()
    }
    // 默认落在「通用」:服务器名称可见,系统信息不可见
    await expect(page.getByPlaceholder('例如:林知雨的NAS')).toBeVisible()

    await page.getByTestId('settings-nav-system').click()
    // 面板切到「系统信息」页:运行平台与数据目录都来自 mock 的 settings
    await expect(page.getByText('运行平台', { exact: true })).toBeVisible()
    await expect(page.getByText('windows/amd64', { exact: true })).toBeVisible()
    await expect(page.getByText('D:\\linnas-data', { exact: true })).toBeVisible()
  })

  test('搜索按设置项命中,并能跳到对应小节', async ({ page }) => {
    await page.goto('/#/settings')
    await page.getByTestId('settings-search').fill('转码')
    await expect(page.getByTestId('settings-search-count')).toContainText('1')
    await expect(page.getByTestId('settings-nav-transcode')).toBeVisible()
    await expect(page.getByTestId('settings-nav-general')).toHaveCount(0)

    await page.getByTestId('settings-nav-transcode').click()
    await expect(page.getByText('转码缓存上限(MB)')).toBeVisible()
    // 锚点所在小节被滚进视口(平滑滚动,轮询等它落位)
    await expect
      .poll(async () => (await page.locator('#set-transcode').boundingBox())?.y ?? 9999, { timeout: 3000 })
      .toBeLessThan(620)

    // 搜不到时给出空态
    await page.getByTestId('settings-search').fill('不存在的设置')
    await expect(page.getByTestId('settings-search-empty')).toBeVisible()
  })

  test('改动后出现保存条,保存后消失且提交了改动', async ({ page }) => {
    const { patches } = await mockSettingsAgain(page)
    await page.goto('/#/settings')
    await expect(page.getByTestId('settings-savebar')).toHaveCount(0)

    await page.getByPlaceholder('例如:林知雨的NAS').fill('测试NAS-改')
    await expect(page.getByTestId('settings-savebar')).toBeVisible()
    await page.getByTestId('settings-save').click()

    await expect.poll(() => patches.length).toBeGreaterThan(0)
    expect(patches[0].serverName).toBe('测试NAS-改')
    await expect(page.getByTestId('settings-savebar')).toHaveCount(0)
  })
})

test.describe('系统设置(方案 A 第二、三步:分节卡片 / 危险卡 / 移动端)', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await mockSettings(page)
    await login(page)
  })

  test('分节卡片可折叠,危险分组单独描边', async ({ page }) => {
    await page.goto('/#/settings')
    const sec = page.getByTestId('sec-set-general')
    await expect(sec).toBeVisible()
    // 桌面默认展开:里面的服务器名称可见
    await expect(page.getByPlaceholder('例如:林知雨的NAS')).toBeVisible()
    // 点标题折叠
    await sec.getByRole('button', { name: /服务器名称/ }).click()
    await expect(sec.getByRole('button', { name: /服务器名称/ })).toHaveAttribute('aria-expanded', 'false')
    await expect(page.getByPlaceholder('例如:林知雨的NAS')).toBeHidden()
    await sec.getByRole('button', { name: /服务器名称/ }).click()
    await expect(page.getByPlaceholder('例如:林知雨的NAS')).toBeVisible()

    // 对话空间:危险卡存在且描边是危险色
    await page.getByTestId('settings-nav-space').click()
    const danger = page.getByTestId('sec-set-space-danger')
    await expect(danger).toBeVisible()
    const border = await danger.evaluate((el) => getComputedStyle(el).borderTopColor)
    const tokens = await page.evaluate(() => {
      const v = (name: string) => getComputedStyle(document.documentElement).getPropertyValue(name).trim()
      return { danger: v('--l-danger') }
    })
    expect(tokens.danger).not.toBe('')
    expect(border).not.toBe('rgb(226, 232, 240)')
    await expect(page.getByTestId('space-cleanup')).toBeVisible()
  })

  test('对话空间设置与对话空间页对齐：落盘目录、在线设备、本机偏好', async ({ page }) => {
    let savedDir = ''
    await page.route('**/api/space/drop-dir', (route) => {
      if (route.request().method() === 'POST') {
        const body = route.request().postDataJSON() as { dir: string }
        savedDir = body.dir
        return route.fulfill({ json: { ok: true, dir: body.dir } })
      }
      return route.fulfill({ json: { dir: 'Chat/my_device', default: 'Chat/my_device' } })
    })
    await page.route('**/api/space/drop-dir/list*', (route) =>
      route.fulfill({
        json: {
          path: '',
          parent: '',
          root: true,
          base: 'space/drop/id_e2e',
          dirs: [{ name: 'Chat', path: 'Chat' }, { name: 'Photos', path: 'Photos' }],
          current: 'Chat/my_device',
        },
      }),
    )
    await page.route('**/api/space/peers', (route) =>
      route.fulfill({
        json: {
          accounts: [{
            key: 'id:u1',
            name: 'linlin',
            self: true,
            devices: [
              { id: 'd1', name: 'Web 端 Chrome', platform: 'PC', lastSeen: 1, online: true },
              { id: 'd2', name: '真我 GT7 Pro', platform: 'Android', lastSeen: 1, online: false },
            ],
          }],
        },
      }),
    )
    await page.goto('/#/settings')
    await page.getByTestId('settings-nav-space').click()
    await expect(page.getByTestId('space-drop-dir-row')).toContainText('Chat/my_device')
    await expect(page.getByTestId('space-device-row')).toHaveCount(2)
    await expect(page.getByTestId('space-device-row').first()).toContainText('在线')
    // 本机偏好即时保存，不走底部 dirty 保存条
    await page.getByTestId('space-system-toggle').click()
    await expect(page.getByTestId('space-system-toggle')).toContainText('折叠')
    await expect(page.getByTestId('settings-savebar')).toHaveCount(0)
    // 目录选择器与对话空间页共用同一套接口
    await page.getByTestId('space-drop-dir-pick').click()
    await expect(page.locator('.set-space-pick__row')).toHaveCount(2)
    await page.locator('.set-space-pick__row').first().click()
    await page.getByTestId('space-drop-dir-save').click()
    await expect(page.getByTestId('space-drop-dir-row')).toContainText('Chat')
    expect(savedDir).toBe('Chat')
  })

  test('窄屏为手风琴:首张展开、备份开关是 switch 语义', async ({ page }) => {
    await page.setViewportSize({ width: 430, height: 860 })
    await page.goto('/#/settings')
    const sec = page.getByTestId('sec-set-general')
    await expect(sec).toBeVisible()
    // 首张分节默认展开(2026-12-04 修复:之前 ≤900 全部收起,页面等于空白)
    await expect(page.getByPlaceholder('例如:林知雨的NAS')).toBeVisible()
    // 点标题可收起,再点展开
    await sec.getByRole('button', { name: /服务器名称/ }).click()
    await expect(page.getByPlaceholder('例如:林知雨的NAS')).toBeHidden()
    await sec.getByRole('button', { name: /服务器名称/ }).click()
    await expect(page.getByPlaceholder('例如:林知雨的NAS')).toBeVisible()

    await page.getByTestId('settings-nav-toggle').click()
    await page.getByTestId('settings-nav-backup').click()
    // 该页首张分节默认展开,其余收起:按 aria-expanded 判断,只有收起时才点开
    const backupSec = page.getByTestId('sec-set-backup')
    const backupHead = backupSec.getByRole('button', { name: /定时备份/ })
    if ((await backupHead.getAttribute('aria-expanded')) !== 'true') await backupHead.click()
    const sw = page.getByTestId('backup-enabled')
    await expect(sw).toHaveAttribute('role', 'switch')
    await expect(sw).toHaveAttribute('aria-checked', 'false')
    await sw.click()
    await expect(sw).toHaveAttribute('aria-checked', 'true')
    await expect(page.getByTestId('settings-savebar')).toBeVisible()
  })

  test('检查更新：GitHub 回退展示日志，下载后 SHA-256 校验通过并保存', async ({ page }) => {
    // 走 Blob 回退路径验证浏览器下载；流式落盘由 system.update.test.ts 覆盖。
    await page.addInitScript(() => {
      Object.defineProperty(window, 'showSaveFilePicker', { value: undefined, configurable: true })
    })
    const bytes = Buffer.from('MZ-fake-update-payload-073')
    const sha = createHash('sha256').update(bytes).digest('hex')
    const fileName = 'linNasPro-server-2.0.73-windows-amd64.exe'
    await page.route('**/api/app/server-version*', (route) =>
      route.fulfill({
        json: {
          currentVersion: '2.0.72',
          latestVersion: '2.0.73',
          hasUpdate: true,
          source: 'github',
          fileName,
          size: bytes.length,
          sha256: sha,
          notes: '- 新增检查更新\n- 修复更新包下载',
          downloadUrl: `/api/app/server?source=github&name=${fileName}`,
          repo: 'LinTianzun/LinNasPro',
          checkedAt: 1766563200,
        },
      }),
    )
    await page.route('**/api/app/server?*', (route) =>
      route.fulfill({
        status: 200,
        headers: {
          'Content-Type': 'application/vnd.microsoft.portable-executable',
          'Content-Length': String(bytes.length),
          'Content-Disposition': `attachment; filename*=UTF-8''${fileName}`,
        },
        body: bytes,
      }),
    )
    await page.goto('/#/settings?section=system')
    const panel = page.getByTestId('update-panel')
    await expect(panel).toBeVisible()
    await expect(panel.locator('.upd__state-tx b')).toContainText('发现新版本 v2.0.73')
    await expect(panel.locator('.upd__badge')).toContainText('GitHub Release')
    await expect(panel.getByText('新增检查更新')).toBeVisible()
    await expect(panel.getByText(/替换旧 exe 并重启/)).toBeVisible()

    const dlPromise = page.waitForEvent('download')
    await page.getByTestId('update-download').click()
    const dl = await dlPromise
    expect(dl.suggestedFilename()).toBe(fileName)
    await expect(page.getByTestId('update-notice')).toContainText('SHA-256 校验通过')
    await expect(page.getByTestId('update-history')).toContainText('下载更新包')
  })

  test('检查更新：下载内容与清单 SHA-256 不符时拒绝保存并提示', async ({ page }) => {
    await page.addInitScript(() => {
      Object.defineProperty(window, 'showSaveFilePicker', { value: undefined, configurable: true })
    })
    const bytes = Buffer.from('MZ-tampered')
    const fileName = 'linNasPro-server-2.0.73-windows-amd64.exe'
    let downloadEvents = 0
    page.on('download', () => downloadEvents++)
    await page.route('**/api/app/server-version*', (route) =>
      route.fulfill({
        json: {
          currentVersion: '2.0.72',
          latestVersion: '2.0.73',
          hasUpdate: true,
          source: 'local',
          fileName,
          size: bytes.length,
          sha256: '0'.repeat(64),
          downloadUrl: `/api/app/server?file=${fileName}`,
          checkedAt: 1766563200,
        },
      }),
    )
    await page.route('**/api/app/server?*', (route) =>
      route.fulfill({
        status: 200,
        headers: {
          'Content-Type': 'application/vnd.microsoft.portable-executable',
          'Content-Length': String(bytes.length),
          'Content-Disposition': `attachment; filename*=UTF-8''${fileName}`,
        },
        body: bytes,
      }),
    )
    await page.goto('/#/settings?section=system')
    const panel = page.getByTestId('update-panel')
    await expect(panel.locator('.upd__state-tx b')).toContainText('发现新版本 v2.0.73')
    await page.getByTestId('update-download').click()
    await expect(page.locator('.upd__msg--err')).toContainText('SHA-256 校验失败')
    await expect(page.getByTestId('update-history')).toContainText('SHA-256 校验失败')
    expect(downloadEvents).toBe(0)
  })

  test('检查更新：下载中可暂停并继续，完成后自动保存', async ({ page }) => {
    await page.addInitScript(() => {
      Object.defineProperty(window, 'showSaveFilePicker', { value: undefined, configurable: true })
    })
    const bytes = Buffer.from('MZ-pause-resume-payload-074')
    const sha = createHash('sha256').update(bytes).digest('hex')
    const fileName = 'linNasPro-server-2.0.74-windows-amd64.exe'
    await page.route('**/api/app/server-version*', (route) =>
      route.fulfill({
        json: {
          currentVersion: '2.0.73',
          latestVersion: '2.0.74',
          hasUpdate: true,
          source: 'local',
          fileName,
          size: bytes.length,
          sha256: sha,
          downloadUrl: `/api/app/server?file=${fileName}`,
          checkedAt: 1766563200,
        },
      }),
    )
    let calls = 0
    await page.route('**/api/app/server?*', async (route) => {
      calls++
      if (calls === 1) await new Promise((r) => setTimeout(r, 450))
      try {
        await route.fulfill({
          status: 200,
          headers: {
            'Content-Type': 'application/vnd.microsoft.portable-executable',
            'Content-Length': String(bytes.length),
            'Content-Disposition': `attachment; filename*=UTF-8''${fileName}`,
          },
          body: bytes,
        })
      } catch {
        /* 暂停时请求已被浏览器中断 */
      }
    })
    await page.goto('/#/settings?section=system')
    const panel = page.getByTestId('update-panel')
    await expect(panel.locator('.upd__state-tx b')).toContainText('发现新版本 v2.0.74')
    await page.getByTestId('update-download').click()
    await expect(page.getByTestId('update-pause')).toBeVisible()
    await page.getByTestId('update-pause').click()
    await expect(page.getByTestId('update-resume')).toBeVisible()
    const dlPromise = page.waitForEvent('download')
    await page.getByTestId('update-resume').click()
    const dl = await dlPromise
    expect(dl.suggestedFilename()).toBe(fileName)
    await expect(page.getByTestId('update-notice')).toContainText('SHA-256 校验通过')
  })

  test('检查更新：权限引导、应用到服务端并重启、回滚与清理旧包', async ({ page }) => {
    const fileName = 'linNasPro-server-2.0.74-windows-amd64.exe'
    await page.route('**/api/app/server-version*', (route) =>
      route.fulfill({
        json: {
          currentVersion: '2.0.73',
          latestVersion: '2.0.74',
          hasUpdate: true,
          source: 'github',
          fileName,
          sha256: 'a'.repeat(64),
          size: 1024,
          notes: '- 新增自更新',
          downloadUrl: `/api/app/server?source=github&name=${fileName}`,
          repo: 'LinTianzun/LinNasPro',
          channel: 'stable',
          signatureState: 'unsigned',
          applySupported: true,
          canRollback: true,
          rollbackVersion: '2.0.72',
          message: 'GitHub 403 Forbidden: 令牌缺少 Contents: Read 权限',
          checkedAt: 1766563200,
        },
      }),
    )
    const posts: string[] = []
    await page.route('**/api/app/server/**', async (route) => {
      const url = route.request().url()
      posts.push(url)
      if (url.includes('/apply') || url.includes('/rollback')) {
        await route.fulfill({ json: { ok: true, message: url.includes('/apply') ? '更新助手已启动' : '回滚助手已启动' } })
        return
      }
      await route.fulfill({ json: { ok: true, removed: ['old.exe'], kept: [], freed: 10, message: '已清理 1 个旧版本' } })
    })
    await page.goto('/#/settings?section=system')
    const panel = page.getByTestId('update-panel')
    await expect(page.getByTestId('update-permission-guide')).toBeVisible()
    await expect(page.getByTestId('update-permission-guide').getByText('Contents: Read')).toBeVisible()
    await expect(page.getByTestId('update-signature')).toContainText('未配置发布公钥')
    await expect(page.getByTestId('update-apply')).toBeVisible()
    await expect(page.getByTestId('update-rollback')).toContainText('回滚到 v2.0.72')

    await page.getByTestId('update-cleanup').click()
    await page.getByTestId('confirm-ok').click()
    await expect(page.getByTestId('update-notice')).toContainText('已清理 1 个旧版本')

    await page.getByTestId('update-apply').click()
    await page.getByTestId('confirm-ok').click()
    await expect(page.getByTestId('update-notice')).toContainText('更新助手已启动')
    expect(posts.some((u) => u.includes('/api/app/server/cleanup'))).toBe(true)
    expect(posts.some((u) => u.includes('/api/app/server/apply'))).toBe(true)
  })

  test('顶栏更新徽标：后台检查发现新版本后出现，点击跳到检查更新', async ({ page }) => {
    await page.route('**/api/app/server-version*', (route) =>
      route.fulfill({
        json: {
          currentVersion: '2.0.73',
          latestVersion: '2.0.80',
          hasUpdate: true,
          source: 'local',
          fileName: 'linNasPro-server-2.0.80-windows-amd64.exe',
          downloadUrl: '/api/app/server?file=x.exe',
          applySupported: true,
          checkedAt: 1766563200,
        },
      }),
    )
    await page.goto('/#/browse')
    const badge = page.getByTestId('topbar-update')
    await expect(badge).toBeVisible({ timeout: 12_000 })
    await expect(badge).toHaveAttribute('title', /v2\.0\.80/)
    await badge.click()
    await expect(page).toHaveURL(/settings/)
    await expect(page).toHaveURL(/section=system/)
  })
})

/** 单独再注册一次,拿到本次测试的 patches 数组(路由后注册覆盖先注册)。 */
async function mockSettingsAgain(page: Page) {
  return mockSettings(page)
}

// 存储库「排除 / 媒体隐藏」可视化编辑(设置 → 存储库与索引 → 存储库与隐藏规则)
interface MockLib {
  id: string
  name: string
  path: string
  enabled: boolean
  readOnly?: boolean
  exclude?: string[]
  mediaHide?: string[]
}

async function mockLibRules(page: Page): Promise<{ updates: Record<string, unknown>[] }> {
  const libs: MockLib[] = [
    {
      id: 'lib1',
      name: '主存储库',
      path: 'D:\\NAS',
      enabled: true,
      readOnly: true,
      exclude: ['U盘备份'],
      mediaHide: ['照片/私密'],
    },
    { id: 'lib2', name: '备份存储库', path: 'E:\\NAS-Backup', enabled: false, readOnly: false, exclude: [], mediaHide: [] },
  ]
  const updates: Record<string, unknown>[] = []
  await page.route('**/api/libs', async (route) => {
    if (route.request().method() === 'GET') {
      await route.fulfill({ json: libs })
      return
    }
    await route.fulfill({ json: { ok: true } })
  })
  await page.route('**/api/libs/update', async (route) => {
    const body = route.request().postDataJSON() as MockLib & { id?: string }
    updates.push(body as Record<string, unknown>)
    const i = libs.findIndex((l) => l.id === (body as { id?: string }).id)
    if (i >= 0) libs[i] = { ...libs[i], ...body, id: libs[i].id }
    await route.fulfill({ json: libs[i] ?? body })
  })
  return { updates }
}

test.describe('系统设置(存储库与隐藏规则)', () => {
  test.beforeEach(async ({ page, setupMock }) => {
    await setupMock(page, { scenario: 'normal-user' })
    await mockSettings(page)
    await login(page)
    await page.goto('/#/settings')
    await page.getByTestId('settings-nav-index').click()
  })

  test('每个存储库一张卡,已有规则以标签展示', async ({ page }) => {
    const { updates } = await mockLibRules(page)
    await page.reload()
    await page.getByTestId('settings-nav-index').click()

    await expect(page.getByTestId('lib-rules')).toBeVisible()
    const card = page.getByTestId('librule-lib1')
    await expect(card).toContainText('主存储库')
    await expect(card).toContainText('D:\\NAS')
    await expect(card).toContainText('只读')
    await expect(page.getByTestId('librule-exclude-chip-0')).toContainText('U盘备份')
    await expect(page.getByTestId('librule-media-chip-0')).toContainText('照片/私密')

    // 第二个库没有任何规则 → 两组都显示空态文案
    const card2 = page.getByTestId('librule-lib2')
    await expect(card2).toContainText('还没有排除规则')
    await expect(card2).toContainText('没有媒体隐藏规则')
    expect(updates).toHaveLength(0)
  })

  test('添加与删除规则,保存时整体回传且不丢只读标记', async ({ page }) => {
    const { updates } = await mockLibRules(page)
    await page.reload()
    await page.getByTestId('settings-nav-index').click()
    const card = page.getByTestId('librule-lib1')

    // 添加一条完全隐藏规则
    await page.getByTestId('librule-exclude-input-lib1').locator('input').fill('临时/下载')
    await page.getByTestId('librule-exclude-add-lib1').click()
    await expect(page.getByTestId('librule-exclude-chip-1')).toContainText('临时/下载')
    await expect(page.getByTestId('librule-dirty-lib1')).toBeVisible()

    // 删掉原有的媒体隐藏规则
    await page.getByTestId('librule-media-del-0').click()
    await expect(page.getByTestId('librule-media-chip-0')).toHaveCount(0)

    await page.getByTestId('librule-save-lib1').click()
    await expect.poll(() => updates.length).toBe(1)
    const body = updates[0] as { id: string; exclude: string[]; mediaHide: string[]; readOnly: boolean; enabled: boolean }
    expect(body.id).toBe('lib1')
    expect(body.exclude).toEqual(['U盘备份', '临时/下载'])
    expect(body.mediaHide).toEqual([])
    // 只读标记必须原样带回,否则服务端会把它重置成可写
    expect(body.readOnly).toBe(true)
    await expect(page.getByTestId('librule-dirty-lib1')).toHaveCount(0)
  })

  test('非法路径给出提示且不会加入列表', async ({ page }) => {
    await mockLibRules(page)
    await page.reload()
    await page.getByTestId('settings-nav-index').click()

    await page.getByTestId('librule-exclude-input-lib1').locator('input').fill('D:\\绝对路径')
    await page.getByTestId('librule-exclude-add-lib1').click()
    await expect(page.getByTestId('librule-exclude-err-lib1')).toContainText('盘符')
    await expect(page.getByTestId('librule-exclude-chip-1')).toHaveCount(0)

    // 重复添加已有规则也会被拦下
    await page.getByTestId('librule-exclude-input-lib1').locator('input').fill('U盘备份')
    await page.getByTestId('librule-exclude-add-lib1').click()
    await expect(page.getByTestId('librule-exclude-err-lib1')).toContainText('排除列表')
  })
})
