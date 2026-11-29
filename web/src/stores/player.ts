// 播放器状态:播放列表(视频/音频)+ 当前索引 + 循环模式 + 睡眠定时 + 最小化(迷你播放器)。
import { defineStore } from 'pinia'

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
    close() {
      this.open = false
      this.minimized = false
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
