<script setup lang="ts">
// 对话空间:支持「我的设备 / 单聊 / 群聊」多会话。Web 与 Android 共享同一份消息,
// 打开时按 conv 拉最近 50 条,之后通过 SSE 实时补齐;连接不可用时回退 10 秒轮询。
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import LnErrorState from '@/components/ui/LnErrorState.vue'
import LnModal from '@/components/ui/LnModal.vue'
import FolderPickModal from '@/features/browse/FolderPickModal.vue'
import SpaceConversations from './SpaceConversations.vue'
import SpaceMessageRow from './SpaceMessageRow.vue'
import SpacePinnedBanner from './SpacePinnedBanner.vue'
import SpaceMultiToolbar from './SpaceMultiToolbar.vue'
import SpaceContextDrawer, { type DrawerFile, type DrawerDevice } from './SpaceContextDrawer.vue'
import SpaceForwardViewer from './SpaceForwardViewer.vue'
import {
  conversations,
  getSpaceDropDir,
  getSpaceMessage,
  listSpaceMessages,
  openSpaceEvents,
  pinSpaceMessage,
  readCursor,
  reactSpaceMessage,
  recallSpaceMessage,
  restoreSpaceMessage,
  sendSpaceMessage,
  setSpaceDropDir,
  softDeleteSpaceMessage,
  starSpaceMessage,
  uploadSpaceAttachment,
  type SpaceAttachment,
  type SpaceConversation,
  type SpaceMessage,
} from '@/api/modules/space'
import { fmtTime, fileIcon } from '@/lib/format'
import { highlightParts } from '@/lib/highlight'
import {
  isImageAttachment,
  clientIdForDevice,
  isMine,
  maxSeq,
  mergeMessages,
  messageCopyText,
  messageSnippet,
} from '@/lib/space'
import { localDeviceId } from '@/lib/device'
import { toast, toastAction } from '@/stores/toast'
import { useAppStore } from '@/stores/app'
import {
  attachmentUrl,
  canCopyImage,
  conversationSubtitle,
  conversationTitle,
  dayDividers,
  memberName,
  pickDefaultConvId,
} from './spaceModel'
import { formatFileSize, thumbUrlOf } from './spaceFiles'
import { useSpaceBatch } from './useSpaceBatch'
import { useSpaceFiles } from './useSpaceFiles'
import { useSpaceSearch } from './useSpaceSearch'
import { reactionsFromMessage, useSpaceReactions } from './useSpaceReactions'
import { buildQuoteTree, linearRecords, type TreeNode } from './spaceTree'
import type { ReactionEntry } from './spaceMessageTypes'

const PAGE = 50
const POLL_MS = 10000
const SSE_RETRY_MS = 5000

const app = useAppStore()
/** 本机浏览器设备 ID:用于把「自己发的」放右侧,对端发的放左侧。 */
const myDeviceId = localDeviceId()

// ---------- 会话（我的设备 / 单聊 / 群聊） ----------
const convs = ref<SpaceConversation[]>([])
const activeConvId = ref('')
const convLoading = ref(true)
/** 是否真的没有任何会话(空列表):消息区应显示「建会话」引导态而非孤立 spinner。 */
const noConversations = computed(() => !convLoading.value && convs.value.length === 0)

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
    // 进入时默认打开最近活跃的会话,而非固定「我的设备」。
    activeConvId.value = pickDefaultConvId(convs.value) || 'self'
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
  resetSearch()
  failed.value = []
  exitSelect()
  rx.reset()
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

/** 完整快捷键说明,放 title 兜底;窄屏 placeholder 缩短,避免裁切。 */
const fullHint = '输入消息，Enter 发送，Shift + Enter 换行'
const isNarrow = ref(false)
const composerPlaceholder = computed(() => (isNarrow.value ? '输入消息…' : fullHint))
if (typeof window !== 'undefined' && typeof window.matchMedia === 'function') {
  const update = () => { isNarrow.value = window.matchMedia('(max-width: 720px)').matches }
  update()
  window.addEventListener('resize', update)
}

