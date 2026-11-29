import { describe, expect, it, vi } from 'vitest'
import { createHotkeyDispatcher, isTypingTarget, matchesHotkey, parseHotkey } from './hotkeys'

function key(k: string, mods: Partial<KeyboardEvent> = {}): KeyboardEvent {
  return {
    key: k,
    ctrlKey: false,
    shiftKey: false,
    altKey: false,
    metaKey: false,
    ...mods,
  } as KeyboardEvent
}

describe('parseHotkey', () => {
  it('解析组合键与别名', () => {
    expect(parseHotkey('Ctrl+Shift+ArrowUp')).toMatchObject({
      key: 'arrowup',
      ctrl: true,
      shift: true,
      alt: false,
    })
    expect(parseHotkey('Alt+ArrowLeft').alt).toBe(true)
    expect(parseHotkey('cmd+k').meta).toBe(true)
  })
})

describe('matchesHotkey', () => {
  it('精确匹配修饰键', () => {
    const spec = parseHotkey('ctrl+a')
    expect(matchesHotkey(key('a', { ctrlKey: true }), spec)).toBe(true)
    expect(matchesHotkey(key('a'), spec)).toBe(false)
    expect(matchesHotkey(key('a', { ctrlKey: true, shiftKey: true }), spec)).toBe(false)
  })

  it('空格键的两种 key 名称都识别', () => {
    const spec = parseHotkey('space')
    expect(matchesHotkey(key(' '), spec)).toBe(true)
    expect(matchesHotkey(key('Spacebar'), spec)).toBe(true)
  })

  it('符号键不强制 Shift(? 通常需要 Shift 才能输入)', () => {
    const spec = parseHotkey('?')
    expect(matchesHotkey(key('?', { shiftKey: true }), spec)).toBe(true)
    expect(matchesHotkey(key('?'), spec)).toBe(true)
  })
})

describe('isTypingTarget', () => {
  it('输入类元素返回 true', () => {
    expect(isTypingTarget({ tagName: 'INPUT' } as unknown as EventTarget)).toBe(true)
    expect(isTypingTarget({ tagName: 'TEXTAREA' } as unknown as EventTarget)).toBe(true)
    expect(isTypingTarget({ tagName: 'DIV' } as unknown as EventTarget)).toBe(false)
    expect(isTypingTarget(null)).toBe(false)
  })
})

describe('createHotkeyDispatcher', () => {
  it('按注册顺序分发并返回命中结果', () => {
    const down = vi.fn()
    const shiftDown = vi.fn()
    const dispatch = createHotkeyDispatcher({
      ArrowDown: down,
      'shift+ArrowDown': shiftDown,
    })
    expect(dispatch(key('ArrowDown'))).toBe(true)
    expect(down).toHaveBeenCalledTimes(1)
    expect(dispatch(key('ArrowDown', { shiftKey: true }))).toBe(true)
    expect(shiftDown).toHaveBeenCalledTimes(1)
    expect(dispatch(key('x'))).toBe(false)
  })
})
