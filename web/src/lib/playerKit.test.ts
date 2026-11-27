// @vitest-environment jsdom
import { describe, expect, it } from 'vitest'
import { loadLocalPos, resumePosition, saveLocalPos, shouldClear, shouldSave } from './playerKit'

describe('shouldSave', () => {
  it('播放不足 10 秒不保存', () => {
    expect(shouldSave(5, 600)).toBe(false)
  })
  it('距结尾不足 30 秒不保存', () => {
    expect(shouldSave(590, 600)).toBe(false)
  })
  it('正常中段保存', () => {
    expect(shouldSave(120, 600)).toBe(true)
  })
  it('时长未知不保存', () => {
    expect(shouldSave(120, 0)).toBe(false)
  })
})

describe('shouldClear', () => {
  it('开头重看不保存并清除', () => {
    expect(shouldClear(2, 600)).toBe(true)
  })
  it('看完了清除', () => {
    expect(shouldClear(599, 600)).toBe(true)
  })
  it('中段不清除', () => {
    expect(shouldClear(300, 600)).toBe(false)
  })
})

describe('resumePosition', () => {
  it('取较新的一方', () => {
    const local = { position: 100, duration: 600, updated: 100 }
    const remote = { position: 200, duration: 600, updated: 200 }
    expect(resumePosition(local, remote, 600)).toBe(200)
    expect(resumePosition({ ...local, updated: 300 }, remote, 600)).toBe(100)
  })
  it('不足 5 秒不恢复', () => {
    expect(resumePosition({ position: 3, duration: 600, updated: 1 }, null, 600)).toBe(0)
  })
  it('接近结尾不恢复', () => {
    expect(resumePosition({ position: 598, duration: 600, updated: 1 }, null, 600)).toBe(0)
  })
})

describe('本地进度存取', () => {
  it('保存后可读取并清除', () => {
    saveLocalPos('/lib1/a.mp4', 120, 600)
    const r = loadLocalPos('/lib1/a.mp4')
    expect(r?.position).toBe(120)
    expect((r?.updated ?? 0)).toBeGreaterThan(0)
    saveLocalPos('/lib1/a.mp4', 599, 600) // 看完 → 清除
    expect(loadLocalPos('/lib1/a.mp4')).toBeNull()
  })
})
