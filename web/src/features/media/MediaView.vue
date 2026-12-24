<script setup lang="ts">
// 媒体库:视频/图片/音频三态 + 时间轴 / 网格 / 文件夹 / 相册分类;
// 支持年份/月份/大小筛选、自动相册、媒体信息与重复照片识别。
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import LnErrorState from '@/components/ui/LnErrorState.vue'
import LnSelect from '@/components/ui/LnSelect.vue'
import LnModal from '@/components/ui/LnModal.vue'
import {
  mediaList,
  mediaStats,
  type IndexHit,
  type MediaStats,
  type MediaType,
} from '@/api/modules/media'
import { collectionAddEntries, collectionCreate } from '@/api/modules/collection'
import { counts as kindCounts, rawDownloadUrl, thumbUrl } from '@/api/modules/files'
import { useAppStore } from '@/stores/app'
import { useTaskStore } from '@/stores/tasks'
import { toast } from '@/stores/toast'
import { fmtSize, fmtTime } from '@/lib/format'
import { fmtDuration, monthRange } from '@/lib/mediaTimeline'
import MusicView from '@/features/music/MusicView.vue'
import { useMediaPlayer } from './useMediaPlayer'
import { useMediaImageViewer } from './useMediaImageViewer'
import { useMediaPlayback } from './useMediaPlayback'
import { useMediaDupInfo } from './useMediaDupInfo'
import { useMediaFilters, type MediaViewMode } from './useMediaFilters'
import MediaQualityControl from './MediaQualityControl.vue'
import { useMediaQuality } from './useMediaQuality'
import MediaPlaceholder from './MediaPlaceholder.vue'
import MediaCard from './MediaCard.vue'
import DocReader from './DocReader.vue'
import DocShelfModal from './DocShelfModal.vue'
import { useMediaGroups, type MediaGroup } from './useMediaGroups'
import { useMediaDeepLink } from './useMediaDeepLink'
const router = useRouter()
const route = useRoute()
/** 音乐播放界面内联在媒体库里展示(不跳转),选中「播放」或点音频时打开。 */
const playInline = ref(false)
// 页内视频播放器(状态/偏好/控制/字幕增强)已抽到 useMediaPlayer;refs 与函数解构到
// 顶层,模板照常绑定。打开入口 openVideo() 由 startTypePlayer / openIn 调用。
// 播放器舞台 / 容器 ref 留在父组件(模板直接绑定),传给组合式内部用。
const vidHost = ref<HTMLElement | null>(null)
const vidStage = ref<HTMLElement | null>(null)
const player = useMediaPlayer({ vidHost, vidStage })
const {
  vidOpen, vidEl, vidCur, vidDur, vidSeek, vidPlaying, vidList, vidIndex, vidOrdered,
  vidLoading, vidError, vidPipOn, vidFullOn, vidNextHint, vidMenu, vidRetryTick,
  vidVol, vidMuted, vidRate, vidLoop,
  vidTracks, vidActiveTrack, vidSeekHover, vidPreviewTime, vidPreviewLeft, vidPreviewImg,
  vidOnSeekHover, vidClearSeekPreview, vidDelayLabel, vidAdjustDelay, vidResetDelay,
  RATES, currentVid, videoExtras,
  fmtClock, extOf,
  onVidTime, vidSeekInput, vidSeekKey, onVidWaiting, onVidReady, onVidError, vidRetry, setVidBase,
  vidSkip, cancelVidNextHint, onVidEnded, vidPlayNext, syncVidPip, syncVidFull,
  vidToggle, applyVidPrefs, vidSetRate, vidCycleLoop, vidToggleMute, vidVolume,
  vidPickTrack, vidPrev, vidPip, vidFull,
  openVideo, pickVidRow,
} = player
// 页内播放器画质 / 滤镜接线(切档保进度 + 断点/字幕按绝对时间轴):逻辑在 useMediaQuality。
const {
  vidSrc, vidFilterStyle, vignetteOpacity, trackSrc, switchingQuality,
  onQualityPick, onQLoadedMetadata, onQError, onQRetry, applyDeepLinkProfile,
} = useMediaQuality({
  vidOpen, vidEl, currentVid, vidPlaying, vidRetryTick, onVidTime,
  onVideoExtrasMetadata: videoExtras.onLoadedMetadata, onVidError, vidRetry, setVidBase,
})
// 页内图片查看器(状态/查看增强/幻灯片/胶片条)已抽到 useMediaImageViewer;refs 与函数
// 解构到顶层,模板照常绑定。打开入口 openImage() 由 startTypePlayer / openIn 调用。
const image = useMediaImageViewer()
const {
  imgOpen, imgList, imgIndex, imgStage, thumbStrip, imgOrdered,
  imgZoom, imgSlide, imgInfo, imgInfoBusy, imgFailed,
  imgSrc, imgHasFailed,
  imageStage,
  imgFull, imgZoomBy, imgRotateBy, imgReset, imgStep, scrollActiveThumb,
  stopImgSlide, imgToggleSlide, loadImgInfo, onImgError, imgRetryLoad,
  imgDownload, copyImgPath,
  openImage, pickImgRow,
} = image
/** 播放/查看列表的搜索词(与目录 chip 叠加)与深链起始位置。 */
const playerFilter = ref('')
/** 视频播放器右侧播放列表:默认展开,可收起让舞台铺满。 */
const vidQueueOpen = ref(true)
const playStart = ref('')
/** 播放/查看列表的行结构(三种类型共用)。 */
type PlayerRow = { path: string; name: string; size: number; modTime: number }
/**
 * 等待新类型数据到位后再自动进入播放态的标记。
 * 切类型时绝不能拿上一类型的 visibleHits 去塞给新播放器。
 */
