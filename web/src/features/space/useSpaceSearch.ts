// 对话空间:消息搜索 + 类型筛选 + 定位高亮。从 SpaceView.vue 拆出的组合式。
// 依赖用对象传入,便于单测与防回抄棘轮核对;主文件只保留 destructure。
import { computed, nextTick, onBeforeUnmount, ref, watch, type Ref } from 'vue'
import { listSpaceMessages, type SpaceMessage } from '@/api/modules/space'
import { mergeMessages } from '@/lib/space'
import { toast } from '@/stores/toast'
import { matchSearch, matchSearchFilter, type SpaceSearchFilter } from './spaceLocalState'

/** 定位时按游标回拉一页的条数(与主列表一致)。 */
const PAGE = 50
/** 搜索输入去抖。 */
const SEARCH_DEBOUNCE_MS = 300
/** 命中高亮持续时长。 */
const FLASH_MS = 1600

function errText(e: unknown, fallback: string): string {
  return e instanceof Error && e.message ? e.message : fallback
}

export function useSpaceSearch(deps: {
  msgs: Ref<SpaceMessage[]>
  convParam: (id?: string) => string | undefined
}) {
  const { msgs, convParam } = deps

  /** 消息搜索 */
  const searchQ = ref('')
  /** 服务端命中的原始结果(关键词为空时不请求)。 */
  const searchHits = ref<SpaceMessage[]>([])
  const searching = ref(false)
  /** 类型筛选:全部 / 文本 / 图片文件 / 链接 / 收藏。 */
  const searchFilter = ref<SpaceSearchFilter>('all')
  const filterMode = computed(() => searchFilter.value !== 'all')
  /** 搜索/筛选任一开启都进入结果视图。 */
  const searchMode = computed(() => searchQ.value.trim().length > 0 || filterMode.value)
  /** 结果列表当前定位项(用于上下跳转)。 */
  const searchIndex = ref(0)

  /** 最终展示的命中:服务端结果 + 本地已加载消息(补引用快照等字段)按类型筛选。 */
  const filteredHits = computed<SpaceMessage[]>(() => {
    const q = searchQ.value.trim()
    const filter = searchFilter.value
    if (!q) {
      if (!filterMode.value) return []
      return msgs.value
        .filter((m) => matchSearchFilter(m, filter))
        .slice()
        .sort((a, b) => b.seq - a.seq)
    }
    const bySeq = new Map<number, SpaceMessage>()
    for (const m of searchHits.value) bySeq.set(m.seq, m)
    for (const m of msgs.value) if (matchSearch(m, q, 'all') && !bySeq.has(m.seq)) bySeq.set(m.seq, m)
    return [...bySeq.values()]
      .filter((m) => matchSearch(m, q, filter))
      .sort((a, b) => b.seq - a.seq)
  })
  const searchTotal = computed(() => filteredHits.value.length)
  const activeHitSeq = computed(() => filteredHits.value[searchIndex.value]?.seq ?? 0)

  /** 定位高亮 */
  const flashSeq = ref(0)
  /** seq → 消息 DOM,用于 scrollIntoView。 */
  const msgEls = new Map<number, HTMLElement>()
  /** seq → 搜索结果条目 DOM,用于上下跳转滚动。 */
  const hitEls = new Map<number, HTMLElement>()

  let searchTimer: number | undefined
  /** 代次守卫:旧的搜索请求回来时不得覆盖新结果。 */
  let searchToken = 0
  let flashTimer: number | undefined

  function setMsgRef(seq: number, el: unknown): void {
    if (el instanceof HTMLElement) msgEls.set(seq, el)
    else msgEls.delete(seq)
  }

  function setHitRef(seq: number, el: unknown): void {
    if (el instanceof HTMLElement) hitEls.set(seq, el)
    else hitEls.delete(seq)
  }

  /** 跳到某条消息(不在当前列表时先回拉一页),并高亮。 */
  async function jumpToSeq(seq: number): Promise<void> {
    if (seq <= 0) return
    if (!msgs.value.some((x) => x.seq === seq)) {
      try {
        const r = await listSpaceMessages({ before: seq + 1, limit: PAGE, conv: convParam() })
        msgs.value = mergeMessages(msgs.value, r.messages)
      } catch (e) {
        toast(errText(e, '加载原消息失败'), 'err')
        return
      }
    }
    await nextTick()
    const el = msgEls.get(seq)
    if (!el) {
      toast('原消息已不在当前列表', 'info')
      return
    }
    el.scrollIntoView({ block: 'center', behavior: 'smooth' })
    flashSeq.value = seq
    if (flashTimer !== undefined) window.clearTimeout(flashTimer)
    flashTimer = window.setTimeout(() => {
      flashSeq.value = 0
      flashTimer = undefined
    }, FLASH_MS)
  }

  /** 从搜索结果跳过去:先收起搜索面板再定位。 */
  async function openSearchHit(m: SpaceMessage): Promise<void> {
    searchQ.value = ''
    searchFilter.value = 'all'
    await nextTick()
    await jumpToSeq(m.seq)
  }

  /** 上下跳转命中项(循环),把结果列表滚到当前项。 */
  async function goHit(delta: number): Promise<void> {
    const total = filteredHits.value.length
    if (!total) return
    searchIndex.value = (searchIndex.value + delta + total) % total
    const seq = filteredHits.value[searchIndex.value]?.seq ?? 0
    await nextTick()
    hitEls.get(seq)?.scrollIntoView({ block: 'nearest', behavior: 'smooth' })
  }

  function setSearchFilter(filter: SpaceSearchFilter): void {
    searchFilter.value = filter
    searchIndex.value = 0
  }

  async function runSearch(q: string): Promise<void> {
    const token = ++searchToken
    searching.value = true
    try {
      const r = await listSpaceMessages({ q, limit: 100, conv: convParam() })
      if (token === searchToken && searchQ.value.trim()) searchHits.value = r.messages
    } catch (e) {
      if (token === searchToken) toast(errText(e, '搜索消息失败'), 'err')
    } finally {
      if (token === searchToken) searching.value = false
    }
  }

  watch(searchQ, () => {
    if (searchTimer !== undefined) window.clearTimeout(searchTimer)
    const q = searchQ.value.trim()
    searchIndex.value = 0
    if (!q) {
      searchToken++
      searchHits.value = []
      searching.value = false
      return
    }
    searching.value = true
    searchTimer = window.setTimeout(() => {
      searchTimer = undefined
      void runSearch(q)
    }, SEARCH_DEBOUNCE_MS)
  })

  // 命中集合变化时把定位索引钳回合法范围。
  watch(searchTotal, (n) => {
    if (n <= 0) searchIndex.value = 0
    else if (searchIndex.value >= n) searchIndex.value = 0
  })

  /** 切换会话 / 清空线程时清掉搜索态。 */
  function resetSearch(): void {
    searchQ.value = ''
    searchFilter.value = 'all'
    searchHits.value = []
    searchIndex.value = 0
  }

  /** 消息被删除后把对应搜索命中一并摘掉。 */
  function dropSearchHits(seqs: number[]): void {
    if (!seqs.length) return
    const gone = new Set(seqs)
    searchHits.value = searchHits.value.filter((m) => !gone.has(m.seq))
  }

  onBeforeUnmount(() => {
    if (searchTimer !== undefined) window.clearTimeout(searchTimer)
    if (flashTimer !== undefined) window.clearTimeout(flashTimer)
    msgEls.clear()
    hitEls.clear()
  })

  return {
    searchQ,
    searchHits,
    searching,
    searchMode,
    searchFilter,
    filterMode,
    filteredHits,
    searchIndex,
    searchTotal,
    activeHitSeq,
    flashSeq,
    setMsgRef,
    setHitRef,
    jumpToSeq,
    openSearchHit,
    goHit,
    setSearchFilter,
    runSearch,
    resetSearch,
    dropSearchHits,
  }
}
