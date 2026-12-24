// 收藏夹(收藏分组)状态:服务端 favfolders.json,按账号隔离。
// 与「我的收藏」同一体系:收藏是平铺清单,收藏夹是用户自建的分组。
import { defineStore } from 'pinia'
import * as favApi from '@/api/modules/favorites'
import type { FavFolder, FolderEntryMeta } from '@/api/modules/favorites'

export const useFavFolderStore = defineStore('favfolder', {
  state: () => ({
    items: [] as FavFolder[],
    loading: false,
  }),
  getters: {
    byId: (s) => (id: string) => s.items.find((f) => f.id === id),
    /** 某个 vpath 是否已在某个收藏夹里(用于「加入收藏夹」按钮态)。 */
    contains: (s) => (vpath: string) => s.items.some((f) => f.entries.some((e) => e.vpath === vpath)),
  },
  actions: {
    async load() {
      this.loading = true
      try {
        this.items = await favApi.favFoldersList()
      } finally {
        this.loading = false
      }
    },
    async create(name: string) {
      const f = await favApi.favFoldersCreate(name)
      this.items = [f, ...this.items]
      return f
    },
    async rename(id: string, name: string) {
      const f = await favApi.favFoldersRename(id, name)
      this.items = this.items.map((x) => (x.id === id ? f : x))
      return f
    },
    async remove(id: string) {
      await favApi.favFoldersDelete(id)
      this.items = this.items.filter((x) => x.id !== id)
    },
    async addEntries(id: string, vpaths: string[]) {
      const f = await favApi.favFoldersAdd(id, vpaths)
      this.items = this.items.map((x) => (x.id === id ? f : x))
      return f
    },
    async removeEntries(id: string, vpaths: string[]) {
      const f = await favApi.favFoldersRemove(id, vpaths)
      this.items = this.items.map((x) => (x.id === id ? f : x))
      return f
    },
    async moveEntries(fromId: string, toId: string, vpaths: string[]) {
      const r = await favApi.favFoldersMove(fromId, toId, vpaths)
      this.items = this.items.map((x) => {
        if (x.id === fromId) return { ...r.from, count: r.from.entries?.length ?? 0 }
        if (x.id === toId) return { ...r.to, count: r.to.entries?.length ?? 0 }
        return x
      })
      return r
    },
    /** 打开收藏夹:取条目元信息(不缓存,文件可能被移动)。 */
    entries(id: string): Promise<{ id: string; name: string; entries: FolderEntryMeta[] }> {
      return favApi.favFoldersEntries(id)
    },
  },
})
