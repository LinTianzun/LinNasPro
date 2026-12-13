// 存储页跨组件共享的小工具:页签清单、偏好持久化、页签组件与主视图之间的约定。
// 主视图 StorageView.vue 负责骨架 / 页头 / 页签切换 / 取数调度,各页签组件负责自己的内容与状态。
import { useRouter } from 'vue-router'
import { useTaskStore } from '@/stores/tasks'
import { useAppStore } from '@/stores/app'
import { rawDownloadUrl } from '@/api/modules/files'

export const TABS = [
  '概览',
  '趋势',
  '磁盘健康',
  '大文件',
  '重复文件',
  '清理建议',
  '巡检',
  '自动整理'
] as const
export type TabName = (typeof TABS)[number]

// ---------- 偏好持久化 ----------
export const PREF_KEY = 'linnas.storage.prefs'
export interface Prefs {
  lib: string
  trendDays: number
  trendMetric: 'bytes' | 'files'
  largeMinMB: number
  largeKind: string
  largeSort: 'size' | 'time' | 'name'
  largeOrder: 'asc' | 'desc'
  largeOlderDays: number
  dupMinMB: number
  dupExclude: string
}
export function readPrefs(): Partial<Prefs> {
  try {
    return JSON.parse(localStorage.getItem(PREF_KEY) || '{}') as Partial<Prefs>
  } catch {
    return {}
  }
}
/** 合并写入偏好:各页签只写自己那一份,JSON 形状与拆分前一致。 */
export function patchPrefs(patch: Partial<Prefs>) {
  try {
    localStorage.setItem(PREF_KEY, JSON.stringify({ ...readPrefs(), ...patch }))
  } catch {
    /* 隐私模式下忽略 */
  }
}

// ---------- 页签组件对外 API(由子组件在 onMounted 时通过 api-ready 事件注册给主视图) ----------
export interface LargePreset {
  kind?: string
  minMB?: number
  olderDays?: number
  sort?: 'size' | 'time' | 'name'
  order?: 'asc' | 'desc'
}

export interface StorageTabApi {
  /** 取本页签数据。请求端点 / 次数 / 时机与原实现保持一致(切页签、刷新、筛选变更时调用一次)。 */
  load: (preset?: LargePreset) => Promise<void> | void
  /** 顶部存储库筛选变更:重置本页签的分页 / 勾选态再重新取数。 */
  onFilterChange?: () => Promise<void> | void
  /** 导出本页签的 CSV;返回 false 表示本页签没有可导出的表格。 */
  exportCsv?: () => boolean
  /** 长期未访问预览(概览页)重新取数。 */
  reloadStale?: () => Promise<void> | void
  /** 批量清理完成后的收尾:清空勾选并重新取数,返回值用于 toast 提示(如重复文件剩余组数)。 */
  afterCleanup?: () => Promise<number | void>
  /** 概览页轻量轮询(只刷 overview 并采样)。 */
  poll?: () => Promise<void> | void
}

/** 概览页需要的合计指标(趋势页的容量预测也会用到)。 */
export interface StorageTotals {
  total: number
  used: number
  free: number
  files: number
}

export const minSizeOptions = [
  { value: 0, label: '不限大小' },
  { value: 50, label: '≥ 50 MB' },
  { value: 100, label: '≥ 100 MB' },
  { value: 500, label: '≥ 500 MB' },
  { value: 1024, label: '≥ 1 GB' },
  { value: 5120, label: '≥ 5 GB' }
]

// ---------- 表格 / 磁盘健康会用到的纯函数 ----------
export function toleranceText(s: string): string {
  return s === 'Healthy' ? '健康' : s === 'Warning' ? '警告' : s || '未知'
}
export const healthClass = (s: string) =>
  s === 'Healthy' ? 'ok' : s === 'Warning' ? 'warn' : 'bad'

/** 大文件 / 重复文件 / 巡检共用的「下载 / 定位 / 库名」辅助。 */
export function useStorageItems() {
  const app = useAppStore()
  const tasks = useTaskStore()
  const router = useRouter()
  function downloadItem(path: string) {
    void tasks.downloadRaw(path, path.split('/').pop() || '文件', rawDownloadUrl(path))
  }
  function locateItem(it: { libId: string; path: string }) {
    const i = it.path.lastIndexOf('/')
    const dir = i > 0 ? it.path.slice(0, i) : `/${it.libId}`
    router.push({ path: '/browse', query: { lib: it.libId, path: dir } })
  }
  function libName(id: string): string {
    return app.libs.find((l) => l.id === id)?.name ?? (id || '全部')
  }
  return { downloadItem, locateItem, libName }
}
