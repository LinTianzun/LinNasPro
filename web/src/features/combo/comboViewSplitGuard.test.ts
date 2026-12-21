import { existsSync, readFileSync } from 'node:fs'
import { describe, expect, it } from 'vitest'

/**
 * ComboView 拆出 useComboFlat / useComboDrag / useComboMorePop 的防回抄棘轮(2026-12-17,纯重构)。
 *
 * ComboView.vue 1674→1444 行:展平清单、拖拽排序、更多菜单三块各自成组合式。
 * 回抄(把实现搬回主文件)或拆坏(漏搬一个符号)都会触发下面的断言。
 */
describe('ComboView split guard: useComboFlat / useComboDrag / useComboMorePop', () => {
  const src = readFileSync(new URL('./ComboView.vue', import.meta.url), 'utf8')
  const flat = readFileSync(new URL('./useComboFlat.ts', import.meta.url), 'utf8')
  const drag = readFileSync(new URL('./useComboDrag.ts', import.meta.url), 'utf8')
  const more = readFileSync(new URL('./useComboMorePop.ts', import.meta.url), 'utf8')

  it('ComboView.vue 行数上限 1010(样式外移后 1005,只减不增)', () => {
    expect(src.split('\n').length).toBeLessThanOrEqual(1010)
  })

  it('ComboView 通过三个组合式取展平 / 拖拽 / 更多菜单', () => {
    expect(src).toContain("from './useComboFlat'")
    expect(src).toContain('useComboFlat({')
    expect(flat).toContain('export function useComboFlat')

    expect(src).toContain("from './useComboDrag'")
    expect(src).toContain('useComboDrag({')
    expect(drag).toContain('export function useComboDrag')

    expect(src).toContain("from './useComboMorePop'")
    expect(src).toContain('useComboMorePop({')
    expect(more).toContain('export function useComboMorePop')
  })

  it('useComboFlat 的关键符号都在 return 里', () => {
    for (const name of [
      'flatFiles',
      'flatLoading',
      'flatError',
      'flatKey',
      'loadFlat',
      'retryFlat',
      'invalidateFlat',
      'clearFlat',
    ]) {
      expect(flat).toMatch(new RegExp(`\\b${name}\\b`))
    }
  })

  it('useComboDrag 的关键符号都在 return 里', () => {
    for (const name of [
      'canReorder',
      'dragVPath',
      'onRowDragStart',
      'onRowDragOver',
      'onRowDrop',
      'onRowDragEnd',
    ]) {
      expect(drag).toMatch(new RegExp(`\\b${name}\\b`))
    }
  })

  it('useComboMorePop 的关键符号都在 return 里', () => {
    for (const name of ['moreOpen', 'morePopStyle', 'toggleMore', 'closeMore', 'runMore']) {
      expect(more).toMatch(new RegExp(`\\b${name}\\b`))
    }
  })

  it('ComboView 的 scoped 样式已外移到 comboView.css(防回抄)', () => {
    expect(src).toContain('<style scoped src="./comboView.css"></style>')
    expect(src).not.toContain('<style scoped>')
    expect(existsSync(new URL('./comboView.css', import.meta.url))).toBe(true)
  })

  it('ComboView 不得回抄展平实现', () => {
    expect(src).not.toContain('async function fetchFlatFromMedia')
    expect(src).not.toContain('async function fetchFlatFromLs')
    expect(src).not.toContain('function dedupeFlat')
    expect(src).not.toContain('const flatCache = new Map')
    expect(src).not.toContain('const FLAT_TYPES')
  })

  it('ComboView 不得回抄拖拽实现', () => {
    expect(src).not.toContain('function onRowDragStart')
    expect(src).not.toContain('function onRowDragOver')
    expect(src).not.toContain('async function onRowDrop')
    expect(src).not.toContain('const canReorder = computed')
  })

  it('ComboView 不得回抄更多菜单实现(document 监听归组合式管)', () => {
    expect(src).not.toContain('function onMoreDocDown')
    expect(src).not.toContain('function onMoreKey')
    expect(src).not.toContain('function placeMorePop')
    expect(src).not.toContain("document.addEventListener('pointerdown'")
    expect(src).not.toContain("document.removeEventListener('pointerdown'")
  })

  it('更多菜单的模板 ref 留在主文件本地声明(组合式只拿引用)', () => {
    expect(src).toContain('const moreBtn = ref<HTMLElement | null>(null)')
    expect(src).toContain('const morePop = ref<HTMLElement | null>(null)')
    expect(more).not.toContain('const moreBtn = ref')
    expect(more).not.toContain('const morePop = ref')
  })
})