const autoPlayType = ref<MediaType | null>(null)
const app = useAppStore()
const tasks = useTaskStore()
const TYPES: { key: MediaType; label: string; icon: string }[] = [
  { key: 'video', label: '视频', icon: 'video' },
  { key: 'image', label: '图片', icon: 'image' },
  { key: 'audio', label: '音乐', icon: 'music' },
  { key: 'doc', label: '文档', icon: 'file' },
]
const type = ref<MediaType>('image')
/** 四类媒体的总量(来自 /api/counts 的 kinds),只用于页头副标题。 */
const counts = ref({ video: 0, image: 0, audio: 0, doc: 0 })
const visOpen = ref(false)
function visibilityRules() { visOpen.value = true }
const lib = ref('')
const sort = ref<'taken' | 'name' | 'size'>('taken')
const view = ref<MediaViewMode>('folder')
const year = ref('')
const month = ref('')
const minSizeMB = ref(0)
const docExt = ref('')
const docExtOptions = [
  { value: '', label: '全部格式' }, { value: 'pdf', label: 'PDF' }, { value: 'epub', label: 'EPUB' },
  { value: 'docx', label: 'DOCX' }, { value: 'doc', label: 'DOC' }, { value: 'xlsx', label: 'XLSX' },
  { value: 'xls', label: 'XLS' }, { value: 'pptx', label: 'PPTX' }, { value: 'md', label: 'MD' }, { value: 'txt', label: 'TXT' },
]
const albumPrefix = ref('')
const albumName = ref('')
const hits = ref<IndexHit[]>([])
const loading = ref(false)
const error = ref('')
/** 「加载更多」失败:已经有数据了,不整块替换列表,只给一条内联提示。 */
const loadMoreError = ref('')
const offset = ref(0)
// 图片缩略图需要现生成,首批少拉一点,滚动时再补,首屏更快。
const pageSize = () => (type.value === 'image' ? 60 : 100)
const exhausted = ref(false)
const collapsed = ref(new Set<string>())
/** 用户手动「收起」的分组:后续继续加载新数据时不再自动展开,尊重用户的意图。 */
const userCollapsed = ref(new Set<string>())
const stats = ref<MediaStats | null>(null)
/** 文件夹视图的容器:用于实测每行能放几张卡片(宽度随窗口 / 侧栏变化)。 */
const groupsWrap = ref<HTMLElement | null>(null)
function timeRange(): { from?: number; to?: number } {
  if (!year.value) return {}
  const r = monthRange(Number(year.value), month.value ? Number(month.value) : undefined)
  return { from: r.from, to: r.to }
}
/** 请求序号:筛选条件快速切换时,只采纳最后一次请求的响应。 */
let loadSeq = 0
async function load(reset = true) {
  if (loading.value && !reset) return
  const seq = ++loadSeq
  loading.value = true
  error.value = ''
  loadMoreError.value = ''
  try {
    if (reset) {
      offset.value = 0
      exhausted.value = false
      hits.value = []
      collapsed.value = new Set()
      userCollapsed.value = new Set()
      // 分组的「首次自动收起」要跟着新列表重来,否则切回旧文件夹会一次铺出几百张卡。
      clearSeenGroups()
    }
    const range = timeRange()
    const r = await mediaList(type.value, {
      lib: lib.value,
      sort: sort.value,
      order: 'desc',
      prefix: albumPrefix.value || undefined,
      from: range.from,
      to: range.to,
      minSizeMB: minSizeMB.value || undefined,
      ext: type.value === 'doc' ? docExt.value || undefined : undefined,
      offset: offset.value,
      limit: pageSize(),
    })
    if (seq !== loadSeq) return
    const before = hits.value.length
    hits.value = reset ? r : [...hits.value, ...r]
    if (!reset && r.length) {
      // 加载更多:只把新数据登记为「已见过」,不再自作主张把分组展开。
      // 之前「新增项自动展开」会让用户点过「收起」的文件夹一滚动就又铺开,看起来就是收起失败;
      // 收起预览里的 slice(0, gridCols) 仍然是同一行,展开后自然能看到新内容。
      noteSeenGroups(hits.value.slice(before))
    }
    if (reset) resetRender()
    else continueRender()
    if (r.length < pageSize()) exhausted.value = true
    offset.value += r.length
    // 切类型/播放中加载完成后,只用「新类型自己的」hits 启动播放器。
    if (seq === loadSeq && autoPlayType.value === type.value) {
      const t = autoPlayType.value
      autoPlayType.value = null
      if (hits.value.length) {
        startTypePlayer(t, hits.value.map((h) => ({ path: h.path, name: h.name, size: h.size, modTime: h.modTime })))
      } else {
        releasePlayerHistory()
      }
    }
  } catch (e) {
    if (seq === loadSeq) {
      const msg = e instanceof Error ? e.message : '查询失败'
      // 首屏(整页)失败走整块错误态;「加载更多」失败保留已渲染的列表,只给内联提示。
      if (reset) error.value = msg
      else loadMoreError.value = msg
      autoPlayType.value = null
    }
  } finally {
    if (seq === loadSeq) {
      loading.value = false
      void nextTick(() => maybeAutoFill())
    }
  }
}
/** 首屏 / 继续加载后若哨兵仍在可视区附近,主动再拉一页填满视口(无需用户点「加载更多」)。 */
function maybeAutoFill() {
  if (loading.value || exhausted.value || loadingMore) return
  const el = sentinel.value
  if (!el) return
  const host = document.querySelector<HTMLElement>('.shell__main')
  const bottom = host ? host.getBoundingClientRect().bottom : window.innerHeight
  if (el.getBoundingClientRect().top < bottom + 400) loadMore()
}
async function loadStats() {
  if (type.value !== 'image') {
    stats.value = null
    return
  }
  try {
    stats.value = await mediaStats('image', { lib: lib.value, prefix: albumPrefix.value || undefined })
  } catch {
    stats.value = null
  }
}
// 切 type/lib 会同时重置 albumPrefix / year / month。若这些依赖各自挂 watch,
// 一次切换会连发多次 load + 多次 loadStats。用一个标志把「批量重置」塌缩成一次刷新。
let resetting = false
watch([type, lib], () => {
  if (type.value !== 'image' && (view.value === 'timeline' || view.value === 'albums')) view.value = 'grid'
  resetting = true
  albumPrefix.value = ''
  albumName.value = ''
  year.value = ''
  month.value = ''
  nextTick(() => {
    resetting = false
    void load(true)
    void loadStats()
  })
})
watch(albumPrefix, () => {
  if (!resetting) void loadStats()
})
watch([sort, year, month, minSizeMB, albumPrefix, docExt], () => {
  if (resetting) return
  // 年份变化后月份可能已不在新列表里:先清空月份,让这次 watcher 再跑一遍;
  // 这样「清月份」和「年份变化」只产生一次 load,不会连发两次请求。
  if (month.value && !monthOptions.value.some((o) => o.value === month.value)) {
    month.value = ''
    return
  }
  void load(true)
})
// ---- 自动加载更多(列表底部哨兵) ----
const sentinel = ref<HTMLElement | null>(null)
let observer: IntersectionObserver | null = null
watch(sentinel, (el) => {
  observer?.disconnect()
  if (!el) return
  observer = new IntersectionObserver(
    (entries) => {
      if (entries.some((e) => e.isIntersecting)) loadMore()
    },
    { rootMargin: '500px' },
  )
  observer.observe(el)
  void nextTick(() => maybeAutoFill())
})
// loadMore 的在飞守卫:IntersectionObserver 回调可能因 rootMargin 重叠连发,
// 只靠 loading.value 不够(load 内部置位前就有窗口),这里显式挡住第二次进入。
let loadingMore = false
function loadMore() {
  if (loading.value || exhausted.value || hits.value.length === 0 || loadingMore) return
  loadingMore = true
  void load(false).finally(() => { loadingMore = false })
}
// 重复照片 / 媒体信息弹窗的状态与请求已抽到 useMediaDupInfo(第4批);解构回顶层模板照常绑定。
const {
  dupOpen, dupBusy, dup, dupGroups, dupPct, dupWaste,
  openDuplicates, infoOpen, infoBusy, infoData, showInfo, disposeDupInfo,
} = useMediaDupInfo({ lib })
/** 合集/收藏夹双击深链 /media?type=video&play=<vpath>&list=<json> 与深链切类型已抽到 useMediaDeepLink(第5批)。 */
onMounted(() => {
  void kindCounts()
    .then((r) => {
      counts.value = { video: r.kinds.video ?? 0, image: r.kinds.image ?? 0, audio: r.kinds.audio ?? 0, doc: r.kinds.doc ?? 0 }
    })
    .catch(() => {})
  // 支持 /media?type=audio / video / image / doc 这类深链(旧「音乐」入口重定向到这里)。
  const q = route.query.type
  if (q === 'audio' || q === 'video' || q === 'image' || q === 'doc') type.value = q
  openDeepLink()
  void loadStats()
  void load(true)
  window.addEventListener('keydown', onPlayKey)
  window.addEventListener('popstate', onPlayerPopState)
  window.addEventListener('mousemove', imageStage.onMove)
  window.addEventListener('mouseup', imageStage.onUp)
  document.addEventListener('enterpictureinpicture', syncVidPip)
  document.addEventListener('leavepictureinpicture', syncVidPip)
  document.addEventListener('fullscreenchange', syncVidFull)
})
onUnmounted(() => {
  disposeGroups()
  observer?.disconnect()
  disposeDupInfo()
  cancelVidNextHint()
  window.removeEventListener('keydown', onPlayKey)
  window.removeEventListener('popstate', onPlayerPopState)
  window.removeEventListener('mousemove', imageStage.onMove)
  window.removeEventListener('mouseup', imageStage.onUp)
  document.removeEventListener('enterpictureinpicture', syncVidPip)
  document.removeEventListener('leavepictureinpicture', syncVidPip)
  document.removeEventListener('fullscreenchange', syncVidFull)
  videoExtras.dispose(vidCur.value, vidDur.value)
  imageStage.unbindTouch()
  stopImgSlide()
})
/** 播放界面的「返回媒体库」:三类统一走同一退出逻辑。 */
/* ---------- 播放界面快捷键(输入框内不拦截) ---------- */
function onPlayKey(e: KeyboardEvent): void {
  const t = e.target as HTMLElement | null
  if (t && (t.tagName === 'INPUT' || t.tagName === 'TEXTAREA' || t.isContentEditable)) return
  if (docOpen.value) return // 文档阅读器的翻页 / Esc 由 DocReader 自己处理
  if (vidOpen.value) {
    // 清晰度 / 滤镜浮层打开时,键盘事件交给浮层自己处理(如 Esc 只关浮层、不退出播放界面)。
    if (document.querySelector('[data-testid="media-quality-pop"]')) return
    const v = vidEl.value
    if (e.key === ' ' || e.key === 'k') {
      e.preventDefault()
      vidToggle()
    } else if (e.key === 'ArrowLeft') {
      e.preventDefault()
      if (v) v.currentTime = Math.max(0, v.currentTime - 5)
    } else if (e.key === 'ArrowRight') {
      e.preventDefault()
      if (v) v.currentTime = Math.min(v.duration || 0, v.currentTime + 5)
    } else if (e.key === 'ArrowUp') {
      e.preventDefault()
      vidVolume({ target: { value: String(Math.min(1, vidVol.value + 0.05)) } } as unknown as Event)
    } else if (e.key === 'ArrowDown') {
      e.preventDefault()
      vidVolume({ target: { value: String(Math.max(0, vidVol.value - 0.05)) } } as unknown as Event)
    } else if (e.key === 'm' || e.key === 'M') {
      vidToggleMute()
    } else if (e.key === 'n' || e.key === 'N') {
      // 队列导航:下一条 / 上一条 / 首尾。
      e.preventDefault()
      vidPlayNext()
    } else if (e.key === 'p' || e.key === 'P') {
      e.preventDefault()
      vidPrev()
    } else if (e.key === 'Home') {
      e.preventDefault()
      if (vidList.value.length) vidIndex.value = 0
    } else if (e.key === 'End') {
      e.preventDefault()
      if (vidList.value.length) vidIndex.value = vidList.value.length - 1
    } else if (e.key === 'b' || e.key === 'B' || e.key === 'c' || e.key === 'C') {
      // 字幕循环:关 → 第 1 条 → … → 关(无字幕时不提示)。
      videoExtras.cycleTrack()
    } else if (e.key === '[') {
      // 字幕提前 0.5 秒(与 [ ] 调音轨偏移的习惯一致)。
      e.preventDefault()
      videoExtras.adjustDelay(-0.5)
    } else if (e.key === ']') {
      e.preventDefault()
      videoExtras.adjustDelay(0.5)
    } else if (e.key === 'f' || e.key === 'F') {
      void vidFull()
    } else if (e.key === 'Escape') {
      if (vidPipOn.value) vidPip()
      else backToLibrary()
    }
    return
  }
  if (imgOpen.value) {
    if (e.key === 'ArrowLeft') {
      e.preventDefault()
      imgStep(-1)
    } else if (e.key === 'ArrowRight') {
      e.preventDefault()
      imgStep(1)
    } else if (e.key === 'n' || e.key === 'N') {
      e.preventDefault()
      imgStep(1)
    } else if (e.key === 'p' || e.key === 'P') {
      e.preventDefault()
      imgStep(-1)
    } else if (e.key === 'Home') {
      e.preventDefault()
      if (imgList.value.length) imgIndex.value = 0
    } else if (e.key === 'End') {
      e.preventDefault()
      if (imgList.value.length) imgIndex.value = imgList.value.length - 1
    } else if (e.key === '+' || e.key === '=') {
      e.preventDefault()
      imgZoomBy(0.2)
    } else if (e.key === '-') {
      e.preventDefault()
      imgZoomBy(-0.2)
    } else if (e.key === '0') {
      imgReset()
    } else if (e.key === 'r' || e.key === 'R') {
      imgRotateBy(90)
    } else if (e.key === 'Escape') {
      backToLibrary()
    }
  }
}
watch(vidOpen, (open) => {
  if (open) {
    rememberPlayerScroll()
    pushPlayerHistory()
    playerFilter.value = ''
    vidQueueOpen.value = true
    vidPipOn.value = false
    // 首次打开时 vidIndex 仍是 0、watch(vidIndex) 不会触发,这里加载首片源的字幕/进度。
    videoExtras.onSourceChange()
    void nextTick(() => {
      applyVidPrefs()
      focusStage(vidStage.value)
      // 浏览区随播放界面整体卸载,容器高度骤减;不显式归位的话会被钳到新高度、页面猛地一跳。
      resetPlayerScroll()
    })
  } else {
    vidMenu.value = null
    vidPipOn.value = false
  }
})
watch(vidIndex, () => {
  vidCur.value = 0
  vidDur.value = 0
  vidSeek.value = 0
  vidPlaying.value = false
  vidLoading.value = true
  vidError.value = ''
  cancelVidNextHint()
  // 换源:清字幕、加载新字幕与进度;恢复位置在 <video> 的 loadedmetadata 事件里应用。
  videoExtras.onSourceChange()
  void nextTick(() => {
    applyVidPrefs()
    void vidEl.value?.play().catch(() => {})
    void scrollActiveRow()
  })
})
watch(imgOpen, (open) => {
  if (open) {
    rememberPlayerScroll()
    pushPlayerHistory()
    playerFilter.value = ''
    imgReset()
    imgFailed.value = new Set()
    imageStage.markLoading()
    imageStage.preloadNeighbors(imgIndex.value)
    void loadImgInfo()
    void nextTick(() => {
      focusStage(imgStage.value)
      imageStage.bindTouch()
      scrollActiveThumb()
      // 与视频同理:浏览区卸载后容器高度骤减,显式归位避免滚动位置被钳制跳动。
      resetPlayerScroll()
    })
  } else {
    stopImgSlide()
    imageStage.unbindTouch()
  }
})
watch(imgIndex, () => {
  // 切换/打开图片时复位缩放旋转,否则上一张大图的放大状态会让新图「尺寸变大」。
  imgReset()
  imgFailed.value = new Set()
  imageStage.markLoading()
  imageStage.preloadNeighbors(imgIndex.value)
  if (imgOpen.value) void loadImgInfo()
  void nextTick(scrollActiveThumb)
})
/** 打开播放/查看界面后把键盘焦点落到舞台;胶片条容器走函数 ref 绑定(follow 自动滚动要用)。 */
function focusStage(el: HTMLElement | null): void { el?.focus({ preventScroll: true }) }
function bindThumbStrip(el: unknown): void { thumbStrip.value = el instanceof HTMLElement ? el : null }
const docOpen = ref(false)
const docShelfOpen = ref(false)
const docRows = ref<PlayerRow[]>([])
const docIndex = ref(0)
function openDoc(r?: { path: string; name?: string; size?: number; modTime?: number }) {
  if (type.value !== 'doc') return
  const fresh = hits.value.map((h) => ({ path: h.path, name: h.name, size: h.size, modTime: h.modTime }))
  let list = fresh
  let idx = r ? fresh.findIndex((x) => x.path === r.path) : 0
  // 过滤 / 换库后旧 docRows 可能已不包含当前条目:先按当前列表查,再回退旧列表 / 书单传入的单条记录。
  if (r && idx < 0 && docRows.value.length) {
    const old = docRows.value.findIndex((x) => x.path === r.path)
    if (old >= 0) {
      idx = old
      list = docRows.value
    }
  }
  if (r && idx < 0) {
    list = [{ path: r.path, name: r.name || r.path.split('/').pop() || r.path, size: r.size || 0, modTime: r.modTime || 0 }]
    idx = 0
  }
  if (idx < 0 || !list[idx]) return
  if (!playInline.value && !vidOpen.value && !imgOpen.value && !docOpen.value) {
    rememberPlayerScroll()
    pushPlayerHistory()
  }
  vidOpen.value = false
  imgOpen.value = false
  stopImgSlide()
  docRows.value = list
  docIndex.value = idx
  docOpen.value = true
  void nextTick(resetPlayerScroll)
}
function pickDoc(i: number) { docIndex.value = Math.min(Math.max(0, i), docRows.value.length - 1) }
function openIn(list: PlayerRow[], i: number, opts?: { preserveOrder?: boolean }) {
  if (i < 0) return
  // 点卡片打开另一条内容时,先关掉其它两类的播放态,但不能拿它们的列表充数。
  closePlayers(false)
  imgReset()
  if (type.value === 'image') {
    openImage(list, i, opts)
  } else if (type.value === 'audio') {
    // 音乐在当前页展开播放界面(不跳转)。
    openMusicInline(list[i]?.path)
  } else if (type.value === 'doc') {
    openDoc(list[i])
  } else {
    openVideo(list, i, opts)
  }
}
/**
 * 选择类型:任何情况下都先完整关闭并清空三类播放态,再切 type。
 * 若原本正在播放(或点播放时数据尚未到位),在「新类型自己的」列表加载完成后
 * 自动进入对应播放界面;绝不再复用上一类型的 visibleHits。
 */
