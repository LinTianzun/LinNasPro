import { describe, expect, it } from 'vitest'
import { cursorRange, nextCursorIndex, virtualWindow, VIRTUAL_MIN } from './browseMath'

const list = { count: 1000, mode: 'list' as const, cols: 1, scrollTop: 0, viewH: 560, itemH: 54, virtualOn: true }

describe('virtualWindow', () => {
  it('小目录(virtualOn=false)退化为整段窗口,行为与全量渲染一致', () => {
    const w = virtualWindow({ ...list, count: 10, virtualOn: false })
    expect(w).toEqual({ startRow: 0, endRow: 10, startIndex: 0, endIndex: 10, padTop: 0, padBottom: 0 })
  })

  it('列表:首屏窗口含 overscan,上下占位撑起滚动高度', () => {
    const w = virtualWindow(list)
    // floor(0/54)-6 = -6 → 夹到 0;endRow = ceil(560/54)+6 = 17
    expect(w.startRow).toBe(0)
    expect(w.endRow).toBe(17)
    expect(w.startIndex).toBe(0)
    expect(w.endIndex).toBe(17)
    expect(w.padTop).toBe(0)
    expect(w.padBottom).toBe((Math.ceil(1000 / 1) - 17) * 54)
  })

  it('滚动中:窗口随 scrollTop 前移,占位补齐', () => {
    const w = virtualWindow({ ...list, scrollTop: 540 })
    // floor(540/54)-6 = 4; endRow = ceil(1100/54)+6 = 21+6 = 27
    expect(w.startRow).toBe(4)
    expect(w.startIndex).toBe(4)
    expect(w.padTop).toBe(4 * 54)
    expect(w.padBottom).toBe((1000 - w.endRow) * 54)
  })

  it('网格:行号×列数换算成条目区间', () => {
    const w = virtualWindow({ ...list, mode: 'grid', cols: 4, count: 1000 })
    // startRow=0 → startIndex=0; endRow=17 → endIndex=min(1000, 68)=68
    expect(w.startIndex).toBe(0)
    expect(w.endIndex).toBe(68)
    expect(w.padBottom).toBe((Math.ceil(1000 / 4) - 17) * 54)
  })

  it('滚到底:窗口夹在末行,不越界', () => {
    // 真实底部位移 = 总高 - 可视高 = 1000*54 - 560
    const w = virtualWindow({ ...list, scrollTop: 1000 * 54 - 560 })
    expect(w.startRow).toBeGreaterThanOrEqual(0)
    expect(w.endRow).toBe(1000)
    expect(w.endIndex).toBe(1000)
    expect(w.padBottom).toBe(0)
  })

  it('itemH 为 0(未测出行高)时 endRow 退回总数,避免除零', () => {
    const w = virtualWindow({ ...list, itemH: 0 })
    expect(w.endRow).toBe(1000)
    expect(w.endIndex).toBe(1000)
  })

  it('VIRTUAL_MIN 常量与视图启用阈值一致', () => {
    expect(VIRTUAL_MIN).toBe(120)
  })
})

describe('nextCursorIndex', () => {
  it('空列表返回 -1(调用方据此不动光标)', () => {
    expect(nextCursorIndex({ cursor: -1, delta: 1, count: 0 })).toBe(-1)
  })

  it('光标未落定时 ↓ 从首项起、↑ 也停在首项', () => {
    expect(nextCursorIndex({ cursor: -1, delta: 1, count: 5 })).toBe(0)
    expect(nextCursorIndex({ cursor: -1, delta: -1, count: 5 })).toBe(0)
  })

  it('落定后按 delta 移动并夹在 [0, count-1]', () => {
    expect(nextCursorIndex({ cursor: 2, delta: 1, count: 5 })).toBe(3)
    expect(nextCursorIndex({ cursor: 2, delta: 10, count: 5 })).toBe(4)
    expect(nextCursorIndex({ cursor: 2, delta: -10, count: 5 })).toBe(0)
    expect(nextCursorIndex({ cursor: 4, delta: 1, count: 5 })).toBe(4)
  })
})

describe('cursorRange', () => {
  it('anchor 未落定时以目标为锚,区间即自身', () => {
    expect(cursorRange(-1, 3)).toEqual({ from: 3, to: 3 })
  })

  it('正逆向都归一成 [min, max] 闭区间', () => {
    expect(cursorRange(2, 5)).toEqual({ from: 2, to: 5 })
    expect(cursorRange(5, 2)).toEqual({ from: 2, to: 5 })
  })
})
