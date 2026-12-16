<script setup lang="ts">
// 对话空间:支持「我的设备 / 单聊 / 群聊」多会话。Web 与 Android 共享同一份消息,
// 打开时按 conv 拉最近 50 条,之后通过 SSE 实时补齐;连接不可用时回退 10 秒轮询。
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import LnErrorState from '@/components/ui/LnErrorState.vue'
import LnModal from '@/components/ui/LnModal.vue'
import FolderPickModal from '@/features/browse/FolderPickModal.vue'
import SpaceConversations from './SpaceConversations.vue'
import {
  conversations,
  deleteSpaceMessage,
  deleteSpaceMessages,
  downloadSpaceZip,
  forwardSpaceMessages,
  listSpaceMessages,
  openSpaceEvents,
  readCursor,
  saveSpaceAttachment,
  sendSpaceMessage,
  uploadSpaceAttachment,
  type SpaceAttachment,
  type SpaceConversation,
  type SpaceMessage,
} from '@/api/modules/space'
import { fmtSize, fmtTime, fileIcon } from '@/lib/format'
import { highlightParts } from '@/lib/highlight'
import {
  isAudioAttachment,
  isImageAttachment,
  isMine,
  isVideoAttachment,
  joinCopiedMessages,
  maxSeq,
  mergeMessages,
  messageCopyText,
  messageSnippet,
  newClientId,
} from '@/lib/space'
import { localDeviceId } from '@/lib/device'
import { toast } from '@/stores/toast'
import { useAppStore } from '@/stores/app'
import {
  attachmentUrl,
  canCopyImage,
  collectSeqs,
  conversationSubtitle,
  conversationTitle,
  memberName,
  parseZipFilename,
  toggleSelected,
} from './spaceModel'
import { formatFileSize, groupSpaceFiles, thumbUrlOf, type SpaceFileGroup } from './spaceFiles'

const PAGE = 50
const POLL_MS = 10000
const SSE_RETRY_MS = 5000
const SEARCH_DEBOUNCE_MS = 300

const app = useAppStore()
/** 本机浏览器设备 ID:用于把「自己发的」放右侧,对端发的放左侧。 */
const myDeviceId = localDeviceId()

// ---------- 会话（我的设备 / 单聊 / 群聊） ----------
const convs = ref<SpaceConversation[]>([])
const activeConvId = ref('')
const convLoading = ref(true)

const activeConv = computed(() => convs.value.find((c) => c.id === activeConvId.value) ?? null)

const chatTitle = computed(() => (activeConv.value ? conversationTitle(activeConv.value) : '对话空间'))
const chatMeta = computed(() => (activeConv.value ? conversationSubtitle(activeConv.value) : ''))
const chatInitial = computed(() => (chatTitle.value || '对话空间').slice(0, 1))

/** conv 省略 = 我的设备（self），保持旧接口兼容。 */
function convParam(id = activeConvId.value): string | undefined {
  return id && !id.startsWith('self') ? id : undefined
}

async function loadConversations(): Promise<void> {
  convLoading.value = true
  try {
    const r = await conversations()
    convs.value = r.items ?? []
  } catch {
    // 服务端尚未提供多会话接口时回落到「我的设备」单会话，保持旧行为仍可用。
    convs.value = [{ id: 'self', kind: 'self', title: '', members: [], last: null, unread: 0, updated: 0 }]
  } finally {
    convLoading.value = false
  }
  if (!activeConvId.value || !convs.value.some((c) => c.id === activeConvId.value)) {
    const self = convs.value.find((c) => c.kind === 'self')
    activeConvId.value = self?.id ?? convs.value[0]?.id ?? 'self'
  }
}

function senderLabel(m: SpaceMessage): string {
  const c = activeConv.value
  if (c && c.kind !== 'self') return memberName(c.members, m.sender)
  return m.sender || '我'
}

/** 消息落款：群聊/单聊显示「发送者名 · 设备名」，我的设备保持设备维度。 */
function metaWho(m: SpaceMessage): string {
  const who = senderLabel(m)
  const dev = (m.deviceName || '').trim()
  if (!activeConv.value || activeConv.value.kind === 'self') return who
  return dev ? `${who} · ${dev}` : who
}

function showMembers(): void {
  const c = activeConv.value
  if (!c || c.kind === 'self') {
    toast('我的设备：同一账号的 Web 与手机共用这条会话', 'ok')
    return
  }
  const names = c.members.map((mm) => mm.name || mm.key).join('、')
  toast(`${c.kind === 'group' ? '群聊成员' : '单聊'}：${names}`, 'ok')
}

function clearThread(): void {
  msgs.value = []
  cursor.value = 0
  reportedSeq = 0
  searchQ.value = ''
  searchHits.value = []
  failed.value = []
  exitSelect()
}

function selectConv(id: string): void {
  if (!id || id === activeConvId.value) return
  activeConvId.value = id
  clearThread()
  loading.value = true
  void loadLatest()
}

const AV_TONES = [
  'linear-gradient(135deg, var(--l-primary), color-mix(in srgb, var(--l-primary) 55%, #7c3aed))',
  'linear-gradient(135deg, var(--l-success), color-mix(in srgb, var(--l-success) 55%, #0ea5e9))',
  'linear-gradient(135deg, var(--l-amber), color-mix(in srgb, var(--l-amber) 55%, #f97316))',
  'linear-gradient(135deg, color-mix(in srgb, var(--l-primary) 70%, var(--l-ink)), var(--l-primary))',
]

/** 头像底色按名字哈希取,保证同一设备颜色稳定。 */
function avTone(name: string): string {
  let h = 0
  for (let i = 0; i < name.length; i += 1) h = (h * 31 + name.charCodeAt(i)) % 9973
  return AV_TONES[h % AV_TONES.length]
}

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
    // N2-W-1:自动恢复成功要清掉上一次的同步失败提示,否则内部错误条永久残留。
    loadError.value = ''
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
function applySent(m: SpaceMessage) {
  msgs.value = mergeMessages(msgs.value, [m])
  cursor.value = Math.max(cursor.value, m.seq)
  nearBottom = true
  scrollToBottom(true)
  void reportRead(cursor.value)
}

async function sendText() {
  const text = draft.value.trim()
  if (!text || sending.value) return
  const clientId = newClientId()
  const replyTo = replyTarget.value?.seq
  sending.value = true
  try {
    const m = await sendSpaceMessage({ text, clientId, replyTo, conv: convParam() })
    draft.value = ''
    replyTarget.value = null
    applySent(m)
  } catch (e) {
    failed.value.push({ clientId, text, replyTo, error: errText(e, '发送失败') })
  } finally {
    sending.value = false
  }
}

function pickFiles() {
  fileInput.value?.click()
}

async function onFilesPicked(e: Event) {
  const input = e.target as HTMLInputElement
  const files = Array.from(input.files ?? [])
  input.value = ''
  for (const f of files) {
    await uploadAndSend(f)
  }
}