function pickType(t: MediaType) {
  if (t === type.value) {
    // 再点当前类型 = 退出播放回到浏览态。
    if (playingNow.value || autoPlayType.value) closePlayers(true)
    autoPlayType.value = null
    return
  }
  const keepPlaying = playingNow.value || autoPlayType.value !== null
  closePlayers(true, keepPlaying)
  autoPlayType.value = keepPlaying ? t : null
  type.value = t
}
function pickView(v: MediaViewMode) {
  // 切视图等于离开当前播放界面:统一走 closePlayers(false)(保留列表),
  // 而不是手写三个 ref 复位——否则滚动还原、视频进度保存、图片幻灯片停止
  // 与播放态历史记录(playerHistoryPushed)都会漏清理,下次「后退」多退一页。
  // 语义与原来的 `if (playingNow) restorePlayerScroll()` 等价:closePlayers 只在
  // 确实有关闭动作(wasOpen)时才还原滚动。
  if (playingNow.value) closePlayers(false)
  view.value = v
}
/** 当前类型是否正处于页内播放/查看界面(「播放」按钮的选中态)。 */
const playingNow = computed(
  () =>
    (type.value === 'audio' && playInline.value) ||
    (type.value === 'image' && imgOpen.value) ||
    (type.value === 'video' && vidOpen.value) ||
    (type.value === 'doc' && docOpen.value),
)
/** 播放器右侧列表:当前激活列表(视频 / 图片)。 */
const activePlayerList = computed<PlayerRow[]>(() =>
  type.value === 'image' ? imgList.value : type.value === 'video' ? vidList.value : [],
)
const currentImg = computed(() => imgList.value[imgIndex.value] ?? null)
/** 列表筛选 chip(「全部」+ 各条目父目录名)。 */
const listChip = ref('')
/** 选集升/降序:只影响列表展示,不改 vidIndex/imgIndex 指向的原始列表。 */
const listOrder = ref<'asc' | 'desc'>('asc')
function toggleListOrder(): void {
  listOrder.value = listOrder.value === 'asc' ? 'desc' : 'asc'
}
/** 图片适应模式:contain=完整显示(默认),width=放大到占满舞台宽度。 */
const imgFit = ref<'contain' | 'width'>('contain')
function toggleImgFit(): void {
  imgFit.value = imgFit.value === 'contain' ? 'width' : 'contain'
}
/** 图片查看增强:滚轮/双指缩放(指针锚点)、拖拽平移、双击放大、相邻预取、加载淡入。 */
// 模板需要自动解包的引用。
const { loaded: imgLoaded, transformStyle: imgTransformStyle } = imageStage
/** 当前播放项自动滚进视野,长播放列表不用手动找。
 *  只滚侧栏自身:侧栏不滚动(内容不满一屏)时绝不劫持页面滚动——
 *  scrollIntoView 会连带滚动所有可滚动祖先(含 window),切换卡片时整页被拽走(用户报「跳到」)。 */
function scrollActiveRow(): void {
  if (!vidOpen.value && !imgOpen.value) return
  const host = document.querySelector<HTMLElement>('.med__side')
  const active = host?.querySelector<HTMLElement>('.med__listrow.on')
  if (!host || !active) return
  if (host.scrollHeight <= host.clientHeight + 2) return
  const delta =
    active.getBoundingClientRect().top - host.getBoundingClientRect().top + host.scrollTop - host.scrollTop
  const target = Math.min(Math.max(host.scrollTop + delta, 0), host.scrollHeight - host.clientHeight)
  if (Math.abs(target - host.scrollTop) > 4) host.scrollTo({ top: target, behavior: 'smooth' })
}
watch([vidIndex, imgIndex, listChip, playerFilter], () => {
  void nextTick(scrollActiveRow)
})
const chipOptions = computed<{ value: string; label: string }[]>(() => {
  const folders = Array.from(
    new Set(activePlayerList.value.map((x) => x.path.split('/').slice(0, -1).join('/')).filter(Boolean)),
  )
  return [{ value: '', label: '全部' }, ...folders.map((f) => ({ value: f, label: f.split('/').pop() ?? f }))]
})
const filteredPlayerList = computed(() => {
  let rows = activePlayerList.value
  if (listChip.value) rows = rows.filter((x) => x.path.split('/').slice(0, -1).join('/') === listChip.value)
  const kw = playerFilter.value.trim().toLowerCase()
  if (kw) rows = rows.filter((x) => x.name.toLowerCase().includes(kw))
  // 深链分组列表按调用方给的顺序展示;普通列表按名称自然序(选集 01/02/10 不跳序)。
  const givenOrder = type.value === 'image' ? imgOrdered.value : vidOrdered.value
  const ordered = givenOrder
    ? [...rows]
    : [...rows].sort((a, b) =>
        a.name.localeCompare(b.name, 'zh-CN', { numeric: true, sensitivity: 'base' }),
      )
  return listOrder.value === 'desc' ? ordered.reverse() : ordered
})
/** 新建播单(合集):把当前列表条目一并加入。 */
const plNewOpen = ref(false)
const plNewName = ref('')
async function createPlayerList() {
  const name = plNewName.value.trim()
  if (!name) return
  try {
    const c = await collectionCreate(name)
    const rows = filteredPlayerList.value
    if (rows.length) await collectionAddEntries(c.id, rows.map((r) => r.path))
    plNewOpen.value = false
    toast(`已创建播单「${name}」并加入 ${rows.length} 项`, 'ok')
  } catch (e) {
    toast(e instanceof Error ? e.message : '创建播单失败', 'err')
  }
}
/**
 * 「播放」不是与类型互斥的第四个选项,而是**当前类型的播放动作**:
 * 视频 → 播放器页面;图片 → 图片查看器;音乐 → 当前页的音乐播放界面。
 * 已是播放态时再点一次 = 退出播放界面,回到浏览列表(与「再点当前类型」同语义)。
 */
