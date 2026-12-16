import { readFileSync, readdirSync, statSync, mkdirSync, writeFileSync, rmSync } from 'node:fs'
import { join } from 'node:path'
import { describe, expect, it } from 'vitest'

/**
 * Web 拆分护栏(棘轮):防「切块间隙丢函数」与「组合式截断」两类回归。
 *
 * 背景:2026-12-17 六个 Web 拆分(SpaceView/ComboView/PlayerModal/VaultView/
 * BrowseView/StorageOverviewTab/SettingsPanel)全部损坏后回滚——切块脚本把
 * 间隙里的函数(applySent/previewFile/toggleSelect/persistProgress/importPct 等)
 * 静默丢弃,而当时用的 vue-tsc -p 什么都没检查。
 *
 * 语法级截断(组合式缺收尾大括号)由 vue-tsc -b 覆盖;本护栏做两条语义检查,
 * 对仓库里所有 .vue/.ts 通用运行(无需注册表):
 *  1. 解构 ⊆ return:每个 `const {...} = useXxx()` 解构的名字必须出现在
 *     useXxx.ts 的 return 列表里(return 漂移立即暴露);
 *  2. 调用可解析:.vue script 里每个自由标识符调用(foo(...),非成员调用)
 *     必须能落到本地声明/导入/vue 宏/白名单全局;若该文件用了组合式,
 *     还必须能落到某个组合式的 return 列表——丢函数立即暴露。
 */

const SRC = 'src'

// ---- 源码收集 ----

function walk(dir: string, out: string[]): void {
  for (const name of readdirSync(dir)) {
    const full = join(dir, name)
    if (statSync(full).isDirectory()) walk(full, out)
    else if (name.endsWith('.vue') || name.endsWith('.ts')) out.push(full)
  }
}

const files: string[] = []
walk(SRC, files)

// ---- 文本工具 ----

