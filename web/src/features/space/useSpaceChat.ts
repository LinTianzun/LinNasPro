import { listSpaceMessages, openSpaceEvents, readCursor, type SpaceMessage } from '@/api/modules/space'
import { mergeMessages, maxSeq } from '@/lib/space'

const PAGE = 50
const POLL_MS = 10000

export function useSpaceChat() {
const msgs = ref<SpaceMessage[]>([])
const cursor = ref(0)
const hasOlder = ref(false)
const loading = ref(true)
const loadingOlder = ref(false)
const sending = ref(false)
const draft = ref('')
const syncState = ref<'idle' | 'syncing' | 'offline'>('idle')
/** 首次加载 / 增量拉取失败:整块错误态(无消息时)或内联提示(已有消息),不再只 toast。 */
const loadError = ref('')
const listEl = ref<HTMLElement | null>(null)
const draftEl = ref<HTMLTextAreaElement | null>(null)
const fileInput = ref<HTMLInputElement | null>(null)
const uploading = ref<{ name: string; pct: number } | null>(null)

const deleteTarget = ref<SpaceMessage | null>(null)
const deleting = ref(false)
const saveTarget = ref<SpaceAttachment | null>(null)
const saveOpen = ref(false)
const saving = ref(false)

// ---------- 会话内「文件」聚合视图 ----------
const filesOpen = ref(false)
const filesLoading = ref(false)
const filesGroups = ref<SpaceFileGroup[]>([])
/** 缩略图加载失败(如 PDF / 无 ffmpeg)的附件 id,落回类型图标。 */
const thumbFailed = ref<Record<string, boolean>>({})
const filesTotal = computed(() => filesGroups.value.reduce((n, g) => n + g.items.length, 0))

/** 消息搜索 */
const searchQ = ref('')
const searchHits = ref<SpaceMessage[]>([])
const searching = ref(false)
const searchMode = computed(() => searchQ.value.trim().length > 0)

/** 引用回复 */
const replyTarget = ref<SpaceMessage | null>(null)

/** 多选复制 */
const selectMode = ref(false)
const selectedSeqs = ref<number[]>([])

/** 发送失败待重试条目(沿用同一 clientId,服务端幂等) */
interface FailedSend {
  clientId: string
  text: string
  replyTo?: number
  attachmentIds?: string[]
  file?: File
  error: string
  busy?: boolean
}
const failed = ref<FailedSend[]>([])

/** 定位高亮 */
const flashSeq = ref(0)

const msgEls = new Map<number, HTMLElement>()

let nearBottom = true
let reportedSeq = 0
let searchTimer: number | undefined
let searchToken = 0
let flashTimer: number | undefined
let sseCtrl: AbortController | null = null
let sseRetryTimer: number | undefined
let pollTimer: number | undefined

function errText(e: unknown, fallback = '操作失败'): string {
  return e instanceof Error && e.message ? e.message : fallback
}

async function reportRead(seq: number) {
  if (seq <= 0 || seq <= reportedSeq) return
  try {
    await readCursor(convParam() ?? '', seq)
    reportedSeq = Math.max(reportedSeq, seq)
    if (activeConv.value) activeConv.value.unread = 0
    void app.refreshSpaceUnread()
  } catch {
    /* 已读上报失败不影响消息收发,下一次同步会重试 */
  }
}


function onScroll() {
  const el = listEl.value
  if (!el) return
  nearBottom = el.scrollHeight - el.scrollTop - el.clientHeight < 120
}

function scrollToBottom(force = false) {
  void nextTick(() => {
    const el = listEl.value
    if (!el) return
    if (force || nearBottom) el.scrollTop = el.scrollHeight
  })
}

function setMsgRef(seq: number, el: unknown) {
  if (el instanceof HTMLElement) msgEls.set(seq, el)
  else msgEls.delete(seq)
}

/** 首次加载与手动刷新:取最近一页,直接覆盖本地列表。 */
async function loadLatest() {
  loadError.value = ''
  syncState.value = 'syncing'
  try {
    const r = await listSpaceMessages({ limit: PAGE, conv: convParam() })
    msgs.value = r.messages
    cursor.value = Math.max(r.latest, maxSeq(r.messages))
    hasOlder.value = r.messages.length >= PAGE && (r.messages[0]?.seq ?? 0) > 1
    syncState.value = 'idle'
    scrollToBottom(true)
    void reportRead(cursor.value)
  } catch (e) {
    syncState.value = 'offline'
    loadError.value = errText(e, '读取消息失败')
  } finally {
    loading.value = false
  }
}

/** 增量补齐:按 after 游标拉新消息,断线重连后也能补回。 */
async function pull() {
  if (loading.value || syncState.value === 'syncing') return
  syncState.value = 'syncing'
  try {
    const r = await listSpaceMessages({ after: cursor.value, limit: PAGE, conv: convParam() })
    if (r.messages.length > 0) {
      msgs.value = mergeMessages(msgs.value, r.messages)
      cursor.value = Math.max(cursor.value, r.latest, maxSeq(r.messages))
      if (!searchMode.value) scrollToBottom()
    } else if (r.latest > cursor.value) {
      cursor.value = r.latest
    }
    syncState.value = 'idle'
    void reportRead(cursor.value)
  } catch {
    syncState.value = 'offline'
    loadError.value = '消息同步失败,稍后自动重试'
  }
}

async function loadOlder() {
  const first = msgs.value[0]
  if (!first || loadingOlder.value) return
  loadingOlder.value = true
  const el = listEl.value
  const prevHeight = el?.scrollHeight ?? 0
  const prevTop = el?.scrollTop ?? 0
  try {
    const r = await listSpaceMessages({ before: first.seq, limit: PAGE, conv: convParam() })
    msgs.value = mergeMessages(msgs.value, r.messages)
    hasOlder.value = r.messages.length >= PAGE && (msgs.value[0]?.seq ?? 0) > 1
    await nextTick()
    if (el) el.scrollTop = prevTop + (el.scrollHeight - prevHeight)
  } catch (e) {
    toast(errText(e, '加载更早消息失败'), 'err')
  } finally {
    loadingOlder.value = false
  }
}

// ---------- SSE 实时同步 ----------
function stopPolling() {
  if (pollTimer !== undefined) {
    window.clearInterval(pollTimer)
    pollTimer = undefined
  }
}

/** SSE 不可用时的回退轮询(10 秒一次)。 */
function startPolling() {
  if (pollTimer !== undefined) return
  pollTimer = window.setInterval(() => {
    if (!document.hidden) void pull()
  }, POLL_MS)
}

function removeLocal(seq: number) {
  msgs.value = msgs.value.filter((x) => x.seq !== seq)
  searchHits.value = searchHits.value.filter((x) => x.seq !== seq)
  if (deleteTarget.value?.seq === seq) deleteTarget.value = null
}

function closeEvents() {
  if (sseRetryTimer !== undefined) {
    window.clearTimeout(sseRetryTimer)
    sseRetryTimer = undefined
  }
  const ctrl = sseCtrl
  sseCtrl = null
  ctrl?.abort()
}

function connectEvents() {
  if (sseCtrl || document.hidden) return
  const ctrl = new AbortController()
  sseCtrl = ctrl
  if (sseRetryTimer !== undefined) {
    window.clearTimeout(sseRetryTimer)
    sseRetryTimer = undefined
  }
  void openSpaceEvents(
    cursor.value,
    (ev) => {
      if (ev.type === 'delete') removeLocal(ev.seq)
      else void pull()
      void app.refreshSpaceUnread()
    },
    ctrl.signal,
    () => {
      stopPolling()
      // SSE 已连上:关掉全局 30s 未读轮询(角标改由下面的实时事件驱动)
      app.setSpaceLive(true)
      void pull()
    },
  )
    .catch(() => {
      /* 断开后由 finally 回退轮询并安排重连 */
    })
    .finally(() => {
      if (sseCtrl === ctrl) sseCtrl = null
      app.setSpaceLive(false)
      if (ctrl.signal.aborted) return
      startPolling()
      sseRetryTimer = window.setTimeout(() => {
        sseRetryTimer = undefined
        if (!document.hidden) connectEvents()
      }, SSE_RETRY_MS)
    })
}

// ---------- 发送 / 失败重试 ----------

  return {
    msgs, cursor, hasOlder, loading, loadingOlder, sending, syncState,
    draft, listEl, draftEl, fileInput, uploading,
    deleteTarget, deleting, saveTarget, saveOpen, saving,
    filesOpen, filesLoading, filesGroups, thumbFailed, filesTotal,
    searchQ, searchHits, searching, searchMode, replyTarget,
    selectMode, selectedSeqs, failed, flashSeq,
    errText, reportRead, onScroll, scrollToBottom, setMsgRef,
    loadLatest, pull, loadOlder, stopPolling, startPolling,
    removeLocal, closeEvents, connectEvents,
  }
}
