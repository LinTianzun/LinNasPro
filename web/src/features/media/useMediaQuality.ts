// 媒体库页内播放器的画质 / 滤镜接线(与 PlayerModal 同源语义,逻辑独立成文件以免 MediaView 继续膨胀):
//   - 流地址统一由 quality store 拼装(非原画档追加 profile=<id>,original 保持老地址);
//   - 切档保持进度:非原画转码流用 `&t=<base>` 从当前绝对秒起播,并把 <video> 相对时间轴
//     映射回整片绝对时间(useMediaPlayer 的 vidBase);进度条/断点续播/字幕 shift 都按绝对时间;
//   - 失败回退原画;深链 `?profile=` 在 ensureLoaded 后校验应用;换视频沿用 store 的记忆档位。
import { computed, nextTick, ref, watch, type ComputedRef, type Ref } from 'vue'
import { ORIGINAL_PROFILE_ID, useQualityStore } from '@/stores/quality'
import { toast } from '@/stores/toast'
import { buildSubtitleSrc } from '@/lib/qualityFilters'

type MediaQualityVid = { path: string; name: string; size: number; modTime: number }

export interface MediaQualityDeps {
  vidOpen: Ref<boolean>
  vidEl: Ref<HTMLVideoElement | null>
  currentVid: ComputedRef<MediaQualityVid | null>
  vidPlaying: Ref<boolean>
  vidRetryTick: Ref<number>
  onVidTime: () => void
  onVideoExtrasMetadata: () => void
  onVidError: () => void
  vidRetry: () => void
  setVidBase: (base: number) => void
}

interface PendingSeek {
  /** 绝对进度(整片秒)。 */
  abs: number
  play: boolean
  rate: number
  /** 切档前实际在播的档位(仅诊断/提示用)。 */
  from: string
  profileId: string
  /** 新流自身的起始绝对秒(流地址里的 t=)。 */
  base: number
  fallback?: boolean
}

