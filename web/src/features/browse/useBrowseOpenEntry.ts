// 文件浏览页的条目打开:单击选中 / 双击打开(自制双击判断——单击会触发列表重渲染,
// 浏览器原生 dblclick 不可靠),Ctrl/Cmd 切换多选,Shift 范围选中;Ctrl+单击媒体进播放器/看图。
import { type Ref } from 'vue'
import { useBrowseStore } from '@/stores/browse'
import { usePlayerStore, useImageViewerStore } from '@/stores/player'
import { toast } from '@/stores/toast'
import { compareNatural } from '@/lib/naturalSort'
import { fileKind } from '@/lib/format'
import type { MenuItem } from '@/components/ui/LnMenu.vue'
import type { AggRow } from './agg'
import type { LsEntry } from '@/api/modules/files'

type RowMenuRef = Ref<{ items: MenuItem[]; x: number; y: number; entry?: LsEntry; agg?: AggRow } | null>

export function useBrowseOpenEntry(deps: {
  store: ReturnType<typeof useBrowseStore>
  cursor: Ref<number>
  anchor: Ref<number>
  detailEntry: Ref<LsEntry | null>
  viewer: ReturnType<typeof useImageViewerStore>
  player: ReturnType<typeof usePlayerStore>
  rowMenu: RowMenuRef
  onMenuSelect: (key: string) => void
  /** 跳转前记滚动位置(enter/goUp 共用)。 */
  rememberScroll: () => void
}) {
  let lastClick = { vp: '', t: 0 }
  const DBL_MS = 500

  function entryClick(e: LsEntry, ev?: MouseEvent) {
    const idx = deps.store.viewEntries.findIndex((x) => x.name === e.name)
    if (idx >= 0) deps.cursor.value = idx
    const vp = deps.store.joinPath(e.name)
    if (ev && (ev.ctrlKey || ev.metaKey)) {
      deps.store.toggleSelect(vp)
      deps.anchor.value = idx
      return
    }
    if (ev && ev.shiftKey && deps.anchor.value >= 0 && idx >= 0) {
      deps.store.clearSelection()
      const a = Math.min(deps.anchor.value, idx)
      const b = Math.max(deps.anchor.value, idx)
      for (let k = a; k <= b; k++) deps.store.selected.add(deps.store.joinPath(deps.store.viewEntries[k].name))
      return
    }
    const now = Date.now()
    if (lastClick.vp === vp && now - lastClick.t < DBL_MS) {
      lastClick = { vp: '', t: 0 }
      deps.anchor.value = idx
      deps.detailEntry.value = e
      activateEntry(e)
      return
    }
    lastClick = { vp, t: now }
    deps.anchor.value = idx
    // 三分工:勾选框负责选中,单击本体只更新右侧详情,双击才进入/打开。
    deps.detailEntry.value = e
  }

  // 打开条目(文件夹进入下一层,媒体进播放器 / 看图,其它提示下载)。
  function activateEntry(e: LsEntry) {
    const idx = deps.store.viewEntries.findIndex((x) => x.name === e.name)
    if (idx >= 0) deps.cursor.value = idx
    if (e.isDir) {
      deps.rememberScroll()
      void deps.store.enter(e.name)
      return
    }
    const kind = fileKind(e.name)
    const mediaList = deps.store.viewEntries
      .filter((x) => !x.isDir && ['video', 'image', 'audio'].includes(fileKind(x.name)))
      .map((x) => ({ path: deps.store.joinPath(x.name), name: x.name }))
      // 播放器「选集」固定按名称自然排序,不受列表当前排序方式影响。
      .sort((a, b) => compareNatural(a.name, b.name))
    const mediaIdx = mediaList.findIndex((x) => x.name === e.name)
    if (kind === 'image') {
      deps.viewer.show(mediaList, Math.max(0, mediaIdx))
    } else if (kind === 'video' || kind === 'audio') {
      deps.player.play(mediaList, Math.max(0, mediaIdx), kind === 'audio' ? 'audio' : 'video')
    } else {
      toast('该类型暂不支持预览,可通过菜单下载', 'info')
    }
  }

  /** 返回上一级:先记住当前目录位置再跳。 */
  function goUpOne() {
    deps.rememberScroll()
    void deps.store.goUp()
  }

  /** 右侧详情面板里的按钮:复用行内菜单的处理分支,避免两套逻辑漂移。 */
  function runDetailAction(key: string) {
    const e = deps.detailEntry.value
    if (!e) return
    deps.rowMenu.value = { items: [], entry: e, x: -9999, y: -9999 }
    deps.onMenuSelect(key)
  }

  return { entryClick, activateEntry, goUpOne, runDetailAction }
}
