// 浏览 / 搜索 / 存储三条 E2E 需要的业务数据端点。
// 与 mock/server.ts 的分工：server.ts 管鉴权、任务、上传、保险箱；
// 这里补「概览 + 索引 + 搜索 + 存储分析」等页面数据。
// 用法（必须在 setupMock 之后调用，last registered wins）：
//   await setupMock(page, { scenario: 'normal-user' })
//   await setupDataMock(page)
import { type Page } from '@playwright/test'

const now = 1735689600

/** 存储库概览：与 web/src/api/modules/storage.ts 的 OverviewResp 对齐。 */
export const OVERVIEW = {
  libs: [
    {
      id: 'lib1',
      name: '家庭影音',
      path: 'D:\\Media\\Movies',
      enabled: true,
      media: true,
      music: false,
      readOnly: false,
      offline: false,
      totalMB: 1_048_576,
      freeMB: 524_288,
      files: 3,
      bytes: 566_231_040,
    },
    {
      id: 'lib2',
      name: '照片归档',
      path: 'D:\\Media\\Photos',
      enabled: true,
      media: true,
      music: false,
      readOnly: false,
      offline: true,
      totalMB: 524_288,
      freeMB: 262_144,
      files: 0,
      bytes: 0,
    },
  ],
  totals: { totalMB: 1_572_864, freeMB: 786_432, files: 3, bytes: 566_231_040, usedPct: 50 },
  kinds: { video: 1, image: 1, audio: 0, other: 1, dir: 1 },
  index: { fileCount: 3, lastScan: now, scanning: false },
  trash: { count: 2, bytes: 4096 },
  shares: { count: 1 },
  devices: { count: 1 },
  recent: [{ time: now, user: 'admin', action: '上传', target: '/lib1/2024年春节.mp4', status: 200 }],
  alerts: [],
  system: {
    uptimeSec: 3600,
    cpuPct: 12,
    memPct: 34,
    goroutine: 20,
    numCpu: 8,
    memAlloc: 41_943_040,
    memHeapSys: 117_440_512,
    memSys: 134_217_728,
    upBps: 1_310_720,
    downBps: 3_355_443,
    gc: 3,
    heapMB: 20,
    sysMB: 40,
    nextGC: 60,
    procCount: 1,
  },
}

/** 文件浏览：/api/ls 的三条固定条目（与 server.ts 保持一致，便于断言）。modTime 是 unix 秒（与 LsEntry 契约一致）。 */
export const LS_ENTRIES = [
  { name: '2024年春节.mp4', size: 1_258_291_200, isDir: false, vpath: '/lib1/2024年春节.mp4', modTime: now },
  { name: '家庭照片', size: 0, isDir: true, vpath: '/lib1/家庭照片', modTime: now },
  { name: '个人文档.txt', size: 2048, isDir: false, vpath: '/lib1/个人文档.txt', modTime: now },
]

/** 搜索命中：文件名搜索结果。 */
export const SEARCH_HITS = [
  { libId: 'lib1', path: '/lib1/2024年春节.mp4', name: '2024年春节.mp4', size: 1_258_291_200, modTime: now, kind: 'video' },
  { libId: 'lib1', path: '/lib1/个人文档.txt', name: '个人文档.txt', size: 2048, modTime: now, kind: 'other' },
]

/** 搜索命中：正文搜索结果。 */
export const CONTENT_HITS = {
  hits: [
    {
      libId: 'lib1',
      path: '/lib1/个人文档.txt',
      name: '个人文档.txt',
      size: 2048,
      modTime: now,
      snippets: [{ text: '这里是正文里命中的一行内容', line: 3 }],
    },
  ],
  total: 1,
  truncated: false,
}

async function mockJson(page: Page, path: string, body: unknown) {
  await page.route(`**${path}`, async (route) => {
    const url = route.request().url()
    try {
      if (!new URL(url).pathname.startsWith('/api/')) {
        await route.continue()
        return
      }
    } catch {
      await route.continue()
      return
    }
    await route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(body) })
  })
}

const FAVORITES = {
  items: [{ vpath: '/lib1/个人文档.txt', name: '个人文档.txt', isDir: false, addedAt: now }],
}

/** 聚合范围(收藏 / 合集 / 分享 / 回收站)夹具:字段与后端接口契约一致。 */
const COLLECTIONS = [
  {
    id: 'c1',
    name: '春节合集',
    createdAt: now,
    updatedAt: now,
    count: 2,
    entries: [
      { vpath: '/lib1/2024年春节.mp4', name: '2024年春节.mp4', isDir: false, addedAt: now },
      { vpath: '/lib1/家庭照片', name: '家庭照片', isDir: true, addedAt: now },
    ],
  },
]

