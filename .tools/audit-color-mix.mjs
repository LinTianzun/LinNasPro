// 审计 color-mix 静态回退:同一规则内同一属性,color-mix 之前必须有静态声明。
// 同时支持多行规则与单行规则(.a { background: ...; })，这是之前漏掉的形态。
import fs from 'node:fs'
import path from 'node:path'

const CRITICAL = /^(background|background-color|border|border-color|border-top|border-bottom|border-left|border-right|color|box-shadow|outline|outline-color|fill|stroke)$/

export function audit(files, read = f => fs.readFileSync(f, 'utf8')) {
  const missing = []
  let totalMix = 0
  for (const f of files) {
    const lines = read(f).split(/\r?\n/)
    let inStyle = f.endsWith('.css')
    let seen = new Set()
    lines.forEach((raw, i) => {
      if (!inStyle) { if (/<style/.test(raw)) inStyle = true; return }
      if (/<\/style>/.test(raw)) { inStyle = false; seen.clear(); return }
      let rest = raw
      if (rest.includes('{')) { seen.clear(); rest = rest.slice(rest.lastIndexOf('{') + 1) }
      for (const decl of rest.split(';')) {
        const m = decl.match(/^\s*([a-z-]+)\s*:\s*(.+?)\s*$/)
        if (!m) continue
        const [, prop, val] = m
        if (!CRITICAL.test(prop)) continue
        if (/color-mix\(/.test(val)) {
          totalMix++
          if (!seen.has(prop)) missing.push(`${f}:${i + 1}  ${prop}: ${val.slice(0, 80)}`)
        } else seen.add(prop)
      }
      if (raw.includes('}')) seen.clear()
    })
  }
  return { missing, totalMix }
}

if (process.argv[1].endsWith('audit-color-mix.mjs')) {
  const files = []
  const walk = d => { for (const e of fs.readdirSync(d, { withFileTypes: true })) { const p = path.join(d, e.name); e.isDirectory() ? walk(p) : /\.(vue|css)$/.test(e.name) && files.push(p) } }
  walk('src')
  const { missing, totalMix } = audit(files)
  console.log(`color-mix 总数 ${totalMix} / 缺回退 ${missing.length}`)
  const by = new Map()
  for (const r of missing) { const f = r.split(':')[0]; by.set(f, (by.get(f) || 0) + 1) }
  for (const [f, n] of [...by].sort((a, b) => b[1] - a[1])) console.log(`  ${String(n).padStart(3)}  ${f}`)
  fs.writeFileSync('../.tools/color-mix-missing.txt', missing.join('\n') + '\n')
}
