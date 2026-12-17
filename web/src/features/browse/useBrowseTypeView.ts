// 跨库「按类型」视图:从 BrowseView 拆出的类型全览(2026-12-17,纯重构)。
// 状态 / 分页 / 键盘导航都在这里;滚动容器与虚拟窗口仍由宿主(BrowseView)持有。
import { computed, nextTick, watch, type Ref } from 'vue'
import { fileKind } from '@/lib/format'
import { useHotkeys } from '@/lib/hotkeys'
import * as filesApi from '@/api/modules/files'
import type { KindHit, LsEntry } from '@/api/modules/files'
import type { OverviewResp } from '@/api/modules/storage'
import type { useBrowseStore } from '@/stores/browse'
import type { useImageViewerStore, usePlayerStore } from '@/stores/player'
import { toast } from '@/stores/toast'

type RailLib = OverviewResp['libs'][number]

export function useBrowseTypeView(deps: {
  route: { query: Record<string, unknown> }
  store: ReturnType<typeof useBrowseStore>
  railLibs: Ref<RailLib[]>
  typeKind: Ref<string>
  typeItems: Ref<KindHit[]>
  typeTotal: Ref<number>
  typeLoading: Ref<boolean>
  typeRow: Ref<KindHit | null>
  detailLib: Ref<RailLib | null>
  detailEntry: Ref<LsEntry | null>
  viewer: ReturnType<typeof useImageViewerStore>
  player: ReturnType<typeof usePlayerStore>
  mainRef: Ref<HTMLElement | null>
  scrollTop: Ref<number>
  viewH: Ref<number>
  typeVirtualOn: { value: boolean }
  typeCols: Ref<number>
  typeItemH: Ref<number>
  comboDrill: { value: unknown }
  anyDialogOpen: () => boolean
  onMainScroll: () => void
}) {
  const {
    route, store, railLibs, typeKind, typeItems, typeTotal, typeLoading, typeRow,
    detailLib, detailEntry, viewer, player, mainRef, scrollTop, viewH, typeVirtualOn,
    typeCols, typeItemH, comboDrill, anyDialogOpen, onMainScroll,
  } = deps

  // ---------- 跨库按类型 ----------
  async function loadType(kind: string, append = false) {
    typeLoading.value = true
    try {
      const res = await filesApi.filesByKind(kind, {
        limit: 80,
        offset: append ? typeItems.value.length : 0,
      })
      typeItems.value = append ? [...typeItems.value, ...res.items] : res.items
      typeTotal.value = res.total
    } catch (e) {
      if (!append) {
        typeItems.value = []
        typeTotal.value = 0
      }
      toast((e as Error).message || '跨库类型查询失败', 'err')
    } finally {
      typeLoading.value = false
    }
  }

  let typeScrollLoadTimer: number | undefined
  function clearTypeScrollLoad() {
    if (typeScrollLoadTimer !== undefined) window.clearTimeout(typeScrollLoadTimer)
    typeScrollLoadTimer = undefined
  }
  /** 按类型页滚动到底自动追加下一页;按钮仍保留,手动/触屏都可用。 */
  function onMainScrollWithTypeLoad() {
    onMainScroll()
    if (!typeKind.value || typeLoading.value || !typeTotal.value || typeItems.value.length >= typeTotal.value) return
    const el = mainRef.value
    if (!el || el.scrollTop + el.clientHeight < el.scrollHeight - 240) return
    const kind = typeKind.value
    clearTypeScrollLoad()
    typeScrollLoadTimer = window.setTimeout(() => {
      typeScrollLoadTimer = undefined
      if (typeKind.value === kind && !typeLoading.value && typeItems.value.length < typeTotal.value) {
        void loadType(kind, true)
      }
    }, 120)
  }

  function openTypeScope(kind: string) {
    store.clearSelection()
    clearTypeScrollLoad()
    typeKind.value = kind
    typeRow.value = null
    detailLib.value = null
    detailEntry.value = null
    typeItems.value = []
    typeTotal.value = 0
    void loadType(kind)
  }

  function onTypeRowSelect(vpath: string) {
    typeRow.value = typeItems.value.find((x) => x.vpath === vpath) ?? null
  }

  function activateTypeRow(h: KindHit) {
    const kind = fileKind(h.name)
    const list = [{ path: h.vpath, name: h.name }]
    if (kind === 'image') {
      viewer.show(list, 0)
    } else if (kind === 'video' || kind === 'audio') {
      player.play(list, 0, kind === 'audio' ? 'audio' : 'video')
    } else {
      toast('该类型暂不支持在线预览，可在所在存储库中下载', 'info')
    }
  }

  // 跳到该文件所在的存储库目录,继续用普通浏览/下载
  function revealTypeRow(h: KindHit) {
    const lib = railLibs.value.find((x) => x.id === h.libId)
    if (!lib) return
    typeKind.value = ''
    typeRow.value = null
    const dir = h.dir.replace(new RegExp('^/' + h.libId), '') || '/'
    void store.open(lib.id, lib.name, dir)
  }

  // ---------- 按类型页键盘导航(与聚合范围同一套手感) ----------
  // 类型页此前只能鼠标点:上下键/回车在这里是空操作,而它和聚合范围长得几乎一样。
  const typeNavEnabled = computed(
    () =>
      !!typeKind.value && typeItems.value.length > 0 && !typeLoading.value &&
      !anyDialogOpen() && !player.open && !viewer.open && !comboDrill.value,
  )
  /** 让类型页第 i 项进入可视区:虚拟化后目标行可能还没渲染,先按行高把它滚进窗口。 */
  function ensureTypeRendered(i: number): void {
    const el = mainRef.value
    if (!el || !typeVirtualOn.value || i < 0) return
    const row = store.mode === 'grid' ? Math.floor(i / typeCols.value) : i
    const top = row * typeItemH.value
    const view = el.clientHeight || viewH.value
    if (top < el.scrollTop) el.scrollTop = Math.max(0, top - typeItemH.value)
    else if (top + typeItemH.value > el.scrollTop + view) el.scrollTop = top + typeItemH.value - view + typeItemH.value
    scrollTop.value = el.scrollTop
  }
  function scrollTypeCursorIntoView(vpath: string): void {
    void nextTick(() => {
      const cell = Array.from(document.querySelectorAll<HTMLElement>('[data-type-vpath]')).find(
        (el) => el.dataset.typeVpath === vpath,
      )
      cell?.scrollIntoView({ block: 'nearest' })
    })
  }
  function setTypeCursor(index: number): void {
    const rows = typeItems.value
    if (!rows.length) return
    const next = Math.max(0, Math.min(index, rows.length - 1))
    typeRow.value = rows[next]
    ensureTypeRendered(next)
    scrollTypeCursorIntoView(rows[next].vpath)
  }
  function moveTypeCursor(delta: number): void {
    const rows = typeItems.value
    if (!rows.length) return
    const cur = typeRow.value ? rows.findIndex((h) => h.vpath === typeRow.value?.vpath) : -1
    if (cur < 0) {
      setTypeCursor(delta > 0 ? 0 : rows.length - 1)
      return
    }
    const next = cur + delta
    if (next < 0 || next >= rows.length) return
    setTypeCursor(next)
  }
  useHotkeys(
    () => ({
      ArrowDown: () => moveTypeCursor(1),
      ArrowUp: () => moveTypeCursor(-1),
      Home: () => setTypeCursor(0),
      End: () => setTypeCursor(typeItems.value.length - 1),
      Enter: () => { if (typeRow.value) activateTypeRow(typeRow.value) },
    }),
    { enabled: () => typeNavEnabled.value },
  )

  // 地址栏 scope=type:xxx 时直接进跨库类型视图(可分享、刷新保持)
  watch(
    () => route.query.scope as string,
    (scope) => {
      const s2 = scope ?? ''
      const kind = s2.replace(/^type:/, '')
      if (s2.startsWith('type:') && kind && kind !== typeKind.value) {
        openTypeScope(kind)
      } else if (!s2.startsWith('type:') && typeKind.value) {
        typeKind.value = ''
        typeRow.value = null
      }
    },
    { immediate: true },
  )

  return {
    loadType, clearTypeScrollLoad, onMainScrollWithTypeLoad, openTypeScope, onTypeRowSelect,
    activateTypeRow, revealTypeRow, typeNavEnabled, ensureTypeRendered, scrollTypeCursorIntoView,
    setTypeCursor, moveTypeCursor,
  }
}
