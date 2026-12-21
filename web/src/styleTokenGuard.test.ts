import { readdirSync, readFileSync, statSync } from 'node:fs'
import { join, relative, sep } from 'node:path'
import { fileURLToPath } from 'node:url'
import { describe, expect, it } from 'vitest'

// P1 样式批量护栏（2026-12-14 建立）。
// 背景:本轮把字号 90 处、阴影 82 处、圆角 92 处、命中区约 40 处、未定义 token 35 个
// 全部归并到 design/tokens.json 派生的 token,并把离格断点收敛到 720/900/1200 三档。
// 这些都是「机械迁移一次就回退」的高风险面,必须有棘轮锁住,否则下一轮新增又会漂移。
//
// 口径(与用户确认的一致):
//   字号   → 只用 var(--fs-*)
//   阴影   → 只用 var(--sh-*)(几何 + 固定暗色 #0B1220,不随主题 ink 走)
//   圆角   → 控件/卡片/胶囊级用 var(--radius-*);≤5px 的语义小圆角(进度条/圆点/EQ 条/搜索高亮)保留
//   颜色   → 只用 var(--l-*);旧浏览器需静态回退(见 css-compat.test.ts)
//   命中区 → var(--touch-target) / var(--icon-hit) / var(--icon-hit-sm) 三档
//   断点   → 视口宽度只允许 720 / 900 / 1200(容器查询另算)

const SRC = fileURLToPath(new URL('.', import.meta.url))

/** 允许「未定义」的变量:运行时由 JS 注入,见 features/login/LoginView.vue 的鼠标跟随光晕。 */
const RUNTIME_VARS = new Set(['--mx', '--my'])

/** 允许保留写死小圆角的文件(语义小圆角,逐条说明见下方注释)。 */
const RADIUS_ALLOWED_PX = new Set([1, 2, 3, 5])

/** 允许保留写死命中区尺寸的文件(非交互控件的行高/统计卡/紧凑内联条)。 */
const HIT_EXEMPT: Record<string, number> = {
  // .sflat__state / .vault__drill-state:加载与失败态提示行,不是可点击控件(样式 2026-12-21 外移到 vaultView.css)
  'features/vault/vaultView.css': 1,
  // .tk__stat:统计卡片的固定高度
  'features/tasks/TasksView.vue': 1,
  // .browse__head-l2--agg:聚合范围工具条行高(横向滚动,行内控件各自有命中区;样式外移到 browseView.css)
  'features/browse/browseView.css': 1,
  // .selbar--inline:紧凑批量条内联按钮,刻意压到 28px(注释约束 ≤36px)
  'features/browse/SelectionBar.vue': 1,
}

/**
 * 允许的视口断点(px)。容器查询不在此表内。
 * 1440px 是宽屏增强档(features/vault/VaultView.vue);
 * 1600px 是对话空间三栏工作区(侧栏+聊天+抽屉)的收起档:1441~1600(含 1536 等常见缩放视口)
 * 下聊天头带文字按钮放不下,需收起按钮文字,故保留这一档。
 */
const VIEWPORT_BREAKPOINTS = new Set([720, 900, 1200, 1440, 1600])

/** 允许的容器查询断点(px)。容器宽度 ≠ 视口宽度,单列白名单。 */
const CONTAINER_BREAKPOINTS = new Set([559])

function collect(dir: string, exts: string[], out: string[] = []): string[] {
  for (const name of readdirSync(dir)) {
    // 跳过 `__` 开头的测试临时目录(如 __splitGuardProbe):splitGuard.test.ts 会并行
    // 创建/删除探针文件,扫描期间文件消失会让 readFileSync 抛 ENOENT;且探针不是项目源码。
    if (name.startsWith('__')) continue
    const full = join(dir, name)
    if (statSync(full).isDirectory()) collect(full, exts, out)
    else if (exts.some((e) => name.endsWith(e))) out.push(full)
  }
  return out
}

function rel(file: string): string {
  return relative(SRC, file).split(sep).join('/')
}

function readLines(file: string): { no: number; text: string }[] {
  return readFileSync(file, 'utf8')
    .split(/\r?\n/)
    .map((text, i) => ({ no: i + 1, text }))
}

describe('字号 token 化', () => {
  it('src 下不出现写死的 font-size 像素值', () => {
    const offenders: string[] = []
    for (const f of collect(SRC, ['.vue', '.css', '.ts'])) {
      for (const { no, text } of readLines(f)) {
        if (/font-size\s*:\s*[0-9.]+px/.test(text)) offenders.push(`${rel(f)}:${no} ${text.trim()}`)
      }
    }
    expect(offenders, `字号请用 var(--fs-*):\n${offenders.join('\n')}`).toEqual([])
  })
})

