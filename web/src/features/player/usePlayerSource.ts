import { playbackGet, subtitleList, type SubTrack } from '@/api/modules/media'
import { loadLocalPos, resumePosition } from '@/lib/playerPos'
import { toast } from '@/stores/toast'
import { nextTick, watch, type Ref } from 'vue'

export function usePlayerSource(deps: {
  player: { open: Ref<boolean>; index: Ref<number>; mode: Ref<string> }
  cur: Ref<{ path: string; src?: string } | null>
  isVideo: Ref<boolean>
  videoEl: Ref<HTMLVideoElement | null>
  rate: Ref<number>
  tracks: Ref<SubTrack[]>
  activeTrack: Ref<number>
  currentTime: Ref<number>
  duration: Ref<number>
  fmtClock: (s: number) => string
  clearSeekPreview: () => void
}) {
export function usePlayerSource() {
// ---------- 换源与恢复 ----------
let saveTimer: number | null = null

watch(
  () => [player.open, player.index, player.mode] as const,
  async ([open]) => {
    if (!open || !cur.value) return
    clearSeekPreview()
    tracks.value = []
    activeTrack.value = 0
    currentTime.value = 0
    duration.value = 0
    if (!isVideo.value) {
      // 音频换源/续播由 audioController 统一驱动 audioEngine,这里不重复加载。
      return
    }
    if (cur.value.src) {
      // 直链来源(保险箱):不查字幕/服务端进度,直接播放。
      await nextTick()
      const el = videoEl.value
      if (el) {
        el.playbackRate = rate.value
        const onMeta = () => {
          duration.value = el.duration || 0
          void el.play().catch(() => {})
          el.removeEventListener('loadedmetadata', onMeta)
        }
        if (el.readyState >= 1) onMeta()
        else el.addEventListener('loadedmetadata', onMeta)
      }
      return
    }
    {
      // 字幕列表
      try {
        tracks.value = await subtitleList(cur.value.path)
      } catch {
        tracks.value = []
      }
      // 断点续播:本地 + 服务端取较新
      const vp = cur.value.path
      const local = loadLocalPos(vp)
      let remote = null as Awaited<ReturnType<typeof playbackGet>> | null
      try {
        remote = await playbackGet(vp)
      } catch {
        remote = null
      }
      await nextTick()
      const el = videoEl.value
      if (el) {
        el.playbackRate = rate.value
        const onMeta = () => {
          duration.value = el.duration || 0
          const pos = resumePosition(local, remote, el.duration || 0)
          if (pos > 0) {
            el.currentTime = pos
            toast(`已恢复到 ${fmtClock(pos)}`, 'info')
          }
          void el.play().catch(() => {})
          el.removeEventListener('loadedmetadata', onMeta)
        }
        if (el.readyState >= 1) onMeta()
        else el.addEventListener('loadedmetadata', onMeta)
      }
    }
  },
  { immediate: true },
)

  return {
    // 换源与恢复 watch 在组合式内自注册
  }
}
