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
/** 每条提示的自动收起定时器:更新文案时重置,避免旧定时器提前收走新文案。 */
const toastTimers = new Map<number, ReturnType<typeof globalThis.setTimeout>>()

function scheduleToastRemove(store: { remove: (id: number) => void }, id: number, ttlMs: number) {
  const prev = toastTimers.get(id)
  if (prev !== undefined) globalThis.clearTimeout(prev)
  toastTimers.set(
    id,
    globalThis.setTimeout(() => {
      toastTimers.delete(id)
      store.remove(id)
    }, ttlMs),
  )
}

export const useToastStore = defineStore('toast', {
  state: () => ({
    items: [] as ToastItem[],
  }),
  actions: {
    push(text: string, kind: ToastKind = 'info', ttlMs = 3200, action?: ToastAction) {
      const id = nextId++
      this.items.push({ id, text, kind, action, ttl: ttlMs })
      // 用 globalThis.setTimeout:浏览器与单测(node)环境都能跑
      scheduleToastRemove(this, id, ttlMs)
      return id
    },
    /** 原地更新一条提示的文案与停留时长(如导出进度),已不存在的 id 忽略。 */
    update(id: number, text: string, ttlMs?: number) {
      const item = this.items.find((t) => t.id === id)
      if (!item) return
      item.text = text
      const next = ttlMs ?? item.ttl ?? 3200
      item.ttl = next
      scheduleToastRemove(this, id, next)
    },
    remove(id: number) {
      const timer = toastTimers.get(id)
      if (timer !== undefined) {
        globalThis.clearTimeout(timer)
        toastTimers.delete(id)
      }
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
