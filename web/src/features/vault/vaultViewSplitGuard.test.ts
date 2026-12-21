import { readFileSync } from 'node:fs'
import { describe, expect, it } from 'vitest'

/**
 * VaultView 拆出 useVaultFlat 的防回抄棘轮(2026-12-17,纯重构)。
 *
 * VaultView.vue 3975→3841 行,平铺清单的 state/loadFlat/walkVault/kindCounts/dirCount/
 * relDir/onFlatScroll 搬到 useVaultFlat.ts(183 行)。回抄或拆坏都会触发下面的断言。
 */
describe('VaultView split guard: useVaultFlat', () => {
  const src = readFileSync(new URL('./VaultView.vue', import.meta.url), 'utf8')
  const flat = readFileSync(new URL('./useVaultFlat.ts', import.meta.url), 'utf8')

  it('VaultView.vue 行数上限 2400(2026-12-21 再拆 useVaultKeyboard/useVaultSession 后 2366,只减不增)', () => {
    expect(src.split('\n').length).toBeLessThanOrEqual(2400)
  })

  it('VaultView 通过 useVaultFlat / useVaultRoots 取状态,样式外移到 vaultView.css', () => {
    expect(src).toContain("from './useVaultFlat'")
    expect(src).toContain('useVaultFlat({ vault, scope, flatError })')
    expect(flat).toContain('export function useVaultFlat')
    expect(src).toContain("from './useVaultRoots'")
    expect(src).toContain('useVaultRoots({')
    expect(src).toContain('<style scoped src="./vaultView.css"></style>')
    const roots = readFileSync(new URL('./useVaultRoots.ts', import.meta.url), 'utf8')
    for (const name of ['loadRoots', 'loadRoots', 'rootDir', 'selectRoot', 'pickRoot', 'moveRootSelection', 'rootUsageText', 'rootPct', 'isRootOverview']) {
      expect(roots).toMatch(new RegExp(`\\b${name}\\b`))
    }
    for (const fn of ['loadRoots', 'rootDir', 'selectRoot', 'pickRoot', 'moveRootSelection', 'rootUsageText', 'rootPct']) {
      expect(src).not.toMatch(new RegExp(`(async )?function ${fn}\\b`))
    }
  })

  it('useVaultFlat 的关键符号都在 return 里', () => {
    for (const name of [
      'flat',
      'serverFlat',
      'flatLoading',
      'flatLoadingMore',
      'flatTotal',
      'flatOffset',
      'flatCounts',
      'kindCounts',
      'dirCount',
      'relDir',
      'onFlatScroll',
      'loadFlat',
      'walkVault',
      'inSeries',
      'vaultQuery',
    ]) {
      expect(flat).toMatch(new RegExp(`\\b${name}\\b`))
    }
  })

  it('VaultView 不得回抄 loadFlat / flatSeq / flatPageSize', () => {
    expect(src).not.toContain('async function loadFlat')
    expect(src).not.toContain('let flatSeq')
    expect(src).not.toContain('const flatPageSize')
    expect(src).not.toContain('const serverFlat = ref')
  })
})

describe('VaultView split guard: useVaultKeyboard / useVaultSession(第6批)', () => {
  const src = readFileSync(new URL('./VaultView.vue', import.meta.url), 'utf8')
  const kb = readFileSync(new URL('./useVaultKeyboard.ts', import.meta.url), 'utf8')
  const session = readFileSync(new URL('./useVaultSession.ts', import.meta.url), 'utf8')

  it('键盘导航与会话操作已外移,不得回抄到 VaultView', () => {
    expect(src).toContain("from './useVaultKeyboard'")
    expect(src).toContain('useVaultKeyboard({')
    expect(src).toContain("from './useVaultSession'")
    expect(src).toContain('useVaultSession({')
    expect(kb).toContain('export function useVaultKeyboard')
    expect(session).toContain('export function useVaultSession')
    for (const fn of ['moveVaultCursor', 'vaultGoUp', 'vaultNavBack', 'doSetup', 'doUnlock', 'doChpw', 'startMigrate', 'doMigrate', 'doMkdir', 'doDelete']) {
      expect(src).not.toMatch(new RegExp(`(async )?function ${fn}\\b`))
    }
    expect(src).not.toContain('const vaultNavEnabled')
    expect(src).not.toContain('const rootNavEnabled')
    expect(src).not.toContain('useHotkeys(')
  })
})