const SHARES = [
  {
    id: 's1',
    name: '家庭照片分享',
    vpath: '/lib1/家庭照片',
    isDir: true,
    createdBy: 'admin',
    createdAt: now,
    expiresAt: 0,
    hasPassword: false,
    allowDownload: true,
    maxDownloads: 0,
    oneTime: false,
    disabled: false,
    downloads: 5,
    remaining: -1,
    visits: 3,
    lastVisitAt: now,
    lastVisitIp: '192.168.1.20',
    expired: false,
    url: '/s/abc123',
  },
]

const TRASH_ITEMS = [
  {
    id: 't1',
    name: '个人文档.txt',
    origPath: '/lib1/个人文档.txt',
    libId: 'lib1',
    size: 2048,
    modTime: now,
    isDir: false,
    trashedAt: now,
  },
]

/** 注册浏览 / 搜索 / 存储页面需要的数据端点。 */
export async function setupDataMock(page: Page): Promise<void> {
  await mockJson(page, '/api/overview', OVERVIEW)
  // /api/ls 的库信息必须跟着请求的 vpath 走:否则跨库跳转后 store.refresh 会用 lib1 的库名
  // 覆盖 store.libName(真实后端是按请求路径所在库返回的)。
  await page.route('**/api/ls*', async (route) => {
    const u = new URL(route.request().url())
    if (!u.pathname.startsWith('/api/')) {
      await route.continue()
      return
    }
    const vpath = u.searchParams.get('vpath') || '/lib1'
    const libId = vpath.split('/')[1] || 'lib1'
    const lib = OVERVIEW.libs.find((l) => l.id === libId) ?? OVERVIEW.libs[0]
    await route.fulfill({
      status: 200,
      contentType: 'application/json',
      body: JSON.stringify({
        lib: { id: lib.id, name: lib.name, path: lib.path, readOnly: lib.readOnly },
        path: vpath,
        exists: true,
        entries: LS_ENTRIES.map(({ vpath: _v, ...rest }) => rest),
      }),
    })
  })
  await mockJson(page, '/api/index/status', { index: { scanning: false, lastScan: now, fileCount: 3, stats: { video: 1, image: 1, other: 1 } } })
  await mockJson(page, '/api/files/by-kind*', { items: [], total: 0 })
  // 左栏徽标计数聚合:一次请求替代 5 次 by-kind + 4 个列表(见 server/counts.go)
  await mockJson(page, '/api/counts', {
    kinds: { video: 1, image: 1, audio: 0, doc: 1, archive: 0, other: 0 },
    favorites: FAVORITES.items.length,
    collections: COLLECTIONS.length,
    shares: SHARES.length,
    trash: TRASH_ITEMS.length,
    files: 3,
  })
  await mockJson(page, '/api/favorites*', FAVORITES)
  await mockJson(page, '/api/collections*', { items: COLLECTIONS })
  await mockJson(page, '/api/shares*', SHARES)
  await mockJson(page, '/api/trash*', TRASH_ITEMS)
  await mockJson(page, '/api/search?*', SEARCH_HITS)
  await mockJson(page, '/api/search/content*', CONTENT_HITS)
  await mockJson(page, '/api/storage/summary', { libs: OVERVIEW.libs, totals: OVERVIEW.totals })
  await mockJson(page, '/api/storage/breakdown*', { video: 1, image: 1, audio: 0, other: 1, dir: 1 })
  await mockJson(page, '/api/storage/large*', { items: [], total: 0 })
  await mockJson(page, '/api/storage/duplicates', { groups: [], scannedFiles: 0 })
  await mockJson(page, '/api/index/refresh', { ok: true })
  await mockJson(page, '/api/app/version', { name: 'LinNasPro', version: '1.19.0', androidVersion: '2.4.87' })
  await mockJson(page, '/api/alerts*', { items: [] })
  await mockJson(page, '/api/playback/recent*', { items: [] })
  await mockJson(page, '/api/backup/devices*', { devices: [] })
  await mockJson(page, '/api/organize/rules', [])
  await mockJson(page, '/api/organize/status', { running: false })
  await mockJson(page, '/api/organize/jobs', [])
  await mockJson(page, '/api/devices', [])
  await mockJson(page, '/api/audit*', { items: [], total: 0 })
}
