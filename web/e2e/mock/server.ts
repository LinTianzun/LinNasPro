// Mock 基础设施:统一拦截 /api/*,返回可预测 fixture JSON。
//
// ⚠️ Playwright 的 route 匹配是 **last registered wins** 语义!
// 所以 catch-all 必须最先注册,具体 handler 后注册才能覆盖它。
//
// 另一个坑:Playwright pattern `**/api/**` 会误匹配 Vite dev server 的
// `/src/api/client.ts`(模块源文件路径里碰巧有 `/api/` 段),导致 SPA 白屏。
// 所以所有 handler 里都先判断 URL.pathname 是否真的以 `/api/` 开头,
// 不是就 continue() 放行。

import { type Page } from '@playwright/test'

const ADMIN_TOKEN = 'fixtok-admin-e2e'

type Scenario = 'fresh-install' | 'normal-user' | 'expired-session' | 'login-fail'

interface MockOpts {
  scenario?: Scenario
  extraRoutes?: Array<(page: Page) => Promise<void>>
}

/** 判断是不是真正的后端 /api/* 请求(排除 Vite /src/api/* 源文件加载) */
function isBackendApi(url: string): boolean {
  try {
    const u = new URL(url)
    return u.pathname.startsWith('/api/') || u.pathname === '/api'
  } catch {
    return false
  }
}

/**
 * 注册一个 mock handler。
 * pattern 用 `**` 开头覆盖完整 URL(scheme+host+path)。
 */
async function mock(page: Page, path: string, handler: (postBody?: Record<string, unknown>) => { status: number; body: unknown }) {
  const pattern = `**${path}`
  await page.route(pattern, async (route) => {
    if (!isBackendApi(route.request().url())) {
      await route.continue()
      return
    }
    let postBody: Record<string, unknown> | undefined
    if (route.request().method() === 'POST' || route.request().method() === 'PUT') {
      try {
        postBody = JSON.parse((await route.request().postData()) ?? '{}')
      } catch {
        postBody = {}
      }
    }
    const { status, body } = handler(postBody)
    await route.fulfill({
      status,
      contentType: 'application/json',
      body: JSON.stringify(body),
    })
  })
}

