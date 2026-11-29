// 播放器状态:播放列表(视频/音频)+ 当前索引 + 循环模式 + 睡眠定时 + 最小化(迷你播放器)+ 浮窗。
import { defineStore } from 'pinia'

// 浮窗矩形:默认右下角,最小 320×180,持久化到 localStorage。
const FLOAT_KEY = 'player.floatRect'
const FLOAT_MIN = { w: 320, h: 180 }
function defaultFloatRect() {
  const vw = typeof window !== 'undefined' ? window.innerWidth : 1280
  const vh = typeof window !== 'undefined' ? window.innerHeight : 720
  const w = Math.min(560, Math.max(FLOAT_MIN.w, Math.round(vw * 0.32)))
  const h = Math.max(FLOAT_MIN.h, Math.round((w * 9) / 16))
  return { x: Math.max(0, vw - w - 24), y: Math.max(0, vh - h - 80), w, h }
}
function loadFloatRect() {
  try {
    const raw = localStorage.getItem(FLOAT_KEY)
    if (raw) {
      const r = JSON.parse(raw)
      const d = defaultFloatRect()
      return {
        x: typeof r.x === 'number' ? r.x : d.x,
        y: typeof r.y === 'number' ? r.y : d.y,
        w: typeof r.w === 'number' ? Math.max(FLOAT_MIN.w, r.w) : d.w,
        h: typeof r.h === 'number' ? Math.max(FLOAT_MIN.h, r.h) : d.h,
      }
    }
  } catch {
    /* 隐私模式 / 损坏数据忽略 */
  }
  return defaultFloatRect()
}

export interface PlayItem {
  path: string
  name: string
  /** 直链地址(保险箱等非虚拟路径使用);设置后不再拼接 /api/stream。 */
  src?: string
  /** 下载直链(默认为 path 对应的 /api/raw?dl=1)。 */
  download?: string
  /** 自定义缩略图地址(用于选集 / 列表)。 */
  thumb?: string
}

export type LoopMode = 'list' | 'one' | 'random'

export const usePlayerStore = defineStore('player', {
  state: () => ({
    open: false,
    mode: 'video' as 'video' | 'audio',
    list: [] as PlayItem[],
    index: 0,
    /** 列表播放 / 单曲循环 / 随机播放(与 Android 音乐三态一致) */
    loop: 'list' as LoopMode,
    /** 最小化:面板隐藏但继续播放,由 MiniPlayer 接管 */
    minimized: false,
    /** 睡眠定时:到点暂停(unix 毫秒,0 = 未设置) */
    sleepAt: 0,
    /** 迷你播放器命令令牌:MiniPlayer 递增,PlayerModal 监听执行播放/暂停 */
    toggleTick: 0,
    /** 播放状态令牌:PlayerModal 在 play/pause 时递增,MiniPlayer 读取显示 */
    playingTick: 0,
    /** 浮窗模式:可拖动 / 缩放的小窗,视频继续播放(与 minimized 互斥显示) */
    floating: false,
    floatRect: loadFloatRect(),
  }),
  getters: {
    current: (s) => s.list[s.index] ?? null,
    hasNext: (s) => s.index < s.list.length - 1,
    hasPrev: (s) => s.index > 0,
  },
  actions: {
    /** 打开播放:list 为媒体文件列表,index 为从哪个开始。kind 决定 audio/video 形态。 */
    play(list: PlayItem[], index: number, kind: 'video' | 'audio' = 'video') {
      if (list.length === 0) return
      this.list = list
      this.index = Math.max(0, Math.min(index, list.length - 1))
      this.mode = kind
      this.open = true
      // 音频走内嵌卡 + 迷你播放器(对齐原版),不再弹全屏 modal;视频仍弹全屏。
      this.minimized = kind === 'audio'
    },
    /** 单曲循环时的重播信号(PopModal 监听) */
    replayTick: 0,
    next(): boolean {
      if (!this.hasNext) return false
      this.index++
      return true
    },
    prev(): boolean {
      if (!this.hasPrev) return false
      this.index--
      return true
    },
    /** 依循环模式推进;返回是否切换了曲目 */
    advance(): 'next' | 'replay' | 'stop' {
      if (this.loop === 'one') {
        this.replayTick++
        return 'replay'
      }
      if (this.loop === 'random' && this.list.length > 1) {
        let n = this.index
        while (n === this.index) n = Math.floor(Math.random() * this.list.length)
        this.index = n
        return 'next'
      }
      return this.next() ? 'next' : 'stop'
    },
    minimize() {
      this.minimized = true
    },
    expand() {
      this.minimized = false
    },
    /** 切换浮窗 / 全屏:进入浮窗时退出最小化,浮窗中再次调用恢复全屏。 */
    toggleFloating() {
      if (this.floating) {
        this.floating = false
        return
      }
      this.minimized = false
      this.floating = true
    },
    /** 更新浮窗矩形(自动夹取到视口内 + 最小尺寸),并持久化。 */
    setFloatRect(r: { x?: number; y?: number; w?: number; h?: number }) {
      const cur = this.floatRect
      const vw = typeof window !== 'undefined' ? window.innerWidth : 1280
      const vh = typeof window !== 'undefined' ? window.innerHeight : 720
      const next = {
        x: r.x ?? cur.x,
        y: r.y ?? cur.y,
        w: r.w ?? cur.w,
        h: r.h ?? cur.h,
      }
      next.w = Math.max(FLOAT_MIN.w, Math.min(next.w, vw - 8))
      next.h = Math.max(FLOAT_MIN.h, Math.min(next.h, vh - 8))
      next.x = Math.max(0, Math.min(next.x, vw - next.w))
      next.y = Math.max(0, Math.min(next.y, vh - next.h))
      this.floatRect = next
      try {
        localStorage.setItem(FLOAT_KEY, JSON.stringify(next))
      } catch {
        /* 忽略 */
      }
    },
    close() {
      this.open = false
      this.minimized = false
      this.floating = false
      this.sleepAt = 0
      this.list = []
      this.index = 0
    },
  },
})

// 图片浏览器状态
export const useImageViewerStore = defineStore('imageviewer', {
  state: () => ({
    open: false,
    list: [] as PlayItem[],
    index: 0,
  }),
  getters: {
    current: (s) => s.list[s.index] ?? null,
    hasNext: (s) => s.index < s.list.length - 1,
    hasPrev: (s) => s.index > 0,
  },
  actions: {
    show(list: PlayItem[], index: number) {
      if (list.length === 0) return
      this.list = list
      this.index = Math.max(0, Math.min(index, list.length - 1))
      this.open = true
    },
    next(): boolean {
      if (!this.hasNext) return false
      this.index++
      return true
    },
    prev(): boolean {
      if (!this.hasPrev) return false
      this.index--
      return true
    },
    close() {
      this.open = false
      this.list = []
      this.index = 0
    },
  },
})