const deleteTarget = ref<SpaceMessage | null>(null)
const deleting = ref(false)

/** 引用回复 */
const replyTarget = ref<SpaceMessage | null>(null)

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

const nearBottom = ref(true)
let reportedSeq = 0
let sseCtrl: AbortController | null = null
let sseRetryTimer: number | undefined
let pollTimer: number | undefined

// ---------- 拆出的组合式（搜索 / 文件 / 批量动作） ----------
const {
  searchQ,
  searchHits,
  searching,
  searchMode,
  flashSeq,
  setMsgRef,
  jumpToSeq,
  openSearchHit,
  resetSearch,
  dropSearchHits,
} = useSpaceSearch({ msgs, convParam })

const {
  filesOpen,
  filesLoading,
  filesGroups,
  filesTotal,
  thumbFailed,
  saveOpen,
  beginSave,
  onSaveDir,
  openFiles,
  onThumbError,
  previewFile,
} = useSpaceFiles({ convParam })

const {
  selectMode,
  selectedSeqs,
  batchBusy,
  forwardOpen,
  forwardTargetId,
  forwarding,
  forwardTargets,
  batchDeleteOpen,
  batchDeleting,
  enterSelect,
  toggleSelect,
  exitSelect,
  copySelected,
  batchDownloadSelected,
  openForward,
  submitForward,
  openBatchDelete,
  confirmBatchDelete,
} = useSpaceBatch({
  msgs,
  convs,
  activeConvId,
  convParam,
  selectConv,
  loadLatest,
  copyText,
  dropSearchHits,
})

// ---------- 交互增强（收藏 / 表情 / 置顶 / 撤回 / 抽屉 / 查看器 / slash） ----------
// 交互态持久化在服务端,由消息真实字段派生;rx 只保留「只看收藏」这个视图筛选开关。
const rx = useSpaceReactions()
function msgBySeq(seq: number): SpaceMessage | undefined {
  return msgs.value.find((m) => m.seq === seq)
}
/** 表情条目按 seq 从服务端真实字段派生,mine 由本机设备 ID 判定。 */
function reactionsOf(seq: number): ReactionEntry[] {
  const m = msgBySeq(seq)
  return m ? reactionsFromMessage(m, myDeviceId) : []
}

/** 用服务端返回的完整消息替换本地一条,保证交互态即时生效。 */
function applyMsg(next: SpaceMessage): void {
  const i = msgs.value.findIndex((m) => m.seq === next.seq)
  if (i >= 0) msgs.value[i] = next
  else msgs.value = mergeMessages(msgs.value, [next])
}

async function doStar(m: SpaceMessage): Promise<void> {
  const next = !m.starred
  try {
    applyMsg(await starSpaceMessage(convParam(), m.seq, next))
    toast(next ? '已收藏该消息' : '已取消收藏', 'ok')
  } catch (e) { toast(errText(e, '收藏失败'), 'err') }
}

async function doPin(m: SpaceMessage): Promise<void> {
  const next = !m.pinned
  try {
    applyMsg(await pinSpaceMessage(convParam(), m.seq, next))
    // 置顶变化时重新拉一次,清掉旧置顶项的本地状态。
    await refreshMessage(m.seq)
    toast(next ? '已置顶该消息' : '已取消置顶', 'ok')
  } catch (e) { toast(errText(e, '置顶失败'), 'err') }
}

async function doReact(m: SpaceMessage, emoji: string): Promise<void> {
  const row = (m.reactions ?? []).find((r) => r.emoji === emoji)
  const add = !(row?.devices ?? []).includes(myDeviceId)
  try {
    applyMsg(await reactSpaceMessage(convParam(), m.seq, emoji, add))
  } catch (e) { toast(errText(e, '回应失败'), 'err') }
}

/** SSE 交互事件定点刷新一条(seq 不变,after 游标拉不到)。 */
async function refreshMessage(seq: number): Promise<void> {
  try {
    applyMsg(await getSpaceMessage(seq, convParam()))
  } catch {
    /* 定点刷新失败时下次全量同步会补回 */
  }
}

