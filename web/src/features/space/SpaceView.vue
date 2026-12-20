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
import SpaceMessageRow from './SpaceMessageRow.vue'
import SpacePinnedBanner from './SpacePinnedBanner.vue'
import SpaceMultiToolbar from './SpaceMultiToolbar.vue'
import SpaceContextDrawer, { type DrawerFile, type DrawerDevice } from './SpaceContextDrawer.vue'
import SpaceForwardViewer from './SpaceForwardViewer.vue'
import SpaceMembersModal from './SpaceMembersModal.vue'
import {
  conversations,
  deleteSpaceDropFile,
  getSpaceDropDir,
  getSpaceMessage,
  listSpaceDropDirs,
  listSpaceMessages,
  mkdirSpaceDropDir,
  openSpaceEvents,
  pinSpaceMessage,
  readCursor,
  reactSpaceMessage,
  recallSpaceMessage,
  restoreSpaceDropFile,
  restoreSpaceMessage,
  sendSpaceMessage,
  setSpaceDropDir,
  softDeleteSpaceMessage,
  spacePeers,
  starSpaceMessage,
  uploadSpaceAttachment,
  type SpaceAttachment,
  type SpaceConversation,
  type SpaceDropDirEntry,
  type SpaceMessage,
  type SpacePeerAccount,
  type SpacePeerDevice,
} from '@/api/modules/space'
import { fmtTime, fileIcon } from '@/lib/format'
import { highlightParts } from '@/lib/highlight'
import {
  isImageAttachment,
  clientIdForDevice,
  isMine,
  maxSeq,
  mergeMessages,
  messageSnippet,
} from '@/lib/space'
import { localDeviceId, localDeviceName } from '@/lib/device'
import { toast, toastAction } from '@/stores/toast'
import { useAppStore } from '@/stores/app'
import {
  attachmentUrl,
  conversationSubtitle,
  conversationTitle,
  dayDividers,
  memberName,
  pickDefaultConvId,
} from './spaceModel'
import { formatFileSize, thumbUrlOf } from './spaceFiles'
import {
  convKey,
  loadConvDropDirs,
  loadPrefs,
  mentionsMe,
  resetSpaceLocalState,
  saveConvDropDir,
  savePrefs,
  SEARCH_FILTERS,
  type SpaceArchive,
} from './spaceLocalState'
import { useSpaceArchives } from './useSpaceArchives'
import { useSpaceBatch } from './useSpaceBatch'
import { useSpaceClipboard } from './useSpaceClipboard'
import { useSpaceDelivery } from './useSpaceDelivery'
import { useSpaceFiles } from './useSpaceFiles'
import { useSpaceMentions } from './useSpaceMentions'
import { useSpaceSearch } from './useSpaceSearch'
import { useSpaceStarred } from './useSpaceStarred'
import { reactionsFromMessage, useSpaceReactions } from './useSpaceReactions'
import { buildQuoteTree, linearRecords, type TreeNode } from './spaceTree'
import type { ReactionEntry } from './spaceMessageTypes'

const PAGE = 50
const POLL_MS = 10000
const SSE_RETRY_MS = 5000

const app = useAppStore()
// 复制能力无外部依赖，提前初始化供批量动作与输入区共用。
const { copyImageSupported, copyText, copyImage, copyMessage } = useSpaceClipboard()
/** 本机浏览器设备 ID / 名称:用于把「自己发的」放右侧,对端发的放左侧。 */
const myDeviceId = localDeviceId()
const myDeviceName = localDeviceName()

// ---------- 本账号设备（在线状态 / 设备名，来自 /api/space/peers） ----------
const myDevices = ref<SpacePeerDevice[]>([])
const peerAccounts = ref<SpacePeerAccount[]>([])
async function loadPeers(): Promise<void> {
  try {
    const r = await spacePeers()
    peerAccounts.value = r.accounts ?? []
    const self = peerAccounts.value.find((a) => a.self)
    myDevices.value = self?.devices ?? []
  } catch {
    // 旧服务端 / 离线：保留空列表，界面回落到消息派生信息。
  }
}
function platformKind(platform: string, name: string): 'android' | 'pc' {
  const p = (platform || '').toLowerCase()
  if (p.includes('android') || p.includes('ios')) return 'android'
  if (p.includes('web') || p.includes('pc') || p.includes('desktop') || p.includes('windows')) return 'pc'
  return /真我|手机|android|iphone/i.test(name) ? 'android' : 'pc'
}
const onlineCount = computed(() => myDevices.value.filter((d) => d.online).length)
const isSelfConv = computed(() => !activeConv.value || activeConv.value.kind === 'self')

