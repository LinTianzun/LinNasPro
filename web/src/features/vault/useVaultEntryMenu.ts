// 保险箱条目操作菜单:菜单定位打开、重命名(防重入)、信息弹窗、移入/复制目录选择器
// 与菜单动作分发(打开/下载/zip/改名/移动/复制/导出/加入系列/移出/排序/详情/删除)。
// 删除确认(delConfirm)与系列动作函数由调用方注入。
import { ref } from 'vue'
import { vaultCopyAsync, vaultInfo, vaultLs, vaultMoveAsync, vaultRename, vaultRoots } from '@/api/modules/vault'
import { vaultZipUrl } from '@/api/modules/vault'
import { toast } from '@/stores/toast'
import type { VaultEntry, VaultInfo, VaultRootStat } from '@/api/modules/vault'

export function useVaultEntryMenu(deps: {
  vault: { vt: string | null; startImportPoll?: (taskId: string, label: string) => Promise<unknown> }
  /** 菜单动作:进入目录(父组件导航)。 */
  enter: (e: VaultEntry) => void
  /** 菜单动作:导出条目(父组件)。 */
  exportEntry: (e: VaultEntry) => void
  /** 菜单动作:加入系列(useSeriesCrud)。 */
  openAddSeries: (e: VaultEntry) => void
  /** 菜单动作:移出系列(useSeriesEntries)。 */
  removeFromSeries: (e: VaultEntry) => void | Promise<void>
  /** 菜单动作:系列内上移/下移(useSeriesEntries)。 */
  moveSeriesEntry: (e: VaultEntry, delta: number) => void | Promise<void>
  /** 菜单动作:删除确认目标(父组件持有 ref)。 */
  delConfirm: { value: VaultEntry | null }
  /** 目录选择确认后重载当前目录。 */
  load: () => void | Promise<void>
  rawUrl: (vt: string, path: string, download?: boolean) => string
}) {
  const menuFor = ref<VaultEntry | null>(null)
  const menuOpen = ref(false)
  const menuPos = ref({ x: 0, y: 0 })
  function openMenu(e: VaultEntry, ev: MouseEvent) {
    menuPos.value = { x: Math.min(ev.clientX, window.innerWidth - 170), y: Math.min(ev.clientY, window.innerHeight - 280) }
    menuFor.value = e
    menuOpen.value = true
  }

  const renameOpen = ref(false)
  const renameValue = ref('')
  const renameBusy = ref(false)
  async function doRename() {
    // 防重入:Enter 与「确定」连点会并发两次重命名,第二次打到旧路径(404)。
    if (renameBusy.value || !deps.vault.vt) return
    const e = menuFor.value
    const name = renameValue.value.trim()
    if (!e || !name) return
    renameBusy.value = true
    try {
      await vaultRename(deps.vault.vt, e.path, name)
      renameOpen.value = false
      toast('已重命名', 'ok')
      await deps.load()
    } catch (err) {
      toast(err instanceof Error ? err.message : '重命名失败', 'err')
    } finally {
      renameBusy.value = false
    }
  }

  const infoOpen = ref(false)
  const infoData = ref<VaultInfo | null>(null)
  async function openInfo(e: VaultEntry) {
    if (!deps.vault.vt) return
    infoOpen.value = true
    infoData.value = null
    try {
      infoData.value = await vaultInfo(deps.vault.vt, e.path)
    } catch {
      infoData.value = null
    }
  }

  const pickMode = ref<'move' | 'copy' | null>(null)
  const pickPaths = ref<string[]>([])
  const pickDir = ref('')
  const pickDirs = ref<VaultEntry[]>([])
  const pickRoots = ref<VaultRootStat[]>([])
  const pickLoading = ref(false)
  const pickOpenVault = ref(false)

  async function loadPickRoots() {
    if (!deps.vault.vt) return
    try {
      pickRoots.value = (await vaultRoots(deps.vault.vt)).roots
    } catch {
      pickRoots.value = []
    }
  }

  async function openPickerPaths(mode: 'move' | 'copy', paths: string[]) {
    pickMode.value = mode
    pickPaths.value = [...paths]
    pickDir.value = ''
    pickOpenVault.value = true
    void loadPickRoots()
    await loadPickDirs()
  }

  async function openPicker(mode: 'move' | 'copy', e: VaultEntry) {
    await openPickerPaths(mode, [e.path])
  }
  async function loadPickDirs() {
    if (!deps.vault.vt) return
    pickLoading.value = true
    try {
      pickDirs.value = (await vaultLs(deps.vault.vt, pickDir.value)).filter((x) => x.isDir)
    } catch {
      pickDirs.value = []
    } finally {
      pickLoading.value = false
    }
  }
  function pickEnter(d: VaultEntry) {
    pickDir.value = d.path
    void loadPickDirs()
  }
  /** 跨存储库快捷入口:直接把目标设为某个存储库保险箱的根。 */
  function pickRootTarget(r: VaultRootStat) {
    pickDir.value = r.id ? `lib:${r.id}` : ''
    void loadPickDirs()
  }
  function pickUp() {
    pickDir.value = pickDir.value.includes('/') ? pickDir.value.slice(0, pickDir.value.lastIndexOf('/')) : ''
    void loadPickDirs()
  }
  async function confirmPick() {
    if (!pickMode.value || pickPaths.value.length === 0 || !deps.vault.vt) return
    const mode = pickMode.value
    const count = pickPaths.value.length
    try {
      const fn = mode === 'move' ? vaultMoveAsync : vaultCopyAsync
      const r = await fn(deps.vault.vt, pickPaths.value, pickDir.value)
      if (r.async && r.taskId) {
        pickOpenVault.value = false
        await deps.vault.startImportPoll?.(r.taskId, `${mode === 'move' ? '移动保险箱' : '复制保险箱'}(${count} 项)`)
      } else {
        if (r.errors?.length) toast(r.errors[0], 'err')
        else toast(mode === 'move' ? '已移动' : '已复制', 'ok')
        pickOpenVault.value = false
      }
      await deps.load()
    } catch (err) {
      toast(err instanceof Error ? err.message : '操作失败', 'err')
    }
  }

  function menuSelect(key: string) {
    const e = menuFor.value
    menuOpen.value = false
    if (!e) return
    switch (key) {
      case 'open':
        deps.enter(e)
        break
      case 'download':
        if (!e.isDir) location.href = deps.rawUrl(deps.vault.vt ?? '', e.path, true)
        break
      case 'zip':
        location.href = vaultZipUrl(deps.vault.vt ?? '', [e.path], e.name)
        break
      case 'rename':
        renameValue.value = e.name
        renameOpen.value = true
        break
      case 'move':
        void openPicker('move', e)
        break
      case 'copy':
        void openPicker('copy', e)
        break
      case 'export':
        if (!e.isDir) deps.exportEntry(e)
        break
      case 'series':
        deps.openAddSeries(e)
        break
      case 'unseries':
        void deps.removeFromSeries(e)
        break
      case 's-up':
        void deps.moveSeriesEntry(e, -1)
        break
      case 's-down':
        void deps.moveSeriesEntry(e, 1)
        break
      case 'info':
        void openInfo(e)
        break
      case 'delete':
        deps.delConfirm.value = e
        break
    }
  }

  return {
    menuFor, menuOpen, menuPos, openMenu,
    renameOpen, renameValue, renameBusy, doRename,
    infoOpen, infoData, openInfo,
    pickMode, pickPaths, pickDir, pickDirs, pickRoots, pickLoading, pickOpenVault,
    openPicker, openPickerPaths, loadPickDirs, pickEnter, pickRootTarget, pickUp, confirmPick,
    menuSelect,
  }
}
