import { readFileSync } from 'node:fs'
import { describe, expect, it } from 'vitest'

/** PlayerModal 进度条悬停预览抽出的防回抄棘轮(第6批,纯重构)。 */
describe('PlayerModal split guard: usePlayerSeekPreview', () => {
  const src = readFileSync(new URL('./PlayerModal.vue', import.meta.url), 'utf8')
  const preview = readFileSync(new URL('./usePlayerSeekPreview.ts', import.meta.url), 'utf8')

  it('PlayerModal.vue 行数上限 1360(拆 usePlayerSeekPreview 后 1331,只减不增)', () => {
    expect(src.split('\n').length).toBeLessThanOrEqual(1360)
  })

  it('进度条悬停预览已外移,不得回抄', () => {
    expect(src).toContain("from './usePlayerSeekPreview'")
    expect(src).toContain('usePlayerSeekPreview({')
    expect(preview).toContain('export function usePlayerSeekPreview')
    expect(src).not.toContain('function loadPreviewFrame')
    expect(src).not.toContain('function abortPreviewImage')
    expect(src).not.toContain('function onSeekHover')
    expect(src).not.toContain('let previewSeq')
  })

  it('立即执行的换源 watcher 依赖的兜底状态必须先声明(防 setup TDZ)', () => {
    const watchAt = src.indexOf('() => [player.open, player.index, player.mode]')
    const declAt = src.indexOf('let vaultFallbackSeq')
    expect(watchAt).toBeGreaterThan(-1)
    expect(declAt).toBeGreaterThan(-1)
    expect(declAt).toBeLessThan(watchAt)
  })
})