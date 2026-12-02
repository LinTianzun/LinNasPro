// 统一确认框:替代原生 confirm()(阻断渲染、无法主题化、无键盘/读屏友好)。
// 用法:if (!(await askConfirm('标题\n补充说明'))) return
import { reactive } from 'vue'

export interface ConfirmOptions {
  title: string
  text?: string
  confirmText?: string
  cancelText?: string
  /** 危险操作(默认 true:删除/移除类都是危险的) */
  danger?: boolean
}

interface ConfirmState {
  open: boolean
  title: string
  text: string
  confirmText: string
  cancelText: string
  danger: boolean
  resolve: ((v: boolean) => void) | null
}

export const confirmState = reactive<ConfirmState>({
  open: false,
  title: '',
  text: '',
  confirmText: '确定',
  cancelText: '取消',
  danger: true,
  resolve: null,
})

export function askConfirm(input: string | ConfirmOptions): Promise<boolean> {
  const opts: ConfirmOptions =
    typeof input === 'string'
      ? { title: input.split('\n')[0], text: input.split('\n').slice(1).join('\n') }
      : input
  confirmState.resolve?.(false)
  confirmState.open = true
  confirmState.title = opts.title
  confirmState.text = opts.text ?? ''
  confirmState.confirmText = opts.confirmText ?? '确定'
  confirmState.cancelText = opts.cancelText ?? '取消'
  confirmState.danger = opts.danger ?? true
  return new Promise<boolean>((resolve) => {
    confirmState.resolve = resolve
  })
}

export function settleConfirm(ok: boolean): void {
  confirmState.open = false
  const r = confirmState.resolve
  confirmState.resolve = null
  r?.(ok)
}
