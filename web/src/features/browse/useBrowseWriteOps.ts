// 文件浏览页的写操作:建目录 / 重命名 / 删除(进回收站+撤销) / 移动 / 复制 / 分享目录。
// 弹窗状态由调用方持有(与「弹窗状态」段共用同一批 ref),本模块只负责动作与撤销链。
import { type Ref } from 'vue'
import { useBrowseStore } from '@/stores/browse'
import * as filesApi from '@/api/modules/files'
import { trashList, trashRestore } from '@/api/modules/trash'
import { toast, toastAction } from '@/stores/toast'
import { askConfirm } from '@/lib/confirm'
import { fmtSize } from '@/lib/format'
import type { BrowseBatchApi } from './useBrowseBatch'
import type { AggRow } from './agg'

export function useBrowseWriteOps(deps: {
  store: ReturnType<typeof useBrowseStore>
  railLibs: Ref<{ id: string; name: string; readOnly?: boolean; freeMB?: number }[]>
  dialogs: {
    mkdirOpen: Ref<boolean>
    mkdirName: Ref<string>
    creating: Ref<boolean>
    pendingTarget: Ref<string>
    renameOpen: Ref<boolean>
    renameValue: Ref<string>
    renameVPath: Ref<string>
    renameBusy: Ref<boolean>
    deleteOpen: Ref<boolean>
    deleteList: Ref<string[]>
    pickMode: Ref<'move' | 'copy' | 'mkdir' | 'upload' | 'share' | 'restore' | null>
    shareOpen: Ref<boolean>
    shareTarget: Ref<{ vpath: string; name: string }>
    restoreRows: Ref<AggRow[]>
  }
  /** 回收站恢复到指定目录(聚合动作段实现)。 */
  doRestoreTrash: (rows: AggRow[], dest: string) => Promise<void>
  /** 刷新左栏库列表(建目录后左栏计数要跟上;fresh=true 强制跳过 overview 短缓存)。 */
  loadRailLibs: (fresh?: boolean) => Promise<void>
  /** 打开系统文件选择器(mkdir/upload 模式)。 */
  openFilePicker: () => void
  /** 与视图模板共享同一 batch 状态机(进度条绑定的是视图实例,不能各建一份)。 */
  batchApi: BrowseBatchApi
}) {
  const { withBatchRunning, runPerItem } = deps.batchApi

  async function doMkdir() {
    const name = deps.dialogs.mkdirName.value.trim()
    if (!name || deps.dialogs.creating.value) return
    const target = deps.dialogs.pendingTarget.value
    deps.dialogs.creating.value = true
    try {
      await filesApi.mkdir(target ? `${target.replace(/\/+$/, '')}/${name}` : deps.store.joinPath(name))
      deps.dialogs.mkdirOpen.value = false
      deps.dialogs.mkdirName.value = ''
      deps.dialogs.pendingTarget.value = ''
      toast('已创建文件夹', 'ok')
      await Promise.all([deps.store.refresh(), deps.loadRailLibs()])
    } catch (e) {
      toast(e instanceof Error ? e.message : '创建失败', 'err')
    } finally {
      deps.dialogs.creating.value = false
    }
  }

  async function doRename() {
    // 防重入:Enter 与「确定」几乎同时触发时,两次并发 rename 会打到
    // 已改名的旧路径(404)或把同一名字写两遍。
    if (deps.dialogs.renameBusy.value) return
    const name = deps.dialogs.renameValue.value.trim()
    if (!name || !deps.dialogs.renameVPath.value) return
    deps.dialogs.renameBusy.value = true
    try {
      await filesApi.rename(deps.dialogs.renameVPath.value, name)
      deps.dialogs.renameOpen.value = false
      toast('已重命名', 'ok')
      await deps.store.refresh()
    } catch (e) {
      toast(e instanceof Error ? e.message : '重命名失败', 'err')
    } finally {
      deps.dialogs.renameBusy.value = false
    }
  }

  /** 删除后的「撤销」:按原路径去回收站里找回,恢复到原位置。 */
  async function undoDelete(vpaths: string[]) {
    const norm = (p: string) => p.replace(/\\/g, '/').replace(/\/{2,}/g, '/').replace(/\/$/, '')
    try {
      const items = await trashList('')
      const byPath = new Map(items.map((t) => [norm(t.origPath), t]))
      const byName = new Map<string, (typeof items)[number]>()
      for (const t of items) if (!byName.has(t.name)) byName.set(t.name, t)
      let matched = 0
      let ok = 0
      for (const vp of vpaths) {
        const hit = byPath.get(norm(vp)) ?? byName.get(vp.split('/').pop() || '')
        if (!hit) continue
        matched++
        try {
          await trashRestore(hit.id, hit.libId)
          ok++
        } catch {
          /* 单项失败不影响其余撤销 */
        }
      }
      if (matched === 0) {
        toast('撤销失败:回收站里已经找不到这些条目', 'err')
        return
      }
      if (ok === 0) {
        toast('撤销失败:恢复被服务端拒绝,原目录可能已不存在', 'err')
        return
      }
      toast(ok === vpaths.length ? `已撤销删除:恢复 ${ok} 项` : `已恢复 ${ok}/${vpaths.length} 项`, 'ok')
      await deps.store.refresh()
    } catch (e) {
      toast(e instanceof Error ? e.message : '撤销失败', 'err')
    }
  }

  /** 把一组路径移进回收站(可撤销);批量进度条由 runPerItem 提供。 */
  async function trashPaths(vpaths: string[]) {
    const errs: string[] = []
    await runPerItem('删除', vpaths, (vp) => filesApi.remove(vp), (vp, e) => {
      errs.push(`${vp.split('/').pop()}: ${e instanceof Error ? e.message : '失败'}`)
    })
    await deps.store.refresh()
    if (errs.length === 0) {
      // 已进回收站,给一次撤销机会(撤销 = 从回收站恢复到原位置)。
      toastAction(`已删除 ${vpaths.length} 项(进回收站)`, '撤销', () => undoDelete(vpaths))
    } else {
      toast(errs.slice(0, 3).join(';'), 'err')
    }
  }

  async function doDelete() {
    const list = [...deps.dialogs.deleteList.value]
    deps.dialogs.deleteOpen.value = false
    if (list.length === 0) return
    deps.store.clearSelection()
    deps.dialogs.deleteList.value = []
    await trashPaths(list)
  }

  async function onPickConfirm(dest: string) {
    const mode = deps.dialogs.pickMode.value
    deps.dialogs.pickMode.value = null
    if (!mode || !dest) return
    if (mode === 'mkdir' || mode === 'upload') {
      deps.dialogs.pendingTarget.value = dest
      if (mode === 'mkdir') deps.dialogs.mkdirOpen.value = true
      else deps.openFilePicker()
      return
    }
    if (mode === 'restore') {
      await deps.doRestoreTrash(deps.dialogs.restoreRows.value.slice(), dest)
      deps.dialogs.restoreRows.value = []
      return
    }
    if (mode === 'share') {
      // 分享目录:直接拿所选目录生成链接(文件分享走行菜单「分享」)。
      const segs = dest.split('/').filter(Boolean)
      const libId = segs[0] || ''
      const libName = deps.railLibs.value.find((l) => l.id === libId)?.name || libId
      deps.dialogs.shareTarget.value = { vpath: dest, name: segs.length > 1 ? segs[segs.length - 1] : libName }
      deps.dialogs.shareOpen.value = true
      return
    }
    const vpaths = deps.store.selectedVPaths
    if (vpaths.length === 0) return
    const label = mode === 'move' ? '移动' : '复制'
    const destLibId = dest.split('/')[1] ?? ''
    // 同库内移动不改变占用,其余情况先估算目标库空间
    const needSpace = mode === 'copy' || destLibId !== deps.store.libId
    // 左栏库列表是异步加载 / overview 有 5 秒短缓存:写操作前强制拉一次最新容量,
    // 避免刚打开页面或刚清出空间时仍按旧 freeMB 放行 / 误拦。
    let destLib = deps.railLibs.value.find((l) => l.id === destLibId)
    if (needSpace || !destLib) {
      const prev = destLib
      await deps.loadRailLibs(true)
      destLib = deps.railLibs.value.find((l) => l.id === destLibId) ?? prev
    }
    if (destLib && destLib.readOnly) {
      toast(`「${destLib.name}」是只读存储库,不能写入`, 'err')
      return
    }
    if (needSpace && destLib) {
      let bytes = 0
      let hasDir = false
      for (const e of deps.store.entries) {
        if (!deps.store.selected.has(deps.store.joinPath(e.name))) continue
        if (e.isDir) hasDir = true
        else bytes += e.size
      }
      const free = Math.max(0, (destLib.freeMB ?? 0) * 1024 * 1024)
      if (bytes > 0 && bytes > free) {
        const ok = await askConfirm({
          title: '目标空间可能不足',
          text: `「${destLib.name}」剩余 ${fmtSize(free)},本次至少需要 ${fmtSize(bytes)}${hasDir ? '(未含文件夹)' : ''}。继续可能中途失败。`,
          confirmText: '仍然继续',
          danger: true,
        })
        if (!ok) return
      }
    }
    try {
      const srcDir = deps.store.path
      const newPaths = vpaths.map((vp) => `${dest.replace(/\/+$/, '')}/${vp.split('/').pop() || ''}`)
      const r = await withBatchRunning(`${label} ${vpaths.length} 项`, () =>
        mode === 'move' ? filesApi.move(vpaths, dest) : filesApi.copy(vpaths, dest),
      )
      if (r.errors.length === 0) {
        // 移动/复制此前只有一句 toast,做错了只能手动搬回去;给一步撤销。
        toastAction(`${label}完成:${r.count} 项`, '撤销', () =>
          mode === 'move' ? undoMove(newPaths, srcDir) : undoCopy(newPaths),
        )
      } else toast(`${label}:${r.count} 项成功,${r.errors.length} 项失败`, r.count > 0 ? 'info' : 'err')
      deps.store.clearSelection()
      await deps.store.refresh()
    } catch (e) {
      toast(e instanceof Error ? e.message : '操作失败', 'err')
    }
  }

  /** 撤销移动:把目标目录里的这批条目搬回原目录。 */
  async function undoMove(newPaths: string[], srcDir: string) {
    if (!srcDir) return
    try {
      const r = await filesApi.move(newPaths, srcDir)
      if (r.errors.length) toast(`撤销未完全成功:${r.errors.length} 项仍在原目标目录`, 'err')
      else toast(`已撤销移动:${r.count} 项回到原处`, 'ok')
    } catch (e) {
      toast(e instanceof Error ? e.message : '撤销失败', 'err')
    }
    await deps.store.refresh()
  }

  /** 撤销复制:复制出来的副本删掉(进回收站,想找回还能恢复)。 */
  async function undoCopy(newPaths: string[]) {
    let ok = 0
    let failed = 0
    for (const vp of newPaths) {
      try {
        await filesApi.remove(vp)
        ok++
      } catch {
        failed++
      }
    }
    if (failed) toast(`撤销未完全成功:${ok} 项已删除,${failed} 项失败`, 'err')
    else toast(`已撤销复制:删除了 ${ok} 个副本(在回收站)`, 'ok')
    await deps.store.refresh()
  }

  function onPickOpen(open: boolean) {
    if (open) return
    if (deps.dialogs.pickMode.value === 'mkdir' || deps.dialogs.pickMode.value === 'upload') deps.dialogs.pendingTarget.value = ''
    deps.dialogs.pickMode.value = null
  }

  return {
    doMkdir, doRename, doDelete, trashPaths,
    onPickConfirm, onPickOpen,
  }
}
