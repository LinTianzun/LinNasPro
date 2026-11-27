// 音乐偏好:收藏(localStorage)+ 循环模式持久化。
import { defineStore } from 'pinia'
import type { LoopMode } from './player'

const LS_FAVS = 'linnas_music_favs'
const LS_LOOP = 'linnas_loop'

function loadFavs(): Set<string> {
  try {
    const raw = localStorage.getItem(LS_FAVS)
    if (raw) return new Set(JSON.parse(raw) as string[])
  } catch {
    /* 忽略损坏数据 */
  }
  return new Set()
}

function loadLoop(): LoopMode {
  const v = localStorage.getItem(LS_LOOP)
  return v === 'one' || v === 'random' || v === 'list' ? v : 'list'
}

export const useMusicStore = defineStore('music', {
  state: () => ({
    favs: loadFavs(),
    loop: loadLoop(),
    /** 只显示收藏 */
    favOnly: false,
  }),
  actions: {
    toggleFav(path: string) {
      if (this.favs.has(path)) this.favs.delete(path)
      else this.favs.add(path)
      localStorage.setItem(LS_FAVS, JSON.stringify(Array.from(this.favs)))
    },
    isFav(path: string): boolean {
      return this.favs.has(path)
    },
    setLoop(m: LoopMode) {
      this.loop = m
      localStorage.setItem(LS_LOOP, m)
      // 同步给播放器(单一事实源在 player,这里负责持久化入口)
    },
  },
})