export function useMediaQuality(deps: MediaQualityDeps) {
  const {
    vidOpen, vidEl, currentVid, vidPlaying, vidRetryTick,
    onVidTime, onVideoExtrasMetadata, onVidError, vidRetry, setVidBase,
  } = deps
  const quality = useQualityStore()
  const switching = ref(false)
  const streamOverride = ref('')
  const streamBase = ref(0)
  const playingProfileId = ref(ORIGINAL_PROFILE_ID)
  let pending: PendingSeek | null = null

  /** 当前流地址(override 优先,否则按 store 当前档位;retry 参数绕开失败缓存)。 */
  const vidSrc = computed(() => {
    const v = currentVid.value
    if (!v) return ''
    const s = streamOverride.value || quality.streamSrc(v.path)
    return `${s}${s.includes('?') ? '&' : '?'}retry=${vidRetryTick.value}`
  })
  const vidFilterStyle = computed(() => (quality.previewCss ? { filter: quality.previewCss } : undefined))
  const vignetteOpacity = computed(() => quality.previewVignette)
  /** 字幕 URL 跟随流的转码起点(shift=<base>),避免切档后字幕错位。 */
  function trackSrc(url: string): string {
    return buildSubtitleSrc(url, vidSrc.value)
  }

  function clearStreamState(): void {
    streamOverride.value = ''
    streamBase.value = 0
    setVidBase(0)
    pending = null
    switching.value = false
  }

  /** 按档位拼流:非原画档从 ceil/floor 后的绝对秒继续转码。 */
  function streamFor(vpath: string, profileId: string, absSeconds: number): { src: string; base: number } {
    const base = profileId === ORIGINAL_PROFILE_ID ? 0 : Math.max(0, Math.floor(absSeconds))
    return {
      src: quality.streamSrc(vpath, profileId, base > 0 ? base : undefined),
      base,
    }
  }

  /** 发起一次保进度的档位切换;切档中/无片源时返回 false。 */
  function startQualitySwitch(targetId: string, src?: string): boolean {
    const v = currentVid.value
    if (!v || !vidOpen.value || switching.value) return false
    const el = vidEl.value
    const abs = (el?.currentTime ?? 0) + streamBase.value
    const from = playingProfileId.value
    pending = {
      abs,
      play: el ? !el.paused : vidPlaying.value,
      rate: el?.playbackRate || 1,
      from,
      profileId: targetId,
      base: 0,
    }
    switching.value = true
    // 切档时清本地 CSS 预览:服务端烧录后的流已带效果,叠加会重复作用(与 PlayerModal 一致)。
    quality.resetPreviewFilters()
    // 新烧录档位可能还没进 quality.profiles;调用方给了现成 src 时照常切。
    if (!quality.setProfile(targetId) && !src) {
      switching.value = false
      pending = null
      void quality.load()
      return false
    }
    let next: string
    let base: number
    if (src) {
      base = targetId === ORIGINAL_PROFILE_ID ? 0 : Math.max(0, Math.floor(abs))
      next = src
      if (base > 0 && !/[?&]t=/.test(next)) {
        next += `${next.includes('?') ? '&' : '?'}t=${base}`
      }
    } else {
      const built = streamFor(v.path, targetId, abs)
      next = built.src
      base = built.base
    }
    pending.base = base
    pending.profileId = targetId
    streamOverride.value = next
    streamBase.value = base
    setVidBase(base)
    return true
  }

  function onQualityPick(payload: { profileId: string; src: string }): void {
    startQualitySwitch(payload.profileId, payload.src)
  }

  /** 级联回退:切回原画(absolute 进度保留,metadata 到后 seek)。 */
  function fallbackToOriginal(abs: number): boolean {
    const v = currentVid.value
    if (!v) return false
    const el = vidEl.value
    const p = pending
    quality.setProfile(ORIGINAL_PROFILE_ID)
    pending = {
      abs,
      play: p ? p.play : el ? !el.paused : vidPlaying.value,
      rate: p ? p.rate : el?.playbackRate || 1,
      from: p ? p.from : playingProfileId.value,
      profileId: ORIGINAL_PROFILE_ID,
      base: 0,
      fallback: true,
    }
    switching.value = true
    streamOverride.value = quality.streamSrc(v.path, ORIGINAL_PROFILE_ID)
    streamBase.value = 0
    setVidBase(0)
    toast('该清晰度流加载失败,已切回原画', 'err')
    return true
  }

  /** <video> loadedmetadata:常规时间同步 + 切档后按绝对进度 seek 并恢复播放态。 */
  function onQLoadedMetadata(): void {
    onVidTime()
    onVideoExtrasMetadata()
    const el = vidEl.value
    const p = pending
    if (!el || !p) return
    pending = null
    const d = el.duration || 0
    const limit = Number.isFinite(d) && d > 0 ? Math.max(0, d - 0.05) : Infinity
    const rel = Math.min(Math.max(0, p.abs - p.base), limit)
    el.playbackRate = p.rate || 1
    if (rel > 0.01) el.currentTime = rel
    if (p.play) void el.play().catch(() => {})
    playingProfileId.value = p.profileId || quality.currentProfileId
    switching.value = false
  }

  /** <video> error:切档失败先回退原画;回退源也失败才落整块错误态。 */
  function onQError(): void {
    const v = currentVid.value
    if (!v) {
      onVidError()
      return
    }
    if (switching.value && pending) {
      if (!pending.fallback && pending.profileId !== ORIGINAL_PROFILE_ID) {
        if (fallbackToOriginal(pending.abs)) return
      }
      clearStreamState()
      playingProfileId.value = quality.currentProfileId
      onVidError()
      return
    }
    // 初次加载失败且当前不是原画(记忆档起播失败):回退原画再试一次。
    if (playingProfileId.value !== ORIGINAL_PROFILE_ID) {
      const abs = (vidEl.value?.currentTime ?? 0) + streamBase.value
      if (fallbackToOriginal(abs)) return
    }
    onVidError()
  }

  /** 错误态「重新加载」:保留绝对进度,按当前实际档位带 t= 重试。 */
  function onQRetry(): void {
    const v = currentVid.value
    const el = vidEl.value
    if (!v || !el) {
      vidRetry()
      return
    }
    const abs = (el.currentTime ?? 0) + streamBase.value
    const target = playingProfileId.value || quality.currentProfileId
    const built = streamFor(v.path, target, abs)
    pending = {
      abs,
      play: !el.paused,
      rate: el.playbackRate || 1,
      from: target,
      profileId: target,
      base: built.base,
    }
    switching.value = true
    streamOverride.value = built.src
    streamBase.value = built.base
    setVidBase(built.base)
    vidRetry()
  }

  /** 深链 `?profile=`:等档位列表与 DOM 就绪后校验并切档(无效静默按记忆档播放)。 */
  async function applyDeepLinkProfile(raw: unknown): Promise<void> {
    const first = Array.isArray(raw) ? raw[0] : raw
    const id = typeof first === 'string' ? first.trim() : ''
    if (!id) return
    await quality.ensureLoaded('pc')
    await nextTick()
    if (!quality.applyDeepLinkProfile(id)) return
    if (!vidOpen.value || !currentVid.value) return
    if (playingProfileId.value === id) return
    if (!vidEl.value) {
      playingProfileId.value = id
      return
    }
    if (!switching.value) startQualitySwitch(id)
  }

  // 打开/换视频:清切档次态、复位到记忆档位,并拉取可用档位(失败不阻断原画起播)。
  watch(
    [() => currentVid.value?.path ?? '', vidOpen],
    ([path, open]) => {
      if (!open) {
        clearStreamState()
        playingProfileId.value = quality.currentProfileId
        return
      }
      if (!path) return
      clearStreamState()
      quality.resetForNewVideo()
      playingProfileId.value = quality.currentProfileId
      void quality.ensureLoaded('pc')
    },
  )

  // store 档位被刷新/回退时(记忆档采用、档位失效回退)同步换流;切档中不重入。
  watch(
    () => quality.currentProfileId,
    (id) => {
      if (!vidOpen.value || !currentVid.value || switching.value || !id || id === playingProfileId.value) return
      if (!vidEl.value) {
        playingProfileId.value = id
        return
      }
      startQualitySwitch(id)
    },
  )

  return {
    switchingQuality: switching,
    vidSrc,
    vidFilterStyle,
    vignetteOpacity,
    trackSrc,
    onQualityPick,
    onQLoadedMetadata,
    onQError,
    onQRetry,
    applyDeepLinkProfile,
  }
}