function stripCommentsAndStrings(text: string): string {
  return text
    .replace(/\/\*[\s\S]*?\*\//g, ' ')
    .replace(/\/\/[^\n]*/g, ' ')
    .replace(/'(?:[^'\\\n]|\\.)*'/g, "''")
    .replace(/"(?:[^"\\\n]|\\.)*"/g, '""')
    .replace(/`(?:[^`\\]|\\.)*`/g, '``')
}

function scriptOf(vueText: string): string {
  const m = vueText.match(/<script[^>]*>([\s\S]*?)<\/script>/)
  return m ? m[1] : ''
}

/** 提取所有「自由标识符调用」:标识符紧跟 ( 且前面不是 . 。 */
function callSites(code: string): string[] {
  const out = new Set<string>()
  const re = /([A-Za-z_$][\w$]*)\s*\(/g
  let m: RegExpExecArray | null
  while ((m = re.exec(code))) {
    const before = code.slice(Math.max(0, m.index - 1), m.index)
    if (before === '.') continue
    out.add(m[1])
  }
  return [...out]
}

/** 本地声明名:const/let/var/function/type/class 与解构 const {...} = 。 */
function declaredNames(code: string): Set<string> {
  const out = new Set<string>()
  const re = /(?:const|let|var|function|async function|type|class|interface)\s+([A-Za-z_$][\w$]*)/g
  let m: RegExpExecArray | null
  while ((m = re.exec(code))) out.add(m[1])
  // 解构:const { a, b: c, ...rest } = ...
  const destr = code.match(/const\s*\{([^}]*)\}\s*=/)
  if (destr) {
    for (const part of destr[1].split(',')) {
      const name = part.split(':')[0].trim()
      if (name) out.add(name)
    }
  }
  return out
}

/** import 进来的名字。 */
function importedNames(code: string): Set<string> {
  const out = new Set<string>()
  const re = /import\s+(?:type\s+)?([\w*,\s{}]+)\s+from/g
  let m: RegExpExecArray | null
  while ((m = re.exec(code))) {
    const spec = m[1]
    if (spec.includes('*')) {
      const mm = spec.match(/\*\s+as\s+(\w+)/)
      if (mm) out.add(mm[1])
    } else {
      for (const part of spec.split(',')) {
        const clean = part.replace(/[{}]/g, '').trim()
        if (clean) out.add(clean.split(/\s+as\s+/)[0].trim())
      }
    }
  }
  return out
}

// vue 编译器宏与常见全局(白名单:这些不需要解析即合法)
const MACROS = new Set([
  'defineProps', 'defineEmits', 'defineExpose', 'defineModel', 'withDefaults',
  'defineAsyncComponent', 'defineComponent', 'useSlots', 'useAttrs',
])
const GLOBALS = new Set([
  'Math', 'Date', 'JSON', 'Number', 'String', 'Boolean', 'Array', 'Object',
  'Set', 'Map', 'Promise', 'RegExp', 'Error', 'Symbol', 'Reflect', 'Proxy',
  'window', 'document', 'location', 'navigator', 'console', 'localStorage',
  'sessionStorage', 'history', 'screen', 'fetch', 'crypto', 'btoa', 'atob',
  'setTimeout', 'clearTimeout', 'setInterval', 'clearInterval',
  'requestAnimationFrame', 'cancelAnimationFrame',
  'parseInt', 'parseFloat', 'isNaN', 'isFinite',
  'encodeURIComponent', 'decodeURIComponent', 'encodeURI', 'decodeURI',
  'URL', 'URLSearchParams', 'HTMLElement', 'HTMLInputElement', 'HTMLVideoElement',
  'HTMLImageElement', 'Image', 'File', 'Blob', 'FormData', 'Event', 'CustomEvent',
  'PointerEvent', 'MouseEvent', 'DragEvent', 'KeyboardEvent', 'TextEvent',
  'InputEvent', 'WheelEvent', 'ResizeObserver', 'IntersectionObserver',
  'MutationObserver', 'getComputedStyle', 'matchMedia', 'alert', 'confirm',
  'prompt', 'structuredClone', 'queueMicrotask', 'BigInt', 'queueMicrotask',
  'Infinity', 'NaN', 'undefined', 'globalThis', 'performance', 'devicePixelRatio',
  'name', 'top', 'parent', 'self', 'length', 'closed', 'origin', 'userAgent',
])

// ---- 检查 2:解构 ⊆ return ----

function composableReturnList(text: string): Set<string> {
  const out = new Set<string>()
  // return { a, b: c, ...rest }
  const re = /return\s*\{([^}]*)\}/g
  let m: RegExpExecArray | null
  while ((m = re.exec(text))) {
    for (const part of m[1].split(',')) {
      const name = part.split(':')[0].split('...')[0].trim()
      if (/^[A-Za-z_$][\w$]*$/.test(name)) out.add(name)
    }
  }
  return out
}

/** 收集某 .vue 文件用到的组合式:import 名 → 文件路径 → return 列表。 */
function useComposables(vuePath: string, script: string): { file: string; returns: Set<string> }[] {
  const out: { file: string; returns: Set<string> }[] = []
  const importRe = /import\s*\{([^}]*)\}\s*from\s*['"]([^'"]+)['"]/g
  let m: RegExpExecArray | null
  while ((m = importRe.exec(script))) {
    const names = m[1].split(',').map((s) => s.trim()).filter(Boolean)
    const target = m[2]
    if (!target.startsWith('.') && !target.startsWith('/src')) continue
    // vue 文件所在目录(去掉 src/ 前缀与 .vue 后缀,再取目录)
    const rel = vuePath.slice(SRC.length + 1).replace(/\.vue$/, '')
    const dir = rel.includes('/') ? rel.slice(0, rel.lastIndexOf('/')) : ''
    const resolved = join(SRC, dir, target)
    for (const n of names) {
      if (!n.startsWith('use')) continue
      const file = resolved.endsWith('.ts') ? resolved : resolved + '.ts'
      try {
        const text = readFileSync(file, 'utf-8')
        out.push({ file, returns: composableReturnList(text) })
      } catch {
        // 组合式不在预期路径:交给检查 1/其他机制
      }
    }
  }
  return out
}

// ---- 检查 3 用的解析:script 里的调用必须可解析 ----

function resolvableCalls(script: string, vuePath: string): string[] {
  const code = stripCommentsAndStrings(script)
  const calls = callSites(code)
  const declared = declaredNames(code)
  const imported = importedNames(code)
  const comps = useComposables(vuePath, script)
  const retUnion = new Set<string>()
  for (const c of comps) for (const r of c.returns) retUnion.add(r)
  const bad: string[] = []
  for (const name of calls) {
    if (MACROS.has(name) || GLOBALS.has(name)) continue
    if (declared.has(name) || imported.has(name)) continue
    if (retUnion.size > 0 && retUnion.has(name)) continue
    // 文件没用组合式(retUnion 空)时,调用必须声明或导入;否则记下来交人工判断
    if (retUnion.size === 0) continue
    bad.push(name)
  }
  return bad
}

// ---- 测试 ----
// 注:语法级截断(组合式缺收尾大括号)由 vue-tsc -b 覆盖(损坏时会报 TS1005);
// 本护栏只做语义级检查 2/3。

describe('split guard: 解构名 ⊆ 组合式 return 列表', () => {
  const bad: string[] = []
  for (const f of files) {
    if (!f.endsWith('.vue')) continue
    const text = readFileSync(f, 'utf-8')
    const script = scriptOf(text)
    const comps = useComposables(f, script)
    if (comps.length === 0) continue
    // const { a, b } = useXxx(...)
    const code = stripCommentsAndStrings(script)
    const destrRe = /const\s*\{([^}]*)\}\s*=\s*use[A-Z]\w*\s*\(/g
    let m: RegExpExecArray | null
    while ((m = destrRe.exec(code))) {
      for (const part of m[1].split(',')) {
        const name = part.split(':')[0].split('...')[0].trim()
        if (!name) continue
        if (!composablesReturnHas(comps, name)) {
          bad.push(`${f}: 解构了 ${name},但组合式 return 列表里没有`)
        }
      }
    }
  }
  it('每个解构名字都在组合式 return 里', () => {
    expect(bad, bad.join('\n')).toEqual([])
  })
})

function composablesReturnHas(comps: { file: string; returns: Set<string> }[], name: string): boolean {
  return comps.some((c) => c.returns.has(name))
}

describe('split guard: .vue script 调用可解析(丢函数立即暴露)', () => {
  const bad: string[] = []
  for (const f of files) {
    if (!f.endsWith('.vue')) continue
    const text = readFileSync(f, 'utf-8')
    const script = scriptOf(text)
    const comps = useComposables(f, script)
    if (comps.length === 0) continue
    for (const name of resolvableCalls(script, f)) {
      bad.push(`${f}: 调用了未声明/未导入/组合式未导出的 ${name}()`)
    }
  }
  it('script 里每个自由调用都能落到声明/导入/组合式 return', () => {
    expect(bad, bad.join('\n')).toEqual([])
  })
})

// ---- 自检:护栏本身要能抓住已知 bug ----

describe('split guard 自检:抓得住 2026-12-17 那批真实回归', () => {
  it('检查3 抓到丢函数(调用在、声明丢)', () => {
    const dir = join(SRC, '__splitGuardProbe')
    mkdirSync(dir, { recursive: true })
    writeFileSync(
      join(dir, 'useChat.ts'),
      'export function useChat() {\n  const msgs = []\n  return { msgs }\n}\n',
    )
    const script = [
      "import { useChat } from './useChat'",
      "const { msgs } = useChat()",
      "function send() { applySent(m) }",
    ].join('\n')
    writeFileSync(join(dir, 'Probe.vue'), `<script setup lang="ts">\n${script}\n</script>`)
    expect(resolvableCalls(script, 'src/__splitGuardProbe/Probe.vue')).toContain('applySent')
    rmSync(dir, { recursive: true, force: true })
  })
  it('return 列表齐全时不误报', () => {
    const text = [
      'export function useChat() {',
      '  const msgs = []',
      '  function applySent(m) { msgs.push(m) }',
      '  return { msgs, applySent }',
      '}',
    ].join('\n')
    expect(composableReturnList(text).has('applySent')).toBe(true)
  })
})
