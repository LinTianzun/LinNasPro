// 音频播放控制器:在应用壳挂载一次,把 player store 的播放意图桥接到 audioEngine 单例。
// 职责:换源 + 断点续播、循环推进、睡眠定时、进度回写、迷你播放器播放/暂停令牌。
// 视频仍由 PlayerModal 自行处理;这里只在 mode==='audio' 时工作。
import { onBeforeUnmount, watch } from 'vue'
import { rawUrl } from '@/api/modules/files'
import { playbackGet, playbackSet } from '@/api/modules/media'
import { loadLocalPos, resumePosition, saveLocalPos, shouldClear, shouldSave } from '@/lib/playerKit'
import * as engine from '@/lib/audioEngine'
import { usePlayerStore } from '@/stores/player'

export function useAudioController() {
  const player = usePlayerStore()

  let saveTimer: number | null = null
  let sleepTimer: number | null = null
  /** 上次落盘的曲目与位置:定时器每 10s 触发,但暂停/没拖动时不必重复写 localStorage 和打接口。 */
  let lastSavedPath = ''
  let lastSavedPos = -1

  function fmtClock(s: number): string {
    if (!Number.isFinite(s) || s < 0) return '0:00'
    const h = Math.floor(s / 3600)
    const m = Math.floor((s % 3600) / 60)
    const sec = Math.floor(s % 60)
    return h > 0 ? `${h}:${String(m).padStart(2, '0')}:${String(sec).padStart(2, '0')}` : `${m}:${String(sec).padStart(2, '0')}`
  }

  async function persistProgress(force = false) {
    const item = player.current
    if (!item || player.mode !== 'audio') return
    const pos = engine.currentTime.value
    const dur = engine.duration.value || 0
    if (shouldClear(pos, dur)) {
      if (lastSavedPath === item.path && lastSavedPos === 0) return
      lastSavedPath = item.path
      lastSavedPos = 0
      saveLocalPos(item.path, 0, 0)
      void playbackSet(item.path, 0, dur).catch(() => {})
      return
    }
    if (!force && !shouldSave(pos, dur)) return
    // 暂停或卡顿期间每 10s 会重复触发:位置没动 ≥1s 就跳过,省掉同步写与请求。
    if (!force && lastSavedPath === item.path && Math.abs(pos - lastSavedPos) < 1) return
    lastSavedPath = item.path
    lastSavedPos = pos
    saveLocalPos(item.path, pos, dur)
    void playbackSet(item.path, pos, dur).catch(() => {})
  }

  // 换源:当前曲目变化(或重新打开音频)时加载引擎,并恢复较新的进度。
  watch(
    () => [player.open, player.mode, player.index, player.current?.path] as const,
    async ([open, mode, , path]) => {
      if (!open || mode !== 'audio' || !path) {
        engine.pause()
        return
      }
      const local = loadLocalPos(path)
      let remote = null as Awaited<ReturnType<typeof playbackGet>> | null
      try {
        remote = await playbackGet(path)
      } catch {
        remote = null
      }
      const seekTo = resumePosition(local, remote, engine.duration.value || 0)
      engine.load(rawUrl(path), { seekTo, rate: 1 })
    },
    { immediate: true },
  )

  // 播放结束:按循环模式推进(list→下一首 / one→重播 / random→随机)。
  engine.onEnded(() => {
    void persistProgress(true)
    const r = player.advance()
    if (r === 'replay') {
      engine.seek(0)
      void engine.play()
    } else if (r === 'stop') {
      engine.pause()
      player.close()
    }
    // 'next':index 变化触发上面的 watch 换源
  })

  // 迷你播放器播放/暂停令牌。
  watch(
    () => player.toggleTick,
    () => {
      if (player.mode === 'audio') engine.toggle()
    },
  )

  // 播放状态令牌:供迷你播放器显示(与 PlayerModal 的 bumpPlaying 等价)。
  watch(
    () => engine.playing.value,
    () => {
      player.playingTick++
    },
  )

  onBeforeUnmount(() => {
    if (saveTimer !== null) window.clearInterval(saveTimer)
    if (sleepTimer !== null) window.clearInterval(sleepTimer)
  })

  // 定时:每 10s 回写进度;每秒检查睡眠定时(到点暂停音频)。
  saveTimer = window.setInterval(() => {
    if (player.mode === 'audio' && !engine.isPaused()) void persistProgress()
  }, 10000)
  sleepTimer = window.setInterval(() => {
    if (player.sleepAt > 0 && Date.now() >= player.sleepAt) {
      player.sleepAt = 0
      if (player.mode === 'audio') engine.pause()
    }
  }, 1000)

  return { engine, fmtClock }
}
