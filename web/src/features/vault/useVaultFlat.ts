import { computed, ref, type Ref } from 'vue'
import { vaultFlat, vaultLs, type VaultEntry } from '@/api/modules/vault'
import { fileKind } from '@/lib/format'
import { flatFallbackMessage } from './vaultErrorState'

function errText(e: unknown, fallback: string): string {
  return e instanceof Error ? e.message : fallback
}

export function useVaultFlat(deps: {
  vault: { unlocked: boolean; vt: string }
  scope: Ref<string>
  flatError: Ref<string>
}) {
  const { vault, scope, flatError } = deps
  const inSeries = computed(() => String(scope.value).startsWith('s:'))
  const vaultQuery = ref('')

  const flat = ref<VaultEntry[]>([])
  /** 目录浏览下的递归搜索结果(服务端带 path 作用域遍历当前目录的整棵子树)。 */
  const dirSearch = ref<VaultEntry[]>([])
  const dirSearchLoading = ref(false)
  const serverFlat = ref<VaultEntry[]>([])
  const flatLoading = ref(false)
  const flatLoadingMore = ref(false)
  const flatTotal = ref(0)
  const flatOffset = ref(0)
  const flatPageSize = 120
  const flatCounts = ref<{
    dirs: number
    files: number
    bytes: number
    kinds: Record<string, number>
  } | null>(null)
  const sel = ref('')

  const KIND_TABS: { k: string; label: string; icon: string }[] = [
    { k: 'video', label: '视频', icon: 'video' },
    { k: 'image', label: '图片', icon: 'image' },
    { k: 'doc', label: '文档', icon: 'file' },
    { k: 'archive', label: '压缩包', icon: 'archive' },
    { k: 'other', label: '其他', icon: 'file' }
  ]

  /** 深度 ≤5、最多 2000 项;仅作旧服务端兜底,新服务端走 /api/vault/flat。
   *  返回 failed(有目录读失败)以便区分「保险箱本来就是空的」与「根本没读到」。 */
  async function walkVault(from = ''): Promise<{ list: VaultEntry[]; failed: number }> {
    const out: VaultEntry[] = []
    let failed = 0
    const queue: { path: string; depth: number }[] = [{ path: from, depth: 0 }]
    while (queue.length && out.length < 2000) {
      const batch = queue.splice(0, 4)
      const got = await Promise.all(
        batch.map(async (job) => {
          try {
            return { job, list: await vaultLs(vault.vt, job.path) }
          } catch {
            failed += 1
            return { job, list: [] as VaultEntry[] }
          }
        })
      )
      for (const { job, list } of got) {
        for (const e of list) {
          out.push(e)
          if (e.isDir && job.depth + 1 <= 5) queue.push({ path: e.path, depth: job.depth + 1 })
          if (out.length >= 2000) break
        }
      }
    }
    return { list: out, failed }
  }

  /** reset=true 重拉首页与统计;false 为滚动到底追加下一页。 */
  let flatSeq = 0
  async function loadFlat(reset = true) {
    if (!vault.unlocked || !vault.vt) return
    if (flatLoading.value || (flatLoadingMore.value && !reset)) return
    // N2-W-3:load-more 在飞时 reset 会被上面的守卫放行,两路响应会串台。
    // 用请求代号只认最后一次请求,旧响应直接丢弃(含兜底 walkVault 的等待段)。
    const seq = ++flatSeq
    if (reset) {
      flatLoading.value = true
      flatOffset.value = 0
    } else {
      flatLoadingMore.value = true
    }
    try {
      const kind = String(scope.value).startsWith('k:') ? String(scope.value).slice(2) : ''
      const r = await vaultFlat(vault.vt, {
        q: vaultQuery.value.trim(),
        kind,
        offset: flatOffset.value,
        limit: flatPageSize,
        sort: 'name',
        order: 'asc'
      })
      if (seq !== flatSeq) return
      flatCounts.value = r.counts
      flatTotal.value = r.total
      serverFlat.value = reset ? [...r.items] : [...serverFlat.value, ...r.items]
      flatOffset.value = serverFlat.value.length
      if (r.counts.dirs + r.counts.files === 0) {
        const fb = await walkVault('')
        if (seq !== flatSeq) return
        flat.value = fb.list
        flatCounts.value = null
        flatTotal.value = flat.value.length
        flatOffset.value = flat.value.length
        // 一条都读不到才算失败(整块错误态);读了一部分只做提示(清单可能不完整)。
        flatError.value = flatFallbackMessage(fb.failed, fb.list.length)
      } else {
        flat.value = serverFlat.value
        flatError.value = ''
      }
    } catch (e) {
      if (seq !== flatSeq) return
      if (reset) {
        const fb = await walkVault('')
        if (seq !== flatSeq) return
        flat.value = fb.list
        flatCounts.value = null
        flatTotal.value = flat.value.length
        flatOffset.value = flat.value.length
        // 兜底读到了部分文件:走内联提示而不是整块错误态,列表照样能看。
        flatError.value = flatFallbackMessage(fb.failed, fb.list.length, errText(e, '未知错误'))
      } else {
        flatError.value = `加载更多失败：${errText(e, '未知错误')}`
      }
    } finally {
      if (seq === flatSeq) {
        flatLoading.value = false
        flatLoadingMore.value = false
      }
    }
  }

  /** 当前目录递归搜索:不再只筛当前层 entries,而是让服务端遍历当前目录下的所有子目录。 */
  let dirSearchSeq = 0
  async function loadDirSearch(dirPath: string, rawQuery: string) {
    if (!vault.unlocked || !vault.vt) return
    const seq = ++dirSearchSeq
    const q = rawQuery.trim()
    if (!q) {
      dirSearchLoading.value = false
      if (seq === dirSearchSeq) dirSearch.value = []
      return
    }
    dirSearchLoading.value = true
    try {
      const r = await vaultFlat(vault.vt, {
        q,
        path: dirPath,
        limit: 500,
        sort: 'name',
        order: 'asc'
      })
      if (seq !== dirSearchSeq) return
      dirSearch.value = r.items
    } catch {
      if (seq !== dirSearchSeq) return
      dirSearch.value = []
    } finally {
      if (seq === dirSearchSeq) dirSearchLoading.value = false
    }
  }

  /** 内容区触底加载:只有服务端 flat 模式且有下一页才拉。 */
  function onFlatScroll(ev: Event) {
    if (scope.value === 'dir' || inSeries.value || !flatCounts.value) return
    const el = ev.currentTarget as HTMLElement
    if (el.scrollTop + el.clientHeight < el.scrollHeight - 160) return
    if (serverFlat.value.length < flatTotal.value) void loadFlat(false)
  }

  const kindCounts = computed<Record<string, number>>(() => {
    if (flatCounts.value) return flatCounts.value.kinds
    const m: Record<string, number> = {}
    for (const e of flat.value) {
      if (e.isDir) continue
      const k = fileKind(e.name)
      const key = ['video', 'image', 'doc', 'archive'].includes(k) ? k : 'other'
      m[key] = (m[key] || 0) + 1
    }
    return m
  })

  const dirCount = computed(
    () => flatCounts.value?.dirs ?? flat.value.filter((e) => e.isDir).length
  )

  function relDir(pth: string): string {
    const i = pth.lastIndexOf('/')
    return i <= 0 ? '根目录' : pth.slice(0, i)
  }

  return {
    flat,
    serverFlat,
    flatLoading,
    flatLoadingMore,
    flatTotal,
    flatOffset,
    flatCounts,
    kindCounts,
    dirCount,
    relDir,
    onFlatScroll,
    loadFlat,
    dirSearch,
    dirSearchLoading,
    loadDirSearch,
    walkVault,
    inSeries,
    vaultQuery,
    sel,
    KIND_TABS
  }
}
