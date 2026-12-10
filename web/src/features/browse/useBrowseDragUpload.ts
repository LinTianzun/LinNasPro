// 文件浏览页的拖拽:内部拖拽移动(条目→目录/左栏落点)+ 拖入上传(系统文件拖进浏览区)。
// 内部拖拽移动读 application/x-linnaspro-vpaths;外部文件拖入由整窗处理,两者靠 MIME 区分。
import * as filesApi from '@/api/modules/files'
import { favoritesAdd } from '@/api/modules/favorites'
import { toast } from '@/stores/toast'
import { askConfirm } from '@/lib/confirm'
import { onBeforeUnmount } from 'vue'
import { useUploadStore } from '@/stores/upload'
import { useBrowseStore } from '@/stores/browse'
import type { Ref } from 'vue'

export function useBrowseDragUpload(deps: {
  store: ReturnType<typeof useBrowseStore>
  railLibs: Ref<{ id: string; name: string; readOnly?: boolean; offline?: boolean }[]>
  /** 当前聚合范围(用于拖入收藏后刷新)。 */
  getAggScope: () => string | null
  /** 聚合范围数据变化(拖入收藏后强制重载)。 */
  onAggChanged: () => void
  /** 重算左栏/页头计数。 */
  scheduleCounts: () => void
  /** 移入回收站(带撤销,来自 useBrowseWriteOps)。 */
  trashPaths: (vpaths: string[]) => Promise<void>
  /** 上传入口(同名冲突在内部处理)。 */
  requestUpload: (files: File[], targetDir: string) => void
}) {
  const up = useUploadStore()

  function onDropTo(vpath: string, e: DragEvent) {
    const raw = e.dataTransfer?.getData('application/x-linnaspro-vpaths')
    if (!raw) return // 外部文件拖入由整窗处理
    try {
      const vpaths = JSON.parse(raw) as string[]
      const self = vpaths.some((v) => vpath.startsWith(v + '/') || v === vpath)
      if (self) return
      void filesApi
        .move(vpaths, vpath)
        .then((r) => {
          if (r.errors.length === 0) toast(`已移动 ${r.count} 项`, 'ok')
          else toast(`移动:${r.count} 成功 / ${r.errors.length} 失败`, r.count > 0 ? 'info' : 'err')
          void deps.store.refresh()
        })
        .catch((err) => toast(err instanceof Error ? err.message : '移动失败', 'err'))
    } catch {
      /* 忽略非法数据 */
    }
  }

  /** 左栏拖拽落点:库 → 移到该库根,收藏 → 加入收藏,回收站 → 确认后进回收站。 */
  async function onRailDrop({ key, event }: { key: string; event: DragEvent }) {
    const raw = event.dataTransfer?.getData('application/x-linnaspro-vpaths')
    if (!raw) return
    let vpaths: string[] = []
    try {
      const parsed = JSON.parse(raw) as unknown
      if (Array.isArray(parsed)) vpaths = parsed.filter((v): v is string => typeof v === 'string' && !!v)
    } catch {
      return
    }
    if (!vpaths.length) return

    if (key.startsWith('lib:')) {
      const libId = key.slice(4)
      const lib = deps.railLibs.value.find((l) => l.id === libId)
      const libName = lib?.name || libId
      if (lib?.offline) {
        toast(`「${libName}」当前离线,不能移入`, 'err')
        return
      }
      const dest = `/${libId}`
      if (deps.store.libId === libId && deps.store.path === dest) {
        toast(`已经在「${libName}」根目录`, 'info')
        return
      }
      if (vpaths.some((v) => dest === v || dest.startsWith(v + '/'))) {
        toast('不能移动到自身的子目录', 'err')
        return
      }
      try {
        const r = await filesApi.move(vpaths, dest)
        if (r.errors.length === 0) toast(`已移动 ${r.count} 项到「${libName}」`, 'ok')
        else toast(`移动:${r.count} 项成功,${r.errors.length} 项失败`, r.count > 0 ? 'info' : 'err')
        await deps.store.refresh()
        deps.scheduleCounts()
      } catch (e) {
        toast(e instanceof Error ? e.message : '移动失败', 'err')
      }
      return
    }

    if (key === 'favorites') {
      let ok = 0
      for (const vp of vpaths) {
        try {
          await favoritesAdd(vp)
          ok++
        } catch {
          /* 单条失败不影响其它 */
        }
      }
      toast(ok ? `已收藏 ${ok} 项` : '收藏失败', ok ? 'ok' : 'err')
      if (deps.getAggScope() === 'favorites') deps.onAggChanged()
      deps.scheduleCounts()
      return
    }

    if (key === 'trash') {
      const yes = await askConfirm({
        title: `把 ${vpaths.length} 项移到回收站?`,
        text: '可以在回收站里恢复,也可以彻底删除。',
        confirmText: '移入回收站',
        danger: true,
      })
      if (!yes) return
      await deps.trashPaths(vpaths)
      deps.scheduleCounts()
    }
  }

  // ---------- 拖入上传(仅限文件浏览区域,内部拖拽移动不触发) ----------
  let dragDepth = 0
  function isInternalDrag(e: DragEvent): boolean {
    return Array.from(e.dataTransfer?.types ?? []).includes('application/x-linnaspro-vpaths')
  }
  function hasFiles(e: DragEvent): boolean {
    return Array.from(e.dataTransfer?.types ?? []).includes('Files')
  }
  function onDragEnter(e: DragEvent) {
    if (!hasFiles(e) || isInternalDrag(e)) return
    dragDepth++
    up.setDrop(true)
  }
  function onDragLeave() {
    dragDepth = Math.max(0, dragDepth - 1)
    if (dragDepth === 0) up.setDrop(false)
  }
  function onDragOver(e: DragEvent) {
    if (!hasFiles(e) || isInternalDrag(e)) return
    e.preventDefault()
  }
  function onDrop(e: DragEvent) {
    if (isInternalDrag(e)) return // 内部拖拽移动由 FileEntry 的 drop-on 处理
    e.preventDefault()
    dragDepth = 0
    up.setDrop(false)
    const fs = e.dataTransfer?.files
    if (fs && fs.length > 0 && deps.store.path && !deps.store.readonly) {
      deps.requestUpload(Array.from(fs), deps.store.path)
    }
  }
  onBeforeUnmount(() => up.setDrop(false))

  return { onDropTo, onRailDrop, onDragEnter, onDragLeave, onDragOver, onDrop, isInternalDrag }
}