// ---------- 会话（我的设备 / 单聊 / 群聊） ----------
const convs = ref<SpaceConversation[]>([])
const activeConvId = ref('')
const convLoading = ref(true)
/** 是否真的没有任何会话(空列表):消息区应显示「建会话」引导态而非孤立 spinner。 */
const noConversations = computed(() => !convLoading.value && convs.value.length === 0)

const activeConv = computed(() => convs.value.find((c) => c.id === activeConvId.value) ?? null)

const chatTitle = computed(() => (activeConv.value ? conversationTitle(activeConv.value) : '对话空间'))
const chatMeta = computed(() => {
  if (isSelfConv.value) {
    // 设计稿：「Android (真我 GT7 Pro) + PC (Web 端 Chrome) 互通 · 附件自动归档」
    if (myDevices.value.length === 0) return '与我的所有设备互通 · 附件自动归档'
    const names = myDevices.value.map((d) => {
      const kind = platformKind(d.platform, d.name || '')
      const label = kind === 'android' ? 'Android' : 'PC'
      return `${label} (${d.name || d.id})`
    })
    return `${names.join(' + ')} 互通 · 附件自动归档`
  }
  return activeConv.value ? conversationSubtitle(activeConv.value) : ''
})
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

/** 成员 / 设备弹窗:会话成员 + 在线设备,落盘目录同屏展示。 */
const membersOpen = ref(false)
function clearThread(): void {
  msgs.value = []
  cursor.value = 0
  reportedSeq = 0
  resetSearch()
  delivery.reset()
  failed.value = []
  exitSelect()
  rx.reset()
}