const pinnedMessage = computed(() => msgs.value.find((m) => m.pinned) ?? null)
/** 引用子枝计数：用于消息行的 thread badge。 */
function threadCountOf(seq: number): number {
  return msgs.value.filter((m) => m.replyTo === seq).length
}
/** 被删除的原消息 seq（引用块显示「原消息已删除」）。 */
function quoteDeletedIds(): number[] {
  const alive = new Set(msgs.value.map((m) => m.seq))
  const ids = new Set<number>()
  for (const m of msgs.value) if (m.replyTo && !alive.has(m.replyTo)) ids.add(m.replyTo)
  return [...ids]
}

const drawerOpen = ref(false)
const viewerOpen = ref(false)
const viewerTab = ref<'linear' | 'tree'>('linear')
const viewerTitle = ref('聊天记录')
const viewerSub = ref('')
const viewerRecords = ref<SpaceMessage[]>([])
const viewerTree = ref<TreeNode[]>([])

function openViewer(title: string, records: SpaceMessage[], sub = ''): void {
  viewerTitle.value = title
  viewerSub.value = sub
  viewerRecords.value = records
  viewerTree.value = buildQuoteTree(records).forest
  viewerTab.value = 'linear'
  viewerOpen.value = true
}
function openThreadViewer(seq: number): void {
  const tree = buildQuoteTree(msgs.value, seq)
  viewerTitle.value = '消息引用树'
  viewerSub.value = `定位 #${seq}`
  viewerTree.value = tree.forest
  viewerRecords.value = []
  viewerTab.value = 'tree'
  viewerOpen.value = true
}

/** 右侧抽屉的近期文件 / 在线设备，从当前消息与会话派生。 */
const drawerFiles = computed<DrawerFile[]>(() => {
  const seen = new Set<string>()
  const out: DrawerFile[] = []
  for (const m of msgs.value) {
    for (const a of m.attachments ?? []) {
      if (seen.has(a.id)) continue
      seen.add(a.id)
      out.push({ name: a.name, size: a.size, created: a.created, kind: a.mime || '' })
    }
  }
  return out.sort((a, b) => b.created - a.created).slice(0, 8)
})
const drawerDevices = computed<DrawerDevice[]>(() => {
  const map = new Map<string, DrawerDevice>()
  for (const m of msgs.value) {
    const name = (m.deviceName || '').trim()
    if (!name) continue
    const platform = (m.platform || '').toLowerCase().includes('android') || /真我|手机|android/i.test(name) ? 'android' : 'pc'
    if (!map.has(name)) map.set(name, { name, platform, online: true })
  }
  const list = [...map.values()]
  if (list.length === 0) list.push({ name: '本机 · Web', platform: 'pc', online: true, current: true })
  return list
})
/** 账号级落盘目录(服务端真实配置);读取失败时回落到展示默认值。 */
const dropDir = ref('Chat/my_device')
const dropPath = computed(() => `/Storage/${dropDir.value}/`)
const dropEditOpen = ref(false)
const dropEditValue = ref('')
const dropSaving = ref(false)

async function loadDropDir(): Promise<void> {
  try {
    const r = await getSpaceDropDir()
    dropDir.value = r.dir || r.default || 'Chat/my_device'
  } catch {
    // 旧服务端没有该接口时保留默认值,不影响其它功能。
  }
}

function openDropEdit(): void {
  dropEditValue.value = dropDir.value
  dropEditOpen.value = true
}

async function saveDropDir(): Promise<void> {
  if (dropSaving.value) return
  dropSaving.value = true
  try {
    const r = await setSpaceDropDir(dropEditValue.value.trim())
    dropDir.value = r.dir
    dropEditOpen.value = false
    toast('落盘目录已更新', 'ok')
  } catch (e) {
    toast(errText(e, '保存落盘目录失败'), 'err')
  } finally {
    dropSaving.value = false
  }
}
const archivedBytes = computed(() => drawerFiles.value.reduce((n, f) => n + f.size, 0))
const retentionDays = 90
const quotaBytes = computed(() => 0)

