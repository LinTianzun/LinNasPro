import { existsSync, readFileSync } from 'node:fs'
import { describe, expect, it } from 'vitest'

/**
 * StorageOverviewTab 拆出 useStorageOverviewBreakdown / useStorageOverviewStale 的防回抄棘轮
 * (2026-12-17,纯重构)。
 *
 * StorageOverviewTab.vue 2215→2090 行:「空间构成(按目录 / 按类型 + 二级下钻)」与
 * 「长期未访问(>1 年未修改)预览」两块卡片的状态、取数与计算搬到两个组合式。
 * 回抄或拆坏都会触发下面的断言。
 */
describe('StorageOverviewTab split guard: breakdown / stale', () => {
  const src = readFileSync(new URL('./StorageOverviewTab.vue', import.meta.url), 'utf8')
  const breakdown = readFileSync(new URL('./useStorageOverviewBreakdown.ts', import.meta.url), 'utf8')
  const stale = readFileSync(new URL('./useStorageOverviewStale.ts', import.meta.url), 'utf8')

  it('StorageOverviewTab.vue 行数上限 1150(样式外移后 1142,只减不增)', () => {
    expect(src.split('\n').length).toBeLessThanOrEqual(1150)
  })

  it('StorageOverviewTab 通过两个组合式取空间构成与长期未访问状态', () => {
    expect(src).toContain("from './useStorageOverviewBreakdown'")
    expect(src).toContain("from './useStorageOverviewStale'")
    expect(src).toContain('useStorageOverviewBreakdown({')
    expect(src).toContain('useStorageOverviewStale({')
    expect(breakdown).toContain('export function useStorageOverviewBreakdown')
    expect(stale).toContain('export function useStorageOverviewStale')
  })

  it('useStorageOverviewBreakdown 的关键符号都在 return 里', () => {
    for (const name of [
      'breakGroup',
      'breakdown',
      'breakdownLoading',
      'breakRows',
      'breakRest',
      'loadBreakdown',
      'toggleDir',
      'onBreakRow',
    ]) {
      expect(breakdown).toMatch(new RegExp(`\\b${name}\\b`))
    }
  })

  it('useStorageOverviewStale 的关键符号都在 return 里', () => {
    for (const name of [
      'stalePreview',
      'staleLoading',
      'staleItems',
      'loadStalePreview',
      'staleThumb',
      'staleHasThumb',
      'openStale',
      'gotoStaleList',
    ]) {
      expect(stale).toMatch(new RegExp(`\\b${name}\\b`))
    }
  })

  it('StorageOverviewTab 的 scoped 样式已外移到 storageOverviewTab.css(防回抄)', () => {
    expect(src).toContain('<style scoped src="./storageOverviewTab.css"></style>')
    expect(src).not.toContain('<style scoped>')
    expect(existsSync(new URL('./storageOverviewTab.css', import.meta.url))).toBe(true)
  })

  it('StorageOverviewTab 不得回抄空间构成 / 长期未访问的实现', () => {
    expect(src).not.toContain('const KIND_META')
    expect(src).not.toContain('async function loadBreakdown')
    expect(src).not.toContain('async function toggleDir')
    expect(src).not.toContain('const breakRows = computed')
    expect(src).not.toContain('async function loadStalePreview')
    expect(src).not.toContain('function staleThumb')
    expect(src).not.toContain('function openStale')
    expect(src).not.toContain('const STALE_DAYS')
  })
})