function selectConv(id: string): void {
  if (!id || id === activeConvId.value) return
  activeConvId.value = id
  clearThread()
  void loadDropDir()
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
const {
  open: mentionOpen,
  candidates: mentionCandidates,
  index: mentionIndex,
  move: moveMention,
  accept: acceptMention,
} = useSpaceMentions({ draft, conv: activeConv, accounts: peerAccounts })
const myMentionName = computed(() => peerAccounts.value.find((a) => a.self)?.name || activeConv.value?.members.find((m) => m.isMe)?.name || '')
function mentionedMe(m: SpaceMessage): boolean {
  return !isMine(m, myDeviceId, myDeviceName) && mentionsMe(m.text || '', myMentionName.value)
}
const syncState = ref<'idle' | 'syncing' | 'offline'>('idle')
/** 首次加载 / 增量拉取失败:整块错误态(无消息时)或内联提示(已有消息),不再只 toast。 */
const loadError = ref('')
const listEl = ref<HTMLElement | null>(null)
const draftEl = ref<HTMLTextAreaElement | null>(null)
const fileInput = ref<HTMLInputElement | null>(null)
const uploading = ref<{ name: string; pct: number } | null>(null)

/** 完整快捷键说明,放 title 兜底;窄屏 placeholder 缩短,避免裁切。 */
const fullHint = '输入消息，Enter 发送，Shift + Enter 换行；支持 Ctrl+V 粘贴截图直传'
const isNarrow = ref(false)
const isCompact = ref(false)
const composerPlaceholder = computed(() =>
  isNarrow.value ? '输入消息…' : isCompact.value ? '输入消息，Enter 发送，Shift+Enter 换行' : fullHint,
)
if (typeof window !== 'undefined' && typeof window.matchMedia === 'function') {
  const update = () => {
    isNarrow.value = window.matchMedia('(max-width: 720px)').matches
    isCompact.value = window.matchMedia('(max-width: 1180px)').matches
  }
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
let peersTimer: number | undefined

// ---------- 拆出的组合式（搜索 / 文件 / 批量动作） ----------
const {
  searchQ,
  searching,
  searchMode,
  searchFilter,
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
  resetSearch,
  dropSearchHits,
} = useSpaceSearch({ msgs, convParam })

const {
  filesOpen,
  filesLoading,
  filesGroups,
  filesTotal,
  hiddenIds,
  hideAttachment,
  restoreHidden,
  thumbFailed,
  saveOpen,
  beginSave,
  onSaveDir,
  openFiles,
  onThumbError,
  previewFile,
} = useSpaceFiles({ convParam, activeConvId })

const { starred: starredMsgs, refresh: refreshStarred } = useSpaceStarred({ activeConvId, convParam })

const {
  archives,
  addArchive,
  renameArchive,
  removeArchive,
  restoreArchive,
  exportArchive,
  exportAllArchives,
  exportStars,
} = useSpaceArchives({ activeConvId, chatTitle: () => chatTitle.value })

const delivery = useSpaceDelivery(msgs)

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
  onDeleted: () => void refreshConversations(),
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
    void refreshStarred()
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

const DRAWER_KEY = 'linnas_space_drawer'
function readDrawerPref(): boolean {
  try {
    return localStorage.getItem(DRAWER_KEY) === '1'
  } catch {
    return false
  }
}
/** 右侧「空间与落盘信息」抽屉开关记忆在 localStorage，刷新/下次进入保持。 */
const drawerOpen = ref(readDrawerPref())
watch(drawerOpen, (v) => {
  try {
    localStorage.setItem(DRAWER_KEY, v ? '1' : '0')
  } catch {
    /* 隐私模式等存储不可用时忽略 */
  }
})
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
      if (seen.has(a.id) || hiddenIds.value.has(a.id)) continue
      seen.add(a.id)
      out.push({ name: a.name, size: a.size, created: a.created, kind: a.mime || '' })
    }
  }
  return out.sort((a, b) => b.created - a.created).slice(0, 8)
})
const drawerDevices = computed<DrawerDevice[]>(() => {
  const map = new Map<string, DrawerDevice>()
  // 1) 权威来源：peers 里本账号的设备（已按设备 ID 去重、带规范名与在线状态）。
  for (const d of myDevices.value) {
    const id = (d.id || d.name || '').trim()
    if (!id) continue
    map.set(id, {
      id,
      name: d.name || d.id,
      platform: platformKind(d.platform, d.name || ''),
      online: !!d.online,
      current: !!d.id && d.id === myDeviceId,
    })
  }
  // 2) 兜底：peers 取不到（旧服务端 / 离线）时从消息派生，按 deviceId 去重，
  //    没有 deviceId 的旧消息按设备名去重；与 peers 同名的设备不再重复出现。
  const knownNames = new Set([...map.values()].map((x) => x.name))
  for (const m of msgs.value) {
    const name = (m.deviceName || '').trim()
    const did = (m.deviceId || '').trim()
    const id = did || (name ? `name:${name}` : '')
    if (!id) continue
    if (map.has(id) || (!did && knownNames.has(name))) continue
    if (did && knownNames.has(name)) continue
    map.set(id, {
      id,
      name: name || did,
      platform: platformKind(m.platform || '', name),
      online: false,
      current: !!did && did === myDeviceId,
    })
    knownNames.add(name)
  }
  const list = [...map.values()]
  // 当前浏览器没有记录时补一条「当前设备」，避免列表里看不到自己。
  if (list.length === 0) list.push({ id: 'self', name: '本机 · Web', platform: 'pc', online: true, current: true })
  else if (!list.some((d) => d.current)) {
    const i = list.findIndex((d) => d.platform === 'pc')
    if (i >= 0) list[i] = { ...list[i], current: true }
  }
  return list
})
/** 账号级落盘目录(服务端真实配置);读取失败时回落到展示默认值。 */
const dropDir = ref('Chat/my_device')
const dropPath = computed(() => `/Storage/${dropDir.value}/`)
/** 输入区上方 pill 文案（对齐设计稿：附件落盘: 默认存储库 / Chat/my_device）。 */
const dropPillText = computed(() => `默认存储库 / ${dropDir.value}`)
const dropEditOpen = ref(false)
const dropSaving = ref(false)
// 目录选择器状态：在落盘根下浏览子目录并选择，不再手输路径。
const dropBrowsePath = ref('')
const dropBrowseParent = ref('')
const dropBrowseRoot = ref(true)
const dropBrowseBase = ref('space/drop')
const dropBrowseDirs = ref<SpaceDropDirEntry[]>([])
const dropBrowseLoading = ref(false)
const dropBrowseErr = ref('')
const dropSelected = ref('')
const dropNewName = ref('')
const dropCreating = ref(false)
/** 面包屑：把当前浏览路径按 / 拆开，逐段可点。 */
const dropCrumbs = computed(() => {
  const segs = dropBrowsePath.value ? dropBrowsePath.value.split('/') : []
  return segs.map((name, i) => ({ name, path: segs.slice(0, i + 1).join('/') }))
})

const convDropDirs = ref<Record<string, string>>(loadConvDropDirs())
async function loadDropDir(): Promise<void> {
  try {
    const r = await getSpaceDropDir()
    dropDir.value = convDropDirs.value[convKey(activeConvId.value)] || r.dir || r.default || 'Chat/my_device'
  } catch {
    // 旧服务端没有该接口时保留默认值,不影响其它功能。
  }
}

