// 文件浏览页的行内/聚合行浮动菜单:菜单项由调用方按条目/聚合行生成,
// 本模块负责「打开菜单 → 选中动作」的分发,以及菜单里的小动作(分享到对话空间、媒体隐藏切换)。
// 弹窗状态(重命名/删除/分享/压缩包/合集)由调用方持有,这里只改它们的值。
import { ref, type Ref } from 'vue'
import type { MenuItem } from '@/components/ui/LnMenu.vue'

import * as filesApi from '@/api/modules/files'
import { shareSpaceFile } from '@/api/modules/space'
import { newClientId } from '@/lib/space'
import { toast } from '@/stores/toast'
import { useBrowseStore } from '@/stores/browse'
import type { AggRow } from './agg'
import type { LsEntry } from '@/api/modules/files'

export interface RowMenuState {
  items: MenuItem[]
  x: number
  y: number
  sheet: boolean
  entry?: LsEntry
  agg?: AggRow
}

export function useBrowseRowMenu(deps: {
  tasks: { downloadRaw: (vpath: string, name: string, url: string) => Promise<void>; downloadZip: (vpaths: string[], label: string) => Promise<void> }
  narrow: Ref<boolean>
  sheetOpen: Ref<boolean>
  detailEntry: Ref<LsEntry | null>
  /** 行菜单项(条目版,由调用方按当前条目生成)。 */
  rowMenuItems: (e: LsEntry) => MenuItem[]
  /** 聚合行菜单项(范围版)。 */
  aggMenuItems: (r: AggRow) => MenuItem[]
  /** 聚合行动作执行(收藏定位/回收站恢复/合集撤销…)。 */
  runAggAction: (r: AggRow, key: string) => void | Promise<void>
  /** 打开文件信息弹窗。 */
  openInfo: (vpath: string) => void | Promise<void>
  /** 收藏切换(行菜单「收藏」)。 */
  toggleFavorite: (vpath: string) => void | Promise<void>
  /** 开始保险箱导入(行菜单「移入保险箱」)。 */
  startVaultImport: (vpaths: string[]) => void | Promise<void>
  /** 路径当前是否已从媒体库隐藏(mediahide 菜单项文案)。 */
  isHidden: (vp: string) => boolean
  app: { refreshLibs: () => Promise<unknown> }
  dialogs: {
    renameOpen: Ref<boolean>
    renameValue: Ref<string>
    renameVPath: Ref<string>
    deleteOpen: Ref<boolean>
    deleteList: Ref<string[]>
    pickMode: Ref<'move' | 'copy' | 'mkdir' | 'upload' | 'share' | 'restore' | null>
    shareOpen: Ref<boolean>
    shareTarget: Ref<{ vpath: string; name: string }>
    zipOpen: Ref<boolean>
    zipTarget: Ref<{ vpath: string; name: string }>
    collectOpen: Ref<boolean>
    collectVPaths: Ref<string[]>
  }
}) {
  const store = useBrowseStore()

  /** 行内浮动菜单(定位到点击处);窄屏改为底部上滑动作面板 */
  const rowMenu = ref<RowMenuState | null>(null)

  /** 估算菜单高度:菜单项 40px + 每个分组标题约 27px + 分隔线/内边距,避免贴底被裁切。 */
  function menuHeight(items: MenuItem[]): number {
    const groups = new Set(items.map((i) => i.group).filter(Boolean)).size
    return items.length * 40 + groups * 27 + 28
  }

  /** 窄屏(≤720)用底部动作面板:菜单宽、易点、跟手,不再按鼠标坐标绝对定位。 */
  function isSheetMode(): boolean {
    return deps.narrow.value && typeof window !== 'undefined' && window.innerWidth <= 720
  }

  function onRowMenu(e: LsEntry, ev: MouseEvent) {
    const items = deps.rowMenuItems(e)
    if (isSheetMode()) {
      rowMenu.value = { items, entry: e, x: 0, y: 0, sheet: true }
      return
    }
    const x = Math.min(ev.clientX, window.innerWidth - 210)
    const y = Math.min(ev.clientY, window.innerHeight - menuHeight(items))
    rowMenu.value = { items, entry: e, x: Math.max(8, x), y: Math.max(8, y), sheet: false }
  }

  /** 聚合卡片右上角「⋯」:菜单项按当前范围生成,并顺手把该行选进右侧详情。 */
  function onAggMenu(r: AggRow, ev: MouseEvent) {
    ev.stopPropagation()
    const items = deps.aggMenuItems(r)
    if (items.length === 0) return
    if (isSheetMode()) {
      rowMenu.value = { items, agg: r, x: 0, y: 0, sheet: true }
      return
    }
    const x = Math.min(ev.clientX, window.innerWidth - 210)
    const y = Math.min(ev.clientY, window.innerHeight - menuHeight(items))
    rowMenu.value = { items, agg: r, x: Math.max(8, x), y: Math.max(8, y), sheet: false }
  }

  function closeRowMenu() {
    rowMenu.value = null
  }

  function onMenuSelect(key: string) {
    const menu = rowMenu.value
    closeRowMenu()
    if (menu?.agg) {
      void deps.runAggAction(menu.agg, key)
      return
    }
    const e = menu?.entry
    if (!e) return
    const vp = store.joinPath(e.name)
    switch (key) {
      case 'download':
        void deps.tasks.downloadRaw(vp, e.name, filesApi.rawDownloadUrl(vp))
        break
      case 'zip':
        void deps.tasks.downloadZip([vp], e.isDir ? e.name : '下载')
        break
      case 'fav':
        void deps.toggleFavorite(vp)
        break
      case 'rename':
        deps.dialogs.renameVPath.value = vp
        deps.dialogs.renameValue.value = e.name
        deps.dialogs.renameOpen.value = true
        break
      case 'move':
        deps.dialogs.pickMode.value = 'move'
        if (!store.selected.has(vp)) store.clearSelection()
        store.selected.add(vp)
        break
      case 'copy':
        deps.dialogs.pickMode.value = 'copy'
        if (!store.selected.has(vp)) store.clearSelection()
        store.selected.add(vp)
        break
      case 'delete':
        deps.dialogs.deleteList.value = [vp]
        deps.dialogs.deleteOpen.value = true
        break
      case 'info':
        // 窄屏没有常驻右栏,「详情」直接拉起底部抽屉(不自动弹,避免盖住双击目标)
        if (deps.narrow.value) {
          deps.detailEntry.value = e
          deps.sheetOpen.value = true
        } else {
          void deps.openInfo(vp)
        }
        break
      case 'share':
        deps.dialogs.shareTarget.value = { vpath: vp, name: e.name }
        deps.dialogs.shareOpen.value = true
        break
      case 'spaceshare':
        void shareToSpace(vp)
        break
      case 'unzip':
        deps.dialogs.zipTarget.value = { vpath: vp, name: e.name }
        deps.dialogs.zipOpen.value = true
        break
      case 'collect':
        deps.dialogs.collectVPaths.value = [vp]
        deps.dialogs.collectOpen.value = true
        break
      case 'mediahide':
        void toggleMediaHide(vp)
        break
      case 'vault':
        void deps.startVaultImport([vp])
        break
    }
  }

  /** 行菜单「分享到对话空间」:把文件作为链接附件发送,不复制、不占空间配额。 */
  async function shareToSpace(vp: string) {
    try {
      await shareSpaceFile(vp, newClientId())
      toast('已分享到对话空间', 'ok')
    } catch (e) {
      toast(e instanceof Error ? e.message : '分享到对话空间失败', 'err')
    }
  }

  /** 切换「不在媒体库展示」:成功后刷新库列表以更新徽标与菜单文案。 */
  async function toggleMediaHide(vp: string) {
    const hidden = deps.isHidden(vp)
    try {
      const r = await filesApi.mediaHide(vp, !hidden)
      await deps.app.refreshLibs()
      toast(r.hidden ? '已从媒体库隐藏(仍可在搜索 / 浏览访问)' : '已恢复媒体库展示', 'ok')
    } catch (e) {
      toast(e instanceof Error ? e.message : '操作失败', 'err')
    }
  }

  /** 多选批量加入合集。 */
  function openCollectForSelection() {
    if (store.selectedVPaths.length === 0) return
    deps.dialogs.collectVPaths.value = store.selectedVPaths
    deps.dialogs.collectOpen.value = true
  }

  return { rowMenu, onRowMenu, onAggMenu, closeRowMenu, onMenuSelect, openCollectForSelection }
}