/** 上传一个文件,完成后自动作为一条消息发出(可带上输入框里的文字)。 */
async function uploadAndSend(file: File) {
  if (uploading.value) {
    toast('请等待当前文件上传完成', 'info')
    return
  }
  const clientId = newClientId()
  const text = draft.value.trim()
  const replyTo = replyTarget.value?.seq
  uploading.value = { name: file.name, pct: 0 }
  let att: SpaceAttachment | null = null
  try {
    att = await uploadSpaceAttachment(file, (p) => {
      if (uploading.value) uploading.value.pct = p
    })
    const m = await sendSpaceMessage({ text, clientId, replyTo, conv: convParam(), attachments: [att.id] })
    draft.value = ''
    replyTarget.value = null
    applySent(m)
  } catch (e) {
    failed.value.push({
      clientId,
      text,
      replyTo,
      attachmentIds: att ? [att.id] : undefined,
      file: att ? undefined : file,
      error: errText(e, '上传或发送失败'),
    })
  } finally {
    uploading.value = null
  }
}

async function retryFailed(f: FailedSend) {
  if (f.busy) return
  f.busy = true
  try {
    let ids = f.attachmentIds
    if (f.file) {
      const att = await uploadSpaceAttachment(f.file)
      ids = [att.id]
      f.attachmentIds = ids
      f.file = undefined
    }
    const m = await sendSpaceMessage({
      text: f.text,
      clientId: f.clientId,
      replyTo: f.replyTo,
      conv: convParam(),
      attachments: ids,
    })
    failed.value = failed.value.filter((x) => x !== f)
    if (replyTarget.value && replyTarget.value.seq === f.replyTo) replyTarget.value = null
    applySent(m)
  } catch (e) {
    f.error = errText(e, '重试失败')
  } finally {
    f.busy = false
  }
}

function discardFailed(f: FailedSend) {
  failed.value = failed.value.filter((x) => x !== f)
}

// ---------- 引用回复 / 定位 ----------
function beginReply(m: SpaceMessage) {
  replyTarget.value = m
  void nextTick(() => draftEl.value?.focus())
}

// ---------- 复制 / 多选 ----------
/** ClipboardItem 仅在安全上下文可用；用于给按钮标注「复制图片 / 复制链接」。 */
const copyImageSupported = canCopyImage()

async function writeClipboardText(value: string): Promise<boolean> {
  try {
    await navigator.clipboard.writeText(value)
    return true
  } catch {
    // 非安全上下文 / 旧浏览器:退回到临时 textarea。
    try {
      const ta = document.createElement('textarea')
      ta.value = value
      ta.style.position = 'fixed'
      ta.style.opacity = '0'
      document.body.appendChild(ta)
      ta.select()
      const ok = document.execCommand('copy')
      ta.remove()
      return ok
    } catch {
      return false
    }
  }
}

async function copyText(text: string, ok = '已复制') {
  const value = text.trim()
  if (!value) {
    toast('没有可复制的文字', 'info')
    return
  }
  const done = await writeClipboardText(value)
  toast(done ? ok : '复制失败，请手动选择文字', done ? 'ok' : 'err')
}

function absoluteUrl(u: string): string {
  try {
    return new URL(u, window.location.origin).toString()
  } catch {
    return u
  }
}

/** 把任意图片 blob 转成 PNG，ClipboardItem 对 image/png 兼容性最好。 */
async function blobToPng(blob: Blob): Promise<Blob> {
  if (blob.type === 'image/png') return blob
  const bmp = await createImageBitmap(blob)
  const canvas = document.createElement('canvas')
  canvas.width = bmp.width
  canvas.height = bmp.height
  const ctx = canvas.getContext('2d')
  if (!ctx) return blob
  ctx.drawImage(bmp, 0, 0)
  return await new Promise<Blob>((resolve) => canvas.toBlob((b) => resolve(b ?? blob), 'image/png'))
}

/**
 * 复制图片：优先把附件当 blob 拉回后写剪贴板；不支持 / 无权限（含非 HTTPS 局域网）
 * 时回落到复制图片链接，并用 Toast 说明原因。
 */
async function copyImage(a: SpaceAttachment): Promise<void> {
  const url = attachmentUrl(a)
  if (copyImageSupported) {
    try {
      const res = await fetch(url)
      if (!res.ok) throw new Error(`HTTP ${res.status}`)
      const png = await blobToPng(await res.blob())
      await navigator.clipboard.write([new ClipboardItem({ 'image/png': png })])
      toast('图片已复制到剪贴板', 'ok')
      return
    } catch {
      /* 写入失败，继续回落复制链接 */
    }
  }
  const done = await writeClipboardText(absoluteUrl(url))
  if (!done) {
    toast('复制图片失败，请打开图片后手动保存', 'err')
  } else if (copyImageSupported) {
    toast('无法写入剪贴板图片，已复制图片链接', 'info')
  } else {
    toast('当前环境不支持复制图片（需 HTTPS），已复制图片链接', 'info')
  }
}

function copyMessage(m: SpaceMessage) {
  void copyText(messageCopyText(m))
}

function enterSelect(seq = 0) {
  selectMode.value = true
  selectedSeqs.value = seq > 0 ? [seq] : []
}

function toggleSelect(seq: number) {
  selectedSeqs.value = toggleSelected(selectedSeqs.value, seq)
  if (!selectedSeqs.value.length) exitSelect()
}

function exitSelect() {
  selectMode.value = false
  selectedSeqs.value = []
}

function copySelected() {
  const list = msgs.value.filter((m) => selectedSeqs.value.includes(m.seq))
  if (!list.length) return
  const n = list.length
  void copyText(joinCopiedMessages(list), n > 1 ? `已复制 ${n} 条消息` : '已复制')
  exitSelect()
}

const batchBusy = ref(false)

function saveBlob(blob: Blob, name: string) {
  const href = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = href
  a.download = name || 'attachment'
  document.body.appendChild(a)
  a.click()
  a.remove()
  window.setTimeout(() => URL.revokeObjectURL(href), 1000)
}

/**
 * 批量下载：把选中消息的所有附件在服务端打成一个 zip，前端用 blob 触发下载。
 * 文件名优先取 Content-Disposition（服务端可给可读名），取不到回落 space-<conv>-<时间>.zip。
 */
async function batchDownloadSelected(): Promise<void> {
  if (batchBusy.value) return
  const seqs = collectSeqs(msgs.value, selectedSeqs.value)
  if (!seqs.length) {
    toast('请先选择要下载的消息', 'info')
    return
  }
  batchBusy.value = true
  try {
    const { blob, disposition } = await downloadSpaceZip(convParam(), seqs)
    const name = parseZipFilename(disposition, { conv: convParam() ?? 'self' })
    saveBlob(blob, name)
    toast(`已打包下载 ${seqs.length} 条消息`, 'ok')
    exitSelect()
  } catch (e) {
    toast(errText(e, '打包下载失败'), 'err')
  } finally {
    batchBusy.value = false
  }
}

// ---------- 批量转发 ----------
const forwardOpen = ref(false)
const forwardTargetId = ref('')
const forwarding = ref(false)
/** 目标会话候选：复用现有会话列表（我的设备 / 单聊 / 群聊）。 */
const forwardTargets = computed(() => convs.value)