async function loadDropDirs(path = ''): Promise<void> {
  dropBrowseLoading.value = true
  dropBrowseErr.value = ''
  try {
    const r = await listSpaceDropDirs(path)
    dropBrowsePath.value = r.path || ''
    dropBrowseParent.value = r.parent || ''
    dropBrowseRoot.value = !!r.root
    dropBrowseBase.value = r.base || 'space/drop'
    dropBrowseDirs.value = r.dirs ?? []
    if (!r.path && !dropSelected.value) dropSelected.value = r.current || dropDir.value
  } catch (e) {
    dropBrowseErr.value = errText(e, '读取目录失败')
    dropBrowseDirs.value = []
  } finally {
    dropBrowseLoading.value = false
  }
}

function openDropEdit(): void {
  dropSelected.value = dropDir.value
  dropNewName.value = ''
  dropEditOpen.value = true
  void loadDropDirs('')
}

function pickDropDir(path: string): void {
  dropSelected.value = path
}

function enterDropDir(path: string): void {
  dropSelected.value = path
  void loadDropDirs(path)
}

async function createDropSubdir(): Promise<void> {
  const name = dropNewName.value.trim()
  if (!name || dropCreating.value) return
  const dir = dropBrowsePath.value ? `${dropBrowsePath.value}/${name}` : name
  dropCreating.value = true
  try {
    await mkdirSpaceDropDir(dir)
    dropNewName.value = ''
    dropSelected.value = dir
    toast(`已新建目录 ${dir}`, 'ok')
    await loadDropDirs(dropBrowsePath.value)
  } catch (e) {
    toast(errText(e, '新建目录失败'), 'err')
  } finally {
    dropCreating.value = false
  }
}

function resetDropDefault(): void {
  dropSelected.value = 'Chat/my_device'
}

async function saveDropDir(): Promise<void> {
  if (dropSaving.value) return
  dropSaving.value = true
  try {
    const r = await setSpaceDropDir((dropSelected.value || '').trim())
    saveConvDropDir(activeConvId.value, r.dir)
    convDropDirs.value = loadConvDropDirs()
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

/** 界面偏好:系统消息折叠 + 搜索筛选,均持久化在本机。 */
const prefs = ref(loadPrefs())
const showSystem = ref(prefs.value.showSystem !== false)
searchFilter.value = prefs.value.searchFilter ?? 'all'
watch([showSystem, searchFilter], () => {
  prefs.value = savePrefs({ showSystem: showSystem.value, searchFilter: searchFilter.value })
})
/** 本地状态重置后让侧栏面板重新读取折叠偏好。 */
const localResetKey = ref(0)
function resetLocalState(): void {
  resetSpaceLocalState()
  localResetKey.value += 1
  showSystem.value = true
  searchFilter.value = 'all'
  toast('已重置本机对话空间设置与归档', 'ok')
}

/** 只看收藏：从服务端真实 starred 字段过滤；系统消息按偏好折叠（撤回占位）。 */
const visibleMsgs = computed(() => msgs.value.filter((m) => {
  if (!showSystem.value && m.recalled) return false
  return !rx.starOnly.value || m.starred
}))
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
  mentionIndex.value = 0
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
/** 归档：把选中消息快照成当前会话的合集（侧栏可重命名/导出/删除），不再只下载一份 MD。 */
function archiveSelected(): void {
  const rows = visibleMsgs.value.filter((m) => selectedSeqs.value.includes(m.seq)).sort((a, b) => a.created - b.created)
  const arc = addArchive(rows)
  toast(arc ? `已归档 ${rows.length} 条消息到「${arc.title}」` : '请先选择消息', arc ? 'ok' : 'info')
  exitSelect()
}

/** 从图片卡片删除落盘副本：按 attachment id 精确删除服务端副本，消息本身不动，toast 可撤销。 */
async function removeFileFromSession(a: SpaceAttachment): Promise<void> {
  try {
    await deleteSpaceDropFile(a.id)
    hideAttachment(a.id)
    if (filesOpen.value) void openFiles()
    toastAction('已删除落盘文件', '撤销', async () => {
      try {
        await restoreSpaceDropFile(a.id)
        restoreHidden(a.id)
        if (filesOpen.value) void openFiles()
        toast('已恢复落盘文件', 'ok')
      } catch (e) { toast(errText(e, '恢复失败'), 'err') }
    })
  } catch (e) { toast(errText(e, '删除落盘文件失败'), 'err') }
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
  if (!force && !nearBottom.value) return
  const stick = () => {
    const el = listEl.value
    if (el?.isConnected) el.scrollTop = el.scrollHeight
  }
  void nextTick(() => {
    stick()
    // 图片 / 字体 / 懒加载内容会让列表在若干帧后继续变高，补几拍确保真正贴到最后一条。
    requestAnimationFrame(() => {
      stick()
      requestAnimationFrame(stick)
    })
    window.setTimeout(stick, 120)
    window.setTimeout(stick, 400)
  })
}

/** 首次加载与手动刷新:取最近一页,直接覆盖本地列表,并定位到最新消息。 */
async function loadLatest() {
  loadError.value = ''
  syncState.value = 'syncing'
  try {
    const r = await listSpaceMessages({ limit: PAGE, conv: convParam() })
    msgs.value = r.messages
    cursor.value = Math.max(r.latest, maxSeq(r.messages))
    hasOlder.value = r.messages.length >= PAGE && (r.messages[0]?.seq ?? 0) > 1
    syncState.value = 'idle'
    nearBottom.value = true
    void reportRead(cursor.value)
  } catch (e) {
    syncState.value = 'offline'
    loadError.value = errText(e, '读取消息失败')
  } finally {
    loading.value = false
  }
  // 必须等 loading=false 让消息列表真正渲染出来后再滚底：
  // 之前在 loading 期间 nextTick 时 DOM 还是 spinner，listEl 为空导致永远停在顶部（老消息）。
  if (!loadError.value) scrollToBottom(true)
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
    if (!document.hidden) {
      void pull()
      void loadPeers()
    }
  }, POLL_MS)
}

