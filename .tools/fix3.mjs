import fs from 'node:fs'

const RGB = { '--l-ink': '15 23 42', '--l-primary': '40 91 200', '--l-mint': '121 226 182',
  '--l-success': '22 163 74', '--l-danger': '220 38 38', '--l-surface': '255 255 255',
  '--l-surface-high': '241 245 249', '--l-outline': '226 232 240', '--l-text-dim': '100 116 139' }

function splitCalls(s) {
  const out = []
  let i = 0
  for (;;) {
    const j = s.indexOf('color-mix(', i)
    if (j < 0) return out
    let depth = 0, k = j + 9
    for (; k < s.length; k++) {
      if (s[k] === '(') depth++
      else if (s[k] === ')' && --depth === 0) break
    }
    out.push(s.slice(j, k + 1))
    i = k + 1
  }
}

function staticOf(call) {
  const body = call.slice(10, -1)
  const m = body.match(/^\s*in srgb,\s*(.+?)\s+(\d+)%,\s*(.+?)\s*$/s)
  if (!m) return null
  const base = m[1].trim(), pct = Number(m[2]), target = m[3].trim()
  let rgb = null
  if (base.startsWith('#')) {
    const h = base.slice(1)
    rgb = [0, 2, 4].map(i => parseInt(h.slice(i, i + 2), 16)).join(' ')
  } else rgb = RGB[base]
  if (!rgb) return null
  if (target === 'transparent') return 'rgb(' + rgb + ' / ' + (pct / 100).toFixed(2) + ')'
  if (/^var\(--[a-z-]+\)$/.test(target)) return target
  return null
}

const norm = s => s.trim().replace(/;\s*$/, '')
const rows = fs.readFileSync('.tools/color-mix-missing.txt', 'utf8').split('\n').filter(Boolean)
const byFile = new Map()
for (const line of rows) {
  const m = line.match(/^(.*?):(\d+)\s+(.*)$/)
  if (!m) continue
  if (!byFile.has(m[1])) byFile.set(m[1], [])
  byFile.get(m[1]).push(norm(m[3]))
}

let inserted = 0
for (const [f, wants] of byFile) {
  const p = 'web/' + f
  const src = fs.readFileSync(p, 'utf8')
  const eol = src.includes('\r\n') ? '\r\n' : '\n'
  const lines = src.split(/\r?\n/)
  const out = []
  for (const ln of lines) {
    const k = wants.findIndex(w => norm(ln) === w)
    if (inserted === 0 && ln.includes('color-mix(') && !globalThis.__logged) { globalThis.__logged = 1; console.log('DBG ln=', JSON.stringify(norm(ln)), 'w0=', JSON.stringify(wants[0])) }
    if (k >= 0) {
      const indent = (ln.match(/^\s*/) || [''])[0]
      const dm = ln.match(/^\s*([a-z-]+)\s*:\s*(.+)$/)
      if (dm) {
        const prop = dm[1]
        const seg = dm[2].split(';')[0]
        let fb = seg
        for (const c of splitCalls(seg)) {
          const st = staticOf(c)
          if (st) fb = fb.split(c).join(st)
        }
        if (!fb.includes('color-mix(')) { out.push(indent + prop + ': ' + fb + ';'); inserted++ }
      }
      wants.splice(k, 1)
    }
    out.push(ln)
  }
  fs.writeFileSync(p, out.join(eol))
}
console.log('inserted', inserted)