function openForward(): void {
  if (!selectedSeqs.value.length) {
    toast('请先选择要转发的消息', 'info')
    return
  }
  forwardTargetId.value = ''
  forwardOpen.value = true
}

async function submitForward(): Promise<void> {
  const to = forwardTargetId.value
  if (!to) {
    toast('请选择目标会话', 'info')
    return
  }
  const seqs = collectSeqs(msgs.value, selectedSeqs.value)
  if (!seqs.length || forwarding.value) return
  forwarding.value = true
  try {
    await forwardSpaceMessages({ fromConv: convParam(), seqs, toConv: convParam(to) })
    toast(`已转发 ${seqs.length} 条消息`, 'ok')
    forwardOpen.value = false
    exitSelect()
    // 切到目标会话并刷新（转发到当前会话时也刷新一次）。
    if (to === activeConvId.value) {
      await loadLatest()
    } else {
      selectConv(to)
    }
  } catch (e) {
    toast(errText(e, '转发失败'), 'err')
  } finally {
    forwarding.value = false
  }
}

// ---------- 批量删除 ----------
const batchDeleteOpen = ref(false)
const batchDeleting = ref(false)

function openBatchDelete(): void {
  if (!selectedSeqs.value.length) {
    toast('请先选择要删除的消息', 'info')
    return
  }
  batchDeleteOpen.value = true
}

async function confirmBatchDelete(): Promise<void> {
  const seqs = collectSeqs(msgs.value, selectedSeqs.value)
  if (!seqs.length || batchDeleting.value) return
  batchDeleting.value = true
  try {
    await deleteSpaceMessages(convParam(), seqs)
    const gone = new Set(seqs)
    msgs.value = msgs.value.filter((m) => !gone.has(m.seq))
    searchHits.value = searchHits.value.filter((m) => !gone.has(m.seq))
    batchDeleteOpen.value = false
    toast(`已删除 ${seqs.length} 条消息`, 'ok')
    exitSelect()
  } catch (e) {
    toast(errText(e, '删除失败'), 'err')
  } finally {
    batchDeleting.value = false
  }
}

// 消息被删除 / 重载后,清掉已不存在的选中项。
watch(msgs, (list) => {
  if (!selectMode.value) return
  const alive = new Set(list.map((m) => m.seq))
  selectedSeqs.value = selectedSeqs.value.filter((s) => alive.has(s))
  if (!selectedSeqs.value.length) exitSelect()
})

async function jumpToSeq(seq: number) {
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
  }, 1600)
}

async function openSearchHit(m: SpaceMessage) {
  searchQ.value = ''
  await nextTick()
  await jumpToSeq(m.seq)
}

