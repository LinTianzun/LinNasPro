// 媒体合集状态:当前账号的合集列表缓存 + 详情媒体缓存。
import { defineStore } from 'pinia'
import * as collApi from '@/api/modules/collection'
import type { Collection } from '@/api/modules/collection'
import type { IndexHit } from '@/api/modules/media'
import { sortByName } from '@/lib/naturalSort'

/** 老服务端/异常数据可能把空合集序列化成 entries:null,统一补齐成数组。 */
function normalize(c: Collection): Collection {
  return { ...c, entries: c.entries ?? [] }
}

export const useCollectionStore = defineStore('collection', {
  state: () => ({
    items: [] as Collection[],
    loading: false,
    /** key = `${id}:${type}` */
    mediaCache: {} as Record<string, IndexHit[]>,
  }),
  getters: {
    byId: (s) => (id: string) => s.items.find((c) => c.id === id),
  },
  actions: {
    async load() {
      this.loading = true
      try {
        const res = await collApi.collectionsList()
        this.items = res.items.map(normalize)
      } finally {
        this.loading = false
      }
    },
    async create(name: string) {
      const c = normalize(await collApi.collectionCreate(name))
      this.items = [c, ...this.items]
      return c
    },
    async rename(id: string, name: string) {
      const c = normalize(await collApi.collectionRename(id, name))
      this.items = this.items.map((x) => (x.id === id ? c : x))
      return c
    },
    async remove(id: string) {
      await collApi.collectionDelete(id)
      this.items = this.items.filter((x) => x.id !== id)
      this.invalidateMedia(id)
    },
    async addEntries(id: string, vpaths: string[]) {
      const c = normalize(await collApi.collectionAddEntries(id, vpaths))
      this.items = this.items.map((x) => (x.id === id ? c : x))
      this.invalidateMedia(id)
      return c
    },
    async removeEntries(id: string, vpaths: string[]) {
      const c = normalize(await collApi.collectionRemoveEntries(id, vpaths))
      this.items = this.items.map((x) => (x.id === id ? c : x))
      this.invalidateMedia(id)
      return c
    },
    async media(id: string, type: 'video' | 'image' | 'audio' = 'video', opts: { sort?: 'name' | 'mtime' | 'size'; limit?: number } = {}) {
      const key = `${id}:${type}`
      const cached = this.mediaCache[key]
      if (cached) return cached
      // 服务端按路径/索引顺序返回,这里统一按名称自然排序,避免「选集」跳集。
      const hits = sortByName(await collApi.collectionMedia(id, type, opts))
      this.mediaCache[key] = hits
      return hits
    },
    invalidateMedia(id?: string) {
      if (id) {
        for (const k of Object.keys(this.mediaCache)) {
          if (k.startsWith(id + ':')) delete this.mediaCache[k]
        }
      } else {
        this.mediaCache = {}
      }
    },
  },
})
