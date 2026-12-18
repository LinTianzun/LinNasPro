// 文件浏览状态:当前库/路径、条目、排序/筛选/视图模式(持久化)、多选、剪贴板。
import { defineStore } from 'pinia'
import * as filesApi from '@/api/modules/files'
import type { LsEntry } from '@/api/modules/files'
import { fileKind, type FileKind } from '@/lib/format'
import { invalidateOverview } from '@/api/modules/storage'
import { OfflineCache } from '@/lib/offlineCache'
import { shouldUseCache } from '@/lib/offlineState'
import { clearCacheServed, markCacheServed } from '@/api/offline'
import { lsGet, lsSet } from '@/lib/safeStorage'

export type SortKey = 'name' | 'size' | 'time'
export type SortDir = 'asc' | 'desc'
export type ViewMode = 'list' | 'grid'
export type TypeFilter = 'all' | FileKind | 'folder'

const LS_KEY = 'linnas_browse_prefs'

/** 单页条数:超过它的目录改成「先取一页、滚动到底再继续取」。 */
export const LS_PAGE = 2000

/** 同一时刻只保留一个 /api/ls 请求;静默轮询与用户操作共用。 */
let refreshPromise: Promise<void> | null = null

/** loadMore 的在飞守卫:IntersectionObserver/按钮连点只会发起一次翻页请求,
 *  第二次调用复用同一个 Promise;refresh 在飞时先等它落地,避免用旧 offset 翻页。 */
let loadMorePromise: Promise<void> | null = null

/** viewEntries 的排序缓存:按 entries 数组引用 + 排序/筛选参数命中。
 *  getter 会被 dirCount / fileCount / 模板 / selectAll 重复访问,不缓存时
 *  2000 项目录每次变更都要做 2.2 万次比较。entries 被整体替换时旧缓存自然失效。 */
type ViewCache = {
  sortKey: SortKey
  sortDir: SortDir
  typeFilter: TypeFilter
  /** 目录内搜索词(已归一化);换目录会清空。 */
  keyword: string
  value: LsEntry[]
}
/** 以 entries 数组本身为 key:不同 store 实例的数组不同,天然隔离,无需手动清理。 */
const viewCache = new WeakMap<LsEntry[], ViewCache>()

/** 最近一次成功的目录列表缓存(按 lib+path 为 key);离线/网络级失败时兜底展示。 */
const dirCache = new OfflineCache({ keyPrefix: 'lnp:offline:dir' })

interface DirCacheRecord {
  entries: LsEntry[]
  total: number
  libName: string
  readonly: boolean
  exists: boolean
}

function dirCacheKey(path: string): string {
  return path
}

interface Prefs {
  mode: ViewMode
  sortKey: SortKey
  sortDir: SortDir
  typeFilter: TypeFilter
}

function loadPrefs(): Prefs {
  try {
    const raw = lsGet(LS_KEY)
    if (raw) {
      const p = JSON.parse(raw) as Partial<Prefs>
      return {
        mode: p.mode === 'grid' ? 'grid' : 'list',
        sortKey: p.sortKey === 'size' || p.sortKey === 'time' ? p.sortKey : 'name',
        sortDir: p.sortDir === 'desc' ? 'desc' : 'asc',
        typeFilter: (p.typeFilter ?? 'all') as TypeFilter,
      }
    }
  } catch {
    /* 忽略损坏的偏好 */
  }
  return { mode: 'list', sortKey: 'name', sortDir: 'asc', typeFilter: 'all' }
}

function savePrefs(p: Prefs) {
  lsSet(LS_KEY, JSON.stringify(p))
}

