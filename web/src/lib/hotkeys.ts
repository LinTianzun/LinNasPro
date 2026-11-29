// 键盘快捷键:解析 "ctrl+shift+arrowup" 这类描述并统一分发。
// 纯逻辑部分(parse/matches/isTypingTarget/createDispatcher)可在 Vitest 中直接测。
import { onBeforeUnmount, onMounted } from 'vue'

export interface HotkeySpec {
  key: string
  ctrl: boolean
  shift: boolean
  alt: boolean
  meta: boolean
}

export type HotkeyHandler = (e: KeyboardEvent) => void

/** 解析快捷键描述,如 "ctrl+a"、"shift+ArrowDown"、"?"、"Alt+ArrowLeft"。 */
export function parseHotkey(spec: string): HotkeySpec {
  const parts = spec
    .toLowerCase()
    .split('+')
    .map((p) => p.trim())
    .filter(Boolean)
  const key = parts.length > 0 ? parts[parts.length - 1] : ''
  return {
    key,
    ctrl: parts.includes('ctrl') || parts.includes('control'),
    shift: parts.includes('shift'),
    alt: parts.includes('alt') || parts.includes('option'),
    meta: parts.includes('meta') || parts.includes('cmd') || parts.includes('win'),
  }
}

function keyMatches(e: KeyboardEvent, want: string): boolean {
  const key = (e.key ?? '').toLowerCase()
  if (want === 'space') return key === ' ' || key === 'spacebar'
  return key === want
}

/** 键盘事件是否命中某条快捷键。符号键(如 ? )不强制 Shift,避免不同布局误判。 */
export function matchesHotkey(e: KeyboardEvent, spec: HotkeySpec): boolean {
  if (!keyMatches(e, spec.key)) return false
  if (spec.ctrl !== !!e.ctrlKey) return false
  if (spec.alt !== !!e.altKey) return false
  if (spec.meta !== !!e.metaKey) return false
  const symbol = spec.key.length === 1 && !/[a-z0-9]/.test(spec.key)
  if (!symbol && spec.shift !== !!e.shiftKey) return false
  return true
}

/** 焦点在输入框 / 文本域 / 下拉 / 可编辑区域时不拦截按键。 */
export function isTypingTarget(target: EventTarget | null): boolean {
  const el = target as HTMLElement | null
  if (!el || typeof el.tagName !== 'string') return false
  if (el.isContentEditable) return true
  return ['INPUT', 'TEXTAREA', 'SELECT'].includes(el.tagName)
}

/** 把 { 'ctrl+a': fn, ArrowDown: fn } 编译成一个返回是否命中的分发函数。 */
export function createHotkeyDispatcher(map: Record<string, HotkeyHandler>) {
  const entries = Object.entries(map).map(([spec, fn]) => [parseHotkey(spec), fn] as const)
  return (e: KeyboardEvent): boolean => {
    for (const [spec, fn] of entries) {
      if (!matchesHotkey(e, spec)) continue
      fn(e)
      return true
    }
    return false
  }
}

export interface UseHotkeysOptions {
  /** 返回 false 时整体忽略(如弹窗打开时)。 */
  enabled?: () => boolean
  /** true 时输入框内也生效(默认 false)。 */
  allowInInput?: boolean
}

/** 在组件挂载期间注册窗口级快捷键。 */
export function useHotkeys(
  map: Record<string, HotkeyHandler> | (() => Record<string, HotkeyHandler>),
  opts: UseHotkeysOptions = {},
) {
  function onKey(e: KeyboardEvent) {
    if (e.isComposing) return
    if (opts.enabled && !opts.enabled()) return
    if (!opts.allowInInput && isTypingTarget(e.target)) return
    const current = typeof map === 'function' ? map() : map
    const dispatch = createHotkeyDispatcher(current)
    if (dispatch(e)) e.preventDefault()
  }
  onMounted(() => window.addEventListener('keydown', onKey))
  onBeforeUnmount(() => window.removeEventListener('keydown', onKey))
}
