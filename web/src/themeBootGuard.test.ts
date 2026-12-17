import { describe, expect, it } from 'vitest'
import { readFileSync } from 'node:fs'
import { join } from 'node:path'

/** N-W-3 防回抄:index.html 必须保留首帧主题预置内联脚本(浅色主题防 FOUC)。 */
const html = readFileSync(join(process.cwd(), 'index.html'), 'utf8')

describe('index.html 首帧主题预置(N-W-3)', () => {
  it('head 里有同步内联脚本,预置 data-theme / data-ui-size', () => {
    expect(html).toContain('document.documentElement.dataset.theme')
    expect(html).toContain('dataset.uiSize')
    expect(html).toContain("localStorage.getItem('linnas_theme')")
    expect(html).toContain("localStorage.getItem('linnas_ui_size')")
  })

  it('跟随系统时按 prefers-color-scheme 选 blue/cloud,与 stores/ui.ts 兜底一致', () => {
    expect(html).toContain("matchMedia('(prefers-color-scheme: dark)')")
    expect(html).toContain("'blue' : 'cloud'")
  })
})
