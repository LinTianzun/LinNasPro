// 音乐偏好:收藏(localStorage)+ 循环模式持久化。
import { defineStore } from 'pinia'
import type { LoopMode } from './player'

const LS_FAVS = 'linnas_music_favs'
const LS_LOOP = 'linnas_loop'
const LS_PLAYLISTS = 'linnas_music_playlists'

export interface Playlist {
  id: string
  name: string
  paths: string[]
}

function loadPlaylists(): Playlist[] {
  try {
    const raw = localStorage.getItem(LS_PLAYLISTS)
    if (!raw) return []
    const arr = JSON.parse(raw) as Playlist[]
    return Array.isArray(arr) ? arr.filter((p) => p && typeof p.id === 'string' && Array.isArray(p.paths)) : []
  } catch {
    return []
  }
}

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
    /** 自定义歌单(仅存本机浏览器) */
    playlists: loadPlaylists(),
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
    savePlaylists() {
      localStorage.setItem(LS_PLAYLISTS, JSON.stringify(this.playlists))
    },
    createPlaylist(name: string): Playlist | null {
      const n = name.trim()
      if (!n) return null
      const p: Playlist = { id: `pl_${Date.now().toString(36)}`, name: n, paths: [] }
      this.playlists.push(p)
      this.savePlaylists()
      return p
    },
    renamePlaylist(id: string, name: string) {
      const p = this.playlists.find((x) => x.id === id)
      if (!p || !name.trim()) return
      p.name = name.trim()
      this.savePlaylists()
    },
    deletePlaylist(id: string) {
      this.playlists = this.playlists.filter((x) => x.id !== id)
      this.savePlaylists()
    },
    /** 加入歌单(去重);返回是否实际新增。 */
    addToPlaylist(id: string, path: string): boolean {
      const p = this.playlists.find((x) => x.id === id)
      if (!p || p.paths.includes(path)) return false
      p.paths.push(path)
      this.savePlaylists()
      return true
    },
    removeFromPlaylist(id: string, path: string) {
      const p = this.playlists.find((x) => x.id === id)
      if (!p) return
      p.paths = p.paths.filter((x) => x !== path)
      this.savePlaylists()
    },
  },
})
