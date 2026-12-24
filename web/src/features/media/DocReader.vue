<script setup lang="ts">
// 文档阅读器:竖屏滚动 / 小说模式 / 分页三态,字号、行距、字体、底色,
// 文内搜索高亮、目录、持久化书签 / 书单 / 续读与同批文档列表。
// 版面与媒体库内嵌播放器同构:顶部返回条 + 左阅读卡 + 右信息/同批卡。
import { computed, nextTick, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import LnModal from '@/components/ui/LnModal.vue'
import { mediaDoc, docAssetUrl, docProgressList, docProgressSet, type DocProgress, type DocRead } from '@/api/modules/media'
import { rawDownloadUrl } from '@/api/modules/files'
import { lsGet, lsSet } from '@/lib/safeStorage'
import { askConfirm } from '@/lib/confirm'
import { fmtSize, fmtTime } from '@/lib/format'
import { toast } from '@/stores/toast'
import {
  addDocToList,
  bookmarksForDoc,
  createBookList as createBookListModel,
  deleteBookList,
  DOC_BOOKLIST_MAX,
  DOC_BOOKLIST_NAME_MAX,
  listsContaining,
  pickLatestSavedPage,
  removeDocBookmark,
  removeDocFromList,
  syncProgressInLists,
  toggleDocBookmarkAt,
  type DocBookList,
  type DocBookmark,
  type DocListEntry,
} from './docBookLists'
import { buildDocPages, chaptersOf, docImageId, materializeDocPages, type DocChapterLike, type DocPage, type DocPagedIndex, type DocPagedResult } from './docPaging'
import { buildTocView, tocChapterCount, type TocCatalogItem } from './docToc'
import {
  DOC_APPEARANCE_DEFAULTS,
  DOC_APPEARANCE_KEY,
  DOC_FONT_MAX,
  DOC_FONT_MIN,
  DOC_LINE_HEIGHTS,
  DOC_PARA_GAPS,
  DOC_THEMES,
  cycleValue,
  normalizeDocAppearance,
  themeLabelOf,
  widthLabelOf,
  type DocFontFamily,
  type DocThemeKey,
} from './docAppearance'
import {
  AUTO_SCROLL_SPEEDS,
  DocSpeechPlayer,
  READ_ASSIST_DEFAULTS,
  TTS_RATES,
  buildSpeechSegments,
  createBrowserSpeechEngine,
  listSpeechVoices,
  locateSpeechStart,
  nextAutoScrollTop,
  normalizeReadAssistPrefs,
  type DocSpeakSegment,
  type ReadAssistPrefs,
  type SpeechEngine,
} from './docReadAssist'
import {
  flushDocSavedSync,
  loadActiveBookLists,
  loadActiveBookmarks,
  onSavedChanged,
  recordBookmarkTombstone,
  recordListTombstone,
  saveActiveBookLists,
  saveActiveBookmarks,
  scheduleDocSavedSync,
  syncDocSaved,
} from './docSavedSync'

export interface DocRow { path: string; name: string; size: number; modTime: number; libId?: string }

const props = defineProps<{ rows: DocRow[]; index: number; libLabel: string }>()
const emit = defineEmits<{
  back: []
  pick: [index: number]
  open: [row: DocRow]
  folder: [row: DocRow]
  download: [row: DocRow]
}>()

const row = computed(() => props.rows[props.index] ?? null)
/** EPUB 内嵌图片直链(走媒体 Cookie 鉴权;assetID 由服务端 manifest 派生)。 */
const assetUrl = (id: string) => (row.value ? docAssetUrl(row.value.path, id) : '')
const loading = ref(false)
const error = ref('')
const doc = ref<DocRead | null>(null)

type DocMode = 'scroll' | 'novel' | 'paged'
const mode = ref<DocMode>('scroll')
const modeTouched = ref(false)
function loadAppearancePrefs() {
  try { return normalizeDocAppearance(JSON.parse(lsGet(DOC_APPEARANCE_KEY, '{}'))) } catch { return { ...DOC_APPEARANCE_DEFAULTS } }
}
const initialAppearance = loadAppearancePrefs()
const fontSize = ref(initialAppearance.fontSize)
const lineHeight = ref(initialAppearance.lineHeight)
const paraGap = ref(initialAppearance.paraGap)
const fontFamily = ref<DocFontFamily>(initialAppearance.fontFamily)
const theme = ref<DocThemeKey>(initialAppearance.theme)
const contentWidth = ref(initialAppearance.contentWidth)
watch([fontSize, lineHeight, paraGap, fontFamily, theme, contentWidth], () => {
  lsSet(DOC_APPEARANCE_KEY, JSON.stringify(normalizeDocAppearance({
    fontSize: fontSize.value,
    lineHeight: lineHeight.value,
    paraGap: paraGap.value,
    fontFamily: fontFamily.value,
    theme: theme.value,
    contentWidth: contentWidth.value,
  })))
})
const keyword = ref('')
const page = ref(1)
const doublePage = ref(false)
const pct = ref(0)
const catalogOpen = ref(typeof window === 'undefined' ? true : window.innerWidth > 900)
const searchOpen = ref(false)
const searchInput = ref('')
const searchFocus = ref<HTMLInputElement | null>(null)
const stageRef = ref<HTMLElement | null>(null)

// 听书与自动滚动:设置存本机(safeStorage),朗读依赖浏览器 speechSynthesis,不支持的环境只提示不报错。
const ASSIST_KEY = 'linnas.doc.readassist.v1'
function loadAssistPrefs(): ReadAssistPrefs {
  try { return normalizeReadAssistPrefs(JSON.parse(lsGet(ASSIST_KEY, '{}'))) } catch { return { ...READ_ASSIST_DEFAULTS } }
}
const assistPrefs = ref<ReadAssistPrefs>(loadAssistPrefs())
function saveAssistPrefs() { lsSet(ASSIST_KEY, JSON.stringify(assistPrefs.value)) }
const speechEngine: SpeechEngine | null = createBrowserSpeechEngine()
const ttsSupported = !!speechEngine
const ttsBarOpen = ref(false)
const ttsPlaying = ref(false)
const ttsDone = ref(false)
const ttsSegments = shallowRef<DocSpeakSegment[]>([])
const ttsIndex = ref(-1)
const ttsActiveKey = ref('')
const ttsVoices = ref<{ uri: string; label: string }[]>(listSpeechVoices())
let ttsPlayer: DocSpeechPlayer | null = null
let ttsErrorShown = false
let voiceTimer: number | undefined
// 听书定时关闭：0 = 不开启，其余为分钟数；按绝对时间倒计时，切后台也不会漂。
const TTS_SLEEPS = [0, 15, 30, 60] as const
const ttsSleepMinutes = ref(0)
const ttsSleepEnd = ref(0)
const ttsSleepLeft = ref('')
let ttsSleepTimer: number | undefined
function clearTtsSleep(): void {
  if (ttsSleepTimer) { window.clearInterval(ttsSleepTimer); ttsSleepTimer = undefined }
  ttsSleepMinutes.value = 0
  ttsSleepEnd.value = 0
  ttsSleepLeft.value = ''
}
function updateTtsSleep(): void {
  if (!ttsSleepEnd.value) return
  const left = Math.max(0, ttsSleepEnd.value - Date.now())
  if (left <= 0) {
    clearTtsSleep()
    stopTts()
    toast('听书已到定时时间，已自动停止', 'info')
    return
  }
  const m = Math.floor(left / 60000)
  const s = Math.floor((left % 60000) / 1000)
  ttsSleepLeft.value = `${m}:${String(s).padStart(2, '0')}`
}
function cycleTtsSleep(): void {
  const i = TTS_SLEEPS.indexOf(ttsSleepMinutes.value as (typeof TTS_SLEEPS)[number])
  const next = TTS_SLEEPS[(i + 1) % TTS_SLEEPS.length]
  if (ttsSleepTimer) { window.clearInterval(ttsSleepTimer); ttsSleepTimer = undefined }
  ttsSleepEnd.value = 0
  ttsSleepLeft.value = ''
  ttsSleepMinutes.value = next
  if (next > 0) {
    ttsSleepEnd.value = Date.now() + next * 60000
    updateTtsSleep()
    ttsSleepTimer = window.setInterval(updateTtsSleep, 1000)
  }
}
const ttsStatusText = computed(() => {
  if (!ttsSegments.value.length) return ''
  if (ttsPlaying.value) return '正在朗读'
  if (ttsDone.value) return '朗读完成'
  if (ttsIndex.value >= 0) return '已暂停'
  return '准备朗读'
})
const ttsCurrentLabel = computed(() => {
  const seg = ttsSegments.value[Math.max(0, ttsIndex.value)]
  if (!seg) return ''
  return `${seg.chapterTitle || ''} · ${Math.max(1, ttsIndex.value + 1)}/${ttsSegments.value.length}`
})

function refreshVoices() { ttsVoices.value = listSpeechVoices() }
function revealSpeechSegment(seg: DocSpeakSegment) {
  if (!seg) return
  if (mode.value === 'novel') {
    if (seg.chapterIndex + 1 > novelLimit.value) {
      novelLimit.value = Math.min(rawChapters.value.length, seg.chapterIndex + 4)
    }
    const pg = seg.page || pages.value.find((p) => p.chapterIndex >= seg.chapterIndex)?.page || 1
    if (pg !== pageNo.value) page.value = pg
  } else {
    const p = Math.max(1, seg.page)
    if (p > visibleCount.value) visibleCount.value = Math.min(pages.value.length, p + 2)
    if (p !== pageNo.value) page.value = p
  }
  if (mode.value === 'paged') return
  void nextTick(() => {
    const host = stageRef.value
    if (!host) return
    const node = host.querySelector<HTMLElement>(`[data-tts-key="${seg.key}"]`)
    node?.scrollIntoView({ block: 'center', behavior: 'smooth' })
  })
}
function ensureTtsPlayer(): DocSpeechPlayer | null {
  if (!speechEngine) return null
  const segs = buildSpeechSegments({ mode: mode.value, pages: pages.value, chapters: rawChapters.value, chapterParas: chapterParas.value })
  if (!segs.length) { toast('没有可朗读的正文', 'info'); return null }
  ttsSegments.value = segs
  ttsPlayer?.stop()
  ttsErrorShown = false
  ttsPlayer = new DocSpeechPlayer(
    speechEngine,
    segs,
    { rate: assistPrefs.value.ttsRate, voiceURI: assistPrefs.value.ttsVoice || undefined },
    {
      onSegment: (i, seg) => {
        ttsIndex.value = i
        ttsActiveKey.value = seg.key
        ttsDone.value = false
        revealSpeechSegment(seg)
      },
      onPlaying: (playing) => {
        ttsPlaying.value = playing
        if (playing) stopAutoScroll()
      },
      onFinish: () => {
        ttsPlaying.value = false
        ttsDone.value = true
        ttsActiveKey.value = ''
      },
      onError: (reason) => {
        if (ttsErrorShown) return
        ttsErrorShown = true
        toast(`朗读引擎出错（${reason}），已自动跳过该段`, 'info')
      },
    },
  )
  return ttsPlayer
}
function startTtsFromCurrent() {
  const p = ensureTtsPlayer()
  if (!p) return
  ttsBarOpen.value = true
  ttsDone.value = false
  const start = locateSpeechStart(ttsSegments.value, mode.value, pageNo.value, Math.max(0, currentChapterIndex.value))
  p.start(start)
}
function toggleTts() {
  if (!ttsSupported) { toast('当前浏览器不支持语音朗读，请使用最新版 Chrome / Edge / Safari', 'info'); return }
  if (!ttsPlayer || (!ttsPlayer.isActive && !ttsPlayer.isPaused)) {
    if (ttsPlayer && ttsPlayer.isActive) return
    startTtsFromCurrent()
    return
  }
  ttsBarOpen.value = true
  if (ttsPlayer.isPlaying) ttsPlayer.pause()
  else if (ttsPlayer.isPaused) ttsPlayer.resume()
  else startTtsFromCurrent()
}
function restartTts() {
  if (!ttsSupported) { toast('当前浏览器不支持语音朗读，请使用最新版 Chrome / Edge / Safari', 'info'); return }
  ttsPlayer?.stop()
  ttsPlayer = null
  ttsActiveKey.value = ''
  ttsIndex.value = -1
  startTtsFromCurrent()
}
function stopTts() {
  clearTtsSleep()
  ttsPlayer?.stop()
  ttsPlayer = null
  ttsPlaying.value = false
  ttsDone.value = false
  ttsActiveKey.value = ''
  ttsIndex.value = -1
  ttsBarOpen.value = false
}
/** 上一段 / 下一段：未开始朗读时从当前阅读位置算起；已在朗读则按当前段前后跳。 */
function ttsJumpSegment(delta: number) {
  if (!ttsSupported) { toast('当前浏览器不支持语音朗读，请使用最新版 Chrome / Edge / Safari', 'info'); return }
  if (!ttsPlayer) { startTtsFromCurrent(); return }
  const total = ttsSegments.value.length
  if (!total) return
  const cur = ttsIndex.value >= 0
    ? ttsIndex.value
    : locateSpeechStart(ttsSegments.value, mode.value, pageNo.value, Math.max(0, currentChapterIndex.value))
  const target = Math.min(total - 1, Math.max(0, cur + delta))
  if (target === cur && ttsPlayer.isPlaying) return
  ttsBarOpen.value = true
  ttsDone.value = false
  ttsPlayer.jumpTo(target)
}
function cycleTtsRate() {
  const i = TTS_RATES.indexOf(assistPrefs.value.ttsRate as (typeof TTS_RATES)[number])
  assistPrefs.value.ttsRate = TTS_RATES[(i + 1) % TTS_RATES.length]
  saveAssistPrefs()
  ttsPlayer?.setRate(assistPrefs.value.ttsRate)
}
function onVoiceSelect(e: Event) {
  const v = (e.target as HTMLSelectElement).value || ''
  assistPrefs.value.ttsVoice = v
  saveAssistPrefs()
  ttsPlayer?.setVoice(v)
}

// 自动滚动:按像素/秒推进滚动容器;手动滚轮 / 触摸 / 翻页键立即暂停,不抢用户的滚动控制。
const autoScrollOn = ref(false)
let autoScrollRaf = 0
let autoScrollLast = 0
let autoScrollPos = 0
function autoScrollTick(ts: number) {
  if (!autoScrollOn.value) return
  const el = stageRef.value
  if (!el || mode.value === 'paged') { stopAutoScroll(); return }
  if (!autoScrollLast) { autoScrollLast = ts; autoScrollPos = el.scrollTop }
  const dt = ts - autoScrollLast
  autoScrollLast = ts
  const max = Math.max(0, el.scrollHeight - el.clientHeight)
  // 累加浮点位置再写入:部分浏览器 scrollTop 读回会取整,直接基于读回值每帧都加不满 1px 会原地不动。
  const next = nextAutoScrollTop(autoScrollPos, max, assistPrefs.value.autoScrollSpeed, dt)
  autoScrollPos = next
  if (max > 0 && next >= max - 0.5) {
    el.scrollTop = max
    stopAutoScroll()
    toast('已自动滚动到末尾', 'info')
    return
  }
  el.scrollTop = next
  autoScrollRaf = requestAnimationFrame(autoScrollTick)
}
function startAutoScroll() {
  if (mode.value === 'paged') { toast('分页模式下不支持自动滚动，请切换到竖屏滚动或小说模式', 'info'); return }
  if (!pages.value.length) return
  stopTts()
  if (autoScrollRaf) { cancelAnimationFrame(autoScrollRaf); autoScrollRaf = 0 }
  autoScrollOn.value = true
  autoScrollLast = 0
  autoScrollPos = stageRef.value?.scrollTop ?? 0
  autoScrollRaf = requestAnimationFrame(autoScrollTick)
}
function stopAutoScroll() {
  autoScrollOn.value = false
  if (autoScrollRaf) { cancelAnimationFrame(autoScrollRaf); autoScrollRaf = 0 }
  autoScrollLast = 0
}
function toggleAutoScroll() { if (autoScrollOn.value) stopAutoScroll(); else startAutoScroll() }
function cycleAutoScrollSpeed() {
  const i = AUTO_SCROLL_SPEEDS.indexOf(assistPrefs.value.autoScrollSpeed as (typeof AUTO_SCROLL_SPEEDS)[number])
  assistPrefs.value.autoScrollSpeed = AUTO_SCROLL_SPEEDS[(i + 1) % AUTO_SCROLL_SPEEDS.length]
  saveAssistPrefs()
}
function onManualScrollIntent() { if (autoScrollOn.value) stopAutoScroll() }

type BookmarkEntry = DocBookmark
type ProgressEntry = {
  page: number
  pct: number
  at: number
  platform?: string
  chapter?: number
  para?: number
  chapterTitle?: string
  mode?: string
}
const PROGRESS_KEY = 'linnas.doc.progress.v1'
function bookmarkId(): string {
  return `b${Date.now().toString(36)}${Math.random().toString(36).slice(2, 6)}`
}
const bookmarks = ref<BookmarkEntry[]>(loadActiveBookmarks())
const bookLists = ref<DocBookList[]>(loadActiveBookLists())
let offSavedChanged: (() => void) | undefined
function reloadSaved() {
  bookmarks.value = loadActiveBookmarks()
  bookLists.value = loadActiveBookLists()
}
const progressMap = ref<Record<string, ProgressEntry>>({})
try {
  const raw = JSON.parse(lsGet(PROGRESS_KEY, '{}'))
  if (raw && typeof raw === 'object' && !Array.isArray(raw)) progressMap.value = raw as Record<string, ProgressEntry>
} catch { /* 损坏的进度数据忽略 */ }
const booklistOpen = ref(false)
const booklistManage = ref(false)
const newListName = ref('')
const activeListId = ref<string | null>(null)
const activeList = computed(() => bookLists.value.find((l) => l.id === activeListId.value) || null)
const docBookmarks = computed(() => (row.value ? bookmarksForDoc(bookmarks.value, row.value.path) : []))
const isBookmarked = computed(() => docBookmarks.value.length > 0)
const currentPageBookmark = computed(() => docBookmarks.value.find((b) => b.page === pageNo.value) || null)
const currentLists = computed(() => (row.value ? listsContaining(bookLists.value, row.value.path) : []))
const inShelf = computed(() => currentLists.value.length > 0)
function saveBookmarks(sync = true) {
  saveActiveBookmarks(bookmarks.value)
  if (sync) scheduleDocSavedSync()
}
function saveLists(sync = true) {
  saveActiveBookLists(bookLists.value)
  if (sync) scheduleDocSavedSync()
}
function entryForRow(): DocListEntry | null {
  const r = row.value
  if (!r) return null
  return {
    path: r.path,
    name: r.name,
    size: r.size || 0,
    modTime: r.modTime || 0,
    page: pageNo.value,
    pct: pct.value,
    at: Date.now(),
  }
}
function openBooklistModal(mode: 'manage' | 'lists' = 'manage') {
  booklistManage.value = mode === 'manage'
  newListName.value = ''
  booklistOpen.value = true
}
function isInList(list: DocBookList): boolean {
  return !!row.value && list.items.some((x) => x.path === row.value!.path)
}
function createList() {
  const res = createBookListModel(bookLists.value, newListName.value, Date.now())
  if (!res) {
    toast(bookLists.value.length >= DOC_BOOKLIST_MAX ? `最多创建 ${DOC_BOOKLIST_MAX} 个书单` : '请输入不为空且不重名的书单名称', 'info')
    return
  }
  let next = res.lists
  const entry = entryForRow()
  if (entry) next = addDocToList(next, res.list.id, entry)
  bookLists.value = next
  saveLists()
  newListName.value = ''
  toast(entry ? `已创建书单「${res.list.name}」并加入当前文档` : `已创建书单「${res.list.name}」`, 'ok')
}
function addToList(listId: string) {
  const entry = entryForRow()
  if (!entry) return
  bookLists.value = addDocToList(bookLists.value, listId, entry)
  saveLists()
  const name = bookLists.value.find((l) => l.id === listId)?.name || '书单'
  toast(`已加入「${name}」`, 'ok')
}
function removeFromList(listId: string, path = row.value?.path || '') {
  if (!path) return
  const name = bookLists.value.find((l) => l.id === listId)?.name || '书单'
  bookLists.value = removeDocFromList(bookLists.value, listId, path)
  saveLists()
  toast(`已从「${name}」移出`, 'ok')
}
async function deleteList(list: DocBookList) {
  const ok = await askConfirm({
    title: `删除书单「${list.name}」？`,
    text: '书单内的文档不会被删除。',
    confirmText: '删除书单',
  })
  if (!ok) return
  recordListTombstone(list, list.id)
  bookLists.value = deleteBookList(bookLists.value, list.id)
  if (activeListId.value === list.id) activeListId.value = null
  saveLists()
  toast(`已删除书单「${list.name}」`, 'ok')
}
function openList(listId: string) {
  activeListId.value = listId
  sideView.value = 'shelf'
}
function saveProgress() {
  // 只保留最近 200 条,避免长期使用后本地存储无限增长。
  const keys = Object.keys(progressMap.value)
  if (keys.length > 200) {
    keys.sort((a, b) => (progressMap.value[b]?.at || 0) - (progressMap.value[a]?.at || 0))
    for (const k of keys.slice(200)) delete progressMap.value[k]
  }
  lsSet(PROGRESS_KEY, JSON.stringify(progressMap.value))
}

function toNum(v: unknown): number {
  const n = Number(v)
  return Number.isFinite(n) ? n : 0
}

/**
 * 合并服务端返回的阅读进度:同一 vpath 只接受比本机更新(at 更大)的记录。
 * 离线 / 旧版服务端直接保持本机进度,不影响阅读。
 */
function mergeRemoteProgress(items: DocProgress[]): boolean {
  let changed = false
  for (const it of items) {
    if (!it || typeof it.vpath !== 'string' || !it.vpath) continue
    const at = toNum(it.at)
    const local = progressMap.value[it.vpath]
    if (at <= toNum(local?.at)) continue
    progressMap.value[it.vpath] = {
      page: Math.max(0, Math.floor(toNum(it.page))),
      pct: Math.max(0, Math.min(100, Math.floor(toNum(it.pct)))),
      at,
      platform: it.platform || '',
      chapter: Math.max(0, Math.floor(toNum(it.chapter))),
      para: Math.max(0, Math.floor(toNum(it.para))),
      chapterTitle: it.chapterTitle || '',
      mode: it.mode || '',
    }
    changed = true
  }
  if (changed) saveProgress()
  return changed
}

async function syncCloudProgress(): Promise<boolean> {
  try {
    const res = await docProgressList()
    return mergeRemoteProgress(res?.items || [])
  } catch {
    // 离线 / 服务端未升级:静默使用本机进度。
    return false
  }
}

// 云端回写按 900ms 合并,避免滚动阅读时高频 POST;多条路径按 vpath 覆盖排队。
const pendingCloud = new Map<string, DocProgress>()
let cloudPushTimer: number | undefined
function queueCloudPush(path: string, p: number, pc: number, at: number) {
  const pg = pages.value[Math.max(0, p - 1)]
  pendingCloud.set(path, {
    vpath: path,
    chapter: Math.max(0, Math.floor(toNum(pg?.chapterIndex))),
    para: 0,
    page: p,
    pct: pc,
    chapterTitle: pg?.chapter || '',
    mode: mode.value === 'scroll' ? 'Scroll' : mode.value === 'novel' ? 'Novel' : 'Horizontal',
    platform: 'web',
    words: doc.value?.words || 0,
    chapterCount: rawChapters.value.length || 0,
    at,
  })
  if (cloudPushTimer) return
  cloudPushTimer = window.setTimeout(() => {
    cloudPushTimer = undefined
    void flushCloudPush()
  }, 900)
}
async function flushCloudPush(): Promise<void> {
  if (pendingCloud.size === 0) return
  const batch = Array.from(pendingCloud.values())
  pendingCloud.clear()
  await Promise.allSettled(batch.map((it) => docProgressSet(it)))
}
function toggleBookmark() {
  if (!row.value) return
  const r = row.value
  const existing = bookmarks.value.find((b) => b.path === r.path && b.page === pageNo.value)
  const res = toggleDocBookmarkAt(bookmarks.value, {
    id: bookmarkId(),
    path: r.path,
    name: r.name,
    page: pageNo.value,
    pct: pct.value,
    at: Date.now(),
    platform: 'web',
  })
  if (!res.added && existing) recordBookmarkTombstone(existing, existing.id)
  bookmarks.value = res.list
  saveBookmarks()
  toast(res.added ? `已加入书签 · 第 ${pageNo.value} 页` : `已移除第 ${pageNo.value} 页书签`, 'ok')
}
function removeBookmark(id: string) {
  const existing = bookmarks.value.find((b) => b.id === id)
  if (existing) recordBookmarkTombstone(existing, id)
  bookmarks.value = removeDocBookmark(bookmarks.value, id)
  saveBookmarks()
}
function openSaved(path: string, name: string, size = 0, modTime = 0) {
  const i = props.rows.findIndex((r) => r.path === path)
  if (i >= 0) emit('pick', i)
  else emit('open', { path, name, size, modTime })
}
/** 书签 / 书单 / 进度里记录的页码,按时间戳取最新一条自动续读。 */
function savedPageFor(path: string): number {
  const p = progressMap.value[path]
  const bms = bookmarksForDoc(bookmarks.value, path)
  const items = bookLists.value.flatMap((l) => l.items).filter((x) => x.path === path)
  return pickLatestSavedPage([
    { page: p?.page, pct: p?.pct, platform: p?.platform, at: p?.at },
    ...bms.map((b) => ({ page: b.page, pct: b.pct, platform: b.platform || 'web', at: b.at })),
    ...items.map((x) => ({ page: x.page, pct: x.pct, at: x.at })),
  ], pages.value.length)
}
/** 跳转到指定页码(分页 / 小说 / 竖屏三种模式各自定位),用于书签跳转与续读。 */
function jumpSavedPage(target: number, scroll = true) {
  if (target <= 0 || pages.value.length <= 1) return
  const pg = Math.min(Math.max(1, target), pages.value.length)
  if (mode.value === 'paged') {
    page.value = pg
    updatePct()
  } else if (mode.value === 'novel') {
    const ci = pages.value[pg - 1]?.chapterIndex ?? 0
    page.value = pg
    novelLimit.value = Math.max(novelLimit.value, Math.min(rawChapters.value.length, ci + 4))
    if (scroll) void nextTick(() => stageRef.value?.querySelector<HTMLElement>(`#doc-chapter-${ci}`)?.scrollIntoView({ block: 'start' }))
  } else if (pg > 24) {
    // 很远的续读位置直接落到分页模式,避免竖屏模式为定位一次挂载几百页 DOM。
    modeTouched.value = true
    mode.value = 'paged'
    page.value = pg
    void nextTick(() => updatePct())
  } else {
    page.value = pg
    visibleCount.value = Math.max(visibleCount.value, pg + 2)
    if (scroll) {
      void nextTick(() => {
        stageRef.value?.querySelector<HTMLElement>(`#doc-page-${pg}`)?.scrollIntoView({ block: 'start' })
        updatePct()
      })
    } else {
      updatePct()
    }
  }
}
/** 书签对应页码:Web 书签直接用 page;Android 来源书签只有 pct,按全文页数换算。 */
function bookmarkPage(b: BookmarkEntry, total = pages.value.length): number {
  if (b.page > 0) return b.page
  return pickLatestSavedPage([{ page: 0, pct: b.pct, platform: 'android', at: b.at || 1 }], total)
}
function bookmarkLabel(b: BookmarkEntry): string {
  const page = b.page > 0 ? `第 ${b.page} 页` : (b.chapterTitle || `约 ${b.pct}%`)
  return `${page} · ${b.pct}%`
}
/** 书签点击:同一篇文档直接跳到书签页;其他文档打开后定位到该页(而非最新进度)。 */
const pendingJump = ref<{ path: string; page: number; pct?: number } | null>(null)
function openBookmark(b: BookmarkEntry) {
  if (row.value?.path === b.path) {
    jumpSavedPage(bookmarkPage(b), true)
    return
  }
  pendingJump.value = { path: b.path, page: b.page, pct: b.pct }
  openSaved(b.path, b.name)
}

async function loadDoc() {
  const r = row.value
  doc.value = null
  pages.value = []
  chapterParas.value = []
  cancelPagingJobs()
  stopTts()
  stopAutoScroll()
  error.value = ''
  page.value = 1
  visibleCount.value = 8
  novelLimit.value = 3
  tocLimit.value = 120
  tocQuery.value = ''
  // 目录正序/倒序是用户偏好,切换文档时保持,不再每次打开都重置为正序。
  pct.value = 0
  keyword.value = ''
  searchInput.value = ''
  pageObserver?.disconnect()
  if (!r) return
  loading.value = true
  try {
    // 正文、云端续读进度与跨设备书签 / 书单并行拉取:失败静默回退本机,不阻塞正文打开。
    // 请求 assets=1 让服务端在 EPUB 章节里输出图片占位段落(非 EPUB / 旧服务端自动忽略)。
    const [res] = await Promise.all([mediaDoc(r.path, { assets: true }), syncCloudProgress(), syncDocSaved()])
    if (row.value?.path !== r.path) return
    // 分章 / 分页 / 段落索引放 Web Worker,超大 TXT 打开时主线程不卡死;失败回退主线程同步分页。
    const chapters = chaptersOf(res)
    let built: DocPagedResult
    try {
      built = await buildPagesAsync(chapters, res.name)
    } catch (e) {
      if (row.value?.path !== r.path) return
      if (e instanceof Error && e.message === 'cancelled') return
      built = buildDocPages(chapters, res.name)
    }
    if (row.value?.path !== r.path) return
    doc.value = res
    pages.value = built.pages
    chapterParas.value = built.chapterParas
    pagesTruncated.value = !!built.truncated
    // 超大书单页字数更多,滚动模式首屏少挂几页,避免一次铺开几万字 DOM。
    visibleCount.value = built.pages.length > 80 ? 4 : 8
    if (!modeTouched.value) mode.value = res.format?.toLowerCase() === 'epub' ? 'novel' : 'scroll'
    await nextTick()
    // 恢复上次阅读位置(进度 / 书签 / 书单里较新的有效页码);从书签列表跳转时优先落到书签页。
    const jump = pendingJump.value
    pendingJump.value = null
    const saved = jump && jump.path === r.path
      ? (jump.page > 0
          ? jump.page
          : pickLatestSavedPage([{ page: 0, pct: jump.pct || 0, platform: 'android', at: 1 }], pages.value.length))
      : savedPageFor(r.path)
    if (saved > 1 && pages.value.length > 1) {
      jumpSavedPage(saved, true)
    } else {
      updatePct()
    }
  } catch (e) {
    if (row.value?.path === r.path) error.value = e instanceof Error ? e.message : '文档读取失败'
  } finally {
    if (row.value?.path === r.path) loading.value = false
  }
}

watch(() => row.value?.path, (_path, oldPath) => {
  // 切到另一篇文档前先把旧文档尚未落盘的进度/书单同步写掉,避免 400ms 防抖窗口内切走后丢进度。
  if (persistTimer) { clearTimeout(persistTimer); persistTimer = undefined }
  if (oldPath && doc.value && !loading.value) persistProgress(oldPath, pageNo.value, pct.value)
  modeTouched.value = false
  void loadDoc()
})

const rawChapters = computed(() => chaptersOf(doc.value))
// 超大纯文本文档服务端只回 chapters(避免重复传输),这里统一拼出全文。
const fullText = computed(() => doc.value?.text || rawChapters.value.map((c) => c.text).join('\n\n'))
const isDialog = (s: string) => /^[“「『"]/.test(s)

// 分页与按章段落索引由 Worker 计算后一次性写入(见 loadDoc);这里保留响应式容器。
const pages = shallowRef<DocPage[]>([])
const chapterParas = shallowRef<string[][]>([])
// 超过分页页数上限时为 true(超大书只加载前若干页,界面明确提示,不静默截断)。
const pagesTruncated = ref(false)

// Worker 生命周期:切换文档 / 卸载时终止旧任务;浏览器不支持 Worker 或执行失败时回退同步分页。
let pagingWorker: Worker | null = null
let pagingSeq = 0
const pagingJobs = new Map<number, { resolve: (r: DocPagedResult) => void; reject: (e: Error) => void }>()

function cancelPagingJobs() {
  if (pagingWorker) {
    pagingWorker.terminate()
    pagingWorker = null
  }
  for (const job of pagingJobs.values()) job.reject(new Error('cancelled'))
  pagingJobs.clear()
}

function getPagingWorker(): Worker | null {
  if (typeof Worker === 'undefined') return null
  if (!pagingWorker) {
    const w = new Worker(new URL('./docPaging.worker.ts', import.meta.url), { type: 'module' })
    w.onmessage = (ev: MessageEvent<{ id: number; index?: DocPagedIndex; error?: string }>) => {
      const job = pagingJobs.get(ev.data.id)
      if (!job) return
      pagingJobs.delete(ev.data.id)
      if (ev.data.error || !ev.data.index) job.reject(new Error(ev.data.error || 'empty index'))
      // 页对象只持有引用,正文在渲染 / 搜索访问时才生成;这里物化 2000 个页壳成本可忽略。
      else job.resolve(materializeDocPages(ev.data.index))
    }
    w.onerror = () => {
      for (const job of pagingJobs.values()) job.reject(new Error('worker error'))
      pagingJobs.clear()
      w.terminate()
      if (pagingWorker === w) pagingWorker = null
    }
    pagingWorker = w
  }
  return pagingWorker
}

function buildPagesAsync(chapters: DocChapterLike[], name: string): Promise<DocPagedResult> {
  const w = getPagingWorker()
  if (!w) return Promise.resolve(buildDocPages(chapters, name))
  const id = ++pagingSeq
  return new Promise((resolve, reject) => {
    pagingJobs.set(id, { resolve, reject })
    w.postMessage({ id, name, chapters })
  })
}

const totalPages = computed(() => Math.max(1, pages.value.length))
const pageNo = computed(() => Math.min(Math.max(1, page.value), totalPages.value))

// 文内搜索:转义大小写不敏感,返回分段以便安全渲染 <mark>(不使用 v-html)。
type Seg = { t: string; hit: boolean }
function splitHighlight(text: string, kw: string): Seg[] {
  const k = kw.trim()
  if (!k) return [{ t: text, hit: false }]
  const lower = text.toLowerCase()
  const lk = k.toLowerCase()
  const out: Seg[] = []
  let from = 0
  while (from <= text.length) {
    const at = lower.indexOf(lk, from)
    if (at < 0) break
    if (at > from) out.push({ t: text.slice(from, at), hit: false })
    out.push({ t: text.slice(at, at + k.length), hit: true })
    from = at + k.length
  }
  if (from < text.length) out.push({ t: text.slice(from), hit: false })
  return out.length ? out : [{ t: text, hit: false }]
}
const matchCount = computed(() => {
  const k = keyword.value.trim().toLowerCase()
  if (!k || !fullText.value) return 0
  let n = 0
  let from = 0
  const lower = fullText.value.toLowerCase()
  while (from <= lower.length) {
    const at = lower.indexOf(k, from)
    if (at < 0) break
    n++
    from = at + k.length
  }
  return n
})
function applySearch() {
  keyword.value = searchInput.value.trim()
  searchOpen.value = false
  if (!keyword.value) return
  const k = keyword.value.toLowerCase()
  const hit = pages.value.findIndex((p) => p.text.toLowerCase().includes(k))
  if (hit >= 0) {
    if (mode.value === 'scroll' && hit + 1 > visibleCount.value) {
      modeTouched.value = true
      mode.value = 'paged'
    }
    page.value = hit + 1
    void nextTick(() => {
      if (mode.value === 'scroll') {
        stageRef.value?.querySelector<HTMLElement>(`#doc-page-${hit + 1}`)?.scrollIntoView({ block: 'start' })
      } else if (mode.value === 'novel') {
        // 小说模式按章渲染:命中页可能在尚未挂载的后续章节,展开并滚到该章。
        const ci = pages.value[hit]?.chapterIndex ?? 0
        novelLimit.value = Math.max(novelLimit.value, Math.min(rawChapters.value.length, ci + 4))
        stageRef.value?.querySelector<HTMLElement>(`#doc-chapter-${ci}`)?.scrollIntoView({ block: 'start' })
      }
    })
  }
  toast(matchCount.value ? `找到 ${matchCount.value} 处「${keyword.value}」` : `未找到「${keyword.value}」`, matchCount.value ? 'ok' : 'info')
}
function openSearch() {
  searchInput.value = keyword.value
  searchOpen.value = true
  void nextTick(() => searchFocus.value?.focus())
}

// 阅读进度:滚动事件只记一次 rAF,真正读写布局每帧最多一次,避免长文滚动时每个 scroll 事件都强制重排。
function updatePct() {
  if (mode.value === 'paged') {
    pct.value = Math.round((pageNo.value / totalPages.value) * 100)
    return
  }
  const el = stageRef.value
  if (!el) return
  const max = Math.max(1, el.scrollHeight - el.clientHeight)
  pct.value = Math.min(100, Math.max(0, Math.round((el.scrollTop / max) * 100)))
}
function handleScrollFrame() {
  scrollRaf = 0
  const el = stageRef.value
  if (!el || mode.value === 'paged') return
  const max = Math.max(1, el.scrollHeight - el.clientHeight)
  const nextPct = Math.min(100, Math.max(0, Math.round((el.scrollTop / max) * 100)))
  if (nextPct !== pct.value) pct.value = nextPct
  if (el.scrollTop + el.clientHeight < el.scrollHeight - 480) return
  // 滚动到当前渲染末尾时补齐后续内容(小步追加,避免一次性挂载上千节点)。
  if (mode.value === 'scroll' && visibleCount.value < pages.value.length) {
    visibleCount.value = Math.min(pages.value.length, visibleCount.value + 6)
  } else if (mode.value === 'novel' && novelLimit.value < rawChapters.value.length) {
    novelLimit.value = Math.min(rawChapters.value.length, novelLimit.value + 4)
  }
}
function onScroll() {
  if (scrollRaf) return
  scrollRaf = requestAnimationFrame(handleScrollFrame)
}
let pageObserver: IntersectionObserver | null = null
function disconnectPageObserver() {
  pageObserver?.disconnect()
  pageObserver = null
}
// 用 IntersectionObserver 跟踪当前页 / 当前章,不用在每个滚动事件里遍历页面测 offsetTop。
// 这样滚动模式也能正确更新当前章节高亮、书签页码与续读进度。
function setupPageObserver() {
  disconnectPageObserver()
  const el = stageRef.value
  if (!el || !doc.value || mode.value === 'paged' || typeof IntersectionObserver === 'undefined') return
  const attr = mode.value === 'scroll' ? 'data-page' : 'data-ci'
  const nodes = Array.from(el.querySelectorAll<HTMLElement>(`[${attr}]`))
  if (!nodes.length) return
  const visible = new Map<number, number>()
  const obs = new IntersectionObserver((entries) => {
    for (const en of entries) {
      const raw = en.target.getAttribute(attr)
      const n = raw ? Number(raw) : NaN
      if (!Number.isFinite(n)) continue
      if (en.isIntersecting) visible.set(n, n)
      else visible.delete(n)
    }
    if (!visible.size) return
    const first = Math.min(...visible.values())
    if (mode.value === 'scroll') {
      if (first >= 1 && first <= totalPages.value && first !== pageNo.value) page.value = first
      return
    }
    // 小说模式:滚动到的章节可能为空卷;映射到该章(或后面最近一章)的起始页。
    const own = pages.value.find((p) => p.chapterIndex === first)
    const next = own || pages.value.find((p) => p.chapterIndex > first)
    if (next && next.page !== pageNo.value) page.value = next.page
  }, { root: el, rootMargin: '-10% 0px -75% 0px', threshold: 0 })
  pageObserver = obs
  for (const n of nodes) obs.observe(n)
}
let scrollRaf = 0
const visibleCount = ref(8)
const novelLimit = ref(3)
const tocLimit = ref(120)
const TOC_DESC_KEY = 'linnas.doc.tocDesc.v1'
const tocQuery = ref('')
const tocDesc = ref(lsGet(TOC_DESC_KEY, '0') === '1')
watch(tocDesc, (v) => { lsSet(TOC_DESC_KEY, v ? '1' : '0') })
// 小说模式一次挂载 3 章,滚动到底自动续载,避免几千章的长篇 TXT / EPUB 一次性铺满 DOM。
const visibleChapters = computed(() => rawChapters.value.slice(0, novelLimit.value))
const visiblePages = computed(() => pages.value.slice(0, Math.min(visibleCount.value, pages.value.length)))
// 分页缩略条只渲染当前页附近,超大 TXT 数千页时也不会一次挂载几千个节点。
const thumbPages = computed(() => {
  const total = totalPages.value
  if (total <= 80) return pages.value
  const start = Math.max(1, Math.min(pageNo.value - 24, total - 59))
  return pages.value.slice(start - 1, start + 59)
})
const visibleCatalog = computed(() => tocView.value.slice(0, tocLimit.value))

// 目录按章节下标而不是标题匹配:同名章节(例如很多「第 X 章」同名、卷名与章名重复)也能准确定位页码。
const catalogItems = computed<TocCatalogItem[]>(() => {
  const chs = rawChapters.value
  const first = new Map<number, number>()
  const last = new Map<number, number>()
  for (const p of pages.value) {
    if (!first.has(p.chapterIndex)) first.set(p.chapterIndex, p.page)
    last.set(p.chapterIndex, p.page)
  }
  const items = chs.map((c, i) => ({
    title: c.title || `第 ${i + 1} 章`,
    index: i,
    level: c.level === 1 ? 1 : 0,
    page: first.get(i) || 0,
    endPage: last.get(i) || 0,
  }))
  // 卷标题本身通常没有正文(例如「第一卷」下一行就是「第一章」):把它的跳转目标指向后面最近的正文页。
  let nextStart = 0
  for (let i = items.length - 1; i >= 0; i--) {
    if (items[i].page > 0) {
      nextStart = items[i].page
    } else if (nextStart > 0) {
      items[i].page = nextStart
      items[i].endPage = nextStart
    }
  }
  return items
})
// 目录搜索 / 正序倒序：按卷分组过滤，倒序时卷分组与组内章节一起反转。
const tocView = computed<TocCatalogItem[]>(() => buildTocView(catalogItems.value, tocQuery.value, tocDesc.value))
const tocMatchedChapters = computed(() => tocChapterCount(tocView.value))
const currentPageInfo = computed(() => pages.value[pageNo.value - 1] || null)
const currentChapterTitle = computed(() => currentPageInfo.value?.chapter || '')
const currentChapterIndex = computed(() => currentPageInfo.value?.chapterIndex ?? -1)
const chapterTitleText = computed(() => currentChapterTitle.value || '正文')
watch(currentChapterIndex, (ci) => {
  if (ci >= 0 && ci + 1 > tocLimit.value && !tocQuery.value.trim()) tocLimit.value = Math.min(catalogItems.value.length, ci + 40)
})
watch([tocQuery, tocDesc], () => { tocLimit.value = 120 })
watch(
  [mode, () => doc.value, () => visiblePages.value.length, () => visibleChapters.value.length, () => catalogOpen.value, () => searchOpen.value],
  async () => { await nextTick(); setupPageObserver() },
)

function setMode(m: DocMode) {
  stopTts()
  if (m === 'paged') stopAutoScroll()
  modeTouched.value = true
  mode.value = m
  const cur = pageNo.value
  void nextTick(async () => {
    if (m === 'paged') {
      jumpPage(cur, false)
      return
    }
    if (m === 'scroll') {
      visibleCount.value = Math.max(visibleCount.value, Math.min(pages.value.length, cur + 2))
      await nextTick()
      stageRef.value?.querySelector<HTMLElement>(`#doc-page-${Math.min(cur, totalPages.value)}`)?.scrollIntoView({ block: 'start' })
    } else {
      const ci = pages.value[cur - 1]?.chapterIndex ?? 0
      novelLimit.value = Math.max(novelLimit.value, Math.min(rawChapters.value.length, ci + 4))
      await nextTick()
      stageRef.value?.querySelector<HTMLElement>(`#doc-chapter-${ci}`)?.scrollIntoView({ block: 'start' })
    }
    updatePct()
  })
}
function jumpPage(p: number, scroll = true) {
  const n = Math.min(Math.max(1, p), totalPages.value)
  page.value = n
  if (scroll && mode.value === 'scroll') {
    if (n > 30) {
      // 目标页较远时切到分页模式,避免滚动模式一次挂载数百 / 数千页。
      modeTouched.value = true
      mode.value = 'paged'
      updatePct()
      persistProgress()
      return
    }
    visibleCount.value = Math.max(visibleCount.value, n + 2)
    void nextTick(() => stageRef.value?.querySelector<HTMLElement>(`#doc-page-${n}`)?.scrollIntoView({ block: 'start' }))
  } else if (scroll && mode.value === 'novel') {
    const ci = pages.value[n - 1]?.chapterIndex ?? 0
    novelLimit.value = Math.max(novelLimit.value, ci + 4)
    void nextTick(() => stageRef.value?.querySelector<HTMLElement>(`#doc-chapter-${ci}`)?.scrollIntoView({ block: 'start' }))
  }
  updatePct()
  persistProgress()
}
/** 记录阅读位置并同步到书签 / 书单条目;可显式传入切走前的旧文档路径与页码。 */
function persistProgress(path = row.value?.path, p = pageNo.value, pc = pct.value) {
  if (!path || !doc.value) return
  const at = Date.now()
  progressMap.value[path] = { page: p, pct: pc, at, platform: 'web' }
  // 书签是固定锚点,不再随翻页改写;续读位置由进度记录与书签时间中较新者决定。
  const synced = syncProgressInLists(bookLists.value, path, p, pc, at)
  if (synced !== bookLists.value) {
    const changed = synced.some((l, i) => l.items !== bookLists.value[i]?.items)
    if (changed) { bookLists.value = synced; saveLists(false) }
  }
  saveProgress()
  queueCloudPush(path, p, pc, at)
}
let persistTimer: number | undefined
function schedulePersist() {
  if (persistTimer) return
  persistTimer = window.setTimeout(() => { persistTimer = undefined; persistProgress() }, 400)
}
watch(pageNo, () => { if (doc.value && !loading.value) schedulePersist() })
watch(pct, () => { if (doc.value && !loading.value) schedulePersist() })
function stepPage(delta: number) {
  jumpPage(pageNo.value + delta * (doublePage.value ? 2 : 1), false)
}

function jumpChapter(ci: number) {
  if (ci < 0 || ci >= rawChapters.value.length) return
  if (mode.value === 'novel') {
    const own = pages.value.find((p) => p.chapterIndex >= ci)
    if (own) page.value = own.page
    novelLimit.value = Math.max(novelLimit.value, Math.min(rawChapters.value.length, ci + 4))
    void nextTick(() => stageRef.value?.querySelector<HTMLElement>(`#doc-chapter-${ci}`)?.scrollIntoView({ block: 'start' }))
    return
  }
  // 按章节下标定位第一页;空卷 / 空章会落到后面最近的正文页。
  const pg = pages.value.find((p) => p.chapterIndex >= ci)
  if (pg) jumpPage(pg.page)
}

function changeFont(d: number) {
  fontSize.value = Math.max(DOC_FONT_MIN, Math.min(DOC_FONT_MAX, fontSize.value + d))
}
function cycleLh() {
  lineHeight.value = cycleValue(DOC_LINE_HEIGHTS, lineHeight.value as (typeof DOC_LINE_HEIGHTS)[number]) as number
}
function cycleParaGap() {
  paraGap.value = cycleValue(DOC_PARA_GAPS, paraGap.value as (typeof DOC_PARA_GAPS)[number]) as number
}
function cycleFontFamily() {
  fontFamily.value = fontFamily.value === 'serif' ? 'sans' : 'serif'
}
function cycleWidth() {
  const widths = [640, 760, 920]
  contentWidth.value = cycleValue(widths, contentWidth.value as 640 | 760 | 920)
}
const themeLabel = computed(() => themeLabelOf(theme.value))
const widthLabel = computed(() => widthLabelOf(contentWidth.value))
function cycleTheme() {
  const keys = DOC_THEMES.map((t) => t.key)
  theme.value = cycleValue(keys, theme.value)
}
const modeLabel = computed(() => (mode.value === 'novel' ? '小说阅读模式' : mode.value === 'scroll' ? `竖屏滚动阅读 · P.${pageNo.value}/${totalPages.value}` : `分页阅读 · ${pageNo.value}/${totalPages.value}`))

// 同批文档:搜索 + 格式筛选 + 倒序
const sideView = ref<'siblings' | 'shelf' | 'bookmarks'>('siblings')
const listFilter = ref('')
const listFmt = ref('all')
const listDesc = ref(false)
const formats = computed(() => Array.from(new Set(props.rows.map((r) => extOf(r.name)))))
const filteredRows = computed(() => {
  const kw = listFilter.value.trim().toLowerCase()
  let arr = props.rows.map((r, i) => ({ r, i })).filter(({ r }) => {
    if (listFmt.value !== 'all' && extOf(r.name) !== listFmt.value) return false
    if (kw && !r.name.toLowerCase().includes(kw)) return false
    return true
  })
  if (listDesc.value) arr = [...arr].reverse()
  return arr
})
const extOf = (name: string) => (name.split('.').pop() || '').toLowerCase()

function copyPath() {
  if (!row.value) return
  const p = row.value.path
  void navigator.clipboard?.writeText(p).then(() => toast('已复制路径', 'ok')).catch(() => toast('复制失败，请手动选择路径', 'info'))
}
function downloadRow(r: { path: string; name: string }) {
  const a = document.createElement('a')
  a.href = rawDownloadUrl(r.path)
  a.download = r.name
  a.click()
}
function onKey(e: KeyboardEvent) {
  const t = e.target as HTMLElement | null
  if (t && (t.tagName === 'INPUT' || t.tagName === 'TEXTAREA' || t.isContentEditable)) return
  const onControl = !!(t && (t.tagName === 'BUTTON' || t.tagName === 'A' || t.tagName === 'SELECT'))
  if (e.key === 'Escape') {
    if (searchOpen.value) { searchOpen.value = false; return }
    if (catalogOpen.value) { catalogOpen.value = false; return }
    emit('back')
  }
  // 搜索框打开时让输入框独占键盘;目录展开不影响翻页(否则宽屏默认开目录后快捷键全失效)。
  if (searchOpen.value) return
  if (mode.value === 'paged') {
    if (e.key === 'ArrowRight' || e.key === 'PageDown' || (e.key === ' ' && !e.shiftKey && !onControl)) { e.preventDefault(); stopAutoScroll(); stepPage(1) }
    if (e.key === 'ArrowLeft' || e.key === 'PageUp' || (e.key === ' ' && e.shiftKey && !onControl)) { e.preventDefault(); stopAutoScroll(); stepPage(-1) }
    return
  }
  // 滚动 / 小说模式:空格 / PageDown / PageUp / Home / End 按视口翻动,不依赖系统默认焦点滚动。
  const el = stageRef.value
  if (!el) return
  const down = e.key === 'PageDown' || (e.key === ' ' && !e.shiftKey && !onControl)
  const up = e.key === 'PageUp' || (e.key === ' ' && e.shiftKey && !onControl)
  if (down) { e.preventDefault(); stopAutoScroll(); el.scrollBy({ top: el.clientHeight * 0.86 }) }
  else if (up) { e.preventDefault(); stopAutoScroll(); el.scrollBy({ top: -el.clientHeight * 0.86 }) }
  else if (e.key === 'Home') { e.preventDefault(); stopAutoScroll(); el.scrollTo({ top: 0 }) }
  else if (e.key === 'End') { e.preventDefault(); stopAutoScroll(); el.scrollTo({ top: el.scrollHeight }) }
}

onMounted(() => {
  offSavedChanged = onSavedChanged(reloadSaved)
  void loadDoc()
  window.addEventListener('keydown', onKey)
  const synth = (window as Window & { speechSynthesis?: SpeechSynthesis }).speechSynthesis
  synth?.addEventListener?.('voiceschanged', refreshVoices)
  refreshVoices()
  // 部分浏览器首次 getVoices() 为空且不触发 voiceschanged，稍后再取一次。
  voiceTimer = window.setTimeout(refreshVoices, 600)
})
onBeforeUnmount(() => {
  stopTts()
  stopAutoScroll()
  if (voiceTimer) { clearTimeout(voiceTimer); voiceTimer = undefined }
  const synth = (window as Window & { speechSynthesis?: SpeechSynthesis }).speechSynthesis
  synth?.removeEventListener?.('voiceschanged', refreshVoices)
  cancelPagingJobs()
  offSavedChanged?.()
  offSavedChanged = undefined
  if (persistTimer) { clearTimeout(persistTimer); persistTimer = undefined }
  if (cloudPushTimer) { clearTimeout(cloudPushTimer); cloudPushTimer = undefined }
  if (scrollRaf) { cancelAnimationFrame(scrollRaf); scrollRaf = 0 }
  disconnectPageObserver()
  persistProgress()
  void flushCloudPush()
  void flushDocSavedSync()
  window.removeEventListener('keydown', onKey)
})
</script>

<template>
  <div class="dr med__play" data-testid="media-doc-reader">
    <div class="dr__top">
      <div class="dr__top-left">
        <LnBtn variant="ghost" size="sm" icon="chevron-left" data-testid="doc-back" @click="emit('back')">返回媒体库</LnBtn>
      </div>
      <div class="dr__top-title">
        <b :title="row?.name">{{ row?.name || '文档阅读' }}</b>
        <small>{{ modeLabel }} · {{ libLabel }} · {{ index + 1 }} / {{ rows.length }}</small>
      </div>
      <div class="dr__top-right">
        <LnBtn variant="tonal" size="sm" icon="star" :class="{ 'dr__on': !!currentPageBookmark }" :title="currentPageBookmark ? `当前页已在书签中（共 ${docBookmarks.length} 个），点击移除` : `将当前页加入书签（共 ${docBookmarks.length} 个）`" @click="toggleBookmark">{{ currentPageBookmark ? `已加书签 · P.${pageNo}` : `书签 · ${docBookmarks.length}` }}</LnBtn>
        <LnBtn variant="tonal" size="sm" icon="library" data-testid="doc-booklist-btn" :class="{ 'dr__on': inShelf }" :title="inShelf ? `在 ${currentLists.length} 个书单中，点击管理` : '加入或新建书单'" @click="openBooklistModal('manage')">书单 · {{ currentLists.length }}</LnBtn>
        <LnBtn v-if="row" variant="ghost" size="sm" icon="download" @click="emit('download', row)">下载</LnBtn>
        <LnBtn v-if="row" variant="ghost" size="sm" icon="folder" @click="emit('folder', row)">所在文件夹</LnBtn>
      </div>
    </div>

    <div class="dr__layout" :class="{ 'dr__layout--toc': catalogOpen }">
      <aside v-if="catalogOpen" class="dr__toc" data-testid="doc-toc">
        <div class="dr__toc-head">
          <b>目录</b>
          <span>{{ tocQuery.trim() ? `匹配 ${tocMatchedChapters} 章` : `${rawChapters.length} 章 · ${totalPages} 页` }}</span>
          <LnBtn size="sm" variant="ghost" icon="x" title="收起目录" aria-label="收起目录" @click="catalogOpen = false" />
        </div>
        <div class="dr__toc-tools">
          <input
            v-model="tocQuery"
            class="dr__toc-search"
            type="search"
            placeholder="搜索章节 / 卷名"
            aria-label="搜索目录"
            data-testid="doc-toc-search"
          >
          <LnBtn
            size="sm"
            variant="ghost"
            class="dr__toc-order"
            :class="{ 'dr__on': tocDesc }"
            data-testid="doc-toc-order"
            :title="tocDesc ? '当前倒序，点击切换正序' : '当前正序，点击切换倒序'"
            @click="tocDesc = !tocDesc"
          >{{ tocDesc ? '倒序' : '正序' }}</LnBtn>
        </div>
        <div class="dr__toc-list">
          <button
            v-for="c in visibleCatalog"
            :key="c.index"
            type="button"
            class="dr__toc-item"
            :class="{ 'dr__toc-item--on': c.index === currentChapterIndex, 'dr__toc-item--vol': c.level === 1 }"
            :title="c.title"
            :data-testid="`doc-toc-item-${c.index}`"
            @click="jumpChapter(c.index)"
          >
            <span class="dr__toc-idx">{{ c.level === 1 ? '卷' : String(c.index + 1).padStart(2, '0') }}</span>
            <span class="dr__toc-text">
              <b>{{ c.title }}</b>
              <small v-if="c.page">第 {{ c.page }} 页{{ c.endPage > c.page ? ` · 共 ${c.endPage - c.page + 1} 页` : '' }}</small>
              <small v-else>分卷</small>
            </span>
          </button>
          <LnBtn
            v-if="tocLimit < tocView.length"
            size="sm"
            variant="ghost"
            class="dr__toc-more"
            @click="tocLimit = Math.min(tocView.length, tocLimit + 200)"
          >显示更多目录（还有 {{ tocView.length - tocLimit }} 项）</LnBtn>
          <p v-if="!catalogItems.length" class="dr__dim">这份文档没有可识别的章节</p>
          <p v-else-if="!tocView.length" class="dr__dim" data-testid="doc-toc-empty">没有匹配的章节，换个关键词试试</p>
        </div>
        <div class="dr__toc-foot">
          <div class="dr__toc-progress-row"><span>阅读进度</span><b>{{ pct }}%</b></div>
          <div class="dr__toc-progress"><i :style="{ width: `${pct}%` }" /></div>
          <small v-if="mode === 'paged'">第 {{ pageNo }} / {{ totalPages }} 页</small>
          <small v-else>{{ chapterTitleText }}</small>
        </div>
      </aside>

      <section class="dr__main">
        <div class="dr__tools">
          <div class="dr__group">
            <LnBtn size="sm" :variant="mode === 'scroll' ? 'primary' : 'ghost'" @click="setMode('scroll')">竖屏滚动</LnBtn>
            <LnBtn size="sm" :variant="mode === 'novel' ? 'primary' : 'ghost'" @click="setMode('novel')">小说模式</LnBtn>
            <LnBtn size="sm" :variant="mode === 'paged' ? 'primary' : 'ghost'" @click="setMode('paged')">分页</LnBtn>
          </div>
          <div class="dr__group">
            <LnBtn size="sm" variant="ghost" title="减小字号" @click="changeFont(-1)">A-</LnBtn>
            <LnBtn size="sm" variant="ghost" title="增大字号" @click="changeFont(1)">A+</LnBtn>
            <LnBtn size="sm" variant="ghost" title="行距" data-testid="doc-lh-btn" @click="cycleLh">行距 {{ lineHeight }}</LnBtn>
            <LnBtn size="sm" variant="ghost" title="段落间距" data-testid="doc-gap-btn" @click="cycleParaGap">段距 {{ paraGap }}em</LnBtn>
            <LnBtn size="sm" variant="ghost" title="字体" @click="cycleFontFamily">{{ fontFamily === 'serif' ? '衬线' : '无衬线' }}</LnBtn>
            <LnBtn size="sm" variant="ghost" title="阅读底色" data-testid="doc-theme-btn" @click="cycleTheme">底色：{{ themeLabel }}</LnBtn>
            <LnBtn size="sm" variant="ghost" title="版心宽度" data-testid="doc-width-btn" @click="cycleWidth">版心：{{ widthLabel }}</LnBtn>
            <LnBtn size="sm" variant="ghost" icon="search" @click="openSearch">搜索</LnBtn>
            <LnBtn size="sm" :variant="catalogOpen ? 'primary' : 'ghost'" icon="list" @click="catalogOpen = !catalogOpen">目录</LnBtn>
          </div>
          <div class="dr__group dr__assist">
            <LnBtn
              size="sm"
              :variant="ttsBarOpen ? 'primary' : 'ghost'"
              icon="volume"
              data-testid="doc-tts-btn"
              :title="ttsSupported ? '听书：用浏览器语音朗读正文' : '当前浏览器不支持语音朗读'"
              @click="toggleTts"
            >{{ ttsPlaying ? '暂停朗读' : '听书' }}</LnBtn>
            <LnBtn
              size="sm"
              :variant="autoScrollOn ? 'primary' : 'ghost'"
              icon="arrow-down"
              data-testid="doc-autoscroll-btn"
              :disabled="mode === 'paged'"
              :title="mode === 'paged' ? '分页模式不支持自动滚动' : autoScrollOn ? '暂停自动滚动（手动滚动也会暂停）' : '自动滚动阅读'"
              @click="toggleAutoScroll"
            >{{ autoScrollOn ? '暂停滚动' : '自动滚动' }}</LnBtn>
            <LnBtn
              v-if="autoScrollOn"
              size="sm"
              variant="ghost"
              data-testid="doc-autoscroll-speed"
              title="切换自动滚动速度"
              @click="cycleAutoScrollSpeed"
            >{{ assistPrefs.autoScrollSpeed }} px/s</LnBtn>
          </div>
          <div v-if="mode === 'paged'" class="dr__group dr__pagenav">
            <LnBtn size="sm" variant="ghost" icon="chevron-left" :disabled="pageNo <= 1" @click="stepPage(-1)">上一页</LnBtn>
            <span class="dr__pct">{{ pageNo }} / {{ totalPages }}</span>
            <LnBtn size="sm" variant="ghost" :disabled="pageNo >= totalPages" @click="stepPage(1)">下一页<LnIcon name="chevron-right" :size="14" /></LnBtn>
            <LnBtn size="sm" :variant="doublePage ? 'primary' : 'ghost'" @click="doublePage = !doublePage">{{ doublePage ? '双页' : '单页' }}</LnBtn>
          </div>
        </div>

        <div v-if="keyword" class="dr__searchinfo">
          正在高亮「{{ keyword }}」· 共 {{ matchCount }} 处
          <LnBtn size="sm" variant="ghost" @click="keyword = ''; searchInput = ''">清除</LnBtn>
        </div>
        <div v-if="pagesTruncated" class="dr__truncated" data-testid="doc-truncated" role="status">
          <LnIcon name="info" :size="14" />
          <span>本书篇幅超过分页上限，仅加载前 {{ totalPages }} 页（约 {{ doc?.words || 0 }} 字），后续正文未分页；可在本地打开查看完整原文。</span>
        </div>

        <div v-if="ttsBarOpen" class="dr__tts" data-testid="doc-tts-bar" role="region" aria-label="听书控制">
          <div class="dr__tts-info">
            <b>{{ ttsStatusText }}</b>
            <small :title="ttsCurrentLabel">{{ ttsCurrentLabel }}</small>
          </div>
          <div class="dr__group">
            <LnBtn
              size="sm"
              variant="tonal"
              :icon="ttsPlaying ? 'pause' : 'play'"
              data-testid="doc-tts-play"
              @click="toggleTts"
            >{{ ttsPlaying ? '暂停' : ttsDone ? '重新朗读' : '继续' }}</LnBtn>
            <LnBtn size="sm" variant="ghost" icon="prev" data-testid="doc-tts-prev" title="上一段" aria-label="上一段" @click="ttsJumpSegment(-1)" />
            <LnBtn size="sm" variant="ghost" icon="next" data-testid="doc-tts-next" title="下一段" aria-label="下一段" @click="ttsJumpSegment(1)" />
            <LnBtn size="sm" variant="ghost" data-testid="doc-tts-rate" title="切换朗读语速" @click="cycleTtsRate">语速 {{ assistPrefs.ttsRate }}×</LnBtn>
            <LnBtn
              size="sm"
              variant="ghost"
              :class="{ 'dr__on': ttsSleepMinutes > 0 }"
              data-testid="doc-tts-sleep"
              :title="ttsSleepMinutes > 0 ? `定时关闭：剩余 ${ttsSleepLeft}，点击切换` : '定时关闭听书（关 → 15 → 30 → 60 分钟）'"
              @click="cycleTtsSleep"
            >{{ ttsSleepMinutes > 0 ? `定时 ${ttsSleepLeft || `${ttsSleepMinutes} 分`}` : '定时' }}</LnBtn>
            <select
              v-if="ttsVoices.length"
              class="dr__tts-voice"
              :value="assistPrefs.ttsVoice"
              aria-label="朗读音色"
              data-testid="doc-tts-voice"
              @change="onVoiceSelect"
            >
              <option value="">自动（中文）</option>
              <option v-for="v in ttsVoices" :key="v.uri" :value="v.uri">{{ v.label }}</option>
            </select>
            <LnBtn size="sm" variant="ghost" icon="refresh" data-testid="doc-tts-restart" title="从当前阅读位置重新朗读" @click="restartTts">重读</LnBtn>
            <LnBtn size="sm" variant="ghost" icon="x" data-testid="doc-tts-close" title="停止并关闭听书" aria-label="停止并关闭听书" @click="stopTts" />
          </div>
        </div>

        <div
          ref="stageRef"
          class="dr__stage"
          :class="[`dr__stage--${theme}`, { 'dr__stage--paged': mode === 'paged' }]"
          :style="{ fontSize: fontSize + 'px', lineHeight: String(lineHeight), fontFamily: fontFamily === 'serif' ? 'Georgia, serif' : 'system-ui, sans-serif', '--dr-para-gap': paraGap + 'em', '--dr-page-w': contentWidth + 'px' }"
          data-testid="doc-stage"
          @scroll="onScroll"
          @wheel.passive="onManualScrollIntent"
          @touchstart.passive="onManualScrollIntent"
        >
          <LnSpinner v-if="loading" class="dr__center" />
          <LnEmptyState v-else-if="error" icon="alert" title="文档读取失败" :hint="error" @click="loadDoc" />
          <LnEmptyState
            v-else-if="doc && !doc.supported"
            icon="file"
            title="此格式暂不支持在线提取正文"
            :hint="`${doc.format || '该'} 文档可在本地打开或下载查看${doc.reason ? `（${doc.reason}）` : ''}`"
            data-testid="doc-unsupported"
          />
          <LnEmptyState v-else-if="doc && !pages.length" icon="file" title="文档为空" hint="没有可显示的正文内容" />

          <template v-else-if="doc && pages.length">
            <!-- 竖屏滚动:纸张逐页堆叠 -->
            <div v-if="mode === 'scroll'" class="dr__canvas" data-testid="doc-scroll">
              <article v-for="p in visiblePages" :id="`doc-page-${p.page}`" :key="p.page" :data-page="p.page" class="doc-paper">
                <header class="doc-paper__head">
                  <span>LinNasPro · 媒体文档中心</span>
                  <span>{{ doc.format }} · P.{{ p.page }}</span>
                </header>
                <h2 class="doc-paper__title">{{ p.title }}</h2>
                <p class="doc-paper__sub">{{ p.chapter }} · 共 {{ totalPages }} 页</p>
                <template v-for="(para, i) in p.paras" :key="i">
                  <figure v-if="docImageId(para)" class="dr__fig">
                    <img class="dr__fig-img" :src="assetUrl(docImageId(para))" :alt="`插图 ${i + 1}`" loading="lazy" decoding="async">
                  </figure>
                  <p
                    v-else
                    class="doc-paper__text"
                    :class="{ 'dr__tts-active': ttsActiveKey === `s-${p.page}-${i}` }"
                    :data-tts-key="`s-${p.page}-${i}`"
                  >
                    <template v-if="keyword">
                      <template v-for="(seg, j) in splitHighlight(para, keyword)" :key="j">
                        <mark v-if="seg.hit" class="dr__mark">{{ seg.t }}</mark><template v-else>{{ seg.t }}</template>
                      </template>
                    </template>
                    <template v-else>{{ para }}</template>
                  </p>
                </template>
                <footer class="doc-paper__foot">
                  <span>{{ row?.path }}</span><span>第 {{ p.page }} / {{ totalPages }} 页</span>
                </footer>
              </article>
              <div v-if="visibleCount < pages.length" class="dr__more">{{ pages.length - visibleCount }} 页待续，继续下滑自动加载</div>
            </div>

            <!-- 小说模式 -->
            <div v-else-if="mode === 'novel'" class="novel-paper" data-testid="doc-novel">
              <header class="novel-paper__head">
                <div class="novel-paper__tag">{{ doc.format }} · 沉浸阅读模式</div>
                <h1>{{ doc.name.replace(/\.[^.]+$/, '') }}</h1>
                <p>{{ doc.chapters?.length || 1 }} 章 · 约 {{ doc.words || 0 }} 字 · {{ fmtSize(doc.size) }}</p>
              </header>
              <section v-for="(ch, ci) in visibleChapters" :key="ci" :id="`doc-chapter-${ci}`" class="novel-chapter" :data-ci="ci" :data-chapter="ch.title">
                <h3
                  :class="{ 'novel-chapter__vol': ch.level === 1, 'dr__tts-active': ttsActiveKey === `n-${ci}-t` }"
                  :data-tts-key="`n-${ci}-t`"
                >{{ ch.title || '正文' }}</h3>
                <template v-for="(para, pi) in chapterParas[ci] || []" :key="pi">
                  <figure v-if="docImageId(para)" class="dr__fig">
                    <img class="dr__fig-img" :src="assetUrl(docImageId(para))" :alt="`插图 ${pi + 1}`" loading="lazy" decoding="async">
                  </figure>
                  <p
                    v-else
                    :class="{ 'novel-dialog': isDialog(para), 'dr__tts-active': ttsActiveKey === `n-${ci}-${pi}` }"
                    :data-tts-key="`n-${ci}-${pi}`"
                  >
                    <template v-if="keyword">
                      <template v-for="(seg, j) in splitHighlight(para, keyword)" :key="j">
                        <mark v-if="seg.hit" class="dr__mark">{{ seg.t }}</mark><template v-else>{{ seg.t }}</template>
                      </template>
                    </template>
                    <template v-else>{{ para }}</template>
                  </p>
                </template>
              </section>
              <div v-if="novelLimit < rawChapters.length" class="dr__novel-more">
                <LnBtn variant="tonal" @click="novelLimit = Math.min(rawChapters.length, novelLimit + 10)">继续加载章节（已显示 {{ Math.min(novelLimit, rawChapters.length) }} / {{ rawChapters.length }} 章）</LnBtn>
              </div>
            </div>

            <!-- 分页模式 -->
            <div v-else class="dr__paged" data-testid="doc-paged">
              <article v-for="p in pages.slice(pageNo - 1, pageNo - 1 + (doublePage ? 2 : 1))" :key="p.page" class="doc-paper doc-paper--paged">
                <header class="doc-paper__head">
                  <span>LinNasPro · 媒体文档中心</span><span>{{ doc.format }} · P.{{ p.page }}</span>
                </header>
                <h2 class="doc-paper__title">{{ p.title }}</h2>
                <p class="doc-paper__sub">{{ p.chapter }} · 共 {{ totalPages }} 页</p>
                <template v-for="(para, i) in p.paras" :key="i">
                  <figure v-if="docImageId(para)" class="dr__fig">
                    <img class="dr__fig-img" :src="assetUrl(docImageId(para))" :alt="`插图 ${i + 1}`" loading="lazy" decoding="async">
                  </figure>
                  <p
                    v-else
                    class="doc-paper__text"
                    :class="{ 'dr__tts-active': ttsActiveKey === `s-${p.page}-${i}` }"
                    :data-tts-key="`s-${p.page}-${i}`"
                  >
                    <template v-if="keyword">
                      <template v-for="(seg, j) in splitHighlight(para, keyword)" :key="j">
                        <mark v-if="seg.hit" class="dr__mark">{{ seg.t }}</mark><template v-else>{{ seg.t }}</template>
                      </template>
                    </template>
                    <template v-else>{{ para }}</template>
                  </p>
                </template>
                <footer class="doc-paper__foot">
                  <span>{{ row?.path }}</span><span>第 {{ p.page }} / {{ totalPages }} 页</span>
                </footer>
              </article>
            </div>
          </template>
        </div>

        <template v-if="mode === 'paged' && totalPages > 1">
          <div class="dr__pageind" data-testid="doc-page-indicator">
            <LnBtn size="sm" variant="ghost" icon="chevron-left" :disabled="pageNo <= 1" @click="stepPage(-1)">上一页</LnBtn>
            <b>第 {{ pageNo }} / {{ totalPages }} 页</b>
            <LnBtn size="sm" variant="ghost" :disabled="pageNo >= totalPages" @click="stepPage(1)">下一页<LnIcon name="chevron-right" :size="14" /></LnBtn>
            <span class="dr__pageind-mode">{{ doublePage ? '双页并排' : '单页' }}</span>
          </div>
          <div class="dr__strip">
            <LnBtn
              v-for="p in thumbPages"
              :key="p.page"
              variant="ghost"
              size="sm"
              class="dr__thumb"
              :class="{ 'dr__thumb--on': p.page === pageNo || (doublePage && p.page === pageNo + 1) }"
              :title="`第 ${p.page} 页`"
              @click="jumpPage(p.page, false)"
            >
              <i /><i /><i /><small>P.{{ p.page }}</small>
            </LnBtn>
          </div>
        </template>
        <div class="dr__progress"><div class="dr__progress-fill" :style="{ width: `${pct}%` }" /></div>
      </section>

      <aside class="dr__side">
        <div class="dr__side-head">
          <b>文档信息</b><small>{{ pct }}%</small>
        </div>
        <div class="dr__docname" :title="row?.name">{{ row?.name }}</div>
        <div class="dr__pills">
          <span>{{ doc?.format || (row ? extOf(row.name).toUpperCase() : '—') }}</span>
          <span v-if="doc">{{ totalPages }} 页 · {{ rawChapters.length }} 章</span>
          <span v-if="isBookmarked">★ 书签 {{ docBookmarks.length }}</span>
        </div>
        <div class="dr__kv"><span>格式</span><b>{{ doc?.format || (row ? extOf(row.name).toUpperCase() : '—') }}</b></div>
        <div class="dr__kv"><span>字数</span><b>{{ doc ? `${doc.words || 0} 字` : '—' }}</b></div>
        <div class="dr__kv"><span>大小</span><b>{{ row ? fmtSize(row.size) : '—' }}</b></div>
        <div class="dr__kv"><span>修改时间</span><b>{{ row ? fmtTime(row.modTime) : '—' }}</b></div>
        <div class="dr__kv dr__kv--path"><span>路径</span><b :title="row?.path">{{ row?.path }}</b></div>
        <div class="dr__acts">
          <LnBtn size="sm" variant="tonal" icon="download" @click="row && downloadRow(row)">下载</LnBtn>
          <LnBtn size="sm" variant="tonal" icon="library" :class="{ 'dr__on': inShelf }" @click="openBooklistModal('manage')">书单 · {{ currentLists.length }}</LnBtn>
          <LnBtn size="sm" variant="ghost" icon="link" title="复制路径" @click="copyPath" />
        </div>
        <div class="dr__tabs">
          <LnBtn size="sm" :variant="sideView === 'siblings' ? 'primary' : 'ghost'" @click="sideView = 'siblings'">同批 {{ filteredRows.length }}</LnBtn>
          <LnBtn size="sm" :variant="sideView === 'shelf' ? 'primary' : 'ghost'" @click="sideView = 'shelf'">书单 {{ bookLists.length }}</LnBtn>
          <LnBtn size="sm" :variant="sideView === 'bookmarks' ? 'primary' : 'ghost'" @click="sideView = 'bookmarks'">书签 {{ bookmarks.length }}</LnBtn>
        </div>
        <template v-if="sideView === 'siblings'">
          <div class="dr__side-head dr__side-head--sub">
            <b>同批文档 <small>{{ filteredRows.length }} 项</small></b>
            <LnBtn size="sm" variant="ghost" icon="sort-desc" :title="listDesc ? '当前倒序' : '当前正序'" @click="listDesc = !listDesc">排序</LnBtn>
          </div>
          <input v-model="listFilter" class="dr__side-search" placeholder="搜索文档名称…">
          <div class="dr__chips">
            <LnBtn size="sm" :variant="listFmt === 'all' ? 'primary' : 'ghost'" @click="listFmt = 'all'">全部</LnBtn>
            <LnBtn v-for="f in formats" :key="f" size="sm" :variant="listFmt === f ? 'primary' : 'ghost'" @click="listFmt = f">{{ f.toUpperCase() }}</LnBtn>
          </div>
          <div class="dr__list">
            <LnBtn
              v-for="(it, i) in filteredRows"
              :key="it.r.path"
              variant="ghost"
              size="sm"
              class="dr__row"
              :class="{ 'dr__row--on': it.i === index }"
              @click="emit('pick', it.i)"
            >
              <span class="dr__row-idx">{{ i + 1 }}</span>
              <span class="dr__row-name" :title="it.r.name">{{ it.r.name }}</span>
              <span class="dr__row-size">{{ fmtSize(it.r.size) }}</span>
            </LnBtn>
            <p v-if="!filteredRows.length" class="dr__dim">当前筛选下没有文档。</p>
          </div>
        </template>
        <template v-else-if="sideView === 'shelf'">
          <template v-if="activeList">
            <div class="dr__side-head dr__side-head--sub">
              <LnBtn size="sm" variant="ghost" icon="chevron-left" @click="activeListId = null">书单</LnBtn>
              <b class="dr__listname" :title="activeList.name">{{ activeList.name }} <small>{{ activeList.items.length }} 本</small></b>
              <LnBtn size="sm" variant="ghost" icon="plus" title="添加 / 新建书单" @click="openBooklistModal('manage')" />
            </div>
            <div class="dr__list">
              <div v-for="s in activeList.items" :key="s.path" class="dr__saved" :class="{ 'dr__saved--on': row?.path === s.path }">
                <LnBtn variant="ghost" size="sm" class="dr__saved-main" :title="s.name" @click="openSaved(s.path, s.name, s.size, s.modTime)">
                  <span class="dr__saved-name">{{ s.name }}</span>
                  <span class="dr__saved-meta">{{ s.pct ? `已读 ${s.pct}%` : `P.${s.page}` }} · {{ fmtSize(s.size) }}</span>
                </LnBtn>
                <LnBtn size="sm" variant="ghost" icon="x" title="移出该书单" @click="removeFromList(activeList.id, s.path)" />
              </div>
              <p v-if="!activeList.items.length" class="dr__dim">这个书单还是空的，点顶部「书单」把当前文档加入进来。</p>
            </div>
          </template>
          <template v-else>
            <div class="dr__side-head dr__side-head--sub">
              <b>我的书单 <small>{{ bookLists.length }} 个</small></b>
              <LnBtn size="sm" variant="tonal" icon="plus" data-testid="doc-booklist-new" @click="openBooklistModal('lists')">新建</LnBtn>
            </div>
            <div class="dr__list">
              <div v-for="l in bookLists" :key="l.id" class="dr__saved dr__saved--list">
                <LnBtn variant="ghost" size="sm" class="dr__saved-main" :title="l.name" @click="openList(l.id)">
                  <span class="dr__saved-name">{{ l.name }}</span>
                  <span class="dr__saved-meta">{{ l.items.length }} 本文档{{ isInList(l) ? ' · 当前文档在列' : '' }}</span>
                </LnBtn>
                <LnBtn size="sm" variant="ghost" icon="x" title="删除书单" @click="deleteList(l)" />
              </div>
              <p v-if="!bookLists.length" class="dr__dim">还没有书单。点右上角「新建」创建自己的书单，或点顶部「书单」把当前文档加入。</p>
            </div>
          </template>
        </template>
        <template v-else>
          <div class="dr__side-head dr__side-head--sub">
            <b>我的书签 <small>{{ bookmarks.length }} 个</small></b>
            <span class="dr__dim">点击跳转 · 支持多书签</span>
          </div>
          <div class="dr__list">
            <div v-for="b in bookmarks" :key="b.id" class="dr__saved" :class="{ 'dr__saved--on': row?.path === b.path && pageNo === bookmarkPage(b) }">
              <LnBtn variant="ghost" size="sm" class="dr__saved-main" :title="`${b.name} · ${bookmarkLabel(b)}${b.snippet ? ` · ${b.snippet}` : ''}`" @click="openBookmark(b)">
                <span class="dr__saved-name">{{ b.name }}</span>
                <span class="dr__saved-meta">{{ bookmarkLabel(b) }}{{ row?.path === b.path ? ` · 当前文档` : '' }}</span>
              </LnBtn>
              <LnBtn size="sm" variant="ghost" icon="x" title="移除书签" @click="removeBookmark(b.id)" />
            </div>
            <p v-if="!bookmarks.length" class="dr__dim">还没有书签，阅读时在顶部点「书签」记录当前页，同一篇文档可添加多个书签。</p>
          </div>
        </template>
      </aside>
    </div>

    <LnModal v-model="searchOpen" title="文内搜索" width="420px">
      <input v-model="searchInput" class="dr__input dr__input--modal" placeholder="输入关键词，回车搜索并高亮" @keyup.enter="applySearch">
      <template #footer>
        <LnBtn variant="ghost" @click="searchOpen = false">取消</LnBtn>
        <LnBtn variant="primary" @click="applySearch">搜索并高亮</LnBtn>
      </template>
    </LnModal>

    <LnModal v-model="booklistOpen" :title="booklistManage ? '加入 / 管理书单' : '我的书单'" width="480px">
      <div class="dr__bl">
        <div class="dr__bl-create">
          <input
            v-model="newListName"
            class="dr__input"
            data-testid="doc-booklist-name"
            :maxlength="DOC_BOOKLIST_NAME_MAX"
            placeholder="新建书单名称，例如「推理小说」…"
            @keyup.enter="createList"
          >
          <LnBtn variant="primary" icon="plus" data-testid="doc-booklist-create" :disabled="!newListName.trim()" @click="createList">新建</LnBtn>
        </div>
        <p class="dr__dim dr__bl-tip">新建后会自动把当前文档加入该书单；每个书单可单独加入 / 移出文档。</p>
        <div class="dr__bl-list">
          <div v-for="l in bookLists" :key="l.id" class="dr__bl-row" :class="{ 'dr__bl-row--on': isInList(l) }">
            <div class="dr__bl-info">
              <b :title="l.name">{{ l.name }}</b>
              <small>{{ l.items.length }} 本文档{{ isInList(l) ? ' · 当前文档已在书单中' : '' }}</small>
            </div>
            <LnBtn
              v-if="isInList(l)"
              size="sm"
              variant="ghost"
              icon="check"
              data-testid="doc-booklist-toggle"
              @click="removeFromList(l.id)"
            >移出</LnBtn>
            <LnBtn
              v-else
              size="sm"
              variant="tonal"
              icon="plus"
              data-testid="doc-booklist-toggle"
              @click="addToList(l.id)"
            >加入</LnBtn>
          </div>
          <p v-if="!bookLists.length" class="dr__dim">还没有书单，在上方输入名称创建第一个书单。</p>
        </div>
      </div>
      <template #footer>
        <LnBtn variant="ghost" @click="booklistOpen = false">关闭</LnBtn>
      </template>
    </LnModal>
  </div>
</template>

<style scoped>
.dr { display: flex; flex-direction: column; gap: var(--sp-2); flex: 1 1 0; min-height: 0; overflow: hidden; }
.dr__top { display: grid; grid-template-columns: minmax(0, 1fr) auto minmax(0, 1fr); align-items: center; flex-wrap: wrap; gap: var(--sp-2); flex: none; padding: 6px var(--sp-3); border-radius: var(--radius-lg); border: var(--stroke) solid var(--l-outline); background: var(--l-surface); }
.dr__top-left { display: flex; align-items: center; min-width: 0; justify-self: start; }
.dr__top-title { display: flex; flex-direction: column; align-items: center; gap: 1px; min-width: 0; max-width: 42vw; text-align: center; }
.dr__top-title b { max-width: 100%; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: var(--fs-sm); }
.dr__top-title small { max-width: 100%; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: var(--fs-micro); color: var(--l-text-dim); }
.dr__top-right { display: flex; align-items: center; justify-content: flex-end; flex-wrap: wrap; gap: 6px; min-width: 0; justify-self: end; }
.dr__hint { font-size: var(--fs-xs); color: var(--l-text-dim); }
.dr__spacer { flex: 1 1 auto; }
.dr__on { color: var(--l-amber); border-color: var(--l-amber); }
.dr__layout { flex: 1 1 0; min-height: 0; display: grid; grid-template-columns: minmax(0, 1fr) minmax(280px, 328px); gap: var(--sp-3); }
.dr__layout--toc { grid-template-columns: 196px minmax(0, 1fr) minmax(280px, 328px); }
.dr__toc { display: flex; flex-direction: column; min-height: 0; overflow: hidden; border-radius: var(--radius-xl); border: var(--stroke) solid var(--l-outline); background: var(--l-surface); padding: var(--sp-3) 8px var(--sp-3) var(--sp-3); gap: 8px; }
.dr__toc-head { display: flex; align-items: center; gap: 6px; flex: none; padding-right: 2px; }
.dr__toc-head b { font-size: var(--fs-sm); flex: none; }
      .dr__toc-tools { flex: none; display: flex; align-items: center; gap: 6px; margin-bottom: 4px; }
      .dr__toc-search { flex: 1; min-width: 0; height: 30px; padding: 0 9px; border-radius: var(--radius-md); border: var(--stroke) solid var(--l-outline); background: var(--l-surface); color: var(--l-text); font-size: var(--fs-caption); outline: none; }
      .dr__toc-search:focus { border-color: var(--l-primary); }
      .dr__toc-search::placeholder { color: var(--l-text-dim); }
      .dr__toc-order { flex: none; height: 30px; padding: 0 9px; }
      .dr__toc-order.dr__on { color: var(--l-primary); border: var(--stroke) solid var(--l-primary); background: var(--l-surface-high); background: color-mix(in srgb, var(--l-primary) 10%, var(--l-surface)); }
.dr__toc-head span { flex: 1; min-width: 0; font-size: var(--fs-micro); color: var(--l-text-dim); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.dr__toc-head :deep(.ln-btn) { width: 24px; height: 24px; padding: 0; flex: none; }
.dr__toc-list { flex: 1 1 0; min-height: 0; overflow: auto; display: flex; flex-direction: column; gap: 3px; padding-right: 4px; }
.dr__toc-item { display: flex; align-items: flex-start; gap: 7px; width: 100%; padding: 8px 8px; text-align: left; border: var(--stroke) solid transparent; border-radius: var(--radius-md); background: transparent; color: var(--l-text); cursor: pointer; transition: background var(--dur-fast) var(--ease), border-color var(--dur-fast) var(--ease); }
.dr__toc-item:hover { background: var(--l-surface-high); }
.dr__toc-item--on { background: var(--l-surface-high); background: color-mix(in srgb, var(--l-primary) 10%, var(--l-surface)); border-color: var(--l-primary); border-color: color-mix(in srgb, var(--l-primary) 30%, transparent); }
.dr__toc-item--vol { margin-top: 4px; background: var(--l-surface-high); background: linear-gradient(90deg, color-mix(in srgb, var(--l-primary) 12%, var(--l-surface)), var(--l-surface)); }
.dr__toc-item--vol .dr__toc-idx { width: auto; min-width: 18px; padding: 1px 3px; border-radius: var(--radius-sm); background: var(--l-primary); color: #fff; text-align: center; font-size: var(--fs-micro); line-height: 1.3; }
.dr__toc-item--vol .dr__toc-text b { font-weight: 700; }
.dr__toc-more { width: 100%; justify-content: center; margin-top: 4px; }
.dr__toc-idx { flex: none; width: 18px; padding-top: 1px; font-size: var(--fs-micro); font-weight: 700; color: var(--l-text-dim); font-variant-numeric: tabular-nums; }
.dr__toc-item--on .dr__toc-idx { color: var(--l-primary); }
.dr__toc-text { display: flex; flex-direction: column; gap: 2px; min-width: 0; flex: 1; }
.dr__toc-text b { font-size: var(--fs-xs); font-weight: 600; line-height: 1.4; display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; word-break: break-word; }
.dr__toc-text small { font-size: var(--fs-micro); color: var(--l-text-dim); }
.dr__toc-foot { flex: none; display: flex; flex-direction: column; gap: 5px; padding: 10px 6px 2px 0; border-top: var(--stroke) solid var(--l-outline); }
.dr__toc-progress-row { display: flex; justify-content: space-between; align-items: baseline; font-size: var(--fs-micro); color: var(--l-text-dim); }
.dr__toc-progress-row b { color: var(--l-primary); font-size: var(--fs-xs); font-variant-numeric: tabular-nums; }
.dr__toc-progress { height: 4px; border-radius: var(--radius-pill); background: var(--l-surface-high); overflow: hidden; }
.dr__toc-progress i { display: block; height: 100%; border-radius: inherit; background: var(--l-primary); transition: width var(--dur-fast) var(--ease); }
.dr__toc-foot > small { font-size: var(--fs-micro); color: var(--l-text-dim); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.dr__main { display: flex; flex-direction: column; min-width: 0; min-height: 0; overflow: hidden; border-radius: var(--radius-xl); border: var(--stroke) solid var(--l-outline); background: var(--l-surface); background: linear-gradient(180deg, color-mix(in srgb, var(--l-primary) 4%, var(--l-surface)), var(--l-surface) 42%); padding: var(--sp-3); gap: var(--sp-2); }
.dr__side { border: var(--stroke) solid var(--l-outline); background: var(--l-surface); background: linear-gradient(180deg, color-mix(in srgb, var(--l-primary) 4%, var(--l-surface)), var(--l-surface) 42%); }
.dr__tools { display: flex; align-items: center; flex-wrap: wrap; gap: 6px; flex: none; }
.dr__group { display: flex; align-items: center; gap: 4px; flex-wrap: wrap; }
.dr__group :deep(.ln-btn) { height: 30px; padding: 0 10px; font-size: var(--fs-caption); }
.dr__pagenav { margin-left: auto; }
.dr__assist { margin-left: 2px; padding-left: 6px; border-left: var(--stroke) solid var(--l-outline); }
.dr__tts { flex: none; display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 8px; padding: 8px 10px; border-radius: var(--radius-md); border: var(--stroke) solid var(--l-outline); border: var(--stroke) solid color-mix(in srgb, var(--l-primary) 35%, var(--l-outline)); background: var(--l-surface); background: color-mix(in srgb, var(--l-primary) 8%, var(--l-surface)); }
.dr__tts-info { display: flex; flex-direction: column; gap: 1px; min-width: 0; flex: 1 1 180px; }
.dr__tts-info b { font-size: var(--fs-caption); color: var(--l-text); }
.dr__tts-info small { font-size: var(--fs-micro); color: var(--l-text-dim); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.dr__tts-voice { height: 28px; max-width: 190px; padding: 0 6px; border-radius: var(--radius-sm); border: var(--stroke) solid var(--l-outline); background: var(--l-surface); color: var(--l-text); font-size: var(--fs-caption); }
.dr__tts-active { background: rgba(245, 158, 11, 0.2); background: color-mix(in srgb, #f59e0b 20%, transparent); border-radius: 5px; outline: 2px solid rgba(245, 158, 11, 0.45); outline: 2px solid color-mix(in srgb, #f59e0b 45%, transparent); }
.dr__stage--night .dr__tts-active { background: rgba(251, 191, 36, 0.22); background: color-mix(in srgb, #fbbf24 22%, transparent); outline: 2px solid rgba(251, 191, 36, 0.5); outline: 2px solid color-mix(in srgb, #fbbf24 50%, transparent); }
.dr__pct { font-size: var(--fs-caption); font-weight: 700; color: var(--l-text-dim); font-variant-numeric: tabular-nums; }
.dr__catalog, .dr__search { flex: none; border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-md); background: var(--l-surface-high); padding: var(--sp-2); max-height: 190px; overflow: auto; }
.dr__search { display: flex; gap: 6px; align-items: center; max-height: none; }
.dr__catalog-head { display: flex; justify-content: space-between; font-size: var(--fs-caption); margin-bottom: 6px; color: var(--l-text-dim); }
.dr__catalog-list { display: flex; flex-wrap: wrap; gap: 4px; }
.dr__catalog-pages { display: flex; flex-wrap: wrap; gap: 4px; width: 100%; margin-top: 4px; padding-top: 6px; border-top: var(--stroke) solid var(--l-outline); }
.dr__searchinfo { flex: none; font-size: var(--fs-caption); color: var(--l-text-dim); display: flex; align-items: center; gap: 6px; }
.dr__truncated { flex: none; display: flex; align-items: center; gap: 6px; padding: 6px 10px; border-radius: var(--radius-md); border: var(--stroke) solid var(--l-outline); border: var(--stroke) solid color-mix(in srgb, var(--l-amber) 45%, var(--l-outline)); background: var(--l-surface); background: color-mix(in srgb, var(--l-amber) 12%, var(--l-surface)); color: var(--l-text); font-size: var(--fs-caption); line-height: 1.4; }
.dr__truncated :deep(svg) { flex: none; color: var(--l-amber); }
.dr__input { flex: 1; min-width: 0; height: 32px; padding: 0 10px; border-radius: var(--radius-sm); border: var(--stroke) solid var(--l-outline); background: var(--l-surface); color: var(--l-text); font-size: var(--fs-sm); }
.dr__input--modal { width: 100%; height: 38px; }
.dr__stage { flex: 1 1 0; min-height: 0; overflow: auto; border-radius: var(--radius-lg); padding: var(--sp-4); scroll-behavior: auto; overscroll-behavior: contain; scrollbar-gutter: stable; }
.dr__stage--paper { background: #e8e6e1; }
.dr__stage--green { background: #dcead9; }
.dr__stage--sepia { background: #eadcc2; }
.dr__stage--night { background: #10131a; }
.dr__center { display: block; margin: 48px auto; }
.dr__canvas { display: flex; flex-direction: column; align-items: center; gap: var(--sp-4); }
/* 长文滚动时浏览器跳过屏幕外纸张的布局 / 绘制,滚动手感更稳,阅读位置不丢。 */
.dr__canvas .doc-paper { content-visibility: auto; contain-intrinsic-size: auto 820px; }
.doc-paper { --dr-para-gap: 0.9em; --dr-page-w: 760px; width: min(100%, var(--dr-page-w, 760px)); padding: 30px 38px 22px; border-radius: var(--radius-sm); background: #fffdf8; color: #222; box-shadow: var(--sh-ink-4);  }
.dr__stage--green .doc-paper { background: #f4fbef; color: #20301d; }
.dr__stage--sepia .doc-paper { background: #f7ecd7; color: #3a2d1c; }
.dr__stage--night .doc-paper { background: #1b1f2a; color: #d6dae4; box-shadow: var(--sh-3); }
.doc-paper__head { display: flex; justify-content: space-between; gap: 10px; padding-bottom: 10px; margin-bottom: 18px; border-bottom: 1px solid rgb(15 23 42 / 10%); font-family: system-ui, sans-serif; font-size: var(--fs-xs); letter-spacing: .04em; opacity: .62; }
.doc-paper__title { margin: 0 0 6px; font-size: 1.55em; line-height: 1.3; }
.doc-paper__sub { margin: 0 0 18px; font-size: .78em; opacity: .6; }
.doc-paper__text { margin: 0 0 var(--dr-para-gap, 0.9em); white-space: pre-wrap; word-break: break-word; }
.dr__fig { margin: 0 0 var(--dr-para-gap, 0.9em); display: flex; justify-content: center; }
.dr__fig-img { max-width: 100%; max-height: 68vh; object-fit: contain; border-radius: var(--radius-md); background: var(--l-surface-high); }
.dr__stage--paged .dr__fig-img { max-height: 52vh; }
.doc-paper__foot { display: flex; justify-content: space-between; gap: 12px; margin-top: 22px; padding-top: 10px; border-top: 1px solid rgb(15 23 42 / 10%); font-family: system-ui, sans-serif; font-size: var(--fs-xs); opacity: .55; overflow: hidden; }
.doc-paper__foot span:first-child { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.dr__more { font-size: var(--fs-caption); color: var(--l-text-dim); padding: 4px 12px; border-radius: var(--radius-pill); background: rgb(255 255 255 / 70%); }
.dr__stage--night .dr__more { background: rgb(255 255 255 / 10%); }
.novel-paper { --dr-para-gap: 0.9em; --dr-page-w: 720px; max-width: var(--dr-page-w, 720px); margin: 0 auto; padding: 28px 34px; border-radius: var(--radius-md); background: #fffdf8; color: #232323; box-shadow: var(--sh-ink-4);  }
.dr__stage--green .novel-paper { background: #f4fbef; color: #20301d; }
.dr__stage--sepia .novel-paper { background: #f7ecd7; color: #3a2d1c; }
.dr__stage--night .novel-paper { background: #1b1f2a; color: #d6dae4; }
.novel-paper__head { text-align: center; padding-bottom: 22px; margin-bottom: 24px; border-bottom: 1px solid rgb(15 23 42 / 10%); }
.novel-paper__tag { display: inline-block; padding: 2px 10px; border-radius: var(--radius-pill); font-family: system-ui, sans-serif; font-size: var(--fs-xs); letter-spacing: .08em; opacity: .62; border: 1px solid rgb(15 23 42 / 14%); }
.novel-paper__head h1 { margin: 12px 0 6px; font-size: 1.8em; }
.novel-paper__head p { margin: 0; font-size: .8em; opacity: .6; font-family: system-ui, sans-serif; }
.novel-chapter { margin-bottom: 28px; content-visibility: auto; contain-intrinsic-size: auto 620px; }
.novel-chapter h3 { margin: 0 0 14px; font-size: 1.25em; }
.novel-chapter h3.novel-chapter__vol { padding: 6px 12px; border-left: 3px solid var(--l-primary); border-radius: var(--radius-sm); background: var(--l-surface-high); background: color-mix(in srgb, var(--l-primary) 8%, transparent); }
.novel-chapter p { margin: 0 0 var(--dr-para-gap, 0.9em); text-indent: 2em; }
.novel-chapter p.novel-dialog { text-indent: 0; }
.dr__novel-more { display: flex; justify-content: center; padding: 8px 0 16px; }
.dr__paged { display: flex; gap: 16px; justify-content: center; align-items: flex-start; min-height: 100%; }
.doc-paper--paged { flex: 1 1 0; max-width: 640px; min-height: 100%; }
.dr__pageind { flex: none; display: flex; align-items: center; justify-content: center; gap: 8px; padding: 3px 0; font-size: var(--fs-caption); color: var(--l-text-dim); }
.dr__pageind b { color: var(--l-text); font-size: var(--fs-caption); font-variant-numeric: tabular-nums; min-width: 92px; text-align: center; }
.dr__pageind-mode { margin-left: 4px; padding: 2px 8px; border-radius: var(--radius-pill); border: var(--stroke) solid var(--l-outline); background: var(--l-surface-high); font-size: var(--fs-micro); }
.dr__strip { flex: none; display: flex; gap: 6px; overflow-x: auto; padding: 2px 0 4px; }
.dr__thumb { flex: none; width: 54px; height: 58px; min-height: 58px; padding: 4px; display: flex; flex-direction: column; gap: 3px; border-radius: var(--radius-sm); border: var(--stroke) solid var(--l-outline); background: var(--l-surface); }
.dr__thumb i { height: 2px; border-radius: 1px; background: var(--l-outline); }
.dr__thumb small { margin-top: auto; font-size: var(--fs-micro); color: var(--l-text-dim); }
.dr__thumb--on { border-color: var(--l-primary); background: var(--l-surface-high); }
.dr__progress { flex: none; height: 4px; border-radius: var(--radius-pill); background: var(--l-surface-high); overflow: hidden; }
.dr__progress-fill { height: 100%; background: var(--l-primary); transition: width var(--dur-fast) var(--ease); }
.dr__mark { background: #fde047; color: #1f2937; padding: 0 1px; border-radius: 2px; }
.dr__stage--night .dr__mark { background: #a16207; color: #fff7d6; }
.dr__side { display: flex; flex-direction: column; min-height: 0; overflow: hidden; padding: var(--sp-3); gap: 8px; border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-xl); background: var(--l-surface); background: linear-gradient(180deg, color-mix(in srgb, var(--l-primary) 4%, var(--l-surface)), var(--l-surface) 42%); }
.dr__side-head { display: flex; align-items: center; justify-content: space-between; gap: 8px; font-size: var(--fs-sm); }
.dr__side-head small { color: var(--l-text-dim); font-weight: 400; }
.dr__docname { font-size: var(--fs-sm); font-weight: 700; line-height: 1.35; overflow: hidden; text-overflow: ellipsis; display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; }
.dr__pills { display: flex; flex-wrap: wrap; gap: 5px; }
.dr__pills span { padding: 2px 8px; border-radius: var(--radius-pill); border: var(--stroke) solid var(--l-outline); background: var(--l-surface-high); font-size: var(--fs-micro); color: var(--l-text-dim); white-space: nowrap; }
.dr__listname { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: var(--fs-sm); }
.dr__saved--list { padding: 3px; border-color: var(--l-outline); background: var(--l-surface-high); }
.dr__bl { display: flex; flex-direction: column; gap: 8px; }
.dr__bl-create { display: flex; gap: 8px; align-items: center; }
.dr__bl-create :deep(.ln-btn) { flex: none; height: 34px; }
.dr__bl-tip { margin: 0; }
.dr__bl-list { display: flex; flex-direction: column; gap: 6px; max-height: 320px; overflow: auto; }
.dr__bl-row { display: flex; align-items: center; gap: 10px; padding: 8px 10px; border-radius: var(--radius-md); border: var(--stroke) solid var(--l-outline); background: var(--l-surface); }
.dr__bl-row--on { border-color: var(--l-primary); border-color: color-mix(in srgb, var(--l-primary) 40%, transparent); background: var(--l-surface-high); background: color-mix(in srgb, var(--l-primary) 8%, var(--l-surface)); }
.dr__bl-info { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 2px; }
.dr__bl-info b { font-size: var(--fs-sm); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.dr__bl-info small { font-size: var(--fs-micro); color: var(--l-text-dim); }
.dr__side-head { display: flex; align-items: center; justify-content: space-between; gap: 8px; font-size: var(--fs-sm); }
.dr__side-head small { color: var(--l-text-dim); font-weight: 400; }
.dr__side-head--sub { margin-top: 4px; padding-top: 10px; border-top: var(--stroke) solid var(--l-outline); }
.dr__side-head--sub :deep(.ln-btn) { height: 26px; padding: 0 6px; font-size: var(--fs-caption); }
.dr__kv { display: flex; justify-content: space-between; gap: 12px; font-size: var(--fs-caption); }
.dr__kv span { color: var(--l-text-dim); flex: none; }
.dr__kv b { font-weight: 500; text-align: right; min-width: 0; }
.dr__kv--path b { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.dr__acts { display: flex; gap: 6px; padding: 8px 0 10px; border-bottom: var(--stroke) solid var(--l-outline); }
.dr__acts :deep(.ln-btn) { flex: 1; padding: 0 6px; white-space: nowrap; font-size: var(--fs-caption); }
.dr__tabs { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 4px; padding: 8px 0 2px; border-bottom: var(--stroke) solid var(--l-outline); }
.dr__tabs :deep(.ln-btn) { height: 30px; padding: 0 4px; font-size: var(--fs-caption); border-radius: var(--radius-pill); }
.dr__saved { display: flex; align-items: center; gap: 4px; padding: 2px; border-radius: var(--radius-md); border: var(--stroke) solid transparent; transition: background var(--dur-fast) var(--ease), border-color var(--dur-fast) var(--ease); }
.dr__saved:hover { background: var(--l-surface-high); }
.dr__saved--on { border-color: var(--l-primary); background: var(--l-surface-high); }
.dr__saved-main.ln-btn { flex: 1; min-width: 0; display: flex; flex-direction: column; align-items: flex-start; justify-content: center; gap: 2px; height: auto; min-height: var(--icon-hit-sm); padding: 6px 8px; text-align: left; }
.dr__saved-main.ln-btn::after { display: none; }
.dr__saved-name { width: 100%; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: var(--fs-sm); font-weight: var(--fw-medium); color: var(--l-text); }
.dr__saved-meta { font-size: var(--fs-micro); color: var(--l-text-dim); font-variant-numeric: tabular-nums; }
.dr__side-search { height: 32px; padding: 0 10px; border-radius: var(--radius-sm); border: var(--stroke) solid var(--l-outline); background: var(--l-surface-high); color: var(--l-text); font-size: var(--fs-sm); }
.dr__chips { display: flex; flex-wrap: wrap; gap: 4px; }
.dr__chips :deep(.ln-btn) { height: 26px; padding: 0 9px; font-size: var(--fs-caption); border-radius: var(--radius-pill); }
.dr__list { flex: 1 1 0; min-height: 0; overflow: auto; display: flex; flex-direction: column; gap: 2px; }
.dr__row { width: 100%; justify-content: flex-start; height: 36px; padding: 0 8px; gap: 8px; text-align: left; }
.dr__row--on { background: var(--l-primary); background: color-mix(in srgb, var(--l-primary) 14%, transparent); color: var(--l-primary); }
.dr__row-idx { width: 20px; flex: none; font-size: var(--fs-xs); color: var(--l-text-dim); }
.dr__row-name { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.dr__row-size { flex: none; font-size: var(--fs-xs); color: var(--l-text-dim); }
.dr__dim { font-size: var(--fs-caption); color: var(--l-text-dim); }
@media (max-width: 1200px) {
  .dr__layout--toc { grid-template-columns: 172px minmax(0, 1fr) minmax(260px, 300px); }
  .dr__side { min-width: 0; }
}
@media (max-width: 900px) {
  .dr__layout { grid-template-columns: 1fr; grid-template-rows: minmax(0, 1fr) auto; }
  .dr__layout--toc { grid-template-columns: 1fr; grid-template-rows: auto minmax(0, 1fr) auto; }
  .dr__layout--toc .dr__toc { max-height: 24vh; }
  .dr__side { max-height: 34vh; }
}
@media (max-width: 900px) {
  .dr__top { grid-template-columns: 1fr auto; }
  .dr__top-title { grid-column: 1 / -1; grid-row: 2; max-width: 100%; align-items: flex-start; text-align: left; }
  .dr__top-right { flex-wrap: wrap; }
  .doc-paper { padding: 20px 18px 16px; }
  .novel-paper { padding: 20px 18px; }
  .dr__paged { flex-direction: column; }
  .dr__bl-create { flex-wrap: wrap; }
}
</style>