// ---------- 消息搜索 ----------
async function runSearch(q: string) {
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

// ---------- 附件 ----------
function openImage(a: SpaceAttachment) {
  window.open(attachmentUrl(a), '_blank', 'noopener')
}

/** 音视频直接走附件流(带 token 查询参数),保留 Range 拖动,避免大文件整读进内存。 */
function mediaSrc(a: SpaceAttachment): string {
  return attachmentUrl(a)
}

function beginSave(a: SpaceAttachment) {
  saveTarget.value = a
  saveOpen.value = true
}

async function onSaveDir(vpath: string) {
  const att = saveTarget.value
  if (!att || saving.value) return
  saving.value = true
  try {
    const r = await saveSpaceAttachment(att.id, vpath)
    toast(`已保存为 ${r.name}`, 'ok')
    saveOpen.value = false
    saveTarget.value = null
  } catch (e) {
    toast(errText(e, '保存失败'), 'err')
  } finally {
    saving.value = false
  }
}

/** 分页拉全量消息(向前翻历史),用于「文件」聚合视图,避免只拿到首屏。 */
async function fetchAllMessagesForFiles(): Promise<SpaceMessage[]> {
  const bySeq = new Map<number, SpaceMessage>()
  let before: number | undefined
  for (let i = 0; i < 500; i += 1) {
    const r = await listSpaceMessages({ before, limit: 200, conv: convParam() })
    const batch = r.messages ?? []
    for (const m of batch) bySeq.set(m.seq, m)
    if (batch.length < 200) break
    const minSeq = batch.reduce((n, m) => Math.min(n, m.seq), Number.POSITIVE_INFINITY)
    if (!Number.isFinite(minSeq) || minSeq <= 1) break
    if (before !== undefined && minSeq >= before) break
    before = minSeq
  }
  return [...bySeq.values()].sort((a, b) => a.seq - b.seq)
}

async function openFiles(): Promise<void> {
  filesOpen.value = true
  filesLoading.value = true
  filesGroups.value = []
  thumbFailed.value = {}
  try {
    filesGroups.value = groupSpaceFiles(await fetchAllMessagesForFiles())
  } catch (e) {
    toast(errText(e, '加载文件列表失败'), 'err')
    filesOpen.value = false
  } finally {
    filesLoading.value = false
  }
}

function onThumbError(id: string): void {
  thumbFailed.value = { ...thumbFailed.value, [id]: true }
}

/** 预览聚合视图里的文件:图片走图片预览,其余在新标签打开(音视频可在线播放)。 */
function previewFile(a: SpaceAttachment): void {
  window.open(attachmentUrl(a), '_blank', 'noopener')
}

async function confirmDelete() {
  const m = deleteTarget.value
  if (!m || deleting.value) return
  deleting.value = true
  try {
    await deleteSpaceMessage(m.seq)
    removeLocal(m.seq)
    deleteTarget.value = null
    toast('消息已删除', 'ok')
  } catch (e) {
    toast(errText(e, '删除失败'), 'err')
  } finally {
    deleting.value = false
  }
}

function onVisibility() {
  if (document.hidden) {
    closeEvents()
    stopPolling()
    return
  }
  void pull()
  void reportRead(cursor.value)
  connectEvents()
}

onMounted(async () => {
  await loadConversations()
  await loadLatest()
  connectEvents()
  document.addEventListener('visibilitychange', onVisibility)
})

onBeforeUnmount(() => {
  if (searchTimer !== undefined) window.clearTimeout(searchTimer)
  if (flashTimer !== undefined) window.clearTimeout(flashTimer)
  closeEvents()
  stopPolling()
  document.removeEventListener('visibilitychange', onVisibility)
  msgEls.clear()
})
</script>

<template>
  <section class="space">
    <header class="space__head">
      <div class="space__intro">
        <h1 class="space__title">对话空间</h1>
        <p class="space__sub">支持「我的设备 / 单聊 / 群聊」，附件直接落到对应存储库；消息不做端到端加密，勿传敏感凭据。</p>
      </div>
    </header>

    <div class="sp2">
      <SpaceConversations
        :conversations="convs"
        :active-id="activeConvId"
        :loading="convLoading"
        @select="selectConv"
        @changed="loadConversations"
      />

      <div class="sp2__chat">
        <div class="sp2__chat-hd">
          <span class="sp2__av" :style="{ background: avTone(chatTitle) }">{{ chatInitial }}</span>
          <div class="sp2__tx">
            <b>{{ chatTitle }}</b>
            <small>{{ chatMeta }}</small>
          </div>
          <div class="sp2__acts">
            <label class="sp2__search">
              <LnIcon name="search" :size="15" class="sp2__search-ic" />
              <input v-model="searchQ" class="sp2__search-in" type="search" placeholder="搜索本空间消息" />
              <button v-if="searchQ" class="sp2__search-x" type="button" title="清空" @click.prevent="searchQ = ''">
                <LnIcon name="x" :size="13" />
              </button>
            </label>
            <button class="sp2__icon" type="button" title="会话成员" @click="showMembers">
              <LnIcon name="users" :size="16" />
            </button>
            <LnBtn class="sp2__files" variant="ghost" size="sm" @click="openFiles">
              <LnIcon name="file" :size="15" />
              文件
            </LnBtn>
          </div>
        </div>
        <div class="space__panel">
      <div ref="listEl" class="space__list" @scroll="onScroll">
        <!-- 消息搜索 -->
        <div v-if="searchMode" class="space__search-list">
          <div class="space__search-head">
            <span>搜索结果 · {{ searchHits.length }} 条</span>
            <LnSpinner v-if="searching" />
          </div>
          <LnEmptyState v-if="!searching && searchHits.length === 0" compact icon="search" class="space__search-empty" title="没有匹配的消息" />
          <button
            v-for="m in searchHits"
            :key="m.seq"
            class="sh"
            type="button"
            @click="openSearchHit(m)"
          >
            <span class="sh__top">
              <span class="sh__who">{{ metaWho(m) }}</span>
              <span class="sh__time">{{ fmtTime(m.created) }}</span>
            </span>
            <span class="sh__text">
              <template v-for="(p, i) in highlightParts(messageSnippet(m, 120), searchQ)" :key="i">
                <mark v-if="p.hit" class="hit">{{ p.text }}</mark>
                <template v-else>{{ p.text }}</template>
              </template>
            </span>
          </button>
        </div>

        <template v-else>
          <!-- 已有消息但同步失败:保留列表,给一条内联提示 + 重试 -->
          <div v-if="loadError && msgs.length > 0" class="space__inline-err" role="alert" data-testid="space-inline-error">
            <LnIcon name="alert" :size="14" />
            <span>{{ loadError }}</span>
            <LnBtn size="sm" variant="ghost" data-testid="space-inline-error-retry" @click="loadLatest">重试</LnBtn>
          </div>

          <div v-if="hasOlder" class="space__older">
            <LnBtn variant="ghost" size="sm" :loading="loadingOlder" @click="loadOlder">加载更早的消息</LnBtn>
          </div>

          <div v-if="loading" class="space__center"><LnSpinner /></div>
          <!-- 首屏整块失败:错误态 + 重试,与「还没有消息」空态互斥 -->
          <LnErrorState
            v-else-if="loadError && msgs.length === 0"
            title="消息没加载出来"
            :hint="loadError"
            :busy="loading"
            data-testid="space-error"
            @retry="loadLatest"
          />
          <LnEmptyState
            v-else-if="msgs.length === 0 && failed.length === 0"
            icon="chat"
            title="还没有消息"
            hint="在下方输入文字，或用左侧按钮选择文件；同一账号的手机打开对话空间即可看到。"
          />

          <template v-else>
            <article
              v-for="m in msgs"
              :key="m.seq"
              :ref="(el) => setMsgRef(m.seq, el)"
              class="msg"
              :class="[
                isMine(m, myDeviceId) ? 'msg--mine' : 'msg--other',
                {
                  'msg--flash': flashSeq === m.seq,
                  'msg--select': selectMode,
                  'msg--selected': selectMode && selectedSeqs.includes(m.seq),
                },
              ]"
              @click="selectMode && toggleSelect(m.seq)"
            >
              <div class="msg__bubble">
                <button
                  v-if="m.replyTo || m.replyText"
                  class="msg__quote"
                  type="button"
                  title="跳转到原消息"
                  @click.stop="jumpToSeq(m.replyTo ?? 0)"
                >
                  <span class="msg__quote-who">回复 {{ m.replySender || '消息' }}</span>
                  <span class="msg__quote-text">{{ m.replyText }}</span>
                </button>
                <p v-if="m.text" class="msg__text">{{ m.text }}</p>

                <div v-if="m.attachments?.length" class="msg__atts">
                  <template v-for="a in m.attachments" :key="a.id">
                    <button v-if="isImageAttachment(a)" class="att-img" type="button" @click="openImage(a)">
                      <img decoding="async" :src="attachmentUrl(a)" :alt="a.name" loading="lazy" />
                    </button>
                    <div v-else-if="isAudioAttachment(a)" class="att-media" :title="a.name">
                      <audio controls preload="metadata" :src="mediaSrc(a)" />
                    </div>
                    <div v-else-if="isVideoAttachment(a)" class="att-media att-media--video" :title="a.name">
                      <video controls playsinline preload="metadata" :src="mediaSrc(a)" :poster="thumbUrlOf(a)" />
                    </div>
                    <div v-else class="att-file">
                      <img
                        v-if="!thumbFailed[a.id]"
                        class="att-file__thumb"
                        decoding="async"
                        :src="thumbUrlOf(a)"
                        :alt="a.name"
                        loading="lazy"
                        @error="onThumbError(a.id)"
                      />
                      <LnIcon v-else :name="fileIcon(a.name, false)" :size="22" />
                      <span class="att-file__meta">
                        <span class="att-file__name" :title="a.name">{{ a.name }}</span>
                        <span class="att-file__size">{{ fmtSize(a.size) }}</span>
                      </span>
                    </div>
                    <div class="att-actions">
                      <a class="att-act" :href="attachmentUrl(a, true)" :download="a.name" title="下载">
                        <LnIcon name="download" :size="15" />
                      </a>
                      <button
                        v-if="isImageAttachment(a)"
                        class="att-act"
                        type="button"
                        :title="copyImageSupported ? '复制图片' : '复制图片链接'"
                        @click="copyImage(a)"
                      >
                        <LnIcon name="copy" :size="15" />
                      </button>
                      <button class="att-act" type="button" title="保存到存储库" @click="beginSave(a)">
                        <LnIcon name="folder-plus" :size="15" />
                      </button>
                    </div>
                  </template>
                </div>
              </div>
              <div class="msg__meta">
                <span class="msg__time">{{ metaWho(m) }} · {{ fmtTime(m.created) }}</span>
                <button v-if="!selectMode" class="msg__act" type="button" title="复制" @click.stop="copyMessage(m)">
                  <LnIcon name="copy" :size="14" />
                </button>
                <button v-if="!selectMode" class="msg__act" type="button" title="多选复制" @click.stop="enterSelect(m.seq)">
                  <LnIcon name="check-square" :size="14" />
                </button>
                <button v-if="!selectMode" class="msg__act" type="button" title="回复" @click.stop="beginReply(m)">
                  <LnIcon name="chat" :size="14" />
                </button>
                <button v-if="!selectMode" class="msg__del" type="button" title="删除消息" @click.stop="deleteTarget = m">
                  <LnIcon name="trash" :size="14" />
                </button>
              </div>
            </article>

            <!-- 发送失败待重试 -->
            <article v-for="f in failed" :key="f.clientId" class="msg msg--mine msg--failed">
              <div class="msg__bubble">
                <p v-if="f.text" class="msg__text">{{ f.text }}</p>
                <p class="msg__fail">发送失败 · {{ f.error }}</p>
                <div class="msg__fail-acts">
                  <LnBtn size="sm" variant="tonal" :loading="!!f.busy" @click="retryFailed(f)">重试</LnBtn>
                  <LnBtn size="sm" variant="ghost" @click="discardFailed(f)">丢弃</LnBtn>
                </div>
              </div>
            </article>
          </template>
        </template>
      </div>

      <footer class="composer">
        <div v-if="selectMode" class="composer__select">
          <span class="composer__select-n">已选 {{ selectedSeqs.length }} 条</span>
          <LnBtn size="sm" variant="tonal" :disabled="!selectedSeqs.length" @click="copySelected">复制</LnBtn>
          <LnBtn size="sm" variant="tonal" :disabled="!selectedSeqs.length" @click="openForward">转发</LnBtn>
          <LnBtn size="sm" variant="tonal" :loading="batchBusy" :disabled="!selectedSeqs.length" @click="batchDownloadSelected">批量下载</LnBtn>
          <LnBtn size="sm" variant="danger" :disabled="!selectedSeqs.length" @click="openBatchDelete">删除</LnBtn>
          <LnBtn size="sm" variant="ghost" @click="exitSelect">取消</LnBtn>
        </div>
        <div v-if="uploading" class="composer__prog">
          <span class="composer__prog-text">正在上传 {{ uploading.name }} · {{ Math.round(uploading.pct * 100) }}%</span>
          <span class="composer__bar"><i :style="{ width: `${Math.round(uploading.pct * 100)}%` }" /></span>
        </div>
        <div v-if="replyTarget" class="composer__reply">
          <div class="composer__reply-main">
            <span class="composer__reply-who">回复 {{ senderLabel(replyTarget) }}</span>
            <span class="composer__reply-text">{{ messageSnippet(replyTarget) }}</span>
          </div>
          <button class="composer__reply-x" type="button" title="取消引用" @click="replyTarget = null">
            <LnIcon name="x" :size="15" />
          </button>
        </div>
        <div class="composer__row">
          <button class="composer__attach" type="button" title="发送文件" :disabled="!!uploading" @click="pickFiles">
            <LnIcon name="plus" :size="20" />
          </button>
          <textarea
            ref="draftEl"
            v-model="draft"
            class="composer__input"
            rows="2"
            placeholder="输入消息，Enter 发送，Shift + Enter 换行"
            @keydown.enter.exact.prevent="sendText"
          />
          <LnBtn class="composer__send" variant="primary" :loading="sending" :disabled="!draft.trim() || sending" @click="sendText">
            发送
          </LnBtn>
        </div>
        <input ref="fileInput" type="file" multiple hidden @change="onFilesPicked" />
      </footer>
        </div>
      </div>
    </div>

    <LnModal :model-value="!!deleteTarget" title="删除消息" width="400px" @update:model-value="deleteTarget = null">
      <p class="space__confirm">删除后这条消息及其附件会一并移除，其他设备也会同步消失。</p>
      <template #footer>
        <LnBtn variant="ghost" @click="deleteTarget = null">取消</LnBtn>
        <LnBtn variant="danger" :loading="deleting" @click="confirmDelete">删除</LnBtn>
      </template>
    </LnModal>

    <!-- 批量转发：选择目标会话（现有 conversations 列表） -->
    <LnModal :model-value="forwardOpen" title="转发消息" width="440px" @update:model-value="forwardOpen = false">
      <p class="space__confirm">将所选 {{ selectedSeqs.length }} 条消息转发到目标会话，附件会一并复制到目标会话并计入配额。</p>
      <div v-if="forwardTargets.length === 0" class="space__confirm">暂无可转发的会话</div>
      <div v-else class="fwd-list">
        <div
          v-for="cv in forwardTargets"
          :key="cv.id"
          class="fwd-row"
          :class="{ on: forwardTargetId === cv.id }"
          role="button"
          :aria-pressed="forwardTargetId === cv.id"
          tabindex="0"
          @click="forwardTargetId = cv.id"
          @keydown.enter.prevent="forwardTargetId = cv.id"
          @keydown.space.prevent="forwardTargetId = cv.id"
        >
          <span class="fwd-check" :class="{ on: forwardTargetId === cv.id }">
            <LnIcon v-if="forwardTargetId === cv.id" name="check" :size="13" />
          </span>
          <span class="fwd-main">
            <b>{{ conversationTitle(cv) }}</b>
            <small>{{ conversationSubtitle(cv) }}</small>
          </span>
        </div>
      </div>
      <template #footer>
        <LnBtn variant="ghost" @click="forwardOpen = false">取消</LnBtn>
        <LnBtn variant="primary" :loading="forwarding" :disabled="!forwardTargetId" @click="submitForward">转发</LnBtn>
      </template>
    </LnModal>

    <!-- 批量删除确认 -->
    <LnModal :model-value="batchDeleteOpen" title="删除所选消息" width="400px" @update:model-value="batchDeleteOpen = false">
      <p class="space__confirm">将删除所选的 {{ selectedSeqs.length }} 条消息及其附件，其他设备也会同步消失。此操作不可撤销。</p>
      <template #footer>
        <LnBtn variant="ghost" @click="batchDeleteOpen = false">取消</LnBtn>
        <LnBtn variant="danger" :loading="batchDeleting" @click="confirmBatchDelete">删除</LnBtn>
      </template>
    </LnModal>

    <!-- 会话内「文件」聚合视图：同一会话所有附件按 图片/视频/文档/其他 分组 -->
    <LnModal :model-value="filesOpen" title="会话文件" width="760px" @update:model-value="filesOpen = $event">
      <div class="spfiles">
        <div v-if="filesLoading" class="space__center"><LnSpinner /></div>
        <LnEmptyState
          v-else-if="filesGroups.length === 0"
          compact
          icon="file"
          title="还没有文件"
          hint="这个会话里还没有附件。"
        />
        <template v-else>
          <p class="spfiles__summary">共 {{ filesTotal }} 个附件</p>
          <section v-for="g in filesGroups" :key="g.kind" class="spfiles__group">
            <h4 class="spfiles__head">
              {{ g.label }}<span class="spfiles__count">{{ g.items.length }}</span>
            </h4>
            <div class="spfiles__grid">
              <div v-for="it in g.items" :key="it.attachment.id" class="spfiles__item">
                <div
                  class="spfiles__preview"
                  role="button"
                  tabindex="0"
                  :title="`预览 ${it.attachment.name}`"
                  @click="previewFile(it.attachment)"
                  @keydown.enter.prevent="previewFile(it.attachment)"
                >
                  <span class="spfiles__thumb">
                    <img
                      v-if="isImageAttachment(it.attachment)"
                      decoding="async"
                      :src="attachmentUrl(it.attachment)"
                      :alt="it.attachment.name"
                      loading="lazy"
                    />
                    <img
                      v-else-if="!thumbFailed[it.attachment.id]"
                      decoding="async"
                      :src="thumbUrlOf(it.attachment)"
                      :alt="it.attachment.name"
                      loading="lazy"
                      @error="onThumbError(it.attachment.id)"
                    />
                    <LnIcon v-else :name="fileIcon(it.attachment.name, false)" :size="22" />
                  </span>
                  <span class="spfiles__body">
                    <span class="spfiles__name" :title="it.attachment.name">{{ it.attachment.name }}</span>
                    <span class="spfiles__meta">{{ formatFileSize(it.attachment.size) }} · {{ fmtTime(it.created) }}</span>
                    <span class="spfiles__who">{{ it.sender || '未知' }}{{ it.deviceName ? ` · ${it.deviceName}` : '' }}</span>
                  </span>
                </div>
                <div class="spfiles__acts">
                  <a class="att-act" :href="attachmentUrl(it.attachment, true)" :download="it.attachment.name" title="下载">
                    <LnIcon name="download" :size="15" />
                  </a>
                  <LnBtn variant="ghost" size="sm" @click="beginSave(it.attachment)">保存</LnBtn>
                </div>
              </div>
            </div>
          </section>
        </template>
      </div>
    </LnModal>

    <FolderPickModal :open="saveOpen" @update:open="saveOpen = $event" @confirm="onSaveDir" />
  </section>