function playCurrent() {
  // 已在播放态(或正在等待加载后自动进入播放态):再点一次退出。
  if (playingNow.value || autoPlayType.value !== null) {
    closePlayers(true)
    autoPlayType.value = null
    return
  }
  // 数据还在加载时先记下意图,等 load() 完成后用新类型的 hits 启动,
  // 避免切类型后点到「播放」时误用上一类型的残留数据。
  if (loading.value && !hits.value.length) {
    autoPlayType.value = type.value
    toast('正在加载媒体…', 'info')
    return
  }
  const list = hits.value.map((h) => ({ path: h.path, name: h.name, size: h.size, modTime: h.modTime }))
  if (!list.length) {
    autoPlayType.value = null
    toast('这里还没有可以播放的内容', 'err')
    return
  }
  startTypePlayer(type.value, list)
}
/** 「播放」按钮的提示文案:播放态下变成「退出播放」,与按钮的开关语义保持一致。 */
const playBtnTitle = computed(() => {
  if (playingNow.value) return `退出${type.value === 'image' ? '查看' : '播放'}，回到媒体库`
  return type.value === 'audio' ? '在当前页打开音乐播放界面' : type.value === 'image' ? '打开图片查看器' : type.value === 'doc' ? '打开文档阅读器' : '打开播放器'
})
/** 在当前页展开播放界面;path 指定时从这首开始播。 */
function openMusicInline(path?: string) {
  // 音频与视频/图片/文档查看互斥,状态不共用。
  if (!playInline.value && !vidOpen.value && !imgOpen.value && !docOpen.value) {
    rememberPlayerScroll()
    pushPlayerHistory()
  }
  vidOpen.value = false
  imgOpen.value = false
  docOpen.value = false
  stopImgSlide()
  playStart.value = path || ''
  playInline.value = true
  // 内联播放器同样替换浏览区,显式归位避免滚动位置被钳制跳动。
  void nextTick(resetPlayerScroll)
}
// 播放态生命周期(滚动记忆/历史记录/closePlayers/startTypePlayer)已抽到
// useMediaPlayback;player 与 image 是上面两个组合式的解构结果。
// 滚动还原(restorePlayerScroll)统一由 closePlayers 内部触发,这里不再单独解构。
const {
  backToLibrary, rememberPlayerScroll, resetPlayerScroll,
  pushPlayerHistory, onPlayerPopState, closePlayers, releasePlayerHistory, startTypePlayer,
} = useMediaPlayback({ player, image, playingNow, listChip, playerFilter, playStart, playInline, openMusicInline, docOpen, openDoc })
// 深链(play/list 直开 + 切类型退出播放)已抽到 useMediaDeepLink。
const { openDeepLink } = useMediaDeepLink({
  route, type, autoPlayType, openIn, applyDeepLinkProfile, closePlayers,
})
function openItem(h: IndexHit) {
  const all = hits.value
  openIn(
    all.map((x) => ({ path: x.path, name: x.name, size: x.size, modTime: x.modTime })),
    all.findIndex((x) => x.path === h.path),
  )
}
/** 分组视图:选集范围收敛到当前文件夹。 */
/** 音频:把分组拼成播放列表交给全局播放器。 */
function playGroup(g: MediaGroup) {
  const list = g.items.map((it) => ({ path: it.h.path, name: it.h.name }))
  if (list.length) openMusicInline(list[0]?.path)
}
/** 音频:当前筛选结果全量播放。 */
function playAllAudio() {
  const list = hits.value.map((h) => ({ path: h.path, name: h.name }))
  if (list.length) openMusicInline(list[0]?.path)
}
function openGroup(g: MediaGroup, path: string) {
  openIn(
    g.items.map((x) => ({ path: x.h.path, name: x.h.name, size: x.h.size, modTime: x.h.modTime })),
    g.items.findIndex((x) => x.h.path === path),
  )
}
/** 卡片 hover:打开所在文件夹(跳转浏览页并定位父目录)。 */
function openFolder(h: { libId?: string; path: string }) {
  const idx = h.path.lastIndexOf('/')
  const parent = idx > 0 ? h.path.slice(0, idx) : `/${h.path.split('/')[1] ?? ''}`
  const libId = h.libId || h.path.split('/')[1] || ''
  router.push({ path: '/browse', query: { lib: libId, path: parent } })
}
const libName = (id: string) => app.libs.find((l) => l.id === id)?.name ?? id
function download(h: { name: string; path: string }) {
  toast(`已开始下载:${h.name}`, 'info')
  void tasks.downloadRaw(h.path, h.name, rawDownloadUrl(h.path))
}
// 文件夹分组 / 时间轴 / 相册 / 分帧渲染已抽到 useMediaGroups(第5批);解构回顶层模板照常绑定。
const {
  gridCols, groupCollapsible,
  visibleHits, denseGrid, resetRender, continueRender,
  groups, toggleGroup, timeline, albums, openAlbum, exitAlbum,
  clearSeenGroups, noteSeenGroups, disposeGroups,
} = useMediaGroups({
  hits, groupsWrap, collapsed, userCollapsed, stats,
  albumPrefix, albumName, year, month, view, libName,
})
// 筛选/视图选项(W-06)抽到 useMediaFilters;type/stats/year/app 以引用传入。
const { visibleViews, libOptions, yearOptions, monthOptions, sortOptions, sizeOptions } = useMediaFilters({ type, year, stats, app })
</script>
<template>
  <div class="media" :class="{ 'media--immersive': playingNow }">
    <div v-if="!playingNow" class="med__head">
      <div class="med__hd-main">
        <div class="med__crumb">
          <b>媒体</b>
          <LnIcon name="chevron-right" :size="12" />
          <b>媒体库</b>
        </div>
        <h1 class="med__h1">媒体库</h1>
        <p class="med__sub">
          视频 {{ counts.video }} · 图片 {{ counts.image }} · 音乐 {{ counts.audio }} · 文档 {{ counts.doc }} · MediaHide 的内容不出现在媒体库，但仍可搜索
        </p>
      </div>
      <div class="med__acts">
        <LnBtn variant="ghost" size="sm" icon="shield" @click="visibilityRules">可见性规则</LnBtn>
      </div>
    </div>
    <div class="med__bar">
      <span class="med__axis">类型</span>
      <div class="med__seg">
        <button
          v-for="t in TYPES"
          :key="t.key"
          type="button"
          :class="{ on: type === t.key }"
          @click="pickType(t.key)"
        >
          {{ t.key === 'audio' ? '音乐' : t.label }}
        </button>
        <span class="med__seg-split" aria-hidden="true" />
        <button
          class="med__seg-go"
          type="button"
          :class="{ on: playingNow }"
          data-testid="media-play-page"
          :title="playBtnTitle"
          :aria-pressed="playingNow"
          @click="playCurrent"
        >
          <LnIcon :name="type === 'doc' ? 'file' : type === 'image' ? 'eye' : 'play'" :size="12" />
          {{ type === 'doc' ? '阅读' : type === 'image' ? '查看' : '播放' }}
        </button>
      </div>
      <template v-if="!playingNow">
        <span class="med__axis">视图</span>
        <div class="med__seg">
          <button
            v-for="v in visibleViews"
            :key="v.key"
            type="button"
            :class="{ on: view === v.key }"
            @click="pickView(v.key)"
          >
            {{ v.key === 'grid' ? '全部' : v.label }}
          </button>
        </div>
      </template>
      <div v-if="!playingNow" class="med__tools">
        <LnSelect v-model="lib" class="media__select" :options="libOptions" title="按存储库筛选" />
        <LnSelect v-if="type === 'image' && view === 'albums'" v-model="year" class="media__select" :options="yearOptions" title="按年份筛选" />
        <LnSelect
          v-if="type === 'image' && view === 'albums' && year"
          v-model="month"
          class="media__select"
          :options="monthOptions"
          title="按月份筛选"
        />
        <LnSelect v-if="view !== 'albums'" v-model="minSizeMB" class="media__select" :options="sizeOptions" title="按大小筛选" />
        <LnSelect v-if="type === 'doc'" v-model="docExt" class="media__select" :options="docExtOptions" title="按文档格式筛选" />
        <LnSelect v-if="view !== 'albums'" v-model="sort" class="media__select" :options="sortOptions" title="排序" />
        <LnBtn
          v-if="type === 'audio' && !playingNow"
          variant="primary"
          size="sm"
          icon="play"
          :disabled="!hits.length"
          @click="playAllAudio"
        >
          播放全部 · {{ hits.length }} 首
        </LnBtn>
        <LnBtn v-if="type === 'image'" variant="tonal" size="sm" icon="copy" @click="openDuplicates">重复照片</LnBtn>
        <LnBtn v-if="type === 'doc'" variant="primary" size="sm" icon="library" data-testid="media-doc-shelf" @click="docShelfOpen = true">小说阅读空间</LnBtn>
      </div>
    </div>
    <div v-if="playInline" class="med__player" data-testid="media-player-inline">
      <div class="med__player-bar">
        <button class="media__back" type="button" @click="backToLibrary">
          <LnIcon name="chevron-left" :size="15" /> 返回媒体库
        </button>
        <span class="med__player-hint">音乐播放界面 · {{ lib ? libName(lib) : '全部存储库' }}</span>
      </div>
      <MusicView embedded :init-lib="lib" :init-path="playStart" />
    </div>