/** 只看收藏：从服务端真实 starred 字段过滤。 */
const visibleMsgs = computed(() => (rx.starOnly.value ? msgs.value.filter((m) => m.starred) : msgs.value))
/** 日期分隔条：跨天时在首条消息前插入，与设计稿一致。 */
const dividers = computed(() => dayDividers(visibleMsgs.value))

// slash 命令
const slashOpen = ref(false)
const SLASH = [
  { cmd: '/backup', desc: '触发增量备份快照' },
  { cmd: '/share', desc: '生成本会话分享链接' },
  { cmd: '/status', desc: '插入 NAS 运行状态' },
] as const
function onDraftInput(): void {
  slashOpen.value = draft.value.startsWith('/') && !draft.value.includes(' ')
}
function applySlash(cmd: string): void {
  draft.value = ''
  slashOpen.value = false
  if (cmd === '/backup') {
    void copyText('/backup', '已插入 /backup（一期演示，未触达后端）')
  } else if (cmd === '/share') {
    void copyText(`${window.location.origin}/#/space?conv=${encodeURIComponent(activeConvId.value)}`, '已复制本会话链接')
  } else if (cmd === '/status') {
    const s = 'NAS 运行状态：正常（一期演示占位）'
    draft.value = s
    void nextTick(() => draftEl.value?.focus())
  }
}

// 拖拽 / 粘贴上传
const dragOver = ref(false)
function onDrop(e: DragEvent): void {
  dragOver.value = false
  const files = Array.from(e.dataTransfer?.files ?? [])
  for (const f of files) void uploadAndSend(f)
}
function onPaste(e: ClipboardEvent): void {
  const files = Array.from(e.clipboardData?.files ?? [])
  const images = files.filter((f) => f.type.startsWith('image/'))
  for (const f of images) void uploadAndSend(f)
}

function selectAllMessages(): void {
  const all = visibleMsgs.value.map((m) => m.seq)
  for (const seq of all) if (!selectedSeqs.value.includes(seq)) toggleSelect(seq)
}

// 导出 / 归档为 MD（基于已加载消息与 replyTo，纯前端）
function exportRowsAsMd(rows: SpaceMessage[], fileName: string, doneText: string): void {
  if (rows.length === 0) return
  const lines = rows.map((m) => {
    const reply = m.replyTo ? `> 回复 #${m.replyTo}${m.replyText ? `：${m.replyText}` : ''}\n\n` : ''
    const atts = (m.attachments ?? []).map((a) => `- [附件] ${a.name}`).join('\n')
    return `### ${senderLabel(m)} · ${fmtTime(m.created)}\n\n${reply}${m.text || ''}${atts ? `\n${atts}` : ''}\n`
  })
  const blob = new Blob([`# ${chatTitle.value}\n\n${lines.join('\n')}`], { type: 'text/markdown;charset=utf-8' })
  const a = document.createElement('a')
  a.href = URL.createObjectURL(blob)
  a.download = fileName
  a.click()
  URL.revokeObjectURL(a.href)
  toast(doneText, 'ok')
}
function exportMd(): void {
  const rows = msgs.value.filter((m) => selectedSeqs.value.includes(m.seq)).sort((a, b) => a.created - b.created)
  exportRowsAsMd(rows, `${chatTitle.value}-${Date.now()}.md`, `已导出 ${rows.length} 条消息`)
}
/** 归档：把选中消息连同引用关系导出为合集 MD，落到 /Storage/Collections/chat_archive.md（设计稿语义）。 */
function archiveSelected(): void {
  const rows = msgs.value.filter((m) => selectedSeqs.value.includes(m.seq)).sort((a, b) => a.created - b.created)
  exportRowsAsMd(rows, `chat_archive-${Date.now()}.md`, `已将 ${rows.length} 条消息归档到合集`)
}