</template>

<style scoped>
.space {
  display: flex;
  flex-direction: column;
  gap: var(--sp-4);
  height: calc(100vh - var(--header-h) - var(--sp-8) - var(--sp-4) - 56px);
  min-height: 420px;
}
.space__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--sp-4);
}
.space__title { font-size: var(--fs-2xl); font-weight: 700; letter-spacing: -0.01em; }
.space__sub {
  margin-top: var(--sp-1);
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
}
.space__side {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  flex: none;
}
.space__search { width: 190px; }
.space__state {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.space__dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--l-success);
}
.space__state--syncing .space__dot { background: var(--l-primary); }
.space__state--offline { color: var(--l-danger); }
.space__state--offline .space__dot { background: var(--l-danger); }

.space__panel {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
  overflow: hidden;
}
.space__list {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: var(--sp-4) var(--sp-5);
  display: flex;
  flex-direction: column;
  gap: var(--sp-4);
  background: var(--l-ink); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-ink) 35%, var(--l-surface));
}
.space__older { display: flex; justify-content: center; }
.space__inline-err {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  padding: var(--sp-2) var(--sp-3);
  border: var(--stroke) solid var(--l-danger);
  border-radius: var(--radius-md);
  color: var(--l-danger);
  font-size: var(--fs-caption);
}
.space__inline-err span {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.space__center {
  flex: 1;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: var(--sp-8);
}

/* 消息搜索 */
.space__search-list { display: flex; flex-direction: column; gap: var(--sp-2); }
.space__search-head {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.space__search-empty {
  padding: var(--sp-6) 0;
  text-align: center;
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
}
.sh {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: var(--sp-2) var(--sp-3);
  border-radius: var(--radius-md);
  border: var(--stroke) solid transparent;
  text-align: left;
}
.sh:hover { background: var(--l-surface-high); border-color: var(--l-outline); }
.sh__top { display: flex; align-items: center; gap: var(--sp-2); font-size: var(--fs-xs); color: var(--l-text-dim); }
.sh__who { font-weight: 600; }
.sh__text {
  font-size: var(--fs-sm);
  line-height: 1.5;
  overflow: hidden;
  display: -webkit-box;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
  overflow-wrap: anywhere;
}
.hit {
  background: var(--l-primary); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-primary) 32%, transparent);
  color: var(--l-text);
  border-radius: 3px;
  padding: 0 2px;
}

