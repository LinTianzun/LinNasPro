// 保险箱键盘导航(第6批从 VaultView 抽出,纯搬移无行为变更):
// 条目列表 ↑↓/Home/End/Enter/空格/Delete/Backspace/Ctrl+A/操作键 与 根总览根卡导航。
import { computed, nextTick, type Ref } from 'vue'
import { useHotkeys } from '@/lib/hotkeys'
import type { VaultEntry, VaultRootStat } from '@/api/modules/vault'

interface VaultKeyboardDeps {
  scope: { readonly value: string }
  entries: { readonly value: readonly VaultEntry[] }
  displayEntries: { readonly value: readonly VaultEntry[] }
  vault: { readonly unlocked: boolean; lock: () => unknown }
  loading: { readonly value: boolean }
  isRootOverview: { readonly value: boolean }
  mkdirOpen: Ref<boolean>
  renameOpen: { readonly value: boolean }
  infoOpen: { readonly value: boolean }
  pickOpenVault: { readonly value: boolean }
  chpwOpen: { readonly value: boolean }
  migrateOpen: { readonly value: boolean }
  seriesOpen: { readonly value: boolean }
  delConfirm: Ref<VaultEntry | null>
  menuOpen: { readonly value: boolean }
  player: { readonly open: boolean }
  viewer: { readonly open: boolean }
  cursor: Ref<number>
  sel: Ref<string>
  path: Ref<string>
  inSeries: { readonly value: boolean }
  backToSeries: () => void
  goDirScope: () => void
  load: () => unknown
  enter: (e: VaultEntry) => unknown
  pickRow: (e: VaultEntry, ev?: MouseEvent) => void
  batchDelete: () => unknown
  clearVaultSelection: () => void
  selection: { readonly selected: { readonly value: readonly string[] }; selectAll: () => unknown }
  openPicker: (mode: 'move' | 'copy', e: VaultEntry) => unknown
  exportEntry: (e: VaultEntry) => unknown
  openInfo: (e: VaultEntry) => unknown
  roots: { readonly value: readonly VaultRootStat[] }
  rootCursor: Ref<number>
  selectedRoot: Ref<VaultRootStat | null>
  moveRootSelection: (delta: number) => void
  rootCursorObj: () => VaultRootStat | null
  enterRoot: (r: VaultRootStat) => unknown
  selectRoot: (r: VaultRootStat) => unknown
}

