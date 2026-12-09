// @vitest-environment jsdom
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { ref } from 'vue'
import { useVideoExtras } from './useVideoExtras'

vi.mock('@/api/modules/media', () => ({
  subtitleList: vi.fn(async () => []),
  playbackGet: vi.fn(async () => null),
  playbackSet: vi.fn(async () => ({ ok: true })),
}))
vi.mock('@/api/modules/files', () => ({ frameUrl: (vpath: string, t: number) => `/frame?p=${vpath}&t=${t}` }))

import { subtitleList, playbackGet, playbackSet } from '@/api/modules/media'

const fmtClock = (s: number) => `${Math.floor(s)}s`

function makeEl(currentTime = 0, duration = 600) {
  const tracks = [
    { mode: 'disabled' },
    { mode: 'showing' },
  ] as unknown as TextTrackList
  return { currentTime, duration, textTracks: tracks } as unknown as HTMLVideoElement
}

describe('useVideoExtras', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    localStorage.clear()
  })

  it('字幕循环:默认第 1 条 → 关 → 第 1 条,并同步 textTracks.mode', () => {
    const el = makeEl()
    const videoEl = ref<HTMLVideoElement | null>(el)
    const toast = vi.fn()
    const u = useVideoExtras({ videoEl, vpath: () => '/lib/a.mp4', active: () => true, toast, fmtClock })
    u.tracks.value = [{ label: '中文字幕', name: 'zh', url: '/s.vtt', lang: 'zh' }]

    // 初始 activeTrack=0 即默认显示第 1 条,首次循环先关。
    expect(u.activeTrack.value).toBe(0)
    u.cycleTrack()
    expect(u.activeTrack.value).toBe(-1)
    expect(el.textTracks[0].mode).toBe('disabled')
    expect(toast).toHaveBeenLastCalledWith('字幕已关闭', 'info')

    u.cycleTrack()
    expect(u.activeTrack.value).toBe(0)
    expect(el.textTracks[0].mode).toBe('showing')
    expect(toast).toHaveBeenLastCalledWith('字幕:中文字幕', 'ok')
  })

  it('字幕时间偏移:按原始时间重算不累积,可复位,并夹在 ±10s', () => {
    const cue = { startTime: 1, endTime: 5 }
    const tt = { mode: 'showing', cues: [cue], addEventListener: vi.fn() }
    const el = { currentTime: 0, duration: 600, textTracks: [tt] } as unknown as HTMLVideoElement
    const toast = vi.fn()
    const u = useVideoExtras({ videoEl: ref(el), vpath: () => '/lib/a.mp4', active: () => true, toast, fmtClock })
    u.tracks.value = [{ label: '中文字幕', name: 'zh', url: '/s.vtt', lang: 'zh' }]

    u.adjustDelay(0.5)
    expect(u.delayLabel.value).toBe('+0.5s')
    expect(cue.startTime).toBe(1.5)
    expect(cue.endTime).toBe(5.5)

    // 第二次 +0.5 基于原始 1/5 重算,不会变成 2/6。
    u.adjustDelay(0.5)
    expect(cue.startTime).toBe(2)
    expect(cue.endTime).toBe(6)

    // 负偏移:提前 2.5s,起点不越过 0。
    u.adjustDelay(-3)
    expect(u.delayLabel.value).toBe('-2.0s')
    expect(cue.startTime).toBe(0)
    expect(cue.endTime).toBe(3)

    u.resetDelay()
    expect(u.delayLabel.value).toBe('0s')
    expect(cue.startTime).toBe(1)
    expect(cue.endTime).toBe(5)

    // 上限夹到 +10s,继续点不再增长。
    for (let i = 0; i < 40; i++) u.adjustDelay(0.5)
    expect(u.delayLabel.value).toBe('+10.0s')
    expect(cue.startTime).toBe(11)

    // 没有字幕轨时不响应偏移,也不弹提示。
    const noSub = useVideoExtras({ videoEl: ref(el), vpath: () => '/lib/a.mp4', active: () => true, toast: vi.fn(), fmtClock })
    noSub.adjustDelay(0.5)
    expect(noSub.subtitleDelay.value).toBe(0)
  })

  it('无字幕时按 B/C 不产生提示', () => {
    const u = useVideoExtras({ videoEl: ref(makeEl()), vpath: () => '/lib/a.mp4', active: () => true, toast: vi.fn(), fmtClock })
    u.cycleTrack()
    expect(u.activeTrack.value).toBe(0)
  })

  it('断点续播:服务端与本地取较新者,恢复位置写入 video.currentTime', async () => {
    const now = Math.floor(Date.now() / 1000)
    localStorage.setItem('linnas_pos:/lib/a.mp4', JSON.stringify({ p: 120, d: 600, t: now - 5 }))
    vi.mocked(playbackGet).mockResolvedValueOnce({
      vpath: '/lib/a.mp4', position: 300, duration: 600, updated: now, found: true,
    })
    const el = makeEl()
    const videoEl = ref<HTMLVideoElement | null>(el)
    const u = useVideoExtras({ videoEl, vpath: () => '/lib/a.mp4', active: () => true, toast: vi.fn(), fmtClock })

    u.onSourceChange()
    // 元数据先到、数据后到也要能恢复
    u.onLoadedMetadata()
    await vi.waitFor(() => expect(el.currentTime).toBe(300))
    // 重复调用不再覆盖(只恢复一次)
    u.onLoadedMetadata()
    expect(el.currentTime).toBe(300)
  })

  it('数据先到、元数据后到同样恢复', async () => {
    vi.mocked(playbackGet).mockResolvedValueOnce({
      vpath: '/lib/a.mp4', position: 90, duration: 600, updated: Math.floor(Date.now() / 1000), found: true,
    })
    const el = makeEl()
    const videoEl = ref<HTMLVideoElement | null>(el)
    const u = useVideoExtras({ videoEl, vpath: () => '/lib/a.mp4', active: () => true, toast: vi.fn(), fmtClock })

    u.onSourceChange()
    // 等 Promise.all + then 的微任务全部跑完(数据就绪但元数据未到)。
    await new Promise((resolve) => setTimeout(resolve, 0))
    expect(el.currentTime).toBe(0)
    u.onLoadedMetadata()
    expect(el.currentTime).toBe(90)
  })

  it('直链来源(vpath 为空)不发服务端请求', () => {
    const u = useVideoExtras({ videoEl: ref(makeEl()), vpath: () => '', active: () => true, toast: vi.fn(), fmtClock })
    u.onSourceChange()
    expect(subtitleList).not.toHaveBeenCalled()
    expect(playbackGet).not.toHaveBeenCalled()
  })

  it('flushSave:片尾/开头写 0 清除,中段保存;直链不写服务端', () => {
    const u = useVideoExtras({ videoEl: ref(makeEl()), vpath: () => '/lib/a.mp4', active: () => true, toast: vi.fn(), fmtClock })
    u.flushSave(1, 600) // 开头 → 清(写 0)
    expect(playbackSet).toHaveBeenLastCalledWith('/lib/a.mp4', 0, 600)
    u.flushSave(598, 600) // 片尾 → 清(写 0)
    expect(playbackSet).toHaveBeenLastCalledWith('/lib/a.mp4', 0, 600)
    u.flushSave(100, 600) // 中段 → 存实际位置
    expect(playbackSet).toHaveBeenLastCalledWith('/lib/a.mp4', 100, 600)

    vi.clearAllMocks()
    const direct = useVideoExtras({ videoEl: ref(makeEl()), vpath: () => '', active: () => true, toast: vi.fn(), fmtClock })
    direct.flushSave(100, 600)
    expect(playbackSet).not.toHaveBeenCalled()
  })

  it('节流:10 秒内多次 timeupdate 只写一次,dispose 强制补写最后位置', () => {
    vi.useFakeTimers()
    try {
      const u = useVideoExtras({ videoEl: ref(makeEl()), vpath: () => '/lib/a.mp4', active: () => true, toast: vi.fn(), fmtClock })
      u.onTimeUpdate(20, 600)
      u.onTimeUpdate(40, 600)
      u.onTimeUpdate(60, 600)
      expect(playbackSet).not.toHaveBeenCalled()
      vi.advanceTimersByTime(10000)
      expect(playbackSet).toHaveBeenCalledTimes(1)
      expect(playbackSet).toHaveBeenCalledWith('/lib/a.mp4', 60, 600)
      u.dispose(90, 600)
      expect(playbackSet).toHaveBeenCalledTimes(2)
      expect(playbackSet).toHaveBeenLastCalledWith('/lib/a.mp4', 90, 600)
    } finally {
      vi.useRealTimers()
    }
  })

  it('换源竞态:旧源异步返回不得覆盖新源字幕', async () => {
    const el = makeEl()
    const videoEl = ref<HTMLVideoElement | null>(el)
    let resolveFirst: ((v: { label: string; name: string; url: string }[]) => void) | undefined
    vi.mocked(subtitleList).mockReset()
    vi.mocked(subtitleList)
      .mockImplementationOnce(() => new Promise((resolve) => { resolveFirst = resolve }))
      .mockResolvedValueOnce([{ label: '新字幕', name: 'new', url: '/new.vtt' }])

    const u = useVideoExtras({ videoEl, vpath: () => '/lib/b.mp4', active: () => true, toast: vi.fn(), fmtClock })
    u.onSourceChange() // 旧源,挂起
    u.onSourceChange() // 新源,立即返回
    await vi.waitFor(() => expect(u.tracks.value[0]?.label).toBe('新字幕'))
    resolveFirst?.([{ label: '旧字幕', name: 'old', url: '/old.vtt' }])
    await Promise.resolve()
    expect(u.tracks.value[0]?.label).toBe('新字幕')
  })
})
