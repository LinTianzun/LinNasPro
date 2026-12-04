// 轻提示(LnToastHost 渲染)。kinds:info / ok / err。
// 支持一个可选动作按钮:删除后「撤销」这类需要给用户一次反悔机会的场景用 toastAction()。
import { defineStore } from 'pinia'

export type ToastKind = 'info' | 'ok' | 'err'

export interface ToastAction {
  label: string
  run: () => void | Promise<void>
}

export interface ToastItem {
  id: number
  text: string
  kind: ToastKind
  action?: ToastAction
  /** 存在时长(ms),用于提示条底部进度条 */
  ttl?: number
}

let nextId = 1

export const useToastStore = defineStore('toast', {
  state: () => ({
    items: [] as ToastItem[],
  }),
  actions: {
    push(text: string, kind: ToastKind = 'info', ttlMs = 3200, action?: ToastAction) {
      const id = nextId++
      this.items.push({ id, text, kind, action, ttl: ttlMs })
      // 用 globalThis.setTimeout:浏览器与单测(node)环境都能跑
      globalThis.setTimeout(() => this.remove(id), ttlMs)
      return id
    },
    remove(id: number) {
      this.items = this.items.filter((t) => t.id !== id)
    },
    /** 执行某个提示上的动作,并立刻收回该提示(避免连点两次)。 */
    async runAction(id: number) {
      const item = this.items.find((t) => t.id === id)
      const action = item?.action
      this.remove(id)
      await action?.run()
    },
  },
})

/** 便捷函数:在任意组件/组合式函数里 toast('已保存', 'ok')。 */
export function toast(text: string, kind: ToastKind = 'info'): void {
  useToastStore().push(text, kind)
}

/**
 * 带动作按钮的轻提示(如「已删除 3 项 · 撤销」)。
 * 默认停留 6s:比普通提示长一些,给用户反应与点击的时间。
 */
export function toastAction(
  text: string,
  label: string,
  run: () => void | Promise<void>,
  kind: ToastKind = 'ok',
  ttlMs = 6000,
): void {
  useToastStore().push(text, kind, ttlMs, { label, run })
}
