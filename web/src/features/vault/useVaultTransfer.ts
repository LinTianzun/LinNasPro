import { computed, ref, watch, type Ref } from 'vue'
import { toast } from '@/stores/toast'
import { askConfirm } from '@/lib/confirm'
import { vaultDeletePaths, vaultUpload, vaultExportAsync, type VaultEntry } from '@/api/modules/vault'
import { vaultImportAsync } from '@/api/modules/vault'
import * as filesApi from '@/api/modules/files'

/**
 * 保险箱「数据进出」流:重复文件扫描定位/去重、从存储库导入加密、本地上传、导出到存储库。
 * 纯逻辑拆分(第5批):VaultView 只留弹窗 ref 的模板绑定,这里持有实现并全部导出。
 */
export function useVaultTransfer(deps: {
  vault: { vt: string; startImportPoll: (taskId: string, label: string) => Promise<{ state?: string; errors?: string[] } | null> }
  scope: Ref<string>
  path: Ref<string>
  sel: Ref<string>
  dirReturn: Ref<{ scope: string; path: string } | null>
  flat: Ref<unknown[]>
  load: () => Promise<void>
  loadFlat: (reset?: boolean) => Promise<void>
  exportItem: Ref<VaultEntry | null>
  exportBatch: Ref<VaultEntry[] | null>
  pickOpen: Ref<boolean>
  fileInput: Ref<HTMLInputElement | null>
}) {
  const {
    vault, scope, path, sel, dirReturn, flat,
    load, loadFlat,
    exportItem, exportBatch, pickOpen, fileInput,
  } = deps

  // ---------- 重复文件扫描 ----------
  const dupOpen = ref(false)

  /** 定位到重复文件所在目录并选中不了(仅跳目录,足够找到文件) */
  async function revealDup(pth: string) {
    const i = pth.lastIndexOf('/')
    const dir = i > 0 ? pth.slice(0, i) : ''
    dupOpen.value = false
    dirReturn.value = { scope: scope.value, path: path.value }
    scope.value = 'dir'
    path.value = dir
    sel.value = pth
    await load()
  }

  /** 删除一组里多余的副本:先二次确认,再批量提交;保险箱删除不进回收站。 */
  async function dedupePaths(paths: string[]) {
    if (!paths.length) return
    const ok = await askConfirm({
      title: '删除重复副本',
      text: `将永久删除 ${paths.length} 个多余副本，每组保留第一份。保险箱删除不进回收站，无法恢复。`,
      confirmText: '删除副本',
      danger: true,
    })
    if (!ok) return
    try {
      const r = await vaultDeletePaths(vault.vt, paths)
      if (r.count < paths.length) {
        toast(`已删除 ${r.count} 个，${paths.length - r.count} 个失败`, 'err')
      } else {
        toast(`已删除 ${paths.length} 个多余副本`, 'ok')
      }
    } catch (e) {
      toast(e instanceof Error ? e.message : '删除失败', 'err')
    }
    await load()
    if (scope.value !== 'dir' && !flat.value.length) void loadFlat()
  }

  // ---------- 从存储库导入加密 ----------
  const importOpen = ref(false)
  const importPickOpen = ref(false)
  const importSrc = ref('')
  const importDest = ref('')
  const importEntries = ref<{ name: string; isDir: boolean; size: number }[]>([])
  const importChosen = ref<string[]>([])
  const importLoading = ref(false)
  const importBusy = ref(false)
  const importAll = computed(() => importEntries.value.length > 0 && importChosen.value.length === importEntries.value.length)

  function openImportFromLib() {
    importSrc.value = ''
    // 默认导入到「当前所在的保险箱目录」,而不是永远落到最外层根目录。
    syncImportDestToCurrent()
    importEntries.value = []
    importChosen.value = []
    importOpen.value = true
  }

  async function onImportSrcChosen(vpath: string) {
    importPickOpen.value = false
    importSrc.value = vpath
    importLoading.value = true
    try {
      const r = await filesApi.ls(vpath)
      importEntries.value = r.entries.map((e) => ({ name: e.name, isDir: e.isDir, size: e.size }))
      importChosen.value = importEntries.value.filter((e) => !e.isDir).map((e) => e.name)
    } catch {
      importEntries.value = []
      toast('目录读取失败', 'err')
    } finally {
      importLoading.value = false
    }
  }

  function toggleImportAll() {
    importChosen.value = importAll.value ? [] : importEntries.value.map((e) => e.name)
  }

  function toggleImportOne(name: string) {
    const i = importChosen.value.indexOf(name)
    if (i >= 0) importChosen.value.splice(i, 1)
    else importChosen.value.push(name)
  }

  /** 随手把导入目标同步成当前目录;用户手动改过(输入框编辑)就不再覆盖。 */
  function syncImportDestToCurrent() {
    importDest.value = path.value
  }
  const importDestEdited = ref(false)
  watch(importDest, (v) => {
    if (v !== path.value) importDestEdited.value = true
  })

  async function startImportFromLib() {
    if (!importChosen.value.length) return
    importBusy.value = true
    try {
      const chosen = importEntries.value.filter((e) => importChosen.value.includes(e.name))
      const vpaths = chosen.map((e) => `${importSrc.value}/${e.name}`)
      const r = await vaultImportAsync(vault.vt, vpaths, importDest.value.trim().replace(/^\/+/, ''))
      if (r.async && r.taskId) {
        importOpen.value = false
        await vault.startImportPoll(r.taskId, `导入加密(${vpaths.length} 项)`)
        toast(`已提交导入 ${vpaths.length} 项`, 'ok')
      } else {
        toast(`已导入 ${r.count} 项`, 'ok')
        importOpen.value = false
        await load()
      }
    } catch (e) {
      toast(e instanceof Error ? e.message : '导入失败', 'err')
    } finally {
      importBusy.value = false
    }
  }

  function pickFiles() {
    fileInput.value?.click()
  }
  async function onFilesChosen(ev: Event) {
    const input = ev.target as HTMLInputElement
    const files = Array.from(input.files ?? [])
    input.value = ''
    if (files.length === 0) return
    let ok = 0
    for (const f of files) {
      try {
        await vaultUpload(vault.vt, path.value, f.name, f)
        ok++
      } catch (e) {
        toast(`${f.name}:${e instanceof Error ? e.message : '上传失败'}`, 'err')
      }
    }
    if (ok > 0) toast(`已上传 ${ok} 个文件`, 'ok')
    await load()
  }

  async function exportEntry(e: VaultEntry) {
    // 导出:选目标库目录(FolderPickModal 复用)
    exportItem.value = e
    pickOpen.value = true
  }

  async function onExportConfirm(dest: string) {
    const one = exportItem.value
    const many = exportBatch.value
    pickOpen.value = false
    const items = many ?? (one ? [one] : [])
    exportBatch.value = null
    if (!items.length) return
    try {
      const r = await vaultExportAsync(vault.vt, items.map((e) => e.path), items.map((e) => e.name), dest)
      if (r.async && r.taskId) {
        const last = await vault.startImportPoll(r.taskId, `导出保险箱(${items.length} 项)`)
        if (last?.state === 'done') toast(`已导出 ${items.length} 项到 ${dest}`, 'ok')
        else if (last?.state === 'failed' || last?.state === 'canceled')
          toast(`导出 ${items.length} 项失败:${last.errors?.[0] ?? ''}`, 'err')
        await load()
      } else if (!r.errors?.length) toast(`已导出 ${items.length} 项到 ${dest}`, 'ok')
      else toast(`导出 ${items.length} 项:${r.errors.length} 项失败 · ${r.errors[0] ?? ''}`, 'err')
    } catch (err) {
      toast(err instanceof Error ? err.message : '导出失败', 'err')
    }
  }

  return {
    dupOpen, revealDup, dedupePaths,
    importOpen, importPickOpen, importSrc, importDest, importEntries, importChosen, importLoading, importBusy, importAll,
    openImportFromLib, onImportSrcChosen, toggleImportAll, toggleImportOne, syncImportDestToCurrent, importDestEdited, startImportFromLib,
    pickFiles, onFilesChosen, exportEntry, onExportConfirm,
  }
}