describe('阴影 token 化', () => {
  it('box-shadow / text-shadow 不出现写死颜色', () => {
    const offenders: string[] = []
    const COLOR = /rgba?\(|hsla?\(|(^|[\s,(])#[0-9a-fA-F]{3,8}\b/
    for (const f of collect(SRC, ['.vue', '.css', '.ts'])) {
      for (const { no, text } of readLines(f)) {
        const m = text.match(/(box-shadow|text-shadow)\s*:\s*([^;}]*)/)
        if (!m) continue
        if (COLOR.test(m[2])) offenders.push(`${rel(f)}:${no} ${text.trim()}`)
      }
    }
    expect(offenders, `阴影请用 var(--sh-*):\n${offenders.join('\n')}`).toEqual([])
  })
})

describe('圆角 token 化', () => {
  it('控件级圆角不再写死像素值(≤5px 语义小圆角除外)', () => {
    const offenders: string[] = []
    for (const f of collect(SRC, ['.vue', '.css'])) {
      for (const { no, text } of readLines(f)) {
        const m = text.match(/border-radius\s*:\s*([0-9.]+)px/)
        if (!m) continue
        const px = Number(m[1])
        if (RADIUS_ALLOWED_PX.has(px)) continue
        offenders.push(`${rel(f)}:${no} ${px}px → var(--radius-*)`)
      }
    }
    expect(offenders, `圆角请用 var(--radius-*):\n${offenders.join('\n')}`).toEqual([])
  })
})

describe('未定义 CSS 变量', () => {
  it('src 下 var() 引用的变量都有定义(运行时注入的除外)', () => {
    const defined = new Set<string>()
    const files = collect(SRC, ['.vue', '.css', '.ts']).filter((f) => !f.endsWith('styleTokenGuard.test.ts'))
    for (const f of files) {
      for (const m of readFileSync(f, 'utf8').matchAll(/(--[a-z0-9-]+)\s*:/g)) defined.add(m[1])
    }
    const missing = new Map<string, string[]>()
    for (const f of files) {
      for (const { no, text } of readLines(f)) {
        for (const m of text.matchAll(/var\(\s*(--[a-z0-9-]+)/g)) {
          const v = m[1]
          if (defined.has(v) || RUNTIME_VARS.has(v)) continue
          if (!missing.has(v)) missing.set(v, [])
          missing.get(v)!.push(`${rel(f)}:${no}`)
        }
      }
    }
    expect(
      [...missing.entries()].map(([v, where]) => `${v} @ ${where.join(', ')}`),
      `这些变量没有定义,请改用 design/tokens.json 里的语义 token:\n${[...missing.keys()].join('\n')}`,
    ).toEqual([])
  })
})

describe('命中区尺寸', () => {
  it('28~50px 的写死 min-height 存量只减不增', () => {
    const perFile: Record<string, number> = {}
    for (const f of collect(SRC, ['.vue', '.css'])) {
      for (const { text } of readLines(f)) {
        const m = text.match(/min-height\s*:\s*([0-9.]+)px/)
        if (!m) continue
        const px = Number(m[1])
        if (px < 28 || px > 50) continue
        const r = rel(f)
        perFile[r] = (perFile[r] ?? 0) + 1
      }
    }
    const offenders: string[] = []
    for (const [f, n] of Object.entries(perFile)) {
      const allowed = HIT_EXEMPT[f] ?? 0
      if (n > allowed) offenders.push(`  ${f}: ${n} > 允许 ${allowed}`)
    }
    expect(
      offenders,
      `命中区请用 var(--touch-target) / var(--icon-hit) / var(--icon-hit-sm):\n${offenders.join('\n')}`,
    ).toEqual([])
  })
})

describe('断点档位', () => {
  it('视口媒体查询只用 720 / 900 / 1200 三档', () => {
    const offenders: string[] = []
    for (const f of collect(SRC, ['.vue', '.css'])) {
      for (const { no, text } of readLines(f)) {
        const m = text.match(/@media\s*\(\s*(max-width|min-width)\s*:\s*([0-9.]+)px\s*\)/)
        if (!m) continue
        const px = Number(m[2])
        if (VIEWPORT_BREAKPOINTS.has(px)) continue
        offenders.push(`${rel(f)}:${no} ${m[1]}: ${px}px`)
      }
    }
    expect(offenders, `断点请收敛到 720/900/1200:\n${offenders.join('\n')}`).toEqual([])
  })

  it('容器查询断点在白名单内', () => {
    const offenders: string[] = []
    for (const f of collect(SRC, ['.vue', '.css'])) {
      for (const { no, text } of readLines(f)) {
        const m = text.match(/@container\s*\(\s*(max-width|min-width)\s*:\s*([0-9.]+)px\s*\)/)
        if (!m) continue
        const px = Number(m[2])
        if (CONTAINER_BREAKPOINTS.has(px)) continue
        offenders.push(`${rel(f)}:${no} ${m[1]}: ${px}px`)
      }
    }
    expect(offenders, `容器查询断点需先更新白名单并说明理由:\n${offenders.join('\n')}`).toEqual([])
  })
})
