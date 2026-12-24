import { computed, nextTick, ref, type Ref } from 'vue'
import { toast } from '@/stores/toast'
import { askConfirm } from '@/lib/confirm'
import { dirOfRow, pathInLib, type AggRow, type AggScope } from './agg'
import { invalidateAggOffline } from './useAggScope'
import { normalizeDailySeries, shareAccessSection, type ShareDailyPoint } from '@/lib/shareAccess'
import { trashDelete, trashEmpty, trashRestore } from '@/api/modules/trash'
import { favoritesRemove } from '@/api/modules/favorites'
import { sharesDelete, sharesUpdate, shareQrUrl, shareAccessLog, type ShareCreateResult } from '@/api/modules/shares'
import { collectionDelete, collectionUpdate } from '@/api/modules/collection'
import type { LsEntry } from '@/api/modules/files'

/** 聚合范围的行级动作与批量操作(收藏/合集/分享/回收站)。纯逻辑拆分(第5批)。 */
export function useBrowseAggOps(deps: {
  aggScope: Ref<AggScope | '' | null>
  aggRow: Ref<AggRow | null>
  aggRows: Ref<AggRow[]>
  railLibs: Ref<{ id: string; name: string; readOnly?: boolean }[]>
  pendingReveal: Ref<string>
  store: {
    libId: string | null
    path: string
    libName: string
    open: (libId: string, libName: string, path: string) => Promise<void>
    viewEntries: LsEntry[]
    refresh: (opts?: { silent?: boolean }) => Promise<void>
  }
  ensureRendered: (idx: number) => void
  cursor: Ref<number>
  anchor: Ref<number>
  detailEntry: Ref<LsEntry | null>
  setDirQuery: (libId: string, vpath: string) => Promise<void>
  loadAgg: (opts?: { force?: boolean }) => Promise<void>
  scheduleCounts: () => void
  loadRailLibs: () => Promise<void>
  aggSel: { clear: () => void }
  pickMode: Ref<string | null>
  favSet: Ref<Set<string>>
  aggStats: Ref<{ title: string; rows: { label: string; value: string }[]; chart?: { daily: ShareDailyPoint[]; days: number } | null } | null>
  /** 合集动作:打开合集下钻 / 打开合集管理弹窗(弹窗状态仍归 BrowseView)。 */
  onEnterCollection?: (r: AggRow) => void
  onManageCollection?: (r: AggRow) => void
}) {
  const {
    aggScope, aggRow, aggRows, railLibs, pendingReveal, store,
    ensureRendered, cursor, anchor, detailEntry, setDirQuery,
    loadAgg, scheduleCounts, loadRailLibs, aggSel, pickMode, favSet, aggStats,
  } = deps

  /** 定位到所在库:打开目标目录并把命中的条目设为当前光标与详情。 */
  async function locateAggRow(r: AggRow) {
    if (!r.lib) { toast('缺少存储库信息,无法定位', 'err'); return }
    const lib = railLibs.value.find((l) => l.id === r.lib)
    if (!lib) { toast('目标存储库不在当前列表中', 'err'); return }
    const inLib = r.vpath ? pathInLib(r.vpath, r.lib) : (r.path || '/')
    const dir = dirOfRow({ ...r, path: inLib })
    pendingReveal.value = r.name
    try {
      await store.open(lib.id, lib.name, dir)
    } catch (e) {
      pendingReveal.value = ''
      toast(e instanceof Error ? e.message : '定位失败', 'err')
      return
    }
    // 必须等路由真正落定:scope 的 watch 会在切换时清空聚合行(连带详情),晚一步设置才不会被覆盖。
    // 深链要带目录路径,不能只写 scope/lib,否则回到库根。
    await setDirQuery(lib.id, dir)
    await nextTick()
    const idx = store.viewEntries.findIndex((e) => e.name === r.name)
    const hit = idx >= 0 ? store.viewEntries[idx] : undefined
    if (hit) {
      ensureRendered(idx)
      cursor.value = idx
      anchor.value = idx
      detailEntry.value = hit
    } else {
      toast(`已打开「${lib.name}${dir}」,但没有找到「${r.name}」`, 'info')
    }
    await nextTick()
    pendingReveal.value = ''
  }

  /** 聚合范围里的一份数据变了:回收站/收藏/分享计数与当前列表都要跟着刷新。 */
  async function refreshAggAfterChange(libId?: string) {
    aggRow.value = null
    // 写操作后必须让缓存失效:loadRailLibs 末尾会再调 loadAgg,
    // 不清缓存的话删掉的条目还会从缓存里被画回来。
    const sc = aggScope.value
    // 写操作后该范围所有筛选组合都失效,内存与离线兜底一起清(W-03)。
    if (sc) invalidateAggOffline(sc)
    await loadRailLibs()
    if (libId && libId === store.libId) void store.refresh({ silent: true })
  }

  /** 恢复弹窗:默认回原位置,也可指定库内目录(FolderPickModal 选)。 */
  const restoreOpen = ref(false)
  const restoreRows = ref<AggRow[]>([])
  function openRestorePicker(rows: AggRow[]): void {
    if (!rows.length) return
    restoreRows.value = rows
    restoreOpen.value = true
  }
  function restoreOriginal(): void {
    const rows = restoreRows.value
    restoreOpen.value = false
    void doRestoreTrash(rows, '')
  }
  function restoreToChosen(): void {
    restoreOpen.value = false
    pickMode.value = 'restore'
  }

  /** 真正执行恢复;dest 为空由服务端回原位置,非空为目标目录虚拟路径。 */
  async function doRestoreTrash(rows: AggRow[], dest: string): Promise<void> {
    let ok = 0
    let fail = 0
    for (const r of rows) {
      try {
        await trashRestore(r.key, r.lib || '', dest || undefined)
        ok++
      } catch {
        fail++
      }
    }
    aggSel.clear()
    toast(fail ? `已恢复 ${ok} 项,${fail} 项失败` : `已恢复 ${ok} 项`, fail ? 'err' : 'ok')
    await refreshAggAfterChange()
  }

  async function restoreAggRow(r: AggRow) {
    openRestorePicker([r])
  }

  async function unfavoriteAggRow(r: AggRow) {
    try {
      await favoritesRemove(r.vpath || '')
      toast(`已取消收藏:${r.name}`, 'ok')
      favSet.value.delete(r.vpath || '')
      scheduleCounts()
      await refreshAggAfterChange(r.lib)
    } catch (e) {
      toast(e instanceof Error ? e.message : '取消收藏失败', 'err')
    }
  }

  async function copyAggText(r: AggRow) {
    const isShare = aggScope.value === 'shares'
    const text = isShare && r.url ? `${location.origin}${r.url}` : [r.name, ...(r.lines || [])].join('\n')
    try {
      await navigator.clipboard.writeText(text)
      toast(isShare && r.url ? '链接已复制' : '清单已复制', 'ok')
    } catch {
      toast(`复制失败,请手动复制:${text}`, 'err')
    }
  }

  const statsDays = ref(14)
  const statsShareId = ref('')
  async function openAggStats(r: AggRow) {
    const base = r.stats || []
    aggStats.value = {
      title: `${r.name} · ${aggScope.value === 'shares' ? '访问统计' : '统计'}`,
      rows: base,
      chart: null,
    }
    // 分享详情:补「每日趋势图 + 最近访问明细」(服务端只给管理员/创建者)。
    if (aggScope.value !== 'shares') return
    statsShareId.value = r.key
    try {
      const log = await shareAccessLog(r.key, statsDays.value)
      const items = Array.isArray(log?.items) ? log.items : []
      const days = log?.days || statsDays.value
      const daily = normalizeDailySeries(log?.daily, days)
      aggStats.value = {
        title: `${r.name} · 访问统计`,
        rows: [...base, ...shareAccessSection(items, log?.cap ?? 50)],
        chart: { daily, days },
      }
    } catch {
      aggStats.value = {
        title: `${r.name} · 访问统计`,
        rows: [...base, { label: '最近访问明细', value: '无权限或读取失败' }],
        chart: null,
      }
    }
  }
  /** 切换统计窗口(7 / 14 / 30 天)后重拉当前分享的序列。 */
  function onStatsDays(days: number): void {
    statsDays.value = days
    const r = aggRows.value.find((x) => x.key === statsShareId.value) || aggRow.value
    if (r && aggScope.value === 'shares') void openAggStats(r)
  }

  /** 分享页品牌与封面编辑弹窗。 */
  const shareBrandOpen = ref(false)
  const shareBrandTarget = ref<{ id: string; name: string; brandTitle?: string; brandTagline?: string; coverVPath?: string } | null>(null)
  function openShareBrandEditor(r: AggRow) {
    shareBrandTarget.value = {
      id: r.key,
      name: r.name,
      brandTitle: r.share?.brandTitle || '',
      brandTagline: r.share?.brandTagline || '',
      coverVPath: r.share?.coverVPath || '',
    }
    shareBrandOpen.value = true
  }
  async function onShareBrandSaved(patch: { id: string; brandTitle: string; brandTagline: string; coverVPath: string }) {
    if (aggRow.value?.key === patch.id) {
      aggRow.value = {
        ...aggRow.value,
        share: aggRow.value.share
          ? { ...aggRow.value.share, brandTitle: patch.brandTitle, brandTagline: patch.brandTagline, coverVPath: patch.coverVPath }
          : aggRow.value.share,
      }
    }
    await loadAgg({ force: true })
    const fresh = aggRows.value.find((x) => x.key === patch.id)
    if (fresh && aggRow.value?.key === patch.id) aggRow.value = fresh
  }

  /** 完整编辑分享:有效期 / 公开或密码 / 下载权限 / 次数上限 / 单次链接 / 分享码。 */
  const shareEditOpen = ref(false)
  const shareEditTarget = ref<(NonNullable<AggRow['share']> & { name?: string }) | null>(null)
  function openShareEditEditor(r: AggRow) {
    if (!r.share) { toast('缺少分享信息,请刷新后重试', 'info'); return }
    shareEditTarget.value = { ...r.share, name: r.name }
    shareEditOpen.value = true
  }
  async function onShareEdited(r: { id: string }) {
    await loadAgg({ force: true })
    const fresh = aggRows.value.find((x) => x.key === r.id)
    if (fresh && aggRow.value?.key === r.id) aggRow.value = fresh
    scheduleCounts()
  }

  /** 改分享码弹窗:把 /s/<code> 的 code 换成自定义值(留空恢复默认 id)。 */
  const shareCodeOpen = ref(false)
  const shareCodeId = ref('')
  const shareCodeValue = ref('')
  const shareCodeBusy = ref(false)
  /** 分享链接前半段(展示用;真实地址由服务端 /s/<code> 提供)。 */
  const shareUrlPrefix = computed(() => (typeof location === 'undefined' ? '/s/' : `${location.origin}/s/`))
  function openShareCodeEditor(r: AggRow) {
    shareCodeId.value = r.key
    shareCodeValue.value = (r.url || '').replace(/^\/s\//, '')
    shareCodeOpen.value = true
  }
  /** 分享二维码:URL 只带 id,由服务端查记录后编码完整链接,分享码不进访问日志。 */
  const shareQrOpen = ref(false)
  const shareQrTarget = ref<AggRow | null>(null)
  const shareQrSrc = computed(() => (shareQrTarget.value ? shareQrUrl(shareQrTarget.value.key) : ''))

  async function submitShareCode() {
    if (shareCodeBusy.value) return
    shareCodeBusy.value = true
    try {
      const r = await sharesUpdate(shareCodeId.value, shareCodeValue.value.trim())
      shareCodeOpen.value = false
      toast(r.code ? `分享码已改为 ${r.code}` : '已恢复为默认分享码', 'ok')
      // 先就地回写当前选中行(链接 / 字段),避免刷新未落定时详情面板与复制按钮仍是旧链接。
      const nextUrl = r.url || aggRow.value?.url || ''
      if (aggRow.value?.key === shareCodeId.value) {
        aggRow.value = {
          ...aggRow.value,
          url: nextUrl,
          share: aggRow.value.share ? { ...aggRow.value.share, url: nextUrl } : aggRow.value.share,
          fields: (aggRow.value.fields || []).map((f) => (f.label === '链接' ? { ...f, value: nextUrl } : f)),
        }
      }
      await loadAgg({ force: true })
      // 列表刷新后用新数据替换选中行,保证详情面板/后续操作与列表一致。
      const fresh = aggRows.value.find((x) => x.key === shareCodeId.value)
      if (fresh && aggRow.value?.key === shareCodeId.value) aggRow.value = fresh
    } catch (e) {
      toast(e instanceof Error ? e.message : '改分享码失败', 'err')
    } finally {
      shareCodeBusy.value = false
    }
  }

  /** 打开分享落地页(新窗口):卡片「打开」/ 双击 / 详情主按钮共用。 */
  function openShareLanding(r: AggRow): void {
    if (!r.url) {
      toast('该分享暂无可用链接', 'err')
      return
    }
    window.open(`${location.origin}${r.url}`, '_blank', 'noopener')
  }

  /** 新建分享成功后:刷新分享列表、更新计数,并把新分享设为当前选中行(此前列表不会刷新)。 */
  async function onShareCreated(r: ShareCreateResult): Promise<void> {
    try {
      invalidateAggOffline('shares')
      await loadAgg({ force: true })
      scheduleCounts()
      const hit = aggRows.value.find((x) => x.key === r.id)
      if (hit) aggRow.value = hit
      toast(`分享链接已创建:${r.name}`, 'ok')
    } catch {
      /* 列表刷新失败不打断「创建成功」弹窗里的复制/二维码 */
    }
  }

  /** 合集的改名闭环:卡片 ⋯ / 详情里点「重命名」→ 小弹窗调 collectionRename → 刷新列表与详情。 */
  const collRenameOpen = ref(false)
  const collRenameId = ref('')
  const collRenameName = ref('')
  function openCollectionRename(r: AggRow): void {
    collRenameId.value = r.key
    collRenameName.value = r.name
    collRenameOpen.value = true
  }
  async function onCollRenamed(c: { id: string; name: string }): Promise<void> {
    if (aggRow.value?.key === c.id) aggRow.value = { ...aggRow.value, name: c.name }
    await loadAgg({ force: true })
    scheduleCounts()
  }

  /** 合集快速换封面:卡片 ⋯ 菜单直接打开图片选择器,不必再进合集管理弹窗。 */
  const coverPickOpen = ref(false)
  const coverPickId = ref('')
  const coverPickName = ref('')
  function openCollectionCover(r: AggRow): void {
    coverPickId.value = r.key
    coverPickName.value = r.name
    coverPickOpen.value = true
  }
  async function onCoverPicked(vpaths: string[]): Promise<void> {
    const id = coverPickId.value
    if (!id || !vpaths.length) return
    try {
      const c = await collectionUpdate(id, { cover: vpaths[0] })
      if (aggRow.value?.key === id) aggRow.value = { ...aggRow.value, cover: c.cover ?? vpaths[0] }
      toast(`已更换合集封面:${coverPickName.value}`, 'ok')
      await loadAgg({ force: true })
      scheduleCounts()
    } catch (e) {
      toast(e instanceof Error ? e.message : '封面更换失败', 'err')
    }
  }

  async function runAggAction(r: AggRow, key: string) {
    switch (key) {
      case 'locate': await locateAggRow(r); break
      case 'open':
        if (aggScope.value === 'collections') deps.onEnterCollection?.(r)
        else if (aggScope.value === 'shares') openShareLanding(r)
        break
      case 'manage': if (aggScope.value === 'collections') deps.onManageCollection?.(r); break
      case 'rename': if (aggScope.value === 'collections') openCollectionRename(r); break
      case 'cover': if (aggScope.value === 'collections') openCollectionCover(r); break
      case 'unfav': await unfavoriteAggRow(r); break
      case 'restore': await restoreAggRow(r); break
      case 'copy': await copyAggText(r); break
      case 'edit': openShareEditEditor(r); break
      case 'editlink': openShareCodeEditor(r); break
      case 'qr': shareQrTarget.value = r; shareQrOpen.value = true; break
      case 'brand': openShareBrandEditor(r); break
      case 'stats': openAggStats(r); break
      case 'purge':
        if (!(await askConfirm({ title: '彻底删除', text: `将永久删除「${r.name}」,无法恢复。`, confirmText: '彻底删除' }))) return
        try {
          await trashDelete(r.key, r.lib || '')
          toast(`已彻底删除:${r.name}`, 'ok')
          await refreshAggAfterChange(r.lib)
        } catch (e) {
          toast(e instanceof Error ? e.message : '彻底删除失败', 'err')
        }
        break
      case 'revoke': {
        const isShare = aggScope.value === 'shares'
        const ok = await askConfirm({
          title: isShare ? '撤销分享' : '撤销合集',
          text: isShare
            ? `撤销后「${r.name}」的链接立即失效。`
            : `将删除合集「${r.name}」;其中的文件不会从存储中删除,只解除归类。`,
          confirmText: isShare ? '撤销' : '删除合集',
        })
        if (!ok) return
        try {
          if (isShare) await sharesDelete(r.key)
          else await collectionDelete(r.key)
          toast(isShare ? `已撤销:${r.name}` : `已删除合集:${r.name}`, 'ok')
          await refreshAggAfterChange()
        } catch (e) {
          toast(e instanceof Error ? e.message : isShare ? '撤销失败' : '删除合集失败', 'err')
        }
        break
      }
    }
  }

  /** 详情面板里的聚合行动作(当前选中的那一行)。 */
  function runAggRowAction(key: string) {
    if (aggRow.value) void runAggAction(aggRow.value, key)
  }

  /** 清空回收站:带 lib 时只清该库;确认文案用真实总数而不是当前页已加载条数。 */
  async function emptyTrash(lib = '', total = 0) {
    const n = total || aggRows.value.length
    const libName = lib ? (railLibs.value.find((l) => l.id === lib)?.name || lib) : ''
    const scopeText = lib ? `「${libName}」回收站里的 ${n} 项` : `回收站里的 ${n} 项`
    const ok = await askConfirm({
      title: lib ? `清空「${libName}」回收站` : '清空回收站',
      text: `将永久删除${scopeText},无法恢复。`,
      confirmText: lib ? '清空该库' : '清空',
    })
    if (!ok) return
    try {
      const res = await trashEmpty(lib)
      toast(lib ? `已清空「${libName}」回收站(${res?.count ?? n} 项)` : `已清空回收站(${res?.count ?? n} 项)`, 'ok')
      await refreshAggAfterChange()
    } catch (e) {
      toast(e instanceof Error ? e.message : '清空回收站失败', 'err')
    }
  }

  return {
    locateAggRow, refreshAggAfterChange,
    restoreOpen, restoreRows, openRestorePicker, restoreOriginal, restoreToChosen, doRestoreTrash,
    restoreAggRow, unfavoriteAggRow, copyAggText, openAggStats, onStatsDays,
    shareBrandOpen, shareBrandTarget, openShareBrandEditor, onShareBrandSaved,
    shareEditOpen, shareEditTarget, openShareEditEditor, onShareEdited,
    shareCodeOpen, shareCodeId, shareCodeValue, shareCodeBusy, shareUrlPrefix, openShareCodeEditor,
    shareQrOpen, shareQrTarget, shareQrSrc, submitShareCode,
    openShareLanding, onShareCreated,
    runAggAction, runAggRowAction, emptyTrash,
    collRenameOpen, collRenameId, collRenameName, openCollectionRename, onCollRenamed,
    coverPickOpen, coverPickId, coverPickName, openCollectionCover, onCoverPicked,
  }
}
