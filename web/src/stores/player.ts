// 播放器状态:播放列表(视频/音频)+ 当前索引;PlayerModal 全局渲染在 AppLayout。
import { defineStore } from 'pinia'

export interface PlayItem {
  path: string
  name: string
}

export const usePlayerStore = defineStore('player', {
  state: () => ({
    open: false,
    mode: 'video' as 'video' | 'audio',
    list: [] as PlayItem[],
    index: 0,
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