<!-- 页内视频播放器:顶栏 + 影院舞台 + 底部控制台 + 可收起播放列表 -->
    <div
      v-if="vidOpen"
      class="med__play med__play--video"
      :class="{ 'med__play--queue': vidQueueOpen, 'med__play--pip': vidPipOn }"
      data-testid="media-player-inline-video"
    >
      <div class="med__player-bar med__player-bar--video">
        <button class="media__back" type="button" @click="backToLibrary">
          <LnIcon name="chevron-left" :size="15" /><span>返回媒体库</span>
        </button>
        <div class="med__player-title">
          <strong :title="currentVid?.name">{{ currentVid?.name ?? '视频播放' }}</strong>
          <small>{{ lib ? libName(lib) : '全部存储库' }} / 视频 · {{ vidIndex + 1 }} / {{ Math.max(vidList.length, 1) }}</small>
        </div>
        <div class="med__player-ops">
          <button v-if="currentVid" class="med__barop med__barop--icon" type="button" title="下载" @click="download(currentVid)">
            <LnIcon name="download" :size="15" />
          </button>
          <button v-if="currentVid" class="med__barop med__barop--icon" type="button" title="打开所在文件夹" @click="openFolder(currentVid)">
            <LnIcon name="folder" :size="15" />
          </button>
          <button
            class="med__barop med__barop--icon"
            :class="{ on: vidQueueOpen }"
            type="button"
            :title="vidQueueOpen ? '收起播放列表' : '展开播放列表'"
            data-testid="media-vid-queue-top"
            @click="vidQueueOpen = !vidQueueOpen"
          >
            <LnIcon name="list" :size="15" />
          </button>
        </div>
      </div>
      <div class="med__hero med__hero--video">
        <div ref="vidHost" class="med__player-card med__player-card--video" @click="vidMenu = null">
          <div class="med__glow" aria-hidden="true"></div>
          <div ref="vidStage" class="med__stage med__stage--video" tabindex="0" aria-label="视频播放区,空格播放/暂停,方向键快进快退" data-testid="media-video-stage">
            <video
              v-if="currentVid"
              ref="vidEl"
              :src="vidSrc"
              :style="vidFilterStyle"
              autoplay
              playsinline
              @timeupdate="onVidTime"
              @loadedmetadata="onQLoadedMetadata"
              @canplay="onVidReady"
              @playing="onVidReady"
              @waiting="onVidWaiting"
              @error="onQError"
              @ended="onVidEnded"
              @play="onVidTime"
              @pause="onVidTime"
              @click="vidToggle"
              @dblclick="vidFull"
              data-testid="media-inline-video"
            >
              <track
                v-for="(t, i) in vidTracks"
                :key="t.url + '|' + vidSrc"
                kind="subtitles"
                :label="t.label"
                :srclang="t.lang || 'zh'"
                :src="trackSrc(t.url)"
                :default="i === vidActiveTrack"
              >
            </video>
            <div v-else class="med__stage-empty">没有可播放的视频</div>
            <div v-if="currentVid" class="med__stage-head">
              <span class="med__tags med__tags--overlay">
                <span class="med__tag">本地媒体</span>
                <span v-if="vidDur" class="med__tag">{{ fmtClock(vidDur) }}</span>
                <span class="med__tag">{{ vidRate }}×</span>
                <span v-if="vidLoop" class="med__tag">循环</span>
                <span v-if="vidPipOn" class="med__tag">画中画</span>
                <span v-if="vidFullOn" class="med__tag">全屏</span>
              </span>
              <strong class="med__name" :title="currentVid.name">{{ currentVid.name }}</strong>
              <span class="med__meta">{{ lib ? libName(lib) : '全部存储库' }} / {{ currentVid.path.split('/').slice(0, -1).pop() || '视频' }} · {{ fmtSize(currentVid.size) }} · {{ fmtTime(currentVid.modTime) }}</span>
            </div>
            <div v-if="currentVid && vignetteOpacity > 0" class="med__vignette" :style="{ opacity: vignetteOpacity }" aria-hidden="true" data-testid="media-vignette"></div>
            <div v-if="vidLoading && !vidError && currentVid" class="med__stagebusy" data-testid="media-video-loading">
              <LnSpinner />
            </div>
            <div v-if="vidError" class="med__stageerror" data-testid="media-video-error">
              <span>{{ vidError }}</span>
              <LnBtn variant="tonal" size="sm" @click="onQRetry">重新加载</LnBtn>
            </div>
            <LnBtn
              v-if="currentVid && !vidLoading && !vidError"
              variant="primary"
              class="med__bigplay"
              :class="{ 'is-playing': vidPlaying }"
              :icon="vidPlaying ? 'pause' : 'play'"
              :aria-label="vidPlaying ? '暂停' : '播放'"
              :title="vidPlaying ? '暂停 (空格)' : '播放 (空格)'"
              data-testid="media-big-play"
              @click.stop="vidToggle"
            />
            <div v-if="currentVid" class="med__hoverctl" data-testid="media-hover-controls">
              <button type="button" title="后退 10 秒" @click.stop="vidSkip(-10)"><LnIcon name="prev" :size="14" />10s</button>
              <button type="button" :title="vidPlaying ? '暂停' : '播放'" @click.stop="vidToggle">
                <LnIcon :name="vidPlaying ? 'pause' : 'play'" :size="15" />
              </button>
              <button type="button" title="前进 10 秒" @click.stop="vidSkip(10)">10s<LnIcon name="next" :size="14" /></button>
              <button type="button" title="全屏 (F)" @click.stop="vidFull"><LnIcon name="maximize" :size="14" /></button>
            </div>
            <div v-if="currentVid && vidPipOn" class="med__pipbar" @click.stop>
              <button type="button" class="med__pipbtn med__pipbtn--main" :title="vidPlaying ? '暂停' : '播放'" @click="vidToggle">
                <LnIcon :name="vidPlaying ? 'pause' : 'play'" :size="16" />
              </button>
              <button type="button" class="med__pipbtn" title="上一个 (P)" :disabled="vidIndex === 0" @click="vidPrev"><LnIcon name="prev" :size="14" /></button>
              <button type="button" class="med__pipbtn" title="下一个 (N)" :disabled="vidIndex >= vidList.length - 1" @click="vidPlayNext"><LnIcon name="next" :size="14" /></button>
              <input class="med__pip-seek" type="range" min="0" :max="vidDur || 0" step="0.1" :value="vidSeek" aria-label="画中画进度" @input="vidSeekInput">
              <span class="med__pip-time">{{ fmtClock(vidCur) }}</span>
              <button type="button" class="med__pipbtn" title="全屏 (F)" @click="vidFull"><LnIcon name="maximize" :size="14" /></button>
              <button type="button" class="med__pipbtn" title="退出画中画" @click="vidPip"><LnIcon name="x" :size="14" /></button>
            </div>
          </div>
          <div class="med__deck">
            <div class="med__progress">
              <div class="med__seek-wrap">
                <input
                  class="med__seek"
                  type="range"
                  min="0"
                  :max="vidDur || 0"
                  step="0.1"
                  :value="vidSeek"
                  data-testid="media-seek"
                  aria-label="播放进度,左右方向键快退快进"
                  :aria-valuetext="`${fmtClock(vidCur)} / ${fmtClock(vidDur)}`"
                  @input="vidSeekInput"
                  @keydown="vidSeekKey"
                  @mousemove="vidOnSeekHover($event, vidDur)"
                  @mouseleave="vidClearSeekPreview"
                >
                <div v-if="vidSeekHover" class="med__preview" :style="{ left: vidPreviewLeft }" data-testid="media-seek-preview">
                  <img v-if="vidPreviewImg" class="med__preview-img" :src="vidPreviewImg" alt="" loading="lazy" decoding="async">
                  <span class="med__preview-time">{{ fmtClock(vidPreviewTime) }}</span>
                </div>
              </div>
              <span class="med__time">{{ fmtClock(vidCur) }} / {{ fmtClock(vidDur) }}</span>
            </div>
            <div v-if="vidNextHint" class="med__nexthint" data-testid="media-next-hint">
              <span>本集已结束,即将播放下一集</span>
              <LnBtn variant="primary" size="sm" @click="vidPlayNext">立即播放</LnBtn>
              <LnBtn variant="ghost" size="sm" @click="cancelVidNextHint">取消</LnBtn>
            </div>
            <div class="med__controls" data-testid="media-video-controls">
              <button class="med__ctl" type="button" data-testid="media-vid-prev" :disabled="vidIndex === 0" title="上一个 (P)" @click="vidPrev">
                <LnIcon name="prev" :size="20" />
              </button>
              <LnBtn variant="ghost" size="sm" class="med__skip" icon="rotate" title="后退 10 秒" aria-label="后退 10 秒" @click="vidSkip(-10)" />
              <button class="med__ctl med__ctl--main" type="button" :title="vidPlaying ? '暂停 (空格)' : '播放 (空格)'" @click="vidToggle">
                <LnIcon :name="vidPlaying ? 'pause' : 'play'" :size="24" />
              </button>
              <LnBtn variant="ghost" size="sm" class="med__skip med__skip--fwd" icon="rotate" title="前进 10 秒" aria-label="前进 10 秒" @click="vidSkip(10)" />
              <button class="med__ctl" type="button" data-testid="media-vid-next" :disabled="vidIndex >= vidList.length - 1" title="下一个 (N)" @click="vidPlayNext">
                <LnIcon name="next" :size="20" />
              </button>
              <button class="med__ctl" :class="{ on: vidLoop }" type="button" title="循环播放" @click="vidCycleLoop">
                <LnIcon name="repeat" :size="18" />
              </button>
              <span class="med__ctl-sep" aria-hidden="true"></span>
              <div class="med__rate">
                <button class="med__ctl med__ctl--text" type="button" title="倍速" @click.stop="vidMenu = vidMenu ? null : 'rate'">{{ vidRate }}×</button>
                <div v-if="vidMenu === 'rate'" class="med__rate-menu" @click.stop>
                  <button v-for="r in RATES" :key="r" type="button" :class="{ on: r === vidRate }" @click="vidSetRate(r)">{{ r }}×</button>
                </div>
              </div>
              <MediaQualityControl :vpath="currentVid?.path || ''" :switching="switchingQuality" @pick="onQualityPick" />
              <div class="med__rate" data-testid="media-vid-sub">
                <button
                  class="med__ctl"
                  :class="{ on: vidActiveTrack >= 0 }"
                  type="button"
                  :disabled="!vidTracks.length"
                  title="字幕 (B)"
                  @click.stop="vidMenu = vidMenu ? null : 'sub'"
                >
                  <LnIcon name="cc" :size="17" />
                </button>
                <div v-if="vidMenu === 'sub'" class="med__rate-menu med__sub-menu" @click.stop>
                  <button type="button" :class="{ on: vidActiveTrack < 0 }" @click="vidPickTrack(-1); vidMenu = null">关闭字幕</button>
                  <button
                    v-for="(tr, i) in vidTracks"
                    :key="tr.url"
                    type="button"
                    :class="{ on: vidActiveTrack === i }"
                    @click="vidPickTrack(i); vidMenu = null"
                  >{{ tr.label || `轨道 ${i + 1}` }}</button>
                  <div class="med__sub-delay">
                    <span class="med__sub-delay-label">时间偏移 <b>{{ vidDelayLabel }}</b></span>
                    <div class="med__sub-delay-btns">
                      <button type="button" data-testid="media-vid-sub-delay-minus" title="字幕提前 0.5 秒 ([)" @click="vidAdjustDelay(-0.5)">−0.5s</button>
                      <button type="button" data-testid="media-vid-sub-delay-reset" title="复位字幕偏移" @click="vidResetDelay">复位</button>
                      <button type="button" data-testid="media-vid-sub-delay-plus" title="字幕延后 0.5 秒 (])" @click="vidAdjustDelay(0.5)">+0.5s</button>
                    </div>
                  </div>
                </div>
              </div>
              <span class="med__ctl-sep" aria-hidden="true"></span>
              <button class="med__ctl" type="button" :title="vidMuted ? '取消静音 (M)' : '静音 (M)'" data-testid="media-vid-mute" @click="vidToggleMute">
                <LnIcon :name="vidMuted || vidVol === 0 ? 'volume-off' : 'volume'" :size="18" />
              </button>
              <input
                class="med__vol med__ctl-range"
                type="range"
                min="0"
                max="1"
                step="0.05"
                :value="vidMuted ? 0 : vidVol"
                aria-label="音量"
                @input="vidVolume"
              >
              <span class="med__vol-pct">{{ Math.round((vidMuted ? 0 : vidVol) * 100) }}%</span>
              <span class="med__ctl-sep" aria-hidden="true"></span>
              <button class="med__ctl" :class="{ on: vidPipOn }" type="button" :title="vidPipOn ? '退出画中画' : '画中画'" data-testid="media-vid-pip" @click="vidPip">
                <LnIcon name="pip" :size="17" />
              </button>
              <button class="med__ctl" :class="{ on: vidFullOn }" type="button" :title="vidFullOn ? '退出全屏 (F)' : '全屏 (F)'" data-testid="media-vid-full" @click="vidFull">
                <LnIcon :name="vidFullOn ? 'fit' : 'maximize'" :size="17" />
              </button>
              <LnBtn
                variant="ghost"
                size="sm"
                class="med__queuebtn"
                :class="{ on: vidQueueOpen }"
                icon="list"
                title="播放列表"
                aria-label="播放列表"
                data-testid="media-vid-queue"
                @click="vidQueueOpen = !vidQueueOpen"
              />
            </div>
          </div>
        </div>
        <aside v-if="vidQueueOpen" class="med__side med__side--queue">
          <div class="med__side-head">
            <span class="med__side-title">播放列表 <small>队列 {{ filteredPlayerList.length }} 项</small></span>
            <span class="med__side-headops">
              <button
                type="button"
                class="med__orderbtn"
                data-testid="media-list-order"
                :title="listOrder === 'asc' ? '当前正序,点击切反序' : '当前反序,点击切正序'"
                :aria-label="listOrder === 'asc' ? '选集反序' : '选集正序'"
                @click="toggleListOrder"
              >
                <LnIcon :name="listOrder === 'asc' ? 'sort-asc' : 'sort-desc'" :size="14" />
                {{ listOrder === 'asc' ? '正序' : '反序' }}
              </button>
              <button type="button" class="med__listnew" @click="plNewOpen = true">
                <LnIcon name="plus" :size="13" /> 播单
              </button>
            </span>
          </div>
          <LnInput v-model="playerFilter" class="med__side-search" placeholder="搜索名称…" />
          <div class="med__chips">
            <button
              v-for="c in chipOptions"
              :key="c.value"
              type="button"
              class="med__chip"
              :class="{ on: listChip === c.value }"
              @click="listChip = c.value"
            >
              {{ c.label }}
            </button>
          </div>
          <div class="med__listrows" data-testid="media-playlist">
            <button
              v-for="(row, i) in filteredPlayerList"
              :key="row.path"
              type="button"
              class="med__listrow"
              :class="{ on: row.path === currentVid?.path }"
              :aria-current="row.path === currentVid?.path ? 'true' : undefined"
              @click="pickVidRow(row.path)"
            >
              <span class="med__listrow-idx">{{ i + 1 }}</span>
              <span class="med__listrow-main" :title="row.path">
                <span class="med__listrow-name">{{ row.name }}</span>
                <span class="med__listrow-folder">{{ row.path.split('/').slice(0, -1).pop() }}</span>
              </span>
              <span class="med__listrow-size">{{ fmtSize(row.size) }}</span>
            </button>
            <p v-if="!filteredPlayerList.length" class="med__listempty">这个筛选下没有内容。</p>
          </div>
        </aside>
      </div>
    </div>
    <!-- 页内图片查看器:顶部返回条 + 左查看卡 + 右信息/同批列表卡 -->
    <div v-if="imgOpen" class="med__play" data-testid="media-viewer-inline">
      <div class="med__player-bar">
        <button class="media__back" type="button" @click="backToLibrary">
          <LnIcon name="chevron-left" :size="15" /> 返回媒体库
        </button>
        <span class="med__player-hint">图片查看 · {{ lib ? libName(lib) : '全部存储库' }}</span>
        <span class="med__player-count">{{ imgIndex + 1 }} / {{ imgList.length }}</span>
        <span class="med__barspacer" />
        <button v-if="currentImg" class="med__barop" type="button" title="下载" @click="imgDownload">
          <LnIcon name="download" :size="15" /><span>下载</span>
        </button>
        <button v-if="currentImg" class="med__barop" type="button" title="新窗口打开原图" @click="imgFull">
          <LnIcon name="maximize" :size="15" /><span>原图</span>
        </button>
      </div>
      <div class="med__hero med__hero--img">
        <div class="med__player-card med__player-card--img">
          <div class="med__glow" aria-hidden="true"></div>
          <div class="med__imgtools">
            <button type="button" title="缩小 (-)" @click="imgZoomBy(-0.2)"><LnIcon name="minus" :size="16" /></button>
            <span class="med__zoom">{{ Math.round(imgZoom * 100) }}%</span>
            <button type="button" title="放大 (+)" @click="imgZoomBy(0.2)"><LnIcon name="plus" :size="16" /></button>
            <span class="med__toolsep" />
            <button type="button" title="左转" @click="imgRotateBy(-90)"><LnIcon name="rotate" :size="16" class="med__flip" /></button>
            <button type="button" title="右转 (R)" @click="imgRotateBy(90)"><LnIcon name="rotate" :size="16" /></button>
            <button type="button" title="适应窗口 (0)" @click="imgReset"><LnIcon name="fit" :size="16" /></button>
            <button
              type="button"
              data-testid="media-img-fit"
              :class="{ on: imgFit === 'width' }"
              :title="imgFit === 'contain' ? '适应宽度(长图完整查看)' : '恢复适应窗口'"
              :aria-label="imgFit === 'contain' ? '适应宽度' : '适应窗口'"
              @click="toggleImgFit"
            >
              <LnIcon name="maximize" :size="16" />
            </button>
            <button type="button" :class="{ on: imgSlide }" :title="imgSlide ? '停止幻灯片' : '幻灯片播放'" @click="imgToggleSlide">
              <LnIcon :name="imgSlide ? 'pause' : 'play'" :size="16" />
            </button>
          </div>
          <div
            ref="imgStage"
            class="med__stage med__stage--img"
            :class="{ 'med__stage--imgwide': imgFit === 'width' }"
            tabindex="0"
            aria-label="图片查看区,方向键切换,滚轮缩放,拖拽平移,加号减号缩放,R 旋转"
            data-testid="media-image-stage"
            @wheel="imageStage.onWheel"
            @mousedown="imageStage.onDownGuarded"
            @dblclick="imageStage.onDblClickGuarded"
          >
            <template v-if="currentImg && !imgHasFailed">
              <img
                :src="imgSrc"
                alt=""
                :class="{ 'med__img--loaded': imgLoaded }"
                :style="{ transform: imgTransformStyle }"
                data-testid="media-inline-image"
                @load="imageStage.onLoad"
                @error="onImgError" loading="lazy" decoding="async"
              >
            </template>
            <div v-else-if="imgHasFailed" class="med__stage-empty" data-testid="media-inline-image-error">
              <span>图片加载失败,可能是原图过大或暂时不可用</span>
              <LnBtn variant="tonal" size="sm" @click="imgRetryLoad">重试</LnBtn>
            </div>
            <div v-else class="med__stage-empty">没有可查看的图片</div>
          </div>
          <div v-if="imgList.length" :ref="bindThumbStrip" class="med__thumbstrip">
            <button
              v-for="(row, i) in imgList"
              :key="row.path"
              type="button"
              class="med__thumbstrip-item"
              :class="{ on: i === imgIndex }"
              :title="row.name"
              @click="imgIndex = i"
            >
              <img :src="thumbUrl(row.path, 120)" loading="lazy" decoding="async" alt="" />
            </button>
          </div>
          <div class="med__track">
            <span class="med__name" :title="currentImg?.name">{{ currentImg?.name ?? '未选择图片' }}</span>
            <span class="med__meta">{{ currentImg ? `${fmtSize(currentImg.size)} · ${currentImg.path.split('/').slice(0, -1).pop()} · ${fmtTime(currentImg.modTime)}` : '' }}</span>
            <div class="med__tags">
              <span class="med__tag">{{ extOf(currentImg?.name).toUpperCase() }}</span>
              <span v-if="imgInfo?.width && imgInfo?.height" class="med__tag">{{ imgInfo.width }} × {{ imgInfo.height }}</span>
              <span v-if="imgSlide" class="med__tag">幻灯片 3s</span>
            </div>
          </div>
          <div class="med__controls">
            <button type="button" class="med__ctl" data-testid="media-img-prev" :disabled="imgIndex === 0" title="上一张 (← / P)" @click="imgStep(-1)">
              <LnIcon name="prev" :size="20" />
            </button>
            <button type="button" class="med__ctl med__ctl--main" :title="imgSlide ? '暂停幻灯片' : '幻灯片播放'" @click="imgToggleSlide">
              <LnIcon :name="imgSlide ? 'pause' : 'play'" :size="26" />
            </button>
            <button type="button" class="med__ctl" data-testid="media-img-next" :disabled="imgIndex >= imgList.length - 1" title="下一张 (→ / N)" @click="imgStep(1)">
              <LnIcon name="next" :size="20" />
            </button>
          </div>
        </div>
        <aside class="med__side">
          <div class="med__side-head">
            <span class="med__side-title">图片信息</span>
            <span class="med__side-sub">{{ imgIndex + 1 }} / {{ imgList.length }}</span>
          </div>
          <div class="med__inforows">
            <div v-if="imgInfoBusy" class="med__infoloading">读取信息…</div>
            <template v-else>
              <div v-if="imgInfo?.width && imgInfo?.height" class="med__inforow"><span>尺寸</span><b>{{ imgInfo.width }} × {{ imgInfo.height }}</b></div>
              <div v-if="currentImg" class="med__inforow"><span>大小</span><b>{{ fmtSize(currentImg.size) }}</b></div>
              <div v-if="currentImg" class="med__inforow"><span>修改时间</span><b>{{ fmtTime(currentImg.modTime) }}</b></div>
              <div v-if="imgInfo?.shotTime" class="med__inforow"><span>拍摄时间</span><b>{{ fmtTime(imgInfo.shotTime) }}</b></div>
              <div v-if="imgInfo?.camera" class="med__inforow"><span>相机</span><b>{{ imgInfo.camera }}</b></div>
              <div v-if="imgInfo?.lens" class="med__inforow"><span>镜头</span><b>{{ imgInfo.lens }}</b></div>
              <div v-if="imgInfo?.iso" class="med__inforow"><span>ISO</span><b>{{ imgInfo.iso }}</b></div>
              <div v-if="imgInfo?.fNumber" class="med__inforow"><span>光圈</span><b>{{ imgInfo.fNumber }}</b></div>
              <div v-if="imgInfo?.exposure" class="med__inforow"><span>曝光</span><b>{{ imgInfo.exposure }}</b></div>
              <div v-if="imgInfo?.focalLength" class="med__inforow"><span>焦距</span><b>{{ imgInfo.focalLength }}</b></div>
              <div v-if="currentImg" class="med__inforow med__inforow--path"><span>路径</span><b :title="currentImg.path">{{ currentImg.path }}</b></div>
            </template>
          </div>
          <div class="med__side-actions">
            <LnBtn size="sm" variant="tonal" icon="download" @click="imgDownload">下载</LnBtn>
            <LnBtn size="sm" variant="ghost" icon="maximize" @click="imgFull">原图</LnBtn>
            <LnBtn size="sm" variant="ghost" icon="copy" @click="copyImgPath">复制路径</LnBtn>
          </div>
          <div class="med__side-head med__side-head--sub">
            <span class="med__side-title">同批图片 <small>{{ filteredPlayerList.length }} 项</small></span>
            <button
              type="button"
              class="med__orderbtn"
              data-testid="media-list-order"
              :title="listOrder === 'asc' ? '当前正序,点击切反序' : '当前反序,点击切正序'"
              :aria-label="listOrder === 'asc' ? '选集反序' : '选集正序'"
              @click="toggleListOrder"
            >
              <LnIcon :name="listOrder === 'asc' ? 'sort-asc' : 'sort-desc'" :size="14" />
              {{ listOrder === 'asc' ? '正序' : '反序' }}
            </button>
          </div>
          <LnInput v-model="playerFilter" class="med__side-search" placeholder="搜索名称…" />
          <div class="med__chips">
            <button
              v-for="c in chipOptions"
              :key="c.value"
              type="button"
              class="med__chip"
              :class="{ on: listChip === c.value }"
              @click="listChip = c.value"
            >
              {{ c.label }}
            </button>
          </div>
          <div class="med__listrows" data-testid="media-image-list">
            <button
              v-for="(row, i) in filteredPlayerList"
              :key="row.path"
              type="button"
              class="med__listrow"
              :class="{ on: row.path === currentImg?.path }"
              :aria-current="row.path === currentImg?.path ? 'true' : undefined"
              @click="pickImgRow(row.path)"
            >
              <span class="med__listrow-idx">{{ i + 1 }}</span>
              <span class="med__listrow-main" :title="row.path">
                <span class="med__listrow-name">{{ row.name }}</span>
                <span class="med__listrow-folder">{{ row.path.split('/').slice(0, -1).pop() }}</span>
              </span>
              <span class="med__listrow-size">{{ fmtSize(row.size) }}</span>
            </button>
            <p v-if="!filteredPlayerList.length" class="med__listempty">这个筛选下没有内容。</p>
          </div>
        </aside>
      </div>
    </div>