export const useBrowseStore = defineStore('browse', {
  state: () => {
    const prefs = loadPrefs()
    return {
      libId: '',
      libName: '',
      path: '', // 虚拟路径,如 /lib1/子目录
      entries: [] as LsEntry[],
      /** 服务端报告的目录条目总数(可能大于已加载的 entries.length) */
      total: 0,
      loading: false,
      exists: true,
      errorMsg: '',
      /** 静默同步失败:不推翻当前列表,只给页头一条轻提示。成功即清空。 */
      syncError: '',
      /** 当前列表是否来自离线缓存(网络级失败兜底);据此显示「数据来自 N 分钟前」。 */
      stale: false,
      /** 缓存写入时间戳(ms),stale 时有意义。 */
      cachedAt: 0,
      /** 当前存储库是否只读(来自 /api/ls 的 lib.readOnly) */
      readonly: false,
      mode: prefs.mode,
      sortKey: prefs.sortKey,
      sortDir: prefs.sortDir,
      typeFilter: prefs.typeFilter,
      /** 目录内搜索词:只作用于当前目录,换目录即清空(不进 localStorage)。 */
      keyword: '',
      /** 多选模式(有选中项时自动进入) */
      selected: new Set<string>(),
      clipboard: null as { vpaths: string[]; cut: boolean } | null,
    }
  },
  getters: {
    isRoot: (s) => !s.path || s.path === `/${s.libId}`,
    /** 排序 + 类型筛选 + 目录内搜索后的条目(目录优先) */
    viewEntries: (s) => {
      const kw = s.keyword.trim().toLowerCase()
      const cachedView = viewCache.get(s.entries)
      if (
        cachedView &&
        cachedView.sortKey === s.sortKey &&
        cachedView.sortDir === s.sortDir &&
        cachedView.typeFilter === s.typeFilter &&
        cachedView.keyword === kw
      ) {
        return cachedView.value
      }
      const dir = s.sortDir === 'desc' ? -1 : 1
      const key = s.sortKey
      let filtered =
        s.typeFilter === 'all'
          ? s.entries
          : s.typeFilter === 'folder'
            ? s.entries.filter((e) => e.isDir)
            : s.entries.filter((e) => !e.isDir && fileKind(e.name) === s.typeFilter)
      if (kw) filtered = filtered.filter((e) => e.name.toLowerCase().includes(kw))
      const value = [...filtered].sort((a, b) => {
        if (a.isDir !== b.isDir) return a.isDir ? -1 : 1
        let c = 0
        if (key === 'name') c = a.name.localeCompare(b.name, 'zh-Hans-CN', { numeric: true })
        else if (key === 'size') c = a.size - b.size
        else c = a.modTime - b.modTime
        return c * dir
      })
      viewCache.set(s.entries, { sortKey: key, sortDir: s.sortDir, typeFilter: s.typeFilter, keyword: kw, value })
      return value
    },
    selectedVPaths: (s): string[] => Array.from(s.selected),
    hasSelection: (s) => s.selected.size > 0,
  },
  actions: {
    setPrefs(patch: Partial<Prefs>) {
      Object.assign(this.$state, patch)
      savePrefs({ mode: this.mode, sortKey: this.sortKey, sortDir: this.sortDir, typeFilter: this.typeFilter })
    },

    /** 目录内搜索词(不持久化:换目录/重开都会清空)。 */
    setKeyword(k: string) {
      this.keyword = k
    },

    async open(libId: string, libName = '', subPath = '') {
      this.libId = libId
      this.libName = libName
      this.path = subPath || `/${libId}`
      this.keyword = ''
      await this.refresh()
    },
    async enter(name: string) {
      if (!this.path) return
      this.path = `${this.path.replace(/\/$/, '')}/${name}`
      this.keyword = ''
      await this.refresh()
    },
    /** 超大目录:继续取下一页并追加(排序/筛选只作用于已加载的部分)。 */
    async loadMore() {
      if (!this.path || this.entries.length >= this.total) return
      if (loadMorePromise) return loadMorePromise
      const path = this.path
      loadMorePromise = (async () => {
        try {
          // refresh 在飞时先等它落地:它会用首页整体替换 entries,
          // 拿旧 entries.length 当 offset 翻页会拿到重复页。
          if (refreshPromise) await refreshPromise
          if (this.path !== path || this.entries.length >= this.total) return
          const r = await filesApi.ls(path, { offset: this.entries.length, limit: LS_PAGE })
          if (this.path !== path) return
          const seen = new Set(this.entries.map((e) => e.name))
          this.entries = [...this.entries, ...r.entries.filter((e) => !seen.has(e.name))]
          this.total = typeof r.total === 'number' ? r.total : this.entries.length
        } finally {
          loadMorePromise = null
        }
      })()
      return loadMorePromise
    },

    async goUp() {
      if (this.isRoot) return
      const i = this.path.lastIndexOf('/')
      this.path = i <= this.path.indexOf('/', 1) ? `/${this.libId}` : this.path.slice(0, i)
      this.keyword = ''
      await this.refresh()
    },
    /** 跳转到指定虚拟路径(面包屑点击)。 */
    async jump(vpath: string) {
      if (!vpath || vpath === this.path) return
      this.path = vpath
      this.keyword = ''
      await this.refresh()
    },
    /**
     * 拉取当前目录。
     * silent=true 时不显示加载态,供可见状态下的定时同步使用(避免每几秒闪一次 spinner);
     * 并且**不能推翻已加载的分页与选中**——否则大目录点过「继续加载」后,
     * 下一次静默同步会把 entries 砍回首页,连后几页的选中一起静默删掉。
     */
    async refresh(opts: { silent?: boolean } = {}) {
      // 总览缓存是写操作后失效用的。静默轮询不是写操作,每 10s 打掉 5s TTL
      // 会让左栏/页头反复重取 /api/overview。
      if (!opts.silent) invalidateOverview()
      if (!this.path) return
      if (refreshPromise) return refreshPromise
      const path = this.path
      if (!opts.silent) this.loading = true
      this.errorMsg = ''
      refreshPromise = (async () => {
        try {
          // 按已加载条数取首页:一次请求覆盖用户已经翻到的位置。
          const loaded = this.entries.length
          const r = await filesApi.ls(path, { limit: Math.max(LS_PAGE, loaded) })
          if (this.path !== path) return // 期间已切换目录,丢弃过期结果
          this.exists = r.exists
          this.readonly = !!r.lib?.readOnly
          this.libName = r.lib?.name || this.libName
          if (opts.silent && r.entries.length < loaded) {
            // 服务端若限制了单页条数,保留已加载的尾部,不让列表缩短。
            const old = this.entries
            const seen = new Set(r.entries.map((e) => e.name))
            const merged = [...r.entries]
            for (const e of old.slice(r.entries.length)) {
              if (!seen.has(e.name)) {
                merged.push(e)
                seen.add(e.name)
              }
            }
            this.entries = merged
          } else {
            this.entries = r.entries
          }
          this.total = typeof r.total === 'number' ? r.total : this.entries.length
          this.syncError = ''
          // 拿到新数据:退出缓存兜底态。顺手把最近一次成功结果写入离线缓存。
          this.stale = false
          this.cachedAt = 0
          clearCacheServed()
          dirCache.write(dirCacheKey(path), {
            entries: this.entries,
            total: this.total,
            libName: this.libName,
            readonly: this.readonly,
            exists: this.exists,
          } satisfies DirCacheRecord)
          // 清掉已不存在的选中项(按合并后的列表,不是服务端首页)
          const names = new Set(this.entries.map((e) => e.name))
          for (const v of Array.from(this.selected)) {
            if (!names.has(v.split('/').pop() ?? '')) this.selected.delete(v)
          }
        } catch (e) {
          if (this.path !== path) return
          const msg = e instanceof Error ? e.message : '读取目录失败'
          if (opts.silent) {
            // 一次网络抖动不能把正在看的目录换成整页错误态。
            this.syncError = msg
            return
          }
          // 只对「网络级失败」退化到缓存:权限/404 等真实错误照常整页报错,
          // 不能被缓存掩盖。缓存也没有时才显示错误。
          const cached = shouldUseCache(e) ? dirCache.read<DirCacheRecord>(dirCacheKey(path)) : null
          if (cached) {
            this.exists = cached.value.exists
            this.readonly = cached.value.readonly
            this.libName = cached.value.libName || this.libName
            this.entries = cached.value.entries
            this.total = cached.value.total
            this.stale = true
            this.cachedAt = cached.at
            this.errorMsg = ''
            markCacheServed(cached.at)
            return
          }
          this.exists = false
          this.entries = []
          this.errorMsg = msg
        } finally {
          this.loading = false
          refreshPromise = null
        }
      })()
      return refreshPromise
    },
    joinPath(name: string): string {
      return `${this.path.replace(/\/$/, '')}/${name}`
    },

    toggleSelect(vpath: string) {
      if (this.selected.has(vpath)) this.selected.delete(vpath)
      else this.selected.add(vpath)
    },
    selectAll() {
      for (const e of this.viewEntries) this.selected.add(this.joinPath(e.name))
    },
    /** 全选 / 清空切换:全部已选时清空,否则全选当前视图条目。 */
    toggleSelectAll() {
      const vps = this.viewEntries.map((e) => this.joinPath(e.name))
      const allSelected = vps.length > 0 && vps.every((v) => this.selected.has(v))
      if (allSelected) this.selected.clear()
      else for (const v of vps) this.selected.add(v)
    },
    clearSelection() {
      this.selected.clear()
    },

    copyToClipboard(cut: boolean, vpaths?: string[]) {
      const list = vpaths ?? this.selectedVPaths
      if (list.length === 0) return
      this.clipboard = { vpaths: [...list], cut }
    },
  },
})
