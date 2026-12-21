import { readFileSync } from 'node:fs'
import { describe, expect, it } from 'vitest'

/**
 * BrowseView 拆出 useBrowseTypeView 的防回抄棘轮(2026-12-17,纯重构)。
 *
 * BrowseView.vue 3735→3594 行,跨库「按类型」视图的 state/loadType/
 * onMainScrollWithTypeLoad/openTypeScope/键盘导航搬到 useBrowseTypeView.ts(202 行)。
 * 回抄或拆坏都会触发下面的断言。
 */
describe('BrowseView split guard: useBrowseTypeView', () => {
  const src = readFileSync(new URL('./BrowseView.vue', import.meta.url), 'utf8')
  const typeView = readFileSync(new URL('./useBrowseTypeView.ts', import.meta.url), 'utf8')

  it('BrowseView.vue 行数上限 2500(2026-12-21 再拆 useBrowseKeyboard 后 2465,只减不增)', () => {
    expect(src.split('\n').length).toBeLessThanOrEqual(2500)
  })

  it('BrowseView 通过 useBrowseTypeView 取跨库按类型视图,样式与聚合导航/路径跳转已外移', () => {
    expect(src).toContain("from './useBrowseTypeView'")
    expect(src).toContain('useBrowseTypeView({')
    expect(typeView).toContain('export function useBrowseTypeView')
    expect(src).toContain('<style scoped src="./browseView.css"></style>')
    expect(src).toContain("from './useBrowseAggNav'")
    expect(src).toContain('useBrowseAggNav({')
    expect(src).toContain("from './useBrowseJump'")
    expect(src).toContain('useBrowseJump({')
    expect(src).not.toContain('function setAggCursor')
    expect(src).not.toContain('function moveAggCursor')
    expect(src).not.toContain('function syncAggDetailQuery')
    expect(src).not.toContain('async function submitJump')
    expect(src).not.toContain('function openJump')
  })

  it('useBrowseTypeView 的关键符号都在 return 里', () => {
    for (const name of [
      'loadType',
      'clearTypeScrollLoad',
      'onMainScrollWithTypeLoad',
      'openTypeScope',
      'onTypeRowSelect',
      'activateTypeRow',
      'revealTypeRow',
      'typeNavEnabled',
      'ensureTypeRendered',
      'scrollTypeCursorIntoView',
      'setTypeCursor',
      'moveTypeCursor',
    ]) {
      expect(typeView).toMatch(new RegExp(`\\b${name}\\b`))
    }
  })

  it('BrowseView 不得回抄 loadType / typeScrollLoadTimer / typeNavEnabled', () => {
    expect(src).not.toContain('async function loadType')
    expect(src).not.toContain('let typeScrollLoadTimer')
    expect(src).not.toContain('function openTypeScope')
    expect(src).not.toContain('const typeNavEnabled')
  })
})

describe('BrowseView split guard: useBrowseKeyboard(第6批)', () => {
  const src = readFileSync(new URL('./BrowseView.vue', import.meta.url), 'utf8')
  const kb = readFileSync(new URL('./useBrowseKeyboard.ts', import.meta.url), 'utf8')

  it('目录键盘导航/Ctrl+L/排序切换已外移,不得回抄到 BrowseView', () => {
    expect(src).toContain("from './useBrowseKeyboard'")
    expect(src).toContain('useBrowseKeyboard({')
    expect(kb).toContain('export function useBrowseKeyboard')
    for (const fn of ['moveCursor', 'setCursorAt', 'cursorEntry', 'previewCursor', 'renameCursor', 'toggleSort']) {
      expect(src).not.toMatch(new RegExp(`(async )?function ${fn}\\b`))
    }
    expect(src).not.toContain('const navEnabled = computed')
    expect(src).not.toContain('useHotkeys(')
  })
})
