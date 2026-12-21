import { existsSync, readFileSync } from 'node:fs'
import { describe, expect, it } from 'vitest'

/**
 * MediaView 拆出 useMediaDupInfo 的防回抄棘轮(2026-12-17,纯重构)。
 *
 * MediaView.vue 2599→2549 行:重复照片 / 媒体信息两个弹窗的 state、
 * 轮询与请求搬到 useMediaDupInfo.ts。回抄或拆坏都会触发下面的断言。
 */
describe('MediaView split guard: useMediaDupInfo', () => {
  const src = readFileSync(new URL('./MediaView.vue', import.meta.url), 'utf8')
  const dupInfo = readFileSync(new URL('./useMediaDupInfo.ts', import.meta.url), 'utf8')

  it('MediaView.vue 行数上限 1525(样式外移后 1518,只减不增)', () => {
    expect(src.split('\n').length).toBeLessThanOrEqual(1525)
  })

  it('MediaView 通过 useMediaDupInfo 取重复照片 / 媒体信息弹窗状态', () => {
    expect(src).toContain("from './useMediaDupInfo'")
    expect(src).toContain('useMediaDupInfo({ lib })')
    expect(dupInfo).toContain('export function useMediaDupInfo')
  })

  it('useMediaDupInfo 的关键符号都在 return 里', () => {
    for (const name of [
      'dupOpen',
      'dupBusy',
      'dup',
      'dupGroups',
      'dupPct',
      'dupWaste',
      'openDuplicates',
      'pollDup',
      'infoOpen',
      'infoBusy',
      'infoData',
      'showInfo',
      'disposeDupInfo',
    ]) {
      expect(dupInfo).toMatch(new RegExp(`\\b${name}\\b`))
    }
  })

  it('MediaView 的 scoped 样式已外移到 mediaView.css(防回抄)', () => {
    expect(src).toContain('<style scoped src="./mediaView.css"></style>')
    expect(src).not.toContain('<style scoped>')
    expect(existsSync(new URL('./mediaView.css', import.meta.url))).toBe(true)
  })

  it('MediaView 不得回抄 openDuplicates / dupTimer / showInfo', () => {
    expect(src).not.toContain('async function openDuplicates')
    expect(src).not.toContain('let dupTimer = 0')
    expect(src).not.toContain('async function showInfo')
    expect(src).not.toContain('const dupGroups = computed')
  })
})