function removeLocal(seq: number) {
  msgs.value = msgs.value.filter((x) => x.seq !== seq)
  delivery.drop(seq)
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
      // 新消息同时刷新会话预览/时间、收藏面板与设备在线状态。
      void refreshStarred()
      void refreshConversations()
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
  delivery.markSent(m.seq)
  scrollToBottom(true)
  void reportRead(cursor.value)
}

/** Enter 发送；输入法组合期（中文候选）直接放行，避免误发半句。 */
function onComposerEnter(e: KeyboardEvent): void {
  if (e.isComposing || e.keyCode === 229) return
  e.preventDefault()
  if (acceptMention()) return
  if (slashOpen.value) applySlash(draft.value.trim())
  else void sendText()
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

// ---------- 复制 / 多选（实现拆到 useSpaceClipboard） ----------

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
    void refreshConversations()
    deleteTarget.value = null
    toastAction('消息已删除', '撤销', async () => {
      try {
        await restoreSpaceMessage(conv, seq)
        await refreshMessage(seq)
        void refreshConversations()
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
    void refreshConversations()
    toastAction('已撤回该消息', '撤销', async () => {
      try {
        await restoreSpaceMessage(conv, m.seq)
        await refreshMessage(m.seq)
        void refreshConversations()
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
  void loadPeers()
  void reportRead(cursor.value)
  connectEvents()
}

/** 会话/设备信息刷新：列表变更后设备在线状态也可能变化。 */
async function refreshConversations(): Promise<void> {
  await loadConversations()
  void loadPeers()
}

onMounted(async () => {
  void loadDropDir()
  void loadPeers()
  await loadConversations()
  await loadLatest()
  connectEvents()
  peersTimer = window.setInterval(() => { if (!document.hidden) void loadPeers() }, 15000)
  document.addEventListener('visibilitychange', onVisibility)
})

onBeforeUnmount(() => {
  closeEvents()
  stopPolling()
  if (peersTimer !== undefined) window.clearInterval(peersTimer)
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
      <div class="space__head-actions">
        <span role="button" tabindex="0" class="space__reset" title="重置本机对话空间偏好与归档（不影响服务端消息）" @click="resetLocalState" @keydown.enter.prevent="resetLocalState">
          <LnIcon name="rotate" :size="14" /> 重置本机设置
        </span>
        <span class="space__hint" title="把图片 / 文件拖进窗口，或直接 Ctrl+V 粘贴截图，立即上传并落盘">
          <LnIcon name="upload" :size="14" />
          拖拽 / 粘贴图片直传落盘
        </span>
      </div>
    </header>

    <div class="sp2">
      <SpaceConversations
        :conversations="convs"
        :active-id="activeConvId"
        :loading="convLoading"
        :my-devices="myDevices"
        :starred-messages="starredMsgs"
        :archives="archives"
        :archive-query="searchQ"
        :reset-key="localResetKey"
        @select="selectConv"
        @changed="refreshConversations"
        @cleared="(id: string) => { if (id === activeConvId) void loadLatest() }"
        @unstar="(seq: number) => { const m = msgBySeq(seq) || starredMsgs.find((x) => x.seq === seq); if (m) void doStar(m) }"
        @export-stars="() => { const n = exportStars(starredMsgs); toast(n ? `已导出 ${n} 条收藏` : '还没有收藏', n ? 'ok' : 'info') }"
        @export-archives="() => { const n = exportAllArchives(); toast(n ? `已导出 ${n} 个归档` : '还没有归档', n ? 'ok' : 'info') }"
        @export-archive="(id: string) => { const a = archives.find((x) => x.id === id); if (a) toast(`已导出 ${exportArchive(a)} 条消息`, 'ok') }"
        @rename-archive="(id: string, title: string) => { const ok = renameArchive(id, title); toast(ok ? '归档已重命名' : '重命名失败', ok ? 'ok' : 'err') }"
        @remove-archive="(id: string) => { const hit = removeArchive(id); if (hit) toastAction('归档已删除', '撤销', () => { restoreArchive(hit.archive, hit.index); toast('已恢复归档', 'ok') }) }"
        @open-archive="(a: SpaceArchive) => openViewer(a.title, a.items, `${a.targetName} · ${a.items.length} 条`)"
      />

      <div class="sp2__chat">
        <div class="sp2__chat-hd">
          <span class="sp2__av" :style="{ background: avTone(chatTitle) }">{{ chatInitial }}</span>
          <div class="sp2__hd-tx">
            <b>
              {{ chatTitle }}
              <span v-if="isSelfConv && onlineCount > 0" class="sp2__online" title="当前在线的互通设备数"><i></i>{{ onlineCount }} 台在线</span>
            </b>
            <small :title="chatMeta">{{ chatMeta }}</small>
          </div>
          <div class="sp2__acts">
            <label class="sp2__search">
              <LnIcon name="search" :size="15" class="sp2__search-ic" />
              <input v-model="searchQ" class="sp2__search-in" type="search" placeholder="搜索本空间消息" />
              <button v-if="searchQ" class="sp2__search-x" type="button" title="清空" @click.prevent="searchQ = ''">
                <LnIcon name="x" :size="13" />
              </button>
            </label>
            <LnBtn
              class="sp2__act"
              :variant="rx.starOnly.value ? 'tonal' : 'ghost'"
              size="sm"
              icon="star"
              title="只看收藏"
              @click="rx.toggleStarOnly()"
            >
              <span class="sp2__act-lb">只看收藏</span>
            </LnBtn>
            <LnBtn
              class="sp2__act"
              :variant="selectMode ? 'tonal' : 'ghost'"
              size="sm"
              icon="square"
              title="多选消息"
              @click="selectMode ? exitSelect() : enterSelect()"
            >
              <span class="sp2__act-lb">多选</span>
            </LnBtn>
            <LnBtn class="sp2__act" variant="ghost" size="sm" icon="users" title="会话成员与在线设备" @click="membersOpen = true">
              <span class="sp2__act-lb">成员</span>
            </LnBtn>
            <LnBtn class="sp2__act" variant="ghost" size="sm" icon="list" title="合并记录" @click="openViewer(chatTitle, linearRecords(msgs), `共 ${msgs.length} 条`)">
              <span class="sp2__act-lb">记录</span>
            </LnBtn>
            <LnBtn class="sp2__act" variant="primary" size="sm" icon="file" title="会话文件" @click="openFiles">
              <span class="sp2__act-lb">文件</span>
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
          <div class="spfilter" role="group" aria-label="搜索结果筛选">
            <span
              v-for="f in SEARCH_FILTERS"
              :key="f.key"
              role="button"
              tabindex="0"
              class="spfilter__chip"
              :class="{ on: searchFilter === f.key }"
              :aria-pressed="searchFilter === f.key"
              @click="setSearchFilter(f.key)"
              @keydown.enter.prevent="setSearchFilter(f.key)"
            >{{ f.label }}</span>
          </div>
          <div class="space__search-head">
            <span>搜索结果 · {{ searchTotal }} 条 <em v-if="searchIndex + 1">{{ searchIndex + 1 }}/{{ searchTotal }}</em></span>
            <span class="space__search-nav">
              <span role="button" tabindex="0" title="上一个匹配" @click="goHit(-1)" @keydown.enter.prevent="goHit(-1)"><LnIcon name="chevron-left" :size="13" /></span>
              <span role="button" tabindex="0" title="下一个匹配" @click="goHit(1)" @keydown.enter.prevent="goHit(1)"><LnIcon name="chevron-right" :size="13" /></span>
            </span>
            <LnSpinner v-if="searching" />
          </div>
          <LnEmptyState
            v-if="!searching && filteredHits.length === 0"
            compact
            icon="search"
            class="space__search-empty"
            title="没有匹配的消息"
            hint="换个关键词，或切换上面的筛选条件。"
          />
          <button
            v-for="m in filteredHits"
            :key="m.seq"
            :ref="(el) => setHitRef(m.seq, el as HTMLElement)"
            class="sh"
            :class="{ on: activeHitSeq === m.seq }"
            type="button"
            @click="openSearchHit(m)"
          >
            <span class="sh__top">
              <span class="sh__who">{{ metaWho(m) }}</span>
              <span class="sh__time">{{ fmtTime(m.created) }}</span>
            </span>
            <span class="sh__text">
              <template v-for="(p, i) in highlightParts(messageSnippet(m, 120) || (m.attachments ?? []).map((a) => a.name).join(' ') || m.replyText || '', searchQ)" :key="i">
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
                :mine="isMine(m, myDeviceId, myDeviceName)"
                :mentioned-me="mentionedMe(m)"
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
                :search-query="searchQ"
                :delivery-status="delivery.statusOf(m.seq)"
                :hidden-ids="hiddenIds"
                @check="toggleSelect(m.seq)"
                @remove-file="removeFileFromSession"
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
              <div class="msg-row-wrap__acts" v-if="!selectMode && m.attachments?.some((x) => !hiddenIds.has(x.id))">
                <button
                  v-for="a in m.attachments.filter((x) => !hiddenIds.has(x.id))"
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

            <!-- 发送中（等接口返回后由真实消息替换，带生命周期状态标签） -->
            <article v-if="sending && draft.trim()" class="msg msg--mine msg--pending">
              <div class="msg__bubble">
                <p class="msg__text">{{ draft.trim() }}</p>
                <span class="msg__pending">发送中…</span>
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
        <div v-if="uploading" class="composer__prog">
          <span class="composer__prog-text">正在上传 {{ uploading.name }} · {{ Math.round(uploading.pct * 100) }}%</span>
          <span class="composer__bar"><i :style="{ width: `${Math.round(uploading.pct * 100)}%` }" /></span>
        </div>
        <div class="composer__strip">
          <button class="composer__path" type="button" title="点击选择附件落盘目录" @click="openDropEdit">
            <LnIcon name="drive" :size="14" />
            <span>附件落盘：{{ dropPillText }}</span>
            <LnIcon name="chevron-down" :size="12" />
          </button>
          <div v-if="replyTarget" class="composer__reply">
            <span class="composer__reply-text">回复 {{ senderLabel(replyTarget) }}：{{ messageSnippet(replyTarget) }}</span>
            <button class="composer__reply-x" type="button" title="取消引用" @click="replyTarget = null"><LnIcon name="x" :size="14" /></button>
          </div>
          <span v-else class="composer__hint">支持 Ctrl+V 粘贴截图直传</span>
          <span role="button" tabindex="0" class="composer__sys" :class="{ on: showSystem }" :title="showSystem ? '折叠系统/撤回提示' : '显示系统/撤回提示'" @click="showSystem = !showSystem" @keydown.enter.prevent="showSystem = !showSystem">
            <LnIcon name="bell" :size="12" /> 系统消息{{ showSystem ? '开' : '关' }}
          </span>
        </div>
        <div class="slash" :class="{ 'slash--show': slashOpen }">
          <div class="slash__title">快捷指令（按 Enter 执行）</div>
          <button v-for="s in SLASH" :key="s.cmd" class="slash__item" type="button" @click="applySlash(s.cmd)">
            <code>{{ s.cmd }}</code><span>{{ s.desc }}</span>
          </button>
        </div>
        <div v-if="mentionOpen" class="mention">
          <div class="mention__hd">选择要提及的成员 <small>↑↓ 选择 · Enter 确认</small></div>
          <span
            v-for="(c, i) in mentionCandidates"
            :key="c.key + c.name"
            role="button"
            tabindex="0"
            class="mention__item"
            :class="{ on: mentionIndex === i }"
            @click="mentionIndex = i; acceptMention()"
            @keydown.enter.prevent="mentionIndex = i; acceptMention()"
          ><b>@{{ c.name }}</b><small>{{ c.sub }}</small></span>
        </div>
        <div class="composer__row">
          <button class="composer__attach" type="button" title="发送文件（也可拖拽/粘贴截图）" :disabled="!!uploading" @click="pickFiles">
            <LnIcon name="plus" :size="20" />
          </button>
          <textarea
            ref="draftEl"
            v-model="draft"
            class="composer__input"
            rows="1"
            :placeholder="composerPlaceholder"
            :title="fullHint"
            @input="onDraftInput"
            @paste="onPaste"
            @keydown.up.exact.prevent="moveMention(-1)"
            @keydown.down.exact.prevent="moveMention(1)"
            @keydown.tab.exact.prevent="acceptMention()"
            @keydown.enter.exact="onComposerEnter"
          />
          <LnBtn class="composer__send" size="sm" variant="primary" icon="send" :loading="sending" :disabled="!draft.trim() || sending" @click="sendText">
            发送
          </LnBtn>
        </div>
        <input ref="fileInput" type="file" multiple hidden @change="onFilesPicked" />
      </footer>
        </div>
      </div>
      <div v-if="drawerOpen" class="sp2__drawer-bg" aria-hidden="true" @click="drawerOpen = false"></div>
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

    <SpaceMembersModal
      :open="membersOpen"
      :title="chatTitle"
      :members="activeConv?.members ?? []"
      :accounts="peerAccounts"
      :devices="drawerDevices"
      :drop-path="dropPath"
      @update:open="membersOpen = $event"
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

    <!-- 附件落盘目录：目录选择器（浏览 / 新建子目录 / 选择当前），不再手输路径 -->
    <LnModal :model-value="dropEditOpen" title="选择附件落盘目录" width="480px" @update:model-value="dropEditOpen = $event">
      <div class="drop-pick">
        <div class="drop-pick__bar">
          <LnIcon name="drive" :size="14" />
          <span>落盘根：<code>{{ dropBrowseBase }}</code></span>
          <span>·</span>
          <span>已选：<b>{{ dropSelected ? '/' + dropSelected : '（根目录）' }}</b></span>
        </div>
        <div class="drop-pick__nav">
          <span
            role="button"
            tabindex="0"
            class="drop-pick__up"
            :class="{ off: dropBrowseRoot }"
            title="返回上一级"
            @click="!dropBrowseRoot && loadDropDirs(dropBrowseParent)"
            @keydown.enter.prevent="!dropBrowseRoot && loadDropDirs(dropBrowseParent)"
          >
            <LnIcon name="chevron-left" :size="13" />上一级
          </span>
          <span class="drop-pick__crumb" :class="{ on: dropBrowseRoot }" @click="loadDropDirs('')">根目录</span>
          <template v-for="c in dropCrumbs" :key="c.path">
            <span class="drop-pick__sep">/</span>
            <span class="drop-pick__crumb" :class="{ on: c.path === dropBrowsePath }" @click="loadDropDirs(c.path)">{{ c.name }}</span>
          </template>
        </div>
        <div class="drop-pick__list">
          <div v-if="dropBrowseLoading" class="drop-pick__empty">正在读取目录…</div>
          <div v-else-if="dropBrowseErr" class="drop-pick__empty">
            {{ dropBrowseErr }}
            <LnBtn size="sm" variant="ghost" @click="loadDropDirs(dropBrowsePath)">重试</LnBtn>
          </div>
          <div v-else-if="dropBrowseDirs.length === 0" class="drop-pick__empty">
            这里还没有子目录<br />可以在下方新建一个，或直接使用当前目录。
          </div>
          <template v-else>
            <div
              v-for="d in dropBrowseDirs"
              :key="d.path"
              class="drop-pick__row"
              :class="{ on: dropSelected === d.path }"
              role="button"
              tabindex="0"
              @click="pickDropDir(d.path)"
              @keydown.enter.prevent="pickDropDir(d.path)"
            >
              <span class="drop-pick__row-ic"><LnIcon name="folder" :size="15" /></span>
              <span class="drop-pick__row-name">{{ d.name }}</span>
              <span v-if="dropSelected === d.path" class="drop-pick__row-cur">已选</span>
              <span
                role="button"
                tabindex="0"
                class="drop-pick__row-go"
                title="进入子目录"
                @click.stop="enterDropDir(d.path)"
                @keydown.enter.stop.prevent="enterDropDir(d.path)"
              >
                <LnIcon name="chevron-right" :size="14" />
              </span>
            </div>
          </template>
        </div>
        <div class="drop-pick__new">
          <input
            v-model="dropNewName"
            type="text"
            maxlength="40"
            placeholder="在当前位置新建子目录（输入名称）"
            @keydown.enter.prevent="createDropSubdir"
          />
          <LnBtn size="sm" variant="tonal" icon="folder-plus" :loading="dropCreating" :disabled="!dropNewName.trim()" @click="createDropSubdir">新建</LnBtn>
        </div>
        <p class="drop-pick__hint">
          发送的图片 / 文件会另存一份到所选目录（用原文件名）；Windows 资源管理器可直接打开，
          但不会出现在 LinNasPro 的文件浏览与搜索里。默认目录为 <code>Chat/my_device</code>。
        </p>
      </div>
      <template #footer>
        <LnBtn variant="ghost" @click="resetDropDefault">恢复默认</LnBtn>
        <LnBtn variant="ghost" @click="dropEditOpen = false">取消</LnBtn>
        <LnBtn variant="primary" :loading="dropSaving" @click="saveDropDir">使用此目录</LnBtn>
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