function openExternal(url: string): void {
  window.open(url, '_blank', 'noopener')
}
function previewDrawerFile(f: DrawerFile): void {
  const m = msgs.value.find((x) => x.attachments?.some((a) => a.name === f.name))
  const att = m?.attachments?.find((a) => a.name === f.name)
  if (att) openImage(att)
  else toast('该文件暂无在线预览', 'info')
}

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
  nearBottom.value = el.scrollHeight - el.scrollTop - el.clientHeight < 120
}

function scrollToBottom(force = false) {
  void nextTick(() => {
    const el = listEl.value
    if (!el) return
    if (force || nearBottom.value) el.scrollTop = el.scrollHeight
  })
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
  dropSearchHits([seq])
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
      if (ev.type === 'delete') {
        removeLocal(ev.seq)
      } else if (ev.type === 'message') {
        // 新消息走增量;已存在 seq 的交互态变化(收藏/置顶/表情/撤回)定点刷新。
        if (msgBySeq(ev.seq)) void refreshMessage(ev.seq)
        else void pull()
      } else {
        void pull()
      }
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
  nearBottom.value = true
  scrollToBottom(true)
  void reportRead(cursor.value)
}

async function sendText() {
  const text = draft.value.trim()
  if (!text || sending.value) return
  const clientId = clientIdForDevice(myDeviceId)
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
  const clientId = clientIdForDevice(myDeviceId)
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

// ---------- 附件 ----------
function openImage(a: SpaceAttachment) {
  window.open(attachmentUrl(a), '_blank', 'noopener')
}

async function confirmDelete() {
  const m = deleteTarget.value
  if (!m || deleting.value) return
  deleting.value = true
  const seq = m.seq
  const conv = convParam()
  try {
    // 软删除:5 分钟内可从 toast 撤销,服务端保留消息与附件。
    await softDeleteSpaceMessage(conv, seq)
    removeLocal(seq)
    deleteTarget.value = null
    toastAction('消息已删除', '撤销', async () => {
      try {
        await restoreSpaceMessage(conv, seq)
        await refreshMessage(seq)
        toast('已撤销删除', 'ok')
      } catch (e) { toast(errText(e, '撤销失败'), 'err') }
    })
  } catch (e) {
    toast(errText(e, '删除失败'), 'err')
  } finally {
    deleting.value = false
  }
}

/** 撤回自己发送的消息(2 分钟内);服务端替换为占位文案,5 分钟内可撤销。 */
async function doRecall(m: SpaceMessage): Promise<void> {
  const conv = convParam()
  try {
    await recallSpaceMessage(conv, m.seq)
    await refreshMessage(m.seq)
    toastAction('已撤回该消息', '撤销', async () => {
      try {
        await restoreSpaceMessage(conv, m.seq)
        await refreshMessage(m.seq)
        toast('已撤销撤回', 'ok')
      } catch (e) { toast(errText(e, '撤销失败'), 'err') }
    })
  } catch (e) { toast(errText(e, '撤回失败'), 'err') }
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
  void loadDropDir()
  await loadConversations()
  await loadLatest()
  connectEvents()
  document.addEventListener('visibilitychange', onVisibility)
})

