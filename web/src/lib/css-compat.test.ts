// 旧浏览器兼容门禁:凡是用到 color-mix() 的关键属性,同一规则内必须先有一条静态声明
// (单行规则 `.a { background: ...; }` 与多行规则都要覆盖)。
import { describe, expect, it } from 'vitest'
import fs from 'node:fs'
import path from 'node:path'

const CRITICAL =
  /^(background|background-color|border|border-color|border-top|border-bottom|border-left|border-right|color|box-shadow|outline|outline-color|fill|stroke)$/

function walk(dir: string, out: string[] = []): string[] {
  for (const e of fs.readdirSync(dir, { withFileTypes: true })) {
    const p = path.join(dir, e.name)
    if (e.isDirectory()) walk(p, out)
    else if (/\.(vue|css)$/.test(e.name)) out.push(p)
  }
  return out
}

export function findMissingFallbacks(files: string[], read = (f: string) => fs.readFileSync(f, 'utf8')) {
  const missing: string[] = []
  for (const f of files) {
    let inStyle = f.endsWith('.css')
    const seen = new Set<string>()
    read(f)
      .split(/\r?\n/)
      .forEach((raw, idx) => {
        if (!inStyle) {
          if (/<style/.test(raw)) inStyle = true
          return
        }
        if (/<\/style>/.test(raw)) {
          inStyle = false
          seen.clear()
          return
        }
        let rest = raw
        if (rest.includes('{')) {
          seen.clear()
          rest = rest.slice(rest.lastIndexOf('{') + 1)
        }
        for (const decl of rest.split(';')) {
          const m = decl.match(/^\s*([a-z-]+)\s*:\s*(.+?)\s*$/)
          if (!m) continue
          const [, prop, val] = m
          if (!CRITICAL.test(prop)) continue
          if (/color-mix\(/.test(val)) {
            if (!seen.has(prop)) missing.push(`${f}:${idx + 1} ${prop}`)
          } else seen.add(prop)
        }
        if (raw.includes('}')) seen.clear()
      })
  }
  return missing
}

describe('color-mix 静态回退', () => {
  it('src 下所有 color-mix 关键属性都有静态回退(旧 WebView / 旧 Safari)', () => {
    expect(findMissingFallbacks(walk(path.join(process.cwd(), 'src')))).toEqual([])
  })

  it('能识别缺少回退的写法(自检)', () => {
    const texts: Record<string, string> = {
      'bad.css': '.a { background: color-mix(in srgb, var(--l-primary) 10%, transparent); }',
      'ok.css':
        '.b { background: var(--l-surface); background: color-mix(in srgb, var(--l-primary) 10%, transparent); }',
    }
    expect(findMissingFallbacks(['bad.css', 'ok.css'], f => texts[f])).toHaveLength(1)
  })
})
