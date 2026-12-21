// 我的文件目录键盘导航 / Ctrl+L 跳转快捷键 / 列头排序切换(第6批从 BrowseView 抽出,纯搬移无行为变更)
import { computed, type Ref } from 'vue'
import { useHotkeys } from '@/lib/hotkeys'
import type { LsEntry } from '@/api/modules/files'
import type { useBrowseStore, SortKey } from '@/stores/browse'
import { nextCursorIndex, cursorRange } from './browseMath'

type BrowseStore = ReturnType<typeof useBrowseStore>

interface BrowseKeyboardDeps {
  store: BrowseStore
  aggScope: { readonly value: unknown }
  typeKind: Ref<string>
  cursor: Ref<number>
  anchor: Ref<number>
  player: { readonly open: boolean }
  viewer: { readonly open: boolean }
  anyDialogOpen: () => boolean
  ensureRendered: (i: number) => void
  activateEntry: (e: LsEntry) => unknown
  beginRename: (name: string, vpath: string) => void
  goUp: () => unknown
  openMkdir: () => unknown
  openJump: () => unknown
}

export function useBrowseKeyboard(deps: BrowseKeyboardDeps) {
  const {
    store,
    aggScope,
    typeKind,
    cursor,
    anchor,
    player,
    viewer,
    anyDialogOpen,
    ensureRendered,
    activateEntry,
    beginRename,
    goUp,
    openMkdir,
    openJump,
  } = deps

  const navEnabled = computed(
    () =>
      !aggScope.value && !typeKind.value &&
      !store.loading && store.viewEntries.length > 0 && !anyDialogOpen() &&
      !player.open && !viewer.open,
  )

  function moveCursor(delta: number, extend = false) {
    const list = store.viewEntries
    if (list.length === 0) return
    const next = nextCursorIndex({ cursor: cursor.value, delta, count: list.length })
    ensureRendered(next)
    cursor.value = next
    if (!extend) {
      anchor.value = next
      return
    }
    if (anchor.value < 0) anchor.value = next
    store.clearSelection()
    const { from, to } = cursorRange(anchor.value, next)
    for (let k = from; k <= to; k++) store.selected.add(store.joinPath(list[k].name))
  }

  function setCursorAt(i: number, extend = false) {
    const list = store.viewEntries
    if (list.length === 0) return
    const next = Math.max(0, Math.min(i, list.length - 1))
    ensureRendered(next)
    if (extend) {
      moveCursor(next - cursor.value, true)
      return
    }
    cursor.value = next
    anchor.value = next
  }

  function cursorEntry(): LsEntry | null {
    return store.viewEntries[cursor.value] ?? null
  }

  function previewCursor() {
    const e = cursorEntry()
    if (e) activateEntry(e)
  }

  function renameCursor() {
    if (store.readonly) return
    const e = cursorEntry()
    if (!e) return
    beginRename(e.name, store.joinPath(e.name))
  }

  useHotkeys(
    () => ({
      ArrowDown: (e) => moveCursor(1, e.shiftKey),
      ArrowUp: (e) => moveCursor(-1, e.shiftKey),
      Home: (e) => setCursorAt(0, e.shiftKey),
      End: (e) => setCursorAt(store.viewEntries.length - 1, e.shiftKey),
      PageDown: (e) => moveCursor(10, e.shiftKey),
      PageUp: (e) => moveCursor(-10, e.shiftKey),
      'alt+ArrowLeft': () => goUp(),
      space: () => previewCursor(),
      u: () => goUp(),
      n: () => openMkdir(),
      r: () => renameCursor(),
      v: () => store.setPrefs({ mode: store.mode === 'list' ? 'grid' : 'list' }),
      'ctrl+a': () => store.toggleSelectAll(),
    }),
    { enabled: () => navEnabled.value },
  )

  // Ctrl+L 在空目录 / 聚合范围里也要可用,所以不跟着 navEnabled 走。
  useHotkeys(
    () => ({
      'ctrl+l': () => openJump(),
    }),
    { enabled: () => !anyDialogOpen() && !player.open && !viewer.open },
  )

  // ---------- 排序(列头与工具栏共用同一份状态) ----------
  /**
   * 点击列头:同一列切方向,换列时给默认方向
   *(名称按 A→Z,大小/时间按「大/新在前」,符合文件管理器习惯)。
   */
  function toggleSort(key: SortKey) {
    if (store.sortKey === key) {
      store.setPrefs({ sortDir: store.sortDir === 'asc' ? 'desc' : 'asc' })
      return
    }
    store.setPrefs({ sortKey: key, sortDir: key === 'name' ? 'asc' : 'desc' })
  }

  return { navEnabled, moveCursor, setCursorAt, cursorEntry, previewCursor, renameCursor, toggleSort }
}