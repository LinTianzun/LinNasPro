// 存储概览页的「空间构成」卡片:从 StorageOverviewTab 拆出的第 1 批(2026-12-17,纯重构)。
// 按目录 / 按类型切换、二级下钻(展开子目录)的取数与行计算都在这里;
// 父组件负责渲染,并把「按类型下钻到大文件」的动作接出去。
import { computed, ref, watch } from 'vue'
import type { Ref } from 'vue'
import * as st from '@/api/modules/storage'

/** 目录模式各顶层目录依次取不同颜色,和类型模式共用一套高区分度色板。 */
const BREAK_PALETTE = [
  'var(--l-primary)',
  'var(--l-success)',
  'var(--l-amber)',
  '#8B5CF6',
  '#0EA5E9',
  '#EC4899',
  '#14B8A6',
  '#F97316'
]

const KIND_META: Record<string, { label: string; icon: string; color: string }> = {
  video: { label: '视频', icon: 'video', color: 'var(--l-primary)' },
  image: { label: '图片', icon: 'image', color: 'var(--l-success)' },
  audio: { label: '音频', icon: 'music', color: 'var(--l-amber)' },
  doc: { label: '文档', icon: 'file', color: '#0EA5E9' },
  archive: { label: '压缩包', icon: 'archive', color: '#F97316' },
  other: { label: '其他文件', icon: 'file', color: '#8B5CF6' }
}

export interface StorageBreakRow {
  key: string
  libId: string
  name: string
  bytes: number
  files: number
  icon: string
  color: string
  pct: number
  depth: number
  expandable: boolean
  open: boolean
}

export function useStorageOverviewBreakdown(deps: {
  /** 「按类型」下钻到大文件页时由父组件接管(emit drill-large)。 */
  onDrillLarge: (preset: { kind: string; sort: 'size'; order: 'desc' }) => void
  /** 「按目录」时跳到浏览页对应目录。 */
  onBrowseDir: (libId: string, path: string) => void
}) {
  const { onDrillLarge, onBrowseDir } = deps

  const breakGroup = ref<'dir' | 'kind'>('dir')
  const breakdown = ref<st.BreakdownResp | null>(null)
  const breakdownLoading = ref(false)
  // 二级下钻:展开中的目录与已加载的子级数据(按目录 key 缓存)。
  const expandedDirs = ref<Record<string, boolean>>({})
  const dirChildren = ref<Record<string, st.BreakdownResp | null>>({})
  const dirLoading = ref<Record<string, boolean>>({})

  const breakRows = computed<StorageBreakRow[]>(() => {
    const resp = breakdown.value
    if (!resp || resp.group !== breakGroup.value) return []
    const total = Math.max(0, resp.totalBytes)
    const isDir = breakGroup.value === 'dir'
    const rows: StorageBreakRow[] = []
    let dirIndex = 0
    for (const it of resp.items) {
      const dirColor = BREAK_PALETTE[dirIndex % BREAK_PALETTE.length]
      const meta = isDir
        ? { label: it.name, icon: 'folder', color: dirColor }
        : (KIND_META[it.key] ?? {
            ...KIND_META.other,
            color: BREAK_PALETTE[Object.keys(KIND_META).indexOf(it.key) % BREAK_PALETTE.length]
          })
      if (isDir) dirIndex++
      const open = isDir && !!expandedDirs.value[it.key]
      rows.push({
        key: it.key,
        libId: it.libId ?? '',
        name: isDir ? meta.label : meta.label,
        bytes: it.bytes,
        files: it.files,
        icon: meta.icon,
        color: meta.color,
        pct: total > 0 ? Math.max(1, Math.round((it.bytes / total) * 100)) : 0,
        depth: 0,
        expandable: isDir && it.dir,
        open
      })
      if (!open) continue
      const child = dirChildren.value[it.key]
      if (!child) continue
      const childTotal = Math.max(1, child.totalBytes)
      for (const c of child.items) {
        rows.push({
          key: c.key,
          libId: c.libId ?? it.libId ?? '',
          name: c.name,
          bytes: c.bytes,
          files: c.files,
          icon: 'folder',
          color: `color-mix(in srgb, ${meta.color} 55%, var(--l-surface))`,
          pct: Math.max(1, Math.round((c.bytes / childTotal) * 100)),
          depth: 1,
          expandable: false,
          open: false
        })
      }
    }
    return rows
  })

  /** 超出 top N 之后剩余的目录 / 类型,汇总成一行提示。 */
  const breakRest = computed(() => {
    const resp = breakdown.value
    if (!resp || resp.group !== breakGroup.value) return null
    const shown = resp.items.reduce((a, i) => a + i.bytes, 0)
    const count = resp.count - resp.items.length
    const bytes = resp.totalBytes - shown
    return count > 0 && bytes > 0 ? { count, bytes } : null
  })

  async function loadBreakdown() {
    breakdownLoading.value = true
    expandedDirs.value = {}
    dirChildren.value = {}
    try {
      breakdown.value = await st.storageBreakdown(breakGroup.value)
    } catch {
      breakdown.value = null
    } finally {
      breakdownLoading.value = false
    }
  }

  watch(breakGroup, () => {
    void loadBreakdown()
  })

  /** 展开 / 收起某个目录;首次展开才请求子级数据。 */
  async function toggleDir(key: string) {
    if (expandedDirs.value[key]) {
      expandedDirs.value = { ...expandedDirs.value, [key]: false }
      return
    }
    expandedDirs.value = { ...expandedDirs.value, [key]: true }
    if (dirChildren.value[key] !== undefined) return
    dirLoading.value = { ...dirLoading.value, [key]: true }
    try {
      const r = await st.storageBreakdown('dir', '', key)
      dirChildren.value = { ...dirChildren.value, [key]: r }
    } catch {
      dirChildren.value = { ...dirChildren.value, [key]: null }
    } finally {
      dirLoading.value = { ...dirLoading.value, [key]: false }
    }
  }

  /** 按目录时跳到对应文件夹浏览;按类型时沿用「大文件按类型筛选」。 */
  function onBreakRow(r: { key: string; libId: string }) {
    if (breakGroup.value === 'kind') {
      onDrillLarge({ kind: r.key, sort: 'size', order: 'desc' })
      return
    }
    if (r.libId) onBrowseDir(r.libId, r.key)
  }

  return {
    breakGroup,
    breakdown,
    breakdownLoading,
    breakRows,
    breakRest,
    loadBreakdown,
    toggleDir,
    onBreakRow
  }
}

/** 供宿主导航时复用的类型(避免在模板里写字面量类型)。 */
export type StorageBreakdownGroup = Ref<'dir' | 'kind'>