export async function setupMock(page: Page, opts: MockOpts = {}): Promise<void> {
  const scenario = opts.scenario ?? 'fresh-install'

  // 1. 最先注册 catch-all(last registered wins):只处理真正的后端 API,其他放行
  await page.route('**/api/**', async (route) => {
    if (!isBackendApi(route.request().url())) {
      await route.continue()
      return
    }
    // eslint-disable-next-line no-console
    console.warn(`[mock] 未拦截的 API:${route.request().method()} ${route.request().url()}`)
    await route.fulfill({
      status: 500,
      contentType: 'application/json',
      body: JSON.stringify({ error: `未 mock 的端点:${route.request().method()} ${route.request().url()}` }),
    })
  })

  // 2. 然后注册具体 handler(后注册 → 覆盖 catch-all)
  await mock(page, '/api/health', () => ({ status: 200, body: { name: 'LinNasPro 测试机', version: '1.15.7' } }))
  await mock(page, '/api/auth/status', () => ({ status: 200, body: { multiUser: true, idleLockMinutes: 10080 } }))
  await mock(page, '/api/auth/logout', () => ({ status: 200, body: { ok: true } }))
  await mock(page, '/api/setup/complete', () => ({ status: 200, body: { ok: true, status: { needsSetup: false } } }))

  await mock(page, '/api/setup/status', () => ({
    status: 200,
    body: { needsSetup: scenario === 'fresh-install', defaultAdmin: true, libs: 0, users: 2 },
  }))

  await mock(page, '/api/auth/login', (body) => {
    if (scenario === 'login-fail') return { status: 400, body: { error: '账号或密码不正确' } }
    const username = (body?.username as string) ?? 'admin'
    return { status: 200, body: { token: ADMIN_TOKEN, username, role: 'admin', mustChangePassword: false } }
  })

  await mock(page, '/api/auth/me', () => ({
    status: 200,
    body: { username: 'admin', role: 'admin', multiUser: true, idleLockMinutes: 10080, mustChangePassword: false },
  }))

  await mock(page, '/api/libs', () => ({
    status: 200,
    body: [
      { id: 'lib1', name: '家庭影音', path: 'D:\\Media\\Movies', enabled: true, media: true, music: false },
      { id: 'lib2', name: '照片归档', path: 'D:\\Media\\Photos', enabled: true, media: true, music: false },
      { id: 'lib3', name: '个人文档', path: 'D:\\Media\\Docs', enabled: true, media: false, music: false },
    ],
  }))

  await mock(page, '/api/overview', () => ({
    status: 200,
    body: { totalBytes: 1_073_741_824, usedBytes: 536_870_912, fileCount: 420, activeUsers: 2, todayBytes: 52_428_800 },
  }))

  await mock(page, '/api/notifications', () => ({ status: 200, body: { items: [], unread: 0 } }))

  await mock(page, '/api/files/**', () => ({
    status: 200,
    body: {
      entries: [
        { name: '2024年春节.mp4', size: 1_258_291_200, isDir: false, vpath: '/lib1/2024年春节.mp4', mtime: 1735689600 },
        { name: '家庭照片', size: 0, isDir: true, vpath: '/lib1/家庭照片', mtime: 1735689600 },
        { name: '个人文档.txt', size: 2048, isDir: false, vpath: '/lib1/个人文档.txt', mtime: 1735689600 },
      ],
      total: 3,
    },
  }))

  // 浏览页真正用的是 /api/ls?vpath=xxx(不是 /api/files)
  await mock(page, '/api/ls*', () => ({
    status: 200,
    body: {
      entries: [
        { name: '2024年春节.mp4', size: 1_258_291_200, isDir: false, vpath: '/lib1/2024年春节.mp4', mtime: 1735689600 },
        { name: '家庭照片', size: 0, isDir: true, vpath: '/lib1/家庭照片', mtime: 1735689600 },
        { name: '个人文档.txt', size: 2048, isDir: false, vpath: '/lib1/个人文档.txt', mtime: 1735689600 },
      ],
      total: 3,
    },
  }))

  // 登录后概览页/首页需要的补充端点
  await mock(page, '/api/space/status', () => ({
    status: 200, body: { enabled: true, sessions: 2, totalMessages: 156 },
  }))
  await mock(page, '/api/storage/trend*', () => ({
    status: 200, body: { days: [
      { day: '2024-01-01', bytes: 52428800 },
      { day: '2024-01-02', bytes: 45000000 },
      { day: '2024-01-03', bytes: 52428800 },
    ]},
  }))
  await mock(page, '/api/disks/health*', () => ({
    status: 200, body: { grade: 'ok', score: 92, items: [] },
  }))
  await mock(page, '/api/pair', () => ({
    status: 200, body: { enabled: true, code: 'E2E-TEST' },
  }))

  // ---- 分块上传五段协议 ----
  // 技巧:init 返回 received=size 让 UploadEngine 的 while(received < size) 直接跳过 chunk,
  // 走 uploadComplete → done。这样 chunk mock 不需要正确计算 received。
  // 真实场景续传时 init 确实会返回服务端已有的字节数(>0)。
  await mock(page, '/api/upload/init', (body) => {
    const size = (body as any)?.size ?? 0
    return {
      status: 200,
      body: { uploadId: `up-${Date.now()}`, received: size, chunkSize: 5 << 20 },
    }
  })
  await mock(page, '/api/upload/chunk*', () => ({
    status: 200, body: { received: 0 }, // init 已经让 UploadEngine 跳过 chunk 了,这里不会被调用
  }))
  await mock(page, '/api/upload/status*', () => ({
    status: 200, body: { received: 0, size: 0, chunkSize: 5 << 20, done: false },
  }))
  await mock(page, '/api/upload/complete', () => ({
    status: 200, body: { vpath: '/lib1/e2e-upload.txt', name: 'e2e-upload.txt' },
  }))
  await mock(page, '/api/upload/abort', () => ({ status: 200, body: { ok: true } }))

  // ---- 保险箱核心端点 ----
  await mock(page, '/api/vault/status', () => ({
    status: 200, body: { exists: true, unlocked: false },
  }))
  await mock(page, '/api/vault/setup', () => ({ status: 200, body: { ok: true } }))
  await mock(page, '/api/vault/unlock', () => ({
    status: 200, body: { token: 'vt-e2e-fixture-token', expires: Date.now() + 3600_000 },
  }))
  await mock(page, '/api/vault/lock', () => ({ status: 200, body: { ok: true } }))
  await mock(page, '/api/vault/ls*', () => ({
    status: 200, body: [
      { name: '加密文档.txt', path: '加密文档.txt', size: 4096, modTime: 1735689600, isDir: false },
    ],
  }))
  await mock(page, '/api/vault/upload*', () => ({
    status: 200, body: { name: 'encrypted.bin', path: 'encrypted.bin', size: 1024 },
  }))
  await mock(page, '/api/vault/delete*', () => ({ status: 200, body: { ok: true } }))

  // 3. 最后:用户自定义额外路由(可以覆盖一切)
  for (const hook of opts.extraRoutes ?? []) await hook(page)
}