.msg {
  display: flex;
  flex-direction: column;
  gap: 4px;
  max-width: 76%;
}
.msg--mine { align-self: flex-end; align-items: flex-end; }
.msg--other { align-self: flex-start; align-items: flex-start; }

.msg__bubble {
  padding: 10px 14px;
  border-radius: var(--radius-lg);
  max-width: 100%;
  overflow-wrap: anywhere;
  box-shadow: var(--sh-ink-1);
  transition: box-shadow var(--dur-fast) var(--ease);
}
.msg--mine .msg__bubble {
  border-bottom-right-radius: 6px;
  background: var(--l-primary);
  color: var(--l-on-primary);
}
.msg--other .msg__bubble {
  border-bottom-left-radius: 6px;
  background: var(--l-surface-high);
  color: var(--l-text);
  border: var(--stroke) solid var(--l-outline);
}
.msg--flash .msg__bubble {
  box-shadow: var(--sh-ring-primary-strong);
}
.msg__text { white-space: pre-wrap; font-size: var(--fs-md); line-height: 1.55; }

.msg__quote {
  display: flex;
  flex-direction: column;
  gap: 1px;
  width: 100%;
  margin-bottom: 6px;
  padding: 5px 8px;
  border-radius: var(--radius-sm);
  border-left: 3px solid currentColor;
  text-align: left;
  background: var(--l-ink); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-ink) 12%, transparent);
}
.msg__quote:hover { background: rgb(15 23 42 / 0.22); background: color-mix(in srgb, var(--l-ink) 22%, transparent); }
.msg__quote-who { font-size: var(--fs-xs); font-weight: 600; opacity: 0.85; }
.msg__quote-text {
  font-size: var(--fs-xs);
  opacity: 0.8;
  overflow: hidden;
  display: -webkit-box;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
  overflow-wrap: anywhere;
}

.msg__atts { display: flex; flex-direction: column; gap: var(--sp-2); margin-top: var(--sp-2); }
.msg__atts:first-child { margin-top: 0; }
.msg__meta {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  padding: 0 4px;
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}
.msg__src {
  display: inline-flex;
  align-items: center;
  max-width: 240px;
  padding: 1px 7px;
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
  border: var(--stroke) solid var(--l-outline);
  font-size: var(--fs-xs);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.msg__time { flex: none; }
.msg__act,
.msg__del {
  color: var(--l-text-dim);
  padding: 2px;
  border-radius: var(--radius-sm);
  opacity: 0;
  transition: opacity var(--dur-fast) var(--ease), color var(--dur-fast) var(--ease);
}
.msg:hover .msg__act,
.msg:hover .msg__del { opacity: 1; }
.msg__act:hover { color: var(--l-primary); background: var(--l-surface-high); }
.msg__del:hover { color: var(--l-danger); background: var(--l-surface-high); }
/* 多选模式:整条消息可点选,气泡内的按钮暂时失效,避免误触打开附件。 */
.msg--select { cursor: pointer; }
.msg--select .msg__bubble { pointer-events: none; }
.msg--selected .msg__bubble {
  box-shadow: var(--sh-ring-primary-inset);
}

/* 发送失败 */
.msg--failed .msg__bubble {
  background: var(--l-danger); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-danger) 14%, var(--l-surface));
  border: 1px solid var(--l-outline); /* fallback: color-mix 不支持时 */
  border: var(--stroke) solid color-mix(in srgb, var(--l-danger) 45%, var(--l-outline));
  color: var(--l-text);
}
.msg__fail { margin-top: 4px; font-size: var(--fs-xs); color: var(--l-danger); }
.msg__fail-acts { display: flex; align-items: center; gap: var(--sp-2); margin-top: var(--sp-2); }