onBeforeUnmount(() => {
  closeEvents()
  stopPolling()
  document.removeEventListener('visibilitychange', onVisibility)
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
            <button class="sp2__icon" :class="{ on: selectMode }" type="button" title="多选消息" @click="selectMode ? exitSelect() : enterSelect()">
              <LnIcon name="square" :size="16" />
            </button>
            <button class="sp2__icon" :class="{ on: rx.starOnly.value }" type="button" title="只看收藏" @click="rx.toggleStarOnly()">
              <LnIcon name="star" :size="16" />
            </button>
            <button class="sp2__icon" type="button" title="会话成员" @click="showMembers">
              <LnIcon name="users" :size="16" />
            </button>
            <LnBtn class="sp2__files" variant="ghost" size="sm" @click="openFiles">
              <LnIcon name="file" :size="15" />
              文件
            </LnBtn>
            <LnBtn class="sp2__files" variant="ghost" size="sm" title="合并记录" @click="openViewer(chatTitle, linearRecords(msgs), `共 ${msgs.length} 条`)">
              <LnIcon name="list" :size="15" />
              记录
            </LnBtn>
            <button class="sp2__icon" :class="{ on: drawerOpen }" type="button" title="空间信息" @click="drawerOpen = !drawerOpen">
              <LnIcon name="info" :size="16" />
            </button>
          </div>
        </div>
        <SpacePinnedBanner
          v-if="pinnedMessage"
          :text="messageSnippet(pinnedMessage, 60)"
          @jump="jumpToSeq(pinnedMessage.seq)"
          @unpin="pinnedMessage && doPin(pinnedMessage)"
        />
        <SpaceMultiToolbar
          v-if="selectMode"
          :count="selectedSeqs.length"
          :busy="batchBusy"
          @select-all="selectAllMessages"
          @copy="copySelected"
          @forward="openForward"
          @archive="archiveSelected"
          @export-md="exportMd"
          @download="batchDownloadSelected"
          @del="openBatchDelete"
          @cancel="exitSelect"
        />
        <button class="back-bottom" :class="{ 'back-bottom--show': !nearBottom }" type="button" title="回到底部" @click="scrollToBottom(true)">
          <LnIcon name="arrow-down" :size="18" />
        </button>
        <div class="space__panel" @dragover.prevent="dragOver = true" @dragleave="dragOver = false" @drop.prevent="onDrop">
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

          <div v-if="noConversations" class="space__center" data-testid="space-no-conv">
            <LnEmptyState
              compact
              icon="chat"
              title="还没有会话"
              hint="点左侧「新建」发起单聊或群聊。"
            />
          </div>
          <div v-else-if="loading" class="space__center"><LnSpinner /></div>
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
            <template v-for="m in visibleMsgs" :key="m.seq">
            <div v-if="dividers.has(m.seq)" class="msg-day"><span>{{ dividers.get(m.seq) }}</span></div>
            <div
              :ref="(el) => setMsgRef(m.seq, el as HTMLElement)"
              class="msg-row-wrap"
            >
              <SpaceMessageRow
                :msg="m"
                :mine="isMine(m, myDeviceId)"
                :who="metaWho(m)"
                :flash="flashSeq === m.seq"
                :selected="selectedSeqs.includes(m.seq)"
                :select-mode="selectMode"
                :starred="!!m.starred"
                :pinned="!!m.pinned"
                :reactions="reactionsOf(m.seq)"
                :thread-count="threadCountOf(m.seq)"
                :quote-deleted-ids="quoteDeletedIds()"
                :copy-image-supported="copyImageSupported"
                :thumb-failed="thumbFailed"
                :search-hit="flashSeq === m.seq"
                @check="toggleSelect(m.seq)"
                @react="(e) => doReact(m, e)"
                @copy="copyMessage(m)"
                @reply="beginReply(m)"
                @star="doStar(m)"
                @pin="doPin(m)"
                @multi="enterSelect(m.seq)"
                @del="deleteTarget = m"
                @recall="doRecall(m)"
                @quote-jump="jumpToSeq(m.replyTo ?? 0)"
                @thread="openThreadViewer(m.seq)"
                @image="openImage"
                @copy-image="copyImage"
                @thumb-error="onThumbError"
                @open-link="openExternal"
              />
              <!-- 保存到存储库：消息行未放该按钮，保留在悬浮区外的一行小工具栏 -->
              <div class="msg-row-wrap__acts" v-if="!selectMode && m.attachments?.length">
                <button
                  v-for="a in m.attachments.filter((x) => !isImageAttachment(x))"
                  :key="a.id"
                  class="msg-row-wrap__save"
                  type="button"
                  title="保存到存储库"
                  @click="beginSave(a)"
                >
                  <LnIcon name="folder-plus" :size="13" /> 保存
                </button>
              </div>
            </div>
            </template>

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
        <div v-if="uploading" class="composer__prog">
          <span class="composer__prog-text">正在上传 {{ uploading.name }} · {{ Math.round(uploading.pct * 100) }}%</span>
          <span class="composer__bar"><i :style="{ width: `${Math.round(uploading.pct * 100)}%` }" /></span>
        </div>
        <div class="composer__strip">
          <button class="composer__path" type="button" title="点击修改附件落盘目录" @click="openDropEdit">
            <LnIcon name="drive" :size="14" />
            <span>附件落盘：{{ dropPath }}</span>
            <LnIcon name="edit" :size="11" />
          </button>
          <div v-if="replyTarget" class="composer__reply">
            <span class="composer__reply-text">回复 {{ senderLabel(replyTarget) }}：{{ messageSnippet(replyTarget) }}</span>
            <button class="composer__reply-x" type="button" title="取消引用" @click="replyTarget = null"><LnIcon name="x" :size="14" /></button>
          </div>
        </div>
        <div class="slash" :class="{ 'slash--show': slashOpen }">
          <div class="slash__title">快捷指令（按 Enter 执行）</div>
          <button v-for="s in SLASH" :key="s.cmd" class="slash__item" type="button" @click="applySlash(s.cmd)">
            <code>{{ s.cmd }}</code><span>{{ s.desc }}</span>
          </button>
        </div>
        <div class="composer__row">
          <button class="composer__attach" type="button" title="发送文件（也可拖拽/粘贴截图）" :disabled="!!uploading" @click="pickFiles">
            <LnIcon name="plus" :size="20" />
          </button>
          <textarea
            ref="draftEl"
            v-model="draft"
            class="composer__input"
            rows="2"
            :placeholder="composerPlaceholder"
            :title="fullHint"
            @input="onDraftInput"
            @paste="onPaste"
            @keydown.enter.exact.prevent="slashOpen ? applySlash(draft.trim()) : sendText()"
          />
          <LnBtn class="composer__send" variant="primary" :loading="sending" :disabled="!draft.trim() || sending" @click="sendText">
            发送
          </LnBtn>
        </div>
        <input ref="fileInput" type="file" multiple hidden @change="onFilesPicked" />
      </footer>
        </div>
      </div>
      <SpaceContextDrawer
        :open="drawerOpen"
        :drop-path="dropPath"
        :archived-bytes="archivedBytes"
        :retention-days="retentionDays"
        :quota-bytes="quotaBytes"
        :files="drawerFiles"
        :devices="drawerDevices"
        @close="drawerOpen = false"
        @copy="copyText"
        @preview="previewDrawerFile"
      />
      <div class="drop-overlay" :class="{ 'drop-overlay--show': dragOver }">
        <LnIcon name="upload" :size="36" />
        <span>松手即上传并自动落盘至 {{ dropPath }}</span>
        <small>支持图片、视频、文档</small>
      </div>
    </div>

    <SpaceForwardViewer
      :open="viewerOpen"
      :title="viewerTitle"
      :sub="viewerSub"
      :records="viewerRecords"
      :tree="viewerTree"
      @update:open="viewerOpen = $event"
    />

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

    <!-- 附件落盘目录：用户自己指定，服务端实体目录 Windows 可见、不进 Nas 索引 -->
    <LnModal :model-value="dropEditOpen" title="附件落盘目录" width="440px" @update:model-value="dropEditOpen = $event">
      <div class="drop-edit">
        <label class="drop-edit__label" for="drop-dir-input">相对目录（位于数据目录 space/drop 下）</label>
        <input
          id="drop-dir-input"
          v-model="dropEditValue"
          class="drop-edit__input"
          type="text"
          maxlength="120"
          placeholder="Chat/my_device"
          @keydown.enter.prevent="saveDropDir"
        />
        <p class="drop-edit__hint">
          发送的图片 / 文件会另存一份到这里，用原文件名；Windows 资源管理器可直接打开，
          但不会出现在 LinNasPro 的文件浏览与搜索里。留空恢复默认 <code>Chat/my_device</code>。
        </p>
      </div>
      <template #footer>
        <LnBtn variant="ghost" @click="dropEditOpen = false">取消</LnBtn>
        <LnBtn variant="primary" :loading="dropSaving" @click="saveDropDir">保存</LnBtn>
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

<style scoped src="./spaceView.css"></style>

