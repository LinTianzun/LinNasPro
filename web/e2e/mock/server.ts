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

export type Scenario = 'fresh-install' | 'normal-user' | 'expired-session' | 'login-fail'

/** 统一任务中心里的一条任务(与 server/tasks.go 的 Task JSON 对齐)。 */
export interface MockTask {
  id: string
  kind: 'upload' | 'download' | 'photo_backup'
  state: 'pending' | 'running' | 'paused' | 'done' | 'failed' | 'canceled'
  title: string
  totalBytes: number
  doneBytes: number
  /** 服务端平滑速度(字节/秒);任务中心据此显示「速度 · 剩余时间」 */
  speedBps?: number
  error?: string
  origin?: string
  deviceId?: string
  meta?: Record<string, unknown>
  createdAt: number
  updatedAt: number
}

/** 有状态的任务登记表(每个 setupMock 一个),供上传 / 下载 / 备份三条链路共享。 */
export interface MockTaskRegistry {
  tasks: MockTask[]
  add(t: Partial<MockTask> & { kind: MockTask['kind']; title: string }): MockTask
  find(id: string): MockTask | undefined
}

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

/** 注册一个需要读 URL / 方法的路由(任务中心 ?id= 与 SSE 用)。 */
async function mockRaw(
  page: Page,
  path: string,
  handler: (url: URL, method: string, postBody?: Record<string, unknown>) => {
    status: number
    body?: unknown
    raw?: { contentType: string; body: string; headers?: Record<string, string> }
  },
) {
  await page.route(`**${path}`, async (route) => {
    const url = route.request().url()
    if (!isBackendApi(url)) {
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
    const res = handler(new URL(url), route.request().method(), postBody)
    if (res.raw) {
      await route.fulfill({
        status: res.status,
        contentType: res.raw.contentType,
        headers: res.raw.headers,
        body: res.raw.body,
      })
      return
    }
    await route.fulfill({ status: res.status, contentType: 'application/json', body: JSON.stringify(res.body ?? null) })
  })
}

/** 最近一次 setupMock 建立的任务登记表(测试里用来预置 / 断言任务)。 */
export let taskRegistry: MockTaskRegistry | null = null

export async function setupMock(page: Page, opts: MockOpts = {}): Promise<void> {
  const scenario = opts.scenario ?? 'fresh-install'

  // 有状态任务登记表:三条链路(上传 / 下载 / 备份)与任务中心 REST 共享同一份数据,
  // 这样 e2e 能真正验证「任务出现在中心」「暂停 / 移除生效」。
  const now = () => Math.floor(Date.now() / 1000)
  let seq = 0
  let latestUploadTask = ''
  const tasks: MockTask[] = []
  const registry: MockTaskRegistry = {
    tasks,
    add(t) {
      const task: MockTask = {
        id: t.id ?? `tk${++seq}`,
        kind: t.kind,
        state: t.state ?? 'running',
        title: t.title,
        totalBytes: t.totalBytes ?? 0,
        doneBytes: t.doneBytes ?? 0,
        speedBps: t.speedBps,
        error: t.error,
        origin: t.origin ?? 'web',
        deviceId: t.deviceId,
        meta: t.meta,
        createdAt: t.createdAt ?? now(),
        updatedAt: now(),
      }
      const i = tasks.findIndex((x) => x.id === task.id)
      if (i >= 0) tasks[i] = task
      else tasks.push(task)
      return task
    },
    find(id) {
      return tasks.find((x) => x.id === id)
    },
  }
  taskRegistry = registry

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
  // 用与真实服务端一致的版本号,避免登录页脚显示旧版 mock 值(曾把真实版本 1.19.0 误判成"硬编码")。
  await mock(page, '/api/health', () => ({ status: 200, body: { name: 'LinNasPro 测试机', version: '1.19.0' } }))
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
        { name: '2024年春节.mp4', size: 1_258_291_200, isDir: false, vpath: '/lib1/2024年春节.mp4', modTime: 1735689600 },
        { name: '家庭照片', size: 0, isDir: true, vpath: '/lib1/家庭照片', modTime: 1735689600 },
        { name: '个人文档.txt', size: 2048, isDir: false, vpath: '/lib1/个人文档.txt', modTime: 1735689600 },
      ],
      total: 3,
    },
  }))

  // 浏览页真正用的是 /api/ls?vpath=xxx(不是 /api/files)
  await mock(page, '/api/ls*', () => ({
    status: 200,
    body: {
      entries: [
        { name: '2024年春节.mp4', size: 1_258_291_200, isDir: false, vpath: '/lib1/2024年春节.mp4', modTime: 1735689600 },
        { name: '家庭照片', size: 0, isDir: true, vpath: '/lib1/家庭照片', modTime: 1735689600 },
        { name: '个人文档.txt', size: 2048, isDir: false, vpath: '/lib1/个人文档.txt', modTime: 1735689600 },
      ],
      total: 3,
    },
  }))

  // 登录后概览页/首页需要的补充端点
  await mock(page, '/api/space/status', () => ({
    status: 200, body: { enabled: true, sessions: 2, totalMessages: 156 },
  }))
  // 对话空间:默认无会话无消息(空间页显示「还没有会话」引导态,而非报错/转圈)。
  await mock(page, '/api/space/conversations*', () => ({
    status: 200, body: { items: [], total: 0 },
  }))
  await mock(page, '/api/space/messages*', () => ({
    status: 200, body: { messages: [], latest: 0, serverTime: Math.floor(Date.now() / 1000) },
  }))
  await mockRaw(page, '/api/space/events*', () => ({
    status: 200, raw: { contentType: 'text/event-stream', body: '' },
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

  // ---- 统一任务中心 REST ----
  // 一个 handler 按 pathname 分派(pause/resume/cancel/remove/get/stream/列表)。
  // 注意:SSE 返回空事件流(连接立即结束),store 会 3s 后重连——不影响断言。
  // 用 `**` 收尾:`*` 不匹配 `/`,否则 /api/tasks/pause 之类会漏到 catch-all。
  await mockRaw(page, '/api/tasks**', (url, method) => {
    const p = url.pathname
    const id = url.searchParams.get('id') ?? ''
    if (p === '/api/tasks/stream') {
      return { status: 200, raw: { contentType: 'text/event-stream', body: 'retry: 3000\n\n' } }
    }
    if (p === '/api/tasks/get') {
      const t = registry.find(id)
      return t ? { status: 200, body: t } : { status: 404, body: { error: '任务不存在' } }
    }
    if (p === '/api/tasks/pause' || p === '/api/tasks/resume' || p === '/api/tasks/cancel') {
      const t = registry.find(id)
      if (!t) return { status: 404, body: { error: '任务不存在' } }
      t.state = p.endsWith('/pause') ? 'paused' : p.endsWith('/resume') ? 'pending' : 'canceled'
      t.updatedAt = now()
      return { status: 200, body: { ok: true } }
    }
    if (p === '/api/tasks/remove') {
      const i = tasks.findIndex((x) => x.id === id)
      if (i < 0) return { status: 404, body: { error: '任务不存在' } }
      tasks.splice(i, 1)
      return { status: 200, body: { ok: true } }
    }
    // 列表:支持 ?kind= 过滤
    const kind = url.searchParams.get('kind')
    const list = kind ? tasks.filter((t) => t.kind === kind) : tasks
    return { status: 200, body: { tasks: list } }
  })

  // ---- 下载任务 ----
  await mockRaw(page, '/api/downloads/zip', (_url, _m, body) => {
    const name = String((body as any)?.name ?? '下载')
    const t = registry.add({ kind: 'download', state: 'done', title: name, totalBytes: 1024, doneBytes: 1024, meta: { name, kind: 'zip', url: '/api/downloads/file?id=pending' } })
    // 回填带真实任务 ID 的 url
    ;(t.meta as any).url = `/api/downloads/file?id=${t.id}`
    return { status: 200, body: { taskId: t.id } }
  })
  await mockRaw(page, '/api/downloads/raw', (_url, _m, body) => {
    const name = String((body as any)?.name ?? '文件')
    const t = registry.add({ kind: 'download', state: 'done', title: name, totalBytes: 5, doneBytes: 5, meta: { name, kind: 'raw' } })
    return { status: 200, body: { taskId: t.id } }
  })
  await mockRaw(page, '/api/downloads/file*', () => ({
    status: 200,
    raw: {
      contentType: 'application/zip',
      headers: { 'Content-Disposition': "attachment; filename*=UTF-8''e2e-download.zip" },
      body: 'PK\u0005\u0006' + '\u0000'.repeat(18),
    },
  }))

  // ---- 分块上传五段协议 ----
  // 技巧:init 返回 received=size 让 UploadEngine 的 while(received < size) 直接跳过 chunk,
  // 走 uploadComplete → done。这样 chunk mock 不需要正确计算 received。
  // 真实场景续传时 init 确实会返回服务端已有的字节数(>0)。
  await mock(page, '/api/upload/init', (body) => {
    const size = (body as any)?.size ?? 0
    const n = (body as any)?.name ?? 'upload.bin'
    // 登记到任务中心:上传成功后任务要能在中心看到(合并 UploadPanel 后唯一的展示位置)。
    const t = registry.add({
      kind: 'upload',
      state: 'running',
      title: n,
      totalBytes: size,
      doneBytes: size,
      meta: { name: n },
    })
    latestUploadTask = t.id
    return {
      status: 200,
      body: { uploadId: `up-${Date.now()}`, received: size, chunkSize: 5 << 20, taskId: t.id },
    }
  })
  await mock(page, '/api/upload/chunk*', () => ({
    status: 200, body: { received: 0 }, // init 已经让 UploadEngine 跳过 chunk 了,这里不会被调用
  }))
  await mock(page, '/api/upload/status*', () => ({
    status: 200, body: { received: 0, size: 0, chunkSize: 5 << 20, done: false },
  }))
  await mock(page, '/api/upload/complete', () => {
    const t = registry.find(latestUploadTask)
    if (t) {
      t.state = 'done'
      t.updatedAt = now()
    }
    return { status: 200, body: { vpath: '/lib1/e2e-upload.txt', name: 'e2e-upload.txt' } }
  })
  await mock(page, '/api/upload/abort', () => {
    const t = registry.find(latestUploadTask)
    if (t) {
      t.state = 'canceled'
      t.updatedAt = now()
    }
    return { status: 200, body: { ok: true } }
  })

  // ---- 保险箱核心端点 ----
  await mock(page, '/api/vault/status', () => ({
    status: 200, body: { exists: true, unlocked: false },
  }))
  await mock(page, '/api/vault/setup', () => ({ status: 200, body: { ok: true } }))
  await mock(page, '/api/vault/unlock', () => ({
    // 服务端返回 unix 秒(不是毫秒),倒计时/过期判断都按这个口径
    status: 200, body: { token: 'vt-e2e-fixture-token', expires: Math.floor(Date.now() / 1000) + 3600 },
  }))
  await mock(page, '/api/vault/migrate', () => ({
    status: 200, body: { confirm: false, files: 0, bytes: 0, plaintext: 0, legacyContainers: 0 },
  }))
  await mock(page, '/api/vault/lock', () => ({ status: 200, body: { ok: true } }))
  // 默认不提供多根总览(空数组):老 spec 保持「根层直接列文件」的既有行为;
  // 需要覆盖总览的 spec 用 extraRoutes 覆盖这个端点。
  await mock(page, '/api/vault/roots*', () => ({ status: 200, body: { roots: [] } }))
  await mock(page, '/api/vault/ls*', () => ({
    status: 200, body: [
      { name: '加密文档.txt', path: '加密文档.txt', size: 4096, modTime: 1735689600, isDir: false },
    ],
  }))
  // 默认保险箱是「空库」:前端拿到 counts=0 会回落到 ls 递归,
  // 这样既覆盖真实服务端新接口,又不破坏各 spec 自己 mock 的 ls 目录树。
  await mockRaw(page, '/api/vault/flat*', (url) => ({
    status: 200,
    body: {
      items: [],
      total: 0,
      offset: Number(url.searchParams.get('offset') ?? 0) || 0,
      limit: Number(url.searchParams.get('limit') ?? 0) || 0,
      counts: { dirs: 0, files: 0, bytes: 0, kinds: {} },
    },
  }))
  await mock(page, '/api/vault/upload*', () => ({
    status: 200, body: { name: 'encrypted.bin', path: 'encrypted.bin', size: 1024 },
  }))
  await mock(page, '/api/vault/delete*', () => ({ status: 200, body: { ok: true } }))
  // 移动 / 复制:真实 dest 可能是跨库根(`lib:<库ID>`)或 `lib:<库ID>/子目录`,原样接受并回报成功。
  for (const ep of ['/api/vault/move*', '/api/vault/copy*']) {
    await mockRaw(page, ep, (_url, _method, post) => ({
      status: 200,
      body: { ok: true, count: 1, errors: [], dest: (post?.dest as string) ?? '' },
    }))
  }

  // 3. 最后:用户自定义额外路由(可以覆盖一切)
  for (const hook of opts.extraRoutes ?? []) await hook(page)
}