.att-img {
  display: block;
  border-radius: var(--radius-md);
  overflow: hidden;
  background: var(--l-ink);
  max-width: 320px;
}
.att-img img {
  display: block;
  width: 100%;
  max-height: 320px;
  object-fit: cover;
}
.att-media { max-width: 320px; }
.att-media audio { width: 100%; min-width: 240px; }
.att-media video {
  display: block;
  width: 100%;
  max-width: 320px;
  max-height: 320px;
  border-radius: var(--radius-md);
  background: var(--l-ink);
}
.att-file {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  min-width: 220px;
  max-width: 340px;
  padding: var(--sp-2);
  border-radius: var(--radius-md);
  background: var(--l-ink); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-ink) 10%, var(--l-surface));
  border: var(--stroke) solid var(--l-outline);
}
.msg--mine .att-file {
  background: var(--l-ink); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-ink) 26%, var(--l-primary));
  border-color: transparent;
}
.att-file__meta { display: flex; flex-direction: column; min-width: 0; gap: 1px; }
.att-file__name {
  font-size: var(--fs-sm);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.att-file__size { font-size: var(--fs-xs); opacity: 0.8; }
.att-actions { display: flex; gap: 6px; justify-content: flex-end; }
.att-act {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 28px;
  border-radius: var(--radius-sm);
  color: inherit;
  background: var(--l-ink); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-ink) 18%, transparent);
}
.att-act:hover { background: rgb(15 23 42 / 0.32); background: color-mix(in srgb, var(--l-ink) 32%, transparent); }

.composer {
  border-top: var(--stroke) solid var(--l-outline);
  /* 之前右侧留 76px 给任务悬浮球让位,现在 /space 上不再显示悬浮球 */
  padding: 10px 12px;
  background: var(--l-surface);
}
@media (max-width: 720px) {
  .composer { padding: 8px 10px; }
  .composer__input { height: 38px; padding: 0 10px; }
  .composer__send { padding: 0 14px; }
}
.composer__row { display: flex; align-items: center; gap: var(--sp-2); }
.composer__send { height: 40px; }
.composer__attach {
  width: 40px;
  height: 40px;
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: var(--radius-md);
  color: var(--l-text-dim);
  background: var(--l-surface-high);
  border: var(--stroke) solid var(--l-outline);
}
.composer__attach:hover:not(:disabled) { color: var(--l-text); border-color: var(--l-primary); }
.composer__attach:disabled { opacity: 0.5; }
.composer__input {
  flex: 1;
  min-width: 0;
  height: 40px;
  padding: 0 12px;
  border-radius: var(--radius-sm);
  border: var(--stroke) solid var(--l-outline);
  background: var(--l-surface); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-surface) 96%, var(--l-ink));
  color: var(--l-text);
  font-size: var(--fs-sm);
  line-height: 20px;
  padding-top: 10px;
  resize: none;
  overflow-y: auto;
}
.composer__input:focus { border-color: var(--l-primary); outline: none; }
.composer__prog { margin-bottom: var(--sp-2); }
.composer__prog-text {
  display: block;
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
  margin-bottom: 4px;
}
.composer__bar {
  display: block;
  height: 4px;
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
  overflow: hidden;
}
.composer__bar i {
  display: block;
  height: 100%;
  background: var(--l-primary);
  transition: width var(--dur-fast) linear;
}
.composer__reply {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  margin-bottom: var(--sp-2);
  padding: 6px 8px 6px 10px;
  border-radius: var(--radius-md);
  background: var(--l-surface-high);
  border-left: 3px solid var(--l-primary);
}
.composer__reply-main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 1px; }
.composer__reply-who { font-size: var(--fs-xs); font-weight: 600; color: var(--l-primary); }
.composer__reply-text {
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.composer__reply-x {
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 26px;
  height: 26px;
  border-radius: var(--radius-sm);
  color: var(--l-text-dim);
}
.composer__reply-x:hover { color: var(--l-text); background: var(--l-outline); }
.composer__select {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  margin-bottom: var(--sp-2);
  padding: 6px 8px 6px 12px;
  border-radius: var(--radius-md);
  background: var(--l-surface-high);
  border-left: 3px solid var(--l-primary);
}
.composer__select-n { flex: 1; font-size: var(--fs-caption); color: var(--l-text-dim); }
.space__confirm {
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
  line-height: 1.6;
}

/* 转发目标会话列表 */
.fwd-list { display: flex; flex-direction: column; gap: 4px; margin-top: var(--sp-2); max-height: 320px; overflow-y: auto; }
.fwd-row {
  display: flex;
  align-items: center;
  gap: 9px;
  padding: 8px 10px;
  border-radius: var(--radius-md);
  border: var(--stroke) solid var(--l-outline);
  cursor: pointer;
  outline: none;
  color: var(--l-text);
}
.fwd-row:hover { background: var(--l-surface-high); }
.fwd-row.on {
  border-color: var(--l-primary);
  background: var(--l-surface-high); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-primary) 12%, var(--l-surface));
}
.fwd-row:focus-visible { border-color: var(--l-primary); }
.fwd-check {
  flex: none;
  width: 18px;
  height: 18px;
  border-radius: 5px;
  border: var(--stroke) solid var(--l-outline);
  display: grid;
  place-items: center;
  color: var(--l-on-primary);
}
.fwd-check.on { background: var(--l-primary); border-color: var(--l-primary); }
.fwd-main { display: flex; flex-direction: column; min-width: 0; gap: 1px; }
.fwd-main b { font-size: var(--fs-sm); font-weight: 600; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.fwd-main small { font-size: var(--fs-xs); color: var(--l-text-dim); }

@media (max-width: 900px) {
  .space { height: calc(100vh - var(--header-h) - var(--sp-3) * 2); }
  .msg { max-width: 88%; }
  .space__sub { display: none; }
  .space__search { width: 140px; }
}
@media (hover: none) {
  .msg__act,
  .msg__del { opacity: 1; }
}

/* ---------- 聊天:单卡两栏(对齐 v9 原型) ---------- */
.sp2 {
  flex: 1;
  min-height: 0;
  display: grid;
  grid-template-columns: 210px minmax(0, 1fr);
  gap: 0;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
  background: var(--l-surface);
  overflow: hidden;
  box-shadow: var(--card-shadow);
  height: min(calc(100vh - var(--header-h) - 150px), 680px);
  min-height: 480px;
}
.sp2__list {
  display: flex;
  flex-direction: column;
  min-height: 0;
  border-right: var(--stroke) solid var(--l-outline);
  background: var(--l-surface); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-surface) 96%, var(--l-ink));
  padding: 10px 8px;
}
.sp2__list-hd {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-2);
  padding: 2px 6px 8px;
}
.sp2__list-hd > span { font-size: var(--fs-sm); font-weight: 600; }
.sp2__add {
  width: 26px;
  height: 26px;
  display: grid;
  place-items: center;
  border-radius: var(--radius-sm);
  color: var(--l-text-dim);
}
.sp2__add:hover { background: var(--l-surface-high); color: var(--l-text); }
.sp2__threads { flex: 1; min-height: 0; overflow-y: auto; display: flex; flex-direction: column; gap: 2px; }
.sp2__thread {
  display: flex;
  align-items: center;
  gap: 9px;
  width: 100%;
  min-width: 0;
  padding: 8px;
  border-radius: var(--radius-sm);
  text-align: left;
  color: var(--l-text);
}
.sp2__thread:hover { background: var(--l-surface-high); }
.sp2__thread.on { background: var(--l-surface); background: color-mix(in srgb, var(--l-primary) 14%, var(--l-surface)); }
.sp2__av {
  flex: none;
  width: 30px;
  height: 30px;
  border-radius: var(--radius-sm);
  display: grid;
  place-items: center;
  color: #fff;
  font-size: var(--fs-sm);
  font-weight: 700;
}
.sp2__tx { display: flex; flex-direction: column; min-width: 0; }
.sp2__tx b {
  font-size: var(--fs-sm);
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.sp2__tx small {
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.sp2__chat {
  display: flex;
  flex-direction: column;
  min-height: 0;
  min-width: 0;
}
.sp2__chat-hd {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 14px;
  border-bottom: var(--stroke) solid var(--l-outline);
}
.sp2__chat-hd .sp2__tx b { font-size: var(--fs-md); }
.sp2__acts { margin-left: auto; display: flex; align-items: center; gap: var(--sp-2); }
.sp2__search {
  position: relative;
  display: flex;
  align-items: center;
  width: 200px;
  height: 32px;
  border-radius: var(--radius-md);
  border: var(--stroke) solid var(--l-outline);
  background: var(--l-surface-high);
}
.sp2__search:focus-within { border-color: var(--l-primary); box-shadow: var(--sh-ring-primary); }
.sp2__search-ic { position: absolute; left: 9px; color: var(--l-text-dim); pointer-events: none; }
.sp2__search-in {
  width: 100%;
  height: 100%;
  padding: 0 28px 0 30px;
  border: 0;
  background: none;
  font-size: var(--fs-caption);
  color: var(--l-text);
  outline: none;
  -webkit-appearance: none;
}
.sp2__search-in::-webkit-search-cancel-button { display: none; }
.sp2__search-x {
  position: absolute;
  right: 5px;
  width: 20px;
  height: 20px;
  display: flex;
  align-items: center;
  justify-content: center;
  border-radius: var(--radius-sm);
  color: var(--l-text-dim);
}
.sp2__search-x:hover { background: var(--l-surface); color: var(--l-text); }
.sp2__state { display: inline-flex; align-items: center; }
.sp2__state i {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--l-success);
}
.sp2__state--syncing i { background: var(--l-primary); }
.sp2__state--offline i { background: var(--l-danger); }
.sp2__icon {
  width: 30px;
  height: 30px;
  display: grid;
  place-items: center;
  border-radius: var(--radius-sm);
  color: var(--l-text-dim);
}
.sp2__icon:hover,
.sp2__icon.on { background: var(--l-surface-high); color: var(--l-text); }
.sp2__searchbar {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  padding: 8px 12px;
  border-bottom: var(--stroke) solid var(--l-outline);
  background: var(--l-surface-high);
}
.sp2__searchbar-x {
  flex: none;
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
  padding: 4px 8px;
  border-radius: var(--radius-sm);
}
.sp2__searchbar-x:hover { background: var(--l-surface); color: var(--l-text); }

/* 聊天卡内部沿用原来的面板,去掉重复边框与底色 */
.sp2__chat .space__panel {
  border: 0;
  border-radius: 0;
  background: transparent;
  flex: 1;
  min-height: 0;
}
.sp2__chat .space__list {
  background: var(--l-surface); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-surface) 92%, var(--l-ink));
  padding: 16px 14px;
}
.sp2__chat .msg__bubble { border-radius: var(--radius-md); padding: 9px 12px; }
.sp2__chat .msg--mine .msg__bubble { border-color: transparent; }
.sp2__chat .msg--other .msg__bubble {
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
}
.sp2__chat .msg__text { font-size: var(--fs-sm); line-height: 1.6; }
.sp2__chat .msg__meta { padding: 0 2px; font-size: var(--fs-xs); }
.sp2__chat .composer { padding: 10px 12px; }