export function useVaultKeyboard(deps: VaultKeyboardDeps) {
  const {
    scope,
    entries,
    displayEntries,
    vault,
    loading,
    isRootOverview,
    mkdirOpen,
    renameOpen,
    infoOpen,
    pickOpenVault,
    chpwOpen,
    migrateOpen,
    seriesOpen,
    delConfirm,
    menuOpen,
    player,
    viewer,
    cursor,
    sel,
    path,
    inSeries,
    backToSeries,
    goDirScope,
    load,
    enter,
    pickRow,
    batchDelete,
    clearVaultSelection,
    selection,
    openPicker,
    exportEntry,
    openInfo,
    roots,
    rootCursor,
    selectedRoot,
    moveRootSelection,
    rootCursorObj,
    enterRoot,
    selectRoot,
  } = deps

  /** 键盘导航的作用集合:目录浏览用 entries,其它范围用 displayEntries。
   *  注意:开关判定也必须看 navEntries,否则在「全部文件 / 系列 / 按类型」下会整页失灵。 */
  const navEntries = computed(() => (scope.value === 'dir' ? entries.value : displayEntries.value))

  const vaultNavEnabled = computed(
    () =>
      vault.unlocked && !loading.value && navEntries.value.length > 0 &&
      !isRootOverview.value &&
      !mkdirOpen.value && !renameOpen.value && !infoOpen.value && !pickOpenVault.value &&
      !chpwOpen.value && !migrateOpen.value && !seriesOpen.value && delConfirm.value === null && !menuOpen.value &&
      !player.open && !viewer.open,
  )

  function moveVaultCursor(delta: number) {
    const list = navEntries.value
    if (list.length === 0) return
    const base = cursor.value < 0 ? (delta > 0 ? -1 : 0) : cursor.value
    cursor.value = Math.max(0, Math.min(base + delta, list.length - 1))
    // 方向键移动 = 选中:右侧详情同步跟进(与单击选中同一口径)。
    const cur = list[cursor.value]
    if (cur) sel.value = cur.path
    void nextTick(() => {
      document.querySelector('.vault .is-cursor')?.scrollIntoView({ block: 'nearest' })
    })
  }

  function vaultCursorEntry(): VaultEntry | null {
    return navEntries.value[cursor.value] ?? null
  }

  function vaultGoUp() {
    if (!path.value) return
    path.value = path.value.includes('/') ? path.value.slice(0, path.value.lastIndexOf('/')) : ''
    void load()
  }

  /** Backspace 语义统一为「返回」,不再与 Delete 一样直接删除。 */
  function vaultNavBack() {
    if (scope.value === 'dir') {
      vaultGoUp()
      return
    }
    if (inSeries.value) {
      backToSeries()
      return
    }
    goDirScope()
  }

  useHotkeys(
    () => ({
      ArrowDown: () => moveVaultCursor(1),
      ArrowUp: () => moveVaultCursor(-1),
      Home: () => moveVaultCursor(-navEntries.value.length),
      End: () => moveVaultCursor(navEntries.value.length),
      Enter: () => {
        const e = vaultCursorEntry()
        if (e) enter(e)
      },
      space: () => {
        const e = vaultCursorEntry()
        // 空格 = 选中(与单击同义:右侧显示详情),不直接打开。
        if (e) pickRow(e)
      },
      Delete: () => {
        if (selection.selected.value.length > 1) void batchDelete()
        else {
          const e = vaultCursorEntry()
          if (e) delConfirm.value = e
        }
      },
      Backspace: () => vaultNavBack(),
      'ctrl+a': () => selection.selectAll(),
      'meta+a': () => selection.selectAll(),
      Escape: () => clearVaultSelection(),
      u: () => vaultGoUp(),
      n: () => {
        mkdirOpen.value = true
      },
      m: () => {
        const e = vaultCursorEntry()
        if (e) void openPicker('move', e)
      },
      l: () => vault.lock(),
      e: () => {
        const e = vaultCursorEntry()
        if (e && !e.isDir) void exportEntry(e)
      },
      d: () => {
        const e = vaultCursorEntry()
        if (e) void openInfo(e)
      },
    }),
    { enabled: () => vaultNavEnabled.value },
  )

  // 根层(存储库总览)键盘:方向键在根卡间移动选中、Enter 进入、空格选中、Esc 取消选中。
  // 与内部条目互斥(vaultNavEnabled 已排除 isRootOverview),同一按键不会同时动两处光标。
  const rootNavEnabled = computed(
    () =>
      isRootOverview.value && vault.unlocked && !loading.value &&
      !mkdirOpen.value && !renameOpen.value && !infoOpen.value && !pickOpenVault.value &&
      !chpwOpen.value && !migrateOpen.value && !seriesOpen.value && delConfirm.value === null && !menuOpen.value &&
      !player.open && !viewer.open,
  )

  useHotkeys(
    () => ({
      ArrowDown: () => moveRootSelection(1),
      ArrowUp: () => moveRootSelection(-1),
      Home: () => {
        rootCursor.value = 0
        selectedRoot.value = roots.value[0] ?? null
      },
      End: () => {
        rootCursor.value = roots.value.length - 1
        selectedRoot.value = roots.value[roots.value.length - 1] ?? null
      },
      Enter: () => {
        const r = rootCursorObj()
        if (r) enterRoot(r)
      },
      space: () => {
        // 空格 = 选中(显示右侧详情),不进入。
        const r = rootCursorObj() ?? roots.value[0]
        if (r) selectRoot(r)
      },
      Escape: () => {
        selectedRoot.value = null
        rootCursor.value = -1
      },
    }),
    { enabled: () => rootNavEnabled.value },
  )
}