<DocShelfModal v-if="type === 'doc'" v-model="docShelfOpen" :rows="hits" @open="openDoc" />
<!-- 页内文档阅读器(竖屏滚动 / 小说 / 分页 + 信息 / 同批文档) -->
    <DocReader
      v-if="docOpen && type === 'doc'"
      :rows="docRows"
      :index="docIndex"
      :lib-label="lib ? libName(lib) : '全部存储库'"
      @back="backToLibrary"
      @pick="pickDoc"
      @open="openDoc"
      @folder="openFolder"
      @download="download"
    />
    <!-- 新建播单(合集):把当前列表一并加入 -->
    <LnModal v-model="plNewOpen" title="新建播单" width="380px">
      <input v-model="plNewName" class="media__input" placeholder="播单名称" @keyup.enter="createPlayerList" />
      <template #footer>
        <LnBtn variant="ghost" @click="plNewOpen = false">取消</LnBtn>
        <LnBtn variant="primary" :disabled="!plNewName.trim()" @click="createPlayerList">创建</LnBtn>
      </template>
    </LnModal>
    <div v-if="albumPrefix" class="media__crumb">
      <button type="button" class="media__back" @click="exitAlbum">
        <LnIcon name="chevron-left" :size="15" /> 返回相册
      </button>
      <span class="media__crumbname">{{ albumName }} · {{ albumPrefix }}</span>
    </div>
    <!-- 首屏 / 整页列表加载失败:整块错误态 + 重试(和「没有数据」的空态区分开) -->
    <LnErrorState
      v-if="error"
      title="媒体库没加载出来"
      :hint="error"
      :busy="loading"
      data-testid="media-error"
      @retry="load(true)"
    />
    <!-- 相册分类:相册数据来自独立的 stats 接口,首屏列表失败也不该把已拿到的相册藏起来;
         但空态要让位给错误态(没有数据 ≠ 没加载出来)。 -->
    <div v-if="!playingNow && view === 'albums'">
      <LnEmptyState
        v-if="albums.length === 0 && !error"
        icon="image"
        title="还没有相册"
        hint="索引完成后,媒体库根目录下的文件夹会自动成为相册"
      />
      <div v-else class="albums">
        <button v-for="a in albums" :key="a.path" type="button" class="album" @click="openAlbum(a)">
          <div class="album__cover">
            <img v-if="a.cover" :src="thumbUrl(a.cover, 320)" loading="lazy" decoding="async" fetchpriority="high" alt="">
            <MediaPlaceholder v-else type="image" name="" />
          </div>
          <div class="album__label">
            <span class="album__name" :title="a.path">{{ a.name }}</span>
            <span class="album__count">{{ a.count }} 张</span>
          </div>
        </button>
      </div>
    </div>
    <template v-else-if="!playingNow && !error">
      <LnEmptyState v-if="!loading && hits.length === 0" data-testid="media-empty" icon="film" title="还没有媒体" hint="索引完成后这里会出现视频 / 图片 / 音乐 / 文档" />
      <LnSpinner v-else-if="loading && hits.length === 0" class="media__loading" />
      <!-- 时间轴 -->
      <div v-else-if="view === 'timeline'" class="timeline">
        <section v-for="m in timeline" :key="m.key" class="tmonth">
          <div class="tmonth__head">
            <span class="tmonth__title">{{ m.label }}</span>
            <span class="tmonth__count">{{ m.count }}</span>
          </div>
          <div v-for="d in m.days" :key="d.key" class="tday">
            <div class="tday__label">{{ d.label }}</div>
            <div class="media__grid" :class="{ 'media__grid--virtual': denseGrid }">
              <div v-for="h in d.items" :key="h.path" class="mcard mcard--wrap">
                <MediaCard :hit="h" :type="type" @open="openItem" @info="showInfo" @folder="openFolder" @download="download" />
              </div>
            </div>
          </div>
        </section>
      </div>
      <!-- 普通网格 -->
      <div v-else-if="view === 'grid'" class="media__grid" :class="{ 'media__grid--virtual': denseGrid }">
        <div v-for="h in visibleHits" :key="h.path" class="mcard mcard--wrap" data-testid="media-card">
          <MediaCard :hit="h" :type="type" @open="openItem" @info="showInfo" @folder="openFolder" @download="download" />
        </div>
      </div>
      <!-- 按文件夹分组 -->
      <div v-else ref="groupsWrap" class="media__groups">
        <div v-for="g in groups" :key="g.key" class="mgroup" data-testid="media-folder-group">
          <div class="mgroup__head">
            <span class="mgroup__icon"><LnIcon name="folder" :size="14" /></span>
            <span class="mgroup__title">
              <span class="mgroup__name">{{ g.name }}</span>
              <span class="mgroup__count">{{ g.items.length }} 个{{ type === 'video' ? '视频' : type === 'image' ? '图片' : type === 'doc' ? '文档' : '音乐' }}</span>
            </span>
            <button
              v-if="type === 'audio'"
              class="mgroup__chip mgroup__chip--play"
              type="button"
              @click.stop="playGroup(g)"
            >
              <LnIcon name="play" :size="12" />
              播放
            </button>
            <button
              v-if="groupCollapsible(g)"
              class="mgroup__chip"
              type="button"
              @click="toggleGroup(g.key)"
            >
              {{ collapsed.has(g.key) ? '展开全部' : '收起' }}
            </button>
            <button class="mgroup__open" type="button" title="在文件浏览中打开" @click="router.push({ path: '/browse', query: { lib: g.items[0].h.libId, path: g.key } })">
              <LnIcon name="chevron-right" :size="15" />
            </button>
          </div>
          <!-- 收起:保留一行文件预览,最后一格是展开按钮 -->
          <div v-if="groupCollapsible(g) && collapsed.has(g.key)" class="media__row" data-testid="media-folder-row">
            <div v-for="it in g.items.slice(0, gridCols)" :key="it.h.path" class="mcard mcard--wrap" data-testid="media-folder-card">
              <MediaCard :hit="it.h" :type="type" :eager="it.i < 12" @open="(h) => openGroup(g, h.path)" @info="showInfo" @folder="openFolder" @download="download" />
            </div>
          </div>
          <div v-else class="media__grid" :class="{ 'media__grid--virtual': denseGrid }">
            <div v-for="it in g.items" :key="it.h.path" class="mcard mcard--wrap" data-testid="media-folder-card">
              <MediaCard :hit="it.h" :type="type" :eager="it.i < 12" @open="(h) => openGroup(g, h.path)" @info="showInfo" @folder="openFolder" @download="download" />
            </div>
          </div>
        </div>
      </div>
      <!-- 「加载更多」失败:已经有数据了,保留列表,只给一条内联提示 + 重试 -->
      <div v-if="loadMoreError" class="media__more-error" role="alert" data-testid="media-more-error">
        <LnIcon name="alert" :size="14" />
        <span>{{ loadMoreError }}</span>
        <LnBtn size="sm" variant="ghost" data-testid="media-more-error-retry" @click="loadMore">重试</LnBtn>
      </div>
      <div v-if="hits.length > 0" ref="sentinel" class="media__more" data-testid="media-more-sentinel">
        <template v-if="!exhausted"><LnSpinner /> <span>继续下滑自动加载更多…</span></template>
        <span v-else class="media__end">已全部加载</span>
      </div>
    </template>
    <!-- 媒体库可见性规则 -->
    <LnModal v-model="visOpen" title="媒体库可见性规则" width="460px">
      <div class="vis__body">
        <p><b>MediaHide（不在媒体库展示）</b>：文件仍然建立索引，在「我的文件」、搜索与分享中可见，只是不出现在媒体库默认视图。</p>
        <p><b>Exclude（排除目录）</b>：完全跳过扫描与索引，不出现在媒体库、文件浏览和搜索中。</p>
        <p>可在「我的文件」中对目录或文件设置 MediaHide；在「设置 → 存储库」中配置排除目录。当前媒体库已自动隐藏全部 MediaHide 项。</p>
      </div>
      <template #footer><LnBtn variant="primary" @click="visOpen = false">知道了</LnBtn></template>
    </LnModal>
    <!-- 媒体信息 -->
    <LnModal v-model="infoOpen" title="媒体信息" width="440px">
      <div v-if="infoBusy" class="minfo__loading"><LnSpinner /></div>
      <div v-else-if="infoData" class="minfo">
        <div class="minfo__row"><span>名称</span><b>{{ infoData.name }}</b></div>
        <div class="minfo__row"><span>路径</span><b class="minfo__path">{{ infoData.path }}</b></div>
        <div class="minfo__row"><span>大小</span><b>{{ fmtSize(infoData.size) }}</b></div>
        <div v-if="infoData.shotTime" class="minfo__row"><span>拍摄时间</span><b>{{ fmtTime(infoData.shotTime) }}</b></div>
        <div class="minfo__row"><span>修改时间</span><b>{{ fmtTime(infoData.modTime) }}</b></div>
        <div v-if="infoData.width && infoData.height" class="minfo__row"><span>分辨率</span><b>{{ infoData.width }} × {{ infoData.height }}</b></div>
        <div v-if="infoData.duration" class="minfo__row"><span>时长</span><b>{{ fmtDuration(infoData.duration) }}</b></div>
        <div v-if="infoData.videoCodec" class="minfo__row"><span>视频编码</span><b>{{ infoData.videoCodec }}</b></div>
        <div v-if="infoData.audioCodec" class="minfo__row"><span>音频编码</span><b>{{ infoData.audioCodec }}</b></div>
        <div v-if="infoData.fps" class="minfo__row"><span>帧率</span><b>{{ infoData.fps }} fps</b></div>
        <div v-if="infoData.camera" class="minfo__row"><span>相机</span><b>{{ infoData.camera }}</b></div>
        <div v-if="infoData.lens" class="minfo__row"><span>镜头</span><b>{{ infoData.lens }}</b></div>
        <div v-if="infoData.fNumber || infoData.exposure || infoData.iso" class="minfo__row">
          <span>拍摄参数</span>
          <b>{{ [infoData.fNumber, infoData.exposure, infoData.iso ? `ISO ${infoData.iso}` : '', infoData.focalLength].filter(Boolean).join(' · ') }}</b>
        </div>
      </div>
    </LnModal>
    <!-- 重复照片 -->
    <LnModal v-model="dupOpen" title="重复照片" width="760px">
      <p class="dup__hint">按文件大小与抽样内容识别重复照片;清理请在文件浏览中人工确认后删除(会进回收站)。</p>
      <div v-if="dup?.scanning || dupBusy" class="dup__scan">
        <LnSpinner /> 正在扫描 {{ dupPct }}%
      </div>
      <div v-else-if="dupGroups.length === 0" class="dup__empty">
        <LnEmptyState icon="check" title="没有发现重复照片" hint="照片较多时扫描可能需要一点时间,可稍后重试" />
      </div>
      <div v-else class="dup__list">
        <div class="dup__summary">{{ dupGroups.length }} 组重复 · 可释放约 {{ fmtSize(dupWaste) }}</div>
        <div v-for="(g, gi) in dupGroups" :key="gi" class="dup__group">
          <div class="dup__meta">{{ g.files.length }} 张 · 单张 {{ fmtSize(g.size) }} · 可释放 {{ fmtSize(g.size * (g.files.length - 1)) }}</div>
          <div v-for="f in g.files" :key="f.path" class="dup__file">
            <img decoding="async" :src="thumbUrl(f.path, 96)" loading="lazy" alt="" class="dup__thumb">
            <div class="dup__path">
              <span class="dup__name">{{ f.name }}</span>
              <span class="dup__vpath">{{ f.path }}</span>
            </div>
            <LnBtn variant="ghost" size="sm" @click="openFolder(f)">所在文件夹</LnBtn>
            <LnBtn variant="ghost" size="sm" @click="download(f)">下载</LnBtn>
          </div>
        </div>
      </div>
    </LnModal>
  </div>
</template>
<style scoped src="./mediaView.css"></style>