@media (max-width: 900px) {
  .sp2 { grid-template-columns: minmax(0, 1fr); height: auto; }
  .sp2__list { display: none; }
}

/* 窄屏主标题降到 20px(与 LnPageHead / 我的文件一致,避免每页各写一套) */
@media (max-width: 720px) {
  .space__title { font-size: var(--fs-xl); }
}

/* 非图片附件缩略图(视频首帧 / 文档缩略),加载失败回落类型图标 */
.att-file__thumb {
  width: 40px;
  height: 40px;
  flex: none;
  object-fit: cover;
  border-radius: var(--radius-sm);
  border: var(--stroke) solid var(--l-outline);
  background: var(--l-surface-high, var(--l-surface));
}
.sp2__files { flex: none; gap: 4px; }

/* 会话内「文件」聚合视图 */
.spfiles { display: flex; flex-direction: column; gap: 14px; max-height: 68vh; overflow-y: auto; }
.spfiles__summary { margin: 0; font-size: var(--fs-sm); color: var(--l-text-dim); }
.spfiles__group { display: flex; flex-direction: column; gap: 8px; }
.spfiles__head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 0;
  font-size: var(--fs-sm);
  font-weight: 600;
  color: var(--l-text);
}
.spfiles__count {
  min-width: 20px;
  padding: 0 6px;
  border-radius: var(--radius-pill);
  background: var(--l-surface-high, var(--l-surface));
  color: var(--l-text-dim);
  font-size: var(--fs-xs);
  text-align: center;
}
.spfiles__grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(300px, 1fr)); gap: 8px; }
.spfiles__item {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-sm);
  background: var(--l-surface);
}
.spfiles__preview {
  display: flex;
  align-items: center;
  gap: 10px;
  flex: 1 1 auto;
  min-width: 0;
  cursor: pointer;
  border-radius: var(--radius-sm);
}
.spfiles__preview:focus-visible { outline: 2px solid var(--l-primary); outline-offset: 2px; }
.spfiles__thumb {
  width: 44px;
  height: 44px;
  flex: none;
  display: grid;
  place-items: center;
  overflow: hidden;
  border-radius: var(--radius-sm);
  background: var(--l-surface-high, var(--l-surface));
  color: var(--l-text-dim);
}
.spfiles__thumb img { width: 100%; height: 100%; object-fit: cover; }
.spfiles__body { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.spfiles__name {
  font-size: var(--fs-sm);
  color: var(--l-text);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.spfiles__meta,
.spfiles__who { font-size: var(--fs-xs); color: var(--l-text-dim); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.spfiles__acts { display: flex; align-items: center; gap: 4px; flex: none; }
</style>
