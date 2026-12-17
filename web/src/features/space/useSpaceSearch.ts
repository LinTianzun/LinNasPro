// 对话空间:消息搜索 + 定位高亮。从 SpaceView.vue 拆出的组合式(纯重构,行为不变)。
// 依赖用对象传入,便于单测与防回抄棘轮核对;主文件只保留 destructure。
import { computed, nextTick, onBeforeUnmount, ref, watch, type Ref } from 'vue'
import { listSpaceMessages, type SpaceMessage } from '@/api/modules/space'
import { mergeMessages } from '@/lib/space'
import { toast } from '@/stores/toast'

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
  const searchHits = ref<SpaceMessage[]>([])
  const searching = ref(false)
  const searchMode = computed(() => searchQ.value.trim().length > 0)

  /** 定位高亮 */
  const flashSeq = ref(0)
  /** seq → 消息 DOM,用于 scrollIntoView。 */
  const msgEls = new Map<number, HTMLElement>()

  let searchTimer: number | undefined
  /** 代次守卫:旧的搜索请求回来时不得覆盖新结果。 */
  let searchToken = 0
  let flashTimer: number | undefined

  function setMsgRef(seq: number, el: unknown): void {
    if (el instanceof HTMLElement) msgEls.set(seq, el)
    else msgEls.delete(seq)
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
    await nextTick()
    await jumpToSeq(m.seq)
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

  /** 切换会话 / 清空线程时清掉搜索态。 */
  function resetSearch(): void {
    searchQ.value = ''
    searchHits.value = []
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
  })

  return {
    searchQ,
    searchHits,
    searching,
    searchMode,
    flashSeq,
    setMsgRef,
    jumpToSeq,
    openSearchHit,
    runSearch,
    resetSearch,
    dropSearchHits,
  }
}
