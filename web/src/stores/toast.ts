// 轻提示(LnToastHost 渲染)。kinds:info / ok / err。
import { defineStore } from 'pinia'

export type ToastKind = 'info' | 'ok' | 'err'

export interface ToastItem {
  id: number
  text: string
  kind: ToastKind
}

let nextId = 1

export const useToastStore = defineStore('toast', {
  state: () => ({
    items: [] as ToastItem[],
  }),
  actions: {
    push(text: string, kind: ToastKind = 'info', ttlMs = 3200) {
      const id = nextId++
      this.items.push({ id, text, kind })
      window.setTimeout(() => this.remove(id), ttlMs)
    },
    remove(id: number) {
      this.items = this.items.filter((t) => t.id !== id)
    },
  },
})

/** 便捷函数:在任意组件/组合式函数里 toast('已保存', 'ok')。 */
export function toast(text: string, kind: ToastKind = 'info'): void {
  useToastStore().push(text, kind)
}
