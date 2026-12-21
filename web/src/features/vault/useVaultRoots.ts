// 保险箱最外层「存储库总览」:根列表 / 选中态 / 根卡键盘导航 / 容量文案。
// 从 VaultView.vue 拆出(2026-12-21,纯重构),进入与返回仍由视图负责(涉及目录、选择与查询重置)。
import { computed, nextTick, ref, type Ref } from 'vue'
import { vaultRoots, type VaultRootStat } from '@/api/modules/vault'
import { settingsInfo } from '@/api/modules/admin'
import { fmtSize } from '@/lib/format'
import type { useVaultStore } from '@/stores/vault'
import {
  dirMapOf,
  findRootByKey,
  moveRootCursor,
  rootCapacityText,
  rootKey,
  rootUsedPct,
} from './vaultRootSelect'
import { shouldOpenOnClick } from './vaultClick'

export interface VaultRootsDeps {
  vault: ReturnType<typeof useVaultStore>
  scope: Ref<string>
  path: Ref<string>
  vaultQuery: Ref<string>
  enterRoot: (r: VaultRootStat) => void
  isCoarsePointer: () => boolean
}

export function useVaultRoots(deps: VaultRootsDeps) {
  const { vault, scope, path, vaultQuery, enterRoot, isCoarsePointer } = deps

  // 保险箱最外层「存储库总览」：根层先列出参与保险箱的存储库卡片，
  // 点卡片才进入该库的保险箱；主根卡进入后用 rootFocus='primary' 区分（逻辑路径仍是 ""）。
  const roots = ref<VaultRootStat[]>([])
  const rootsLoading = ref(false)
  const rootFocus = ref<'all' | 'primary'>('all')
  // 根卡选中态:单击选中某存储库并在右侧详情显示;rootCursor 供方向键在根卡间移动。
  const selectedRoot = ref<VaultRootStat | null>(null)
  const rootCursor = ref(-1)
  // 库目录绝对路径映射(id/primary → dir),由 /api/settings 的 vaultRoots 补齐。
  const rootDirMap = ref<Record<string, string>>({})
  // 只有服务端确认有多根信息时才显示总览;老服务端 / 不含该接口的 mock 回落到传统根列表,
  // 这样旧数据、旧客户端与既有 e2e 都不受影响。
  const isRootOverview = computed(
    () =>
      scope.value === 'dir' &&
      path.value === '' &&
      rootFocus.value === 'all' &&
      roots.value.length > 0 &&
      !vaultQuery.value.trim(),
  )

  async function loadRoots() {
    if (!vault.vt) return
    rootsLoading.value = true
    try {
      const r = await vaultRoots(vault.vt)
      roots.value = r.roots ?? []
      // /api/vault/roots 只给用量,不含物理路径;库目录绝对路径从 /api/settings 的 vaultRoots 补齐。
      // 旧服务端 / 接口不可用时就留空,不影响总览与进入。
      try {
        const s = await settingsInfo()
        rootDirMap.value = dirMapOf(s.vaultRoots)
      } catch {
        rootDirMap.value = {}
      }
      // 刷新后按 key 把选中对象换成最新一条(用量/可用状态跟着更新)。
      if (selectedRoot.value) {
        selectedRoot.value = findRootByKey(roots.value, rootKey(selectedRoot.value))
        if (!selectedRoot.value) rootCursor.value = -1
      }
    } catch {
      roots.value = []
    } finally {
      rootsLoading.value = false
    }
  }

  /** 该存储库保险箱目录的绝对路径(拿不到时为空串)。 */
  function rootDir(r: VaultRootStat): string {
    return rootDirMap.value[rootKey(r)] ?? ''
  }

  /** 选中一张根卡(单击 / 空格 / 方向键都走这里),右侧详情随之切换。 */
  function selectRoot(r: VaultRootStat) {
    selectedRoot.value = r
    rootCursor.value = roots.value.findIndex((x) => rootKey(x) === rootKey(r))
  }

  /**
   * 根卡点击:单击 = 选中并显示右侧详情;触摸屏无双击手势,单击直接进入(与内部条目同口径)。
   */
  function pickRoot(r: VaultRootStat, ev?: MouseEvent) {
    selectRoot(r)
    if (!ev) return
    const pointerType = (ev as PointerEvent).pointerType
    if (shouldOpenOnClick(pointerType, isCoarsePointer())) enterRoot(r)
  }

  /** 键盘方向键移动根卡光标 = 选中,方向键不会再落到内部文件列表上。 */
  function moveRootSelection(delta: number) {
    const list = roots.value
    if (!list.length) return
    rootCursor.value = moveRootCursor(rootCursor.value, delta, list.length)
    const cur = list[rootCursor.value]
    if (cur) selectedRoot.value = cur
    void nextTick(() => {
      document.querySelector('.vroot.is-cursor')?.scrollIntoView({ block: 'nearest' })
    })
  }

  function rootCursorObj(): VaultRootStat | null {
    return roots.value[rootCursor.value] ?? null
  }

  /** 该根卡是否是当前键盘光标(方向键移动的高亮)。 */
  function rootIsCursor(r: VaultRootStat): boolean {
    const c = rootCursorObj()
    return !!c && rootKey(c) === rootKey(r)
  }

  /** 总览卡片的容量文案:保险箱已占用 X / 共 Y(纯逻辑见 vaultRootSelect.rootCapacityText)。 */
  function rootUsageText(r: VaultRootStat): string {
    return rootCapacityText(r, fmtSize)
  }
  function rootPct(r: VaultRootStat): number {
    return rootUsedPct(r)
  }

  return {
    roots,
    rootsLoading,
    rootFocus,
    selectedRoot,
    rootCursor,
    rootDirMap,
    isRootOverview,
    loadRoots,
    rootDir,
    selectRoot,
    pickRoot,
    moveRootSelection,
    rootCursorObj,
    rootIsCursor,
    rootUsageText,
    rootPct,
  }
}