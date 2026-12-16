import { vaultDeletePaths, vaultZipUrl } from '@/api/modules/vault'
import { askConfirm } from '@/lib/confirm'
import { toast } from '@/stores/toast'
import type { Ref } from 'vue'
import type { SelBarAction } from '@/features/browse/selBar'
import type { VaultEntry } from '@/api/modules/vault'

export function useVaultBatch(deps: {
  selection: { selected: Ref<Set<string>>; entries: () => VaultEntry[]; clear: () => void }
  displayEntries: Ref<VaultEntry[]>
  vault: { vt: Ref<string> }
  sel: Ref<string>
  openPickerPaths: (mode: 'move' | 'copy', paths: string[]) => void
  exportBatch: Ref<VaultEntry[] | null>
  pickOpen: Ref<boolean>
  openAddSeries: (items: VaultEntry[]) => void
  load: () => Promise<void>
  loadFlat: (reset: boolean) => Promise<void>
}) {
export function useVaultBatch() {
const selection = useVaultSelection(() => displayEntries.value)
const selectionCount = computed(() => selection.selected.value.length)

let flatSearchTimer: number | undefined
watch(vaultQuery, () => {
  if (!vault.unlocked || scope.value === 'dir' || inSeries.value) return
  if (flatSearchTimer !== undefined) window.clearTimeout(flatSearchTimer)
  flatSearchTimer = window.setTimeout(() => void loadFlat(true), 220)
})

function setScope(v: VScope) {
  scope.value = v
  sel.value = ''
  selection.clear()
  clearSeriesSel()
  if (v === 'all' || String(v).startsWith('k:')) void loadFlat(true)
  else if (v !== 'dir' && !flat.value.length) void loadFlat(true)
}

/** 触摸屏判定:PointerEvent.pointerType 取不到时退回 (pointer: coarse) 媒体查询。 */
function isCoarsePointer(): boolean {
  return typeof window !== 'undefined' && typeof window.matchMedia === 'function'
    ? window.matchMedia('(pointer: coarse)').matches
    : false
}

/**
 * 行点击:Ctrl/⌘/Shift 走多选,普通单击只定位(右侧详情 + 行高亮)。
 * 单击不再自动把该行塞进多选集 —— 否则「点一下」就会弹出批量条,用户明确反馈这是缺陷。
 * 触摸屏无双击手势,单击直接打开(鼠标/触控板仍是单击选中、双击打开)。
 */
function pickRow(e: VaultEntry, ev?: MouseEvent) {
  if (ev?.ctrlKey || ev?.metaKey || ev?.shiftKey) selection.pick(e, ev)
  sel.value = e.path
  if (!ev) return
  const pointerType = (ev as PointerEvent).pointerType
  if (shouldOpenOnClick(pointerType, isCoarsePointer())) enter(e)
}
/** 勾选框点击与「我的文件」一致:直接切换该项,不需要按住 Ctrl。 */
function togglePick(e: VaultEntry) {
  selection.toggle(e)
  sel.value = e.path
}
function clearVaultSelection() {
  selection.clear()
  sel.value = ''
}

const vaultSelActions = computed<SelBarAction[]>(() => [
  { key: 'move', label: '移动', icon: 'folder' },
  { key: 'copy', label: '复制', icon: 'copy', testid: 'vault-selbar-copy' },
  { key: 'export', label: '导出', icon: 'download', testid: 'vault-selbar-export' },
  { key: 'zip', label: '打包', icon: 'archive' },
  { key: 'series', label: '加入系列', icon: 'film' },
  { key: 'delete', label: '删除', icon: 'trash', variant: 'danger' },
])
function onVaultSelAction(key: string) {
  if (key === 'move') batchMove()
  else if (key === 'copy') batchCopy()
  else if (key === 'export') batchExport()
  else if (key === 'zip') batchZip()
  else if (key === 'series') batchSeries()
  else if (key === 'delete') void batchDelete()
}

const batchItems = () => selection.entries()
const batchPaths = () => batchItems().map((e) => e.path)

function batchMove() {
  const paths = batchPaths()
  if (paths.length) void openPickerPaths('move', paths)
}
function batchCopy() {
  const paths = batchPaths()
  if (paths.length) void openPickerPaths('copy', paths)
}
function batchZip() {
  const paths = batchPaths()
  if (paths.length) location.href = vaultZipUrl(vault.vt, paths, `保险箱-${paths.length}项.zip`)
}
function batchExport() {
  const items = batchItems()
  if (!items.length) return
  exportBatch.value = items
  pickOpen.value = true
}
function batchSeries() {
  const items = batchItems()
  if (items.length) openAddSeries(items)
}
async function batchDelete() {
  const items = batchItems()
  if (!items.length) return
  const ok = await askConfirm({
    title: `删除选中的 ${items.length} 项`,
    text: '保险箱删除不进回收站,无法恢复。请确认这些副本不再需要。',
    confirmText: '删除',
    danger: true,
  })
  if (!ok) return
  try {
    const r = await vaultDeletePaths(vault.vt, batchPaths())
    toast(r.count < items.length ? `已删除 ${r.count} 项,${items.length - r.count} 项失败` : `已删除 ${items.length} 项`, r.count < items.length ? 'err' : 'ok')
    selection.clear()
    sel.value = ''
    await load()
    await loadFlat(true)
  } catch (e) {
    toast(e instanceof Error ? e.message : '删除失败', 'err')
  }
}

  return {
    vaultSelActions, onVaultSelAction,
    batchMove, batchCopy, batchZip, batchExport, batchSeries, batchDelete,
    clearVaultSelection, togglePick,
  }
}
