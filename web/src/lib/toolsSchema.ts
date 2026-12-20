// 「外置工具」动态表单纯逻辑(契约见 docs/EXTERNAL_TOOLS_ECOSYSTEM_ARCHITECTURE.md §5.1/§5.2)。
//
// 三件事,全部做成可单测的纯函数:
//   1. schema → 表单字段映射:FieldSchema.kind 决定控件,映射表是**固定**的(§5.2 表格);
//      服务端下发了表外的 kind 就降级成只读文本,绝不猜一个新控件。
//   2. builtin 敏感字段锁:type / activation.mode / urlTemplate / command.* 置灰只读(§3.5)。
//   3. 前端镜像校验:占位符白名单、shell 危险字符、档位上限……**只用来给提示**,
//      最终以服务端 validateEntryBySchema 为准(§5.3:"前端不作为安全依据")。
import type {
  ActivationMode,
  ActivationSchema,
  Capability,
  CommandBackend,
  FieldSchema,
  FieldKind,
  ToolCommand,
  ToolEntry,
  ToolEntryInput,
  ToolPreset,
  ToolSource,
  ToolType,
  TranscodePreset,
} from '@/api/modules/tools'
import { BLOCKING_CAPABILITIES } from './toolsCapabilities'

// ============ 1. kind → 控件映射 ============

/** 表单控件种类(与 §5.2 映射表一一对应)。 */
export type FieldControl =
  | 'input' // text
  | 'textarea' // textarea
  | 'number' // int
  | 'switch' // bool
  | 'chips' // string-array
  | 'select' // enum
  | 'preset-list' // preset-list
  | 'readonly' // 表外 kind 的降级形态

const KIND_CONTROL: Record<FieldKind, FieldControl> = {
  text: 'input',
  textarea: 'textarea',
  int: 'number',
  bool: 'switch',
  'string-array': 'chips',
  enum: 'select',
  'preset-list': 'preset-list',
}

/** kind → 控件;表外 kind 一律 readonly(显示帮助文案,不渲染可编辑控件)。 */
export function controlForKind(kind: string | undefined | null): FieldControl {
  const k = (kind ?? '').trim() as FieldKind
  return Object.prototype.hasOwnProperty.call(KIND_CONTROL, k) ? KIND_CONTROL[k] : 'readonly'
}

// ============ 2. builtin 敏感字段锁 ============

/** 字段路径(如 `activation.urlTemplate`、`command.argv`)是否属于 builtin 敏感位。 */
export function isSensitivePath(path: string, source: ToolSource | undefined | null): boolean {
  if (source !== 'builtin') return false
  const p = path.trim()
  if (p === 'type') return true
  if (p === 'activation.mode') return true
  if (p === 'activation.urlTemplate') return true
  if (p === 'command' || p.startsWith('command.')) return true
  return false
}

/**
 * builtin 条目的敏感字段(§3.5)。
 * 锁:type(条目级)、activation.mode、activation.urlTemplate、command.*(整体);
 * 可覆盖:name/description/icon/order/enabled/visibility/userUsable、A 类 guide/hotkeys/note、C·transcode 档位。
 * user 自建条目不受此锁约束。
 */
export function entryIsPartiallyLocked(entry: Pick<ToolEntry, 'source'>): boolean {
  return entry.source === 'builtin'
}


// ============ 3. 占位符与危险字符 ============

/** §5.1 白名单:B 类只有 streamUrl;C·exec 四个。 */
export const PLACEHOLDERS: Record<string, string[]> = {
  deeplink: ['streamUrl'],
  'server-command': ['vpath', 'src', 'name', 'out'],
}

/** schema 未下发 placeholders 时的兜底(与设计稿 §5.2 一致)。 */
export function placeholdersFor(mode: string, fromSchema?: Record<string, string[]>): string[] {
  const fromSrv = fromSchema?.[mode]
  if (fromSrv && fromSrv.length > 0) return [...fromSrv]
  return [...(PLACEHOLDERS[mode] ?? [])]
}

/** 抽取整串 `{xxx}` 占位符(保持出现顺序、保留重复)。 */
export function extractPlaceholders(text: string): string[] {
  const out: string[] = []
  const re = /\{([^{}]*)\}/g
  let m: RegExpExecArray | null
  while ((m = re.exec(text)) !== null) out.push(m[1])
  return out
}

/** 未知占位符(不在白名单内),按出现顺序去重。 */
export function unknownPlaceholders(text: string, allowed: readonly string[]): string[] {
  const set = new Set(allowed)
  return [...new Set(extractPlaceholders(text).filter((p) => !set.has(p)))]
}

/** shell 元字符(§5.1 C·exec 黑名单)+ 控制字符。 */
const SHELL_META = /[;|&<>$`\n\r()'"\\]/

/** C·exec 的 argv 项黑名单;B 类深链另加空格以外的协议分隔符处理,但同样禁这些字符。 */
export function hasShellMetachar(s: string): boolean {
  return SHELL_META.test(s)
}

/** 路径穿越 / 绝对路径 / UNC。 */
export function hasPathEscape(s: string): boolean {
  if (s.includes('..')) return true
  if (/^[a-zA-Z]:[\\/]/.test(s)) return true
  if (s.startsWith('\\\\') || s.startsWith('//')) return true
  return false
}

/**
 * B 类 urlTemplate:整串**只允许** `{streamUrl}` 这一个占位符(可无占位符)。
 * 额外拦 `javascript:` / `data:` 之类的伪协议前缀之外的危险字符。
 */
export interface TemplateCheck {
  ok: boolean
  errors: string[]
}

export function checkUrlTemplate(tpl: string, allowed: readonly string[] = PLACEHOLDERS.deeplink): TemplateCheck {
  const errors: string[] = []
  const text = (tpl ?? '').trim()
  if (!text) return { ok: false, errors: ['深链模板不能为空'] }
  const unknown = unknownPlaceholders(text, allowed)
  if (unknown.length > 0) errors.push(`占位符只能使用 ${allowed.map((a) => `{${a}}`).join(' / ')},发现:${unknown.map((u) => `{${u}}`).join('、')}`)
  if (hasShellMetachar(text)) errors.push('不能包含 ; | & < > $ ` 换行 括号 引号 反斜杠等危险字符')
  if (hasPathEscape(text)) errors.push('不能包含 .. 或绝对路径')
  if (/^\s*(javascript|data|vbscript):/i.test(text)) errors.push('不能使用 javascript: / data: / vbscript: 协议')
  return { ok: errors.length === 0, errors }
}

/**
 * C·exec argv 单项校验。
 * - 字面量或白名单占位符只能**整串**出现(不允许 `{vpath}.tmp` 这种拼接);
 * - 禁 shell 元字符、禁 `..`、禁绝对/UNC 路径;占位符之外还禁 `--` 后面接用户值(这里只拦 `--` 本身)。
 */
export interface ArgCheck {
  ok: boolean
  errors: string[]
}

export function checkArgvItem(item: string, allowed: readonly string[] = PLACEHOLDERS['server-command'], maxLen = 512): ArgCheck {
  const errors: string[] = []
  const s = item ?? ''
  if (!s) errors.push('参数项不能为空')
  if (s.length > maxLen) errors.push(`单项长度不得超过 ${maxLen} 字节`)
  if (hasShellMetachar(s)) errors.push('包含 shell 元字符 ; | & < > $ ` 换行 括号 引号 反斜杠')
  if (hasPathEscape(s)) errors.push('包含 .. 或绝对路径 / UNC 路径')
  const whole = /^\{([^{}]+)\}$/.exec(s)
  if (whole) {
    if (!allowed.includes(whole[1])) errors.push(`占位符 {${whole[1]}} 不在白名单(${allowed.map((a) => `{${a}}`).join(' / ')})`)
  } else if (s.includes('{') || s.includes('}')) {
    errors.push('占位符必须整串出现,不能和其他内容拼接')
  }
  if (s === '--') errors.push('`--` 之后不接受用户值')
  return { ok: errors.length === 0, errors }
}

/** argv 整体:项数上限 + 总长上限(§5.1:总 ≤ 4096B)。 */
export function checkArgv(argv: readonly string[], allowed: readonly string[] = PLACEHOLDERS['server-command'], totalMax = 4096): string[] {
  const errors: string[] = []
  const list = (argv ?? []).map((a) => a ?? '')
  if (list.length === 0) return ['至少需要一个参数']
  list.forEach((item, i) => {
    const r = checkArgvItem(item, allowed)
    if (!r.ok) errors.push(`第 ${i + 1} 项:${r.errors.join(';')}`)
  })
  const total = list.reduce((n, s) => n + s.length, 0)
  if (total > totalMax) errors.push(`参数总长度 ${total} 超过上限 ${totalMax} 字节`)
  return errors
}

// ============ 4. 档位(transcode preset)上限 ============

export const TRANSCODE_LIMITS = {
  side: 3840,
  videoBpsMin: 100_000,
  videoBpsMax: 20_000_000,
  audioBpsMin: 16_000,
  audioBpsMax: 512_000,
  containers: ['frag-mp4'] as const,
} as const

/** 单档校验;返回人类可读错误列表(空数组=通过)。 */
export function validateTranscodePreset(p: Partial<TranscodePreset>): string[] {
  const errors: string[] = []
  const id = (p.id ?? '').trim()
  if (!id) errors.push('档位 id 不能为空')
  else if (!/^[a-z0-9][a-z0-9_-]{0,31}$/.test(id)) errors.push('档位 id 只能用小写字母/数字/下划线/短横线(≤32 字符)')
  if (!(p.label ?? '').trim()) errors.push('档位名称不能为空')
  const side = (v: unknown, name: string) => {
    const n = Number(v)
    if (!Number.isFinite(n) || !Number.isInteger(n)) errors.push(`${name}必须是整数`)
    else if (n <= 0 || n > TRANSCODE_LIMITS.side) errors.push(`${name}必须在 1–${TRANSCODE_LIMITS.side} 之间`)
  }
  side(p.maxWidth, '最大宽度')
  side(p.maxHeight, '最大高度')
  const range = (v: unknown, name: string, lo: number, hi: number) => {
    const n = Number(v)
    if (!Number.isFinite(n) || !Number.isInteger(n)) errors.push(`${name}必须是整数`)
    else if (n < lo || n > hi) errors.push(`${name}必须在 ${lo}–${hi} 之间`)
  }
  range(p.videoBps, '视频码率', TRANSCODE_LIMITS.videoBpsMin, TRANSCODE_LIMITS.videoBpsMax)
  range(p.audioBps, '音频码率', TRANSCODE_LIMITS.audioBpsMin, TRANSCODE_LIMITS.audioBpsMax)
  const container = (p.container ?? '').trim()
  if (!(TRANSCODE_LIMITS.containers as readonly string[]).includes(container)) {
    errors.push(`container 只能是 ${TRANSCODE_LIMITS.containers.join(' / ')}`)
  }
  return errors
}

/** 档位列表:非空 + 每档合法 + id 唯一。 */
export function validateTranscodePresets(list: readonly Partial<TranscodePreset>[] | undefined | null): string[] {
  const arr = list ?? []
  if (arr.length === 0) return ['至少需要一个转码档位']
  const errors: string[] = []
  arr.forEach((p, i) => {
    const e = validateTranscodePreset(p)
    if (e.length > 0) errors.push(`档位 ${i + 1}(${p.id || '未命名'}):${e.join(';')}`)
  })
  const ids = arr.map((p) => (p.id ?? '').trim()).filter((s) => s !== '')
  if (new Set(ids).size !== ids.length) errors.push('档位 id 不能重复')
  return errors
}

/** 新建档位的模板(设置页「添加档位」按钮用)。 */
export function emptyTranscodePreset(index: number): TranscodePreset {
  return {
    id: `preset${index + 1}`,
    label: `档位 ${index + 1}`,
    maxWidth: 1920,
    maxHeight: 1080,
    videoBps: 4_000_000,
    audioBps: 128_000,
    container: TRANSCODE_LIMITS.containers[0],
    note: '',
  }
}

// ============ 5. 纯文案字段(guide / hotkeys / note) ============

export const GUIDE_ITEM_MAX = 512
export const GUIDE_ARRAY_MAX = 16

/** A 类 guide / hotkeys 数组:条数与非空项长度。 */
export function checkTextArray(list: readonly string[] | undefined | null, label: string, maxItems = GUIDE_ARRAY_MAX): string[] {
  const items = (list ?? []).map((s) => (s ?? '').trim()).filter((s) => s !== '')
  if (items.length === 0) return [`${label}至少填写一条`]
  const errors: string[] = []
  if (items.length > maxItems) errors.push(`${label}最多 ${maxItems} 条`)
  const tooLong = items.findIndex((s) => s.length > GUIDE_ITEM_MAX)
  if (tooLong >= 0) errors.push(`${label}第 ${tooLong + 1} 条超过 ${GUIDE_ITEM_MAX} 字符`)
  return errors
}

// ============ 6. 条目级镜像校验 ============

export interface EntryFormValue {
  name: string
  note: string
  urlTemplate: string
  guide: string[]
  hotkeys: string[]
  presets: TranscodePreset[]
  argv: string[]
  timeoutMs: number
  capabilities: Capability[] | string[]
}

export interface ValidateCtx {
  type: ToolType
  mode: ActivationMode
  commandBackend?: CommandBackend | string
  placeholders?: Record<string, string[]>
}

/** 按 (type, mode, backend) 校验整张表单;返回「字段路径 → 错误文案」映射,空对象=通过。 */
export function validateEntry(value: EntryFormValue, ctx: ValidateCtx): Record<string, string[]> {
  const out: Record<string, string[]> = {}
  const put = (path: string, errors: string[]) => {
    if (errors.length > 0) out[path] = errors
  }
  if (!(value.name ?? '').trim()) put('name', ['名称不能为空'])

  if (ctx.mode === 'guide') {
    put('activation.guide', checkTextArray(value.guide, '指引步骤'))
    if ((value.hotkeys ?? []).some((s) => (s ?? '').trim() !== '')) put('activation.hotkeys', checkTextArray(value.hotkeys, '热键'))
    if (!(value.note ?? '').trim()) put('activation.note', ['必须填写边界说明(告诉用户这个工具到底做什么)'])
  } else if (ctx.mode === 'deeplink') {
    const r = checkUrlTemplate(value.urlTemplate, placeholdersFor('deeplink', ctx.placeholders))
    put('activation.urlTemplate', r.errors)
    if (!(value.note ?? '').trim()) put('activation.note', ['必须填写凭据提示(链接含短时效票据)'])
  } else if (ctx.mode === 'transcode') {
    put('command.presets', validateTranscodePresets(value.presets))
  } else if (ctx.mode === 'server-command') {
    if ((ctx.commandBackend ?? 'exec') === 'exec') {
      put('command.argv', checkArgv(value.argv, placeholdersFor('server-command', ctx.placeholders)))
      if (!(value.timeoutMs >= 1000) || value.timeoutMs > 120_000) put('command.timeoutMs', ['超时时间必须在 1000–120000 ms 之间'])
    } else {
      put('command.presets', validateTranscodePresets(value.presets))
    }
  }

  const caps = (value.capabilities ?? []) as string[]
  const blocking = caps.filter((c) => (BLOCKING_CAPABILITIES as readonly string[]).includes(c))
  if (blocking.length > 0) put('capabilities', [`含拦截标签(${blocking.join('、')}),服务端会拒绝保存`])
  return out
}

/** 错误映射 → 扁平列表(表单顶部汇总用)。 */
export function flattenErrors(errors: Record<string, string[]>): { path: string; message: string }[] {
  return Object.entries(errors).flatMap(([path, list]) => list.map((message) => ({ path, message })))
}

export function firstError(errors: Record<string, string[]>, path: string): string {
  return errors[path]?.[0] ?? ''
}

/** 是否还有错误(保存按钮禁用判据)。 */
export function hasErrors(errors: Record<string, string[]>): boolean {
  return Object.keys(errors).length > 0
}

// ============ 7. 表单初值 / schema 分派 ============

/** 新建条目的空表单。 */
export function emptyEntryValue(type: ToolType = 'B'): EntryFormValue {
  return {
    name: '',
    note: '',
    urlTemplate: type === 'B' ? '{streamUrl}' : '',
    guide: [],
    hotkeys: [],
    presets: type === 'C' ? [emptyTranscodePreset(0)] : [],
    argv: [],
    timeoutMs: 10_000,
    capabilities: type === 'A' ? ['screen-capture'] : type === 'B' ? ['network-stream'] : [],
  }
}

/** 已有条目 → 表单值(编辑复用同一张表单)。 */
export function entryToFormValue(entry: ToolEntry): EntryFormValue {
  const act = entry.activation ?? { mode: 'guide' as ActivationMode }
  return {
    name: entry.name ?? '',
    note: act.note ?? '',
    urlTemplate: act.urlTemplate ?? '',
    guide: [...(act.guide ?? [])],
    hotkeys: [...(act.hotkeys ?? [])],
    presets: (entry.command?.presets ?? []).map((p) => ({ ...p })),
    argv: [...(entry.command?.argv ?? [])],
    timeoutMs: entry.command?.timeoutMs ?? 10_000,
    capabilities: [...(entry.capabilities ?? [])],
  }
}

/**
 * 从预设生成「新条目」的初值:预设只读模板里没有 exe/路径,这里也不引入任何路径字段。
 * 生成的条目 `source` 由服务端置为 builtin(前端只做预览)。
 */
export function presetToFormValue(preset: ToolPreset): EntryFormValue {
  const act = preset.activationTemplate ?? { mode: 'guide' as ActivationMode }
  return {
    name: preset.name ?? '',
    note: act.note ?? preset.defaultNote ?? '',
    urlTemplate: act.urlTemplate ?? '',
    guide: [...(act.guide ?? [])],
    hotkeys: [...(act.hotkeys ?? [])],
    presets: (preset.transcodePresets ?? []).map((p) => ({ ...p })),
    argv: [],
    timeoutMs: 10_000,
    capabilities: [...(preset.capabilities ?? [])],
  }
}

/** 表单值 + 条目元信息 → 提交体(不含 revision/updatedAt,由服务端维护)。 */
export function formValueToInput(
  base: Pick<ToolEntryInput, 'id' | 'type' | 'clients'> & Partial<Pick<ToolEntryInput, 'icon' | 'description' | 'order' | 'visibility' | 'userUsable' | 'enabled'>>,
  value: EntryFormValue,
  mode: ActivationMode,
  command?: ToolCommand,
): ToolEntryInput {
  const activation: ToolEntryInput['activation'] = { mode }
  if (mode === 'guide') {
    activation.guide = value.guide.map((s) => s.trim()).filter((s) => s !== '')
    if (value.hotkeys.length > 0) activation.hotkeys = value.hotkeys.map((s) => s.trim()).filter((s) => s !== '')
    activation.note = value.note.trim()
  } else if (mode === 'deeplink') {
    activation.urlTemplate = value.urlTemplate.trim()
    activation.note = value.note.trim()
  } else if (mode === 'transcode') {
    activation.note = value.note.trim()
  } else if (mode === 'server-command') {
    activation.note = value.note.trim()
  }
  const input: ToolEntryInput = {
    id: base.id,
    name: value.name.trim(),
    type: base.type,
    clients: [...base.clients],
    enabled: base.enabled ?? false,
    userUsable: base.userUsable ?? true,
    activation,
    capabilities: [...value.capabilities] as Capability[],
  }
  if (base.icon !== undefined) input.icon = base.icon
  if (base.description !== undefined) input.description = base.description
  if (base.order !== undefined) input.order = base.order
  if (base.visibility !== undefined) input.visibility = base.visibility
  if (command) input.command = command
  return input
}

/** 由模式 + 表单值构造 command(transcode / exec 两种后端)。 */
export function buildCommand(mode: ActivationMode, backend: CommandBackend | undefined, value: EntryFormValue): ToolCommand | undefined {
  if (mode === 'transcode') {
    return { backend: 'transcode-preset', presets: value.presets.map((p) => ({ ...p })) }
  }
  if (mode === 'server-command') {
    if (backend === 'transcode-preset') {
      return { backend: 'transcode-preset', presets: value.presets.map((p) => ({ ...p })) }
    }
    return {
      backend: 'exec',
      argv: value.argv.map((s) => s.trim()).filter((s) => s !== ''),
      timeoutMs: value.timeoutMs,
    }
  }
  return undefined
}

/** 当前 (type, mode) 的字段列表;schema 未加载时返回空数组(表单按内置模式渲染兜底控件)。 */
export function fieldsOf(schemas: readonly ActivationSchema[] | undefined | null, mode: ActivationMode): FieldSchema[] {
  return (schemas ?? []).find((s) => s.mode === mode)?.fields ?? []
}

/** 字段键 → 表单值的读写路径(FieldSchema.key 是 `activation.xxx` / `command.xxx` 形式)。 */
export function fieldPath(key: string): string {
  const k = (key ?? '').trim()
  if (k.startsWith('activation.') || k.startsWith('command.') || k === 'name' || k === 'capabilities') return k
  return `activation.${k}`
}

export function isMode(value: unknown): value is ActivationMode {
  return value === 'guide' || value === 'deeplink' || value === 'transcode' || value === 'server-command'
}

/** builtin 条目被锁死的字段路径(展示用,如条目卡片的「敏感字段只读」一行)。 */
export const BUILTIN_LOCKED_PATHS = ['type', 'activation.mode', 'activation.urlTemplate', 'command.*'] as const

/** 给定来源下真正被锁的字段清单;user 条目返回空数组。 */
export function sensitiveFieldsOf(source: ToolSource | undefined | null): string[] {
  return source === 'builtin' ? [...BUILTIN_LOCKED_PATHS] : []
}

/** 适用端标签统一走 toolsCapabilities.clientScopeLabel(一处口径,避免两份中文表)。
 *  这里只做 re-export,管理端组件仍从本模块导入,免得为一行标签多开一条依赖。 */
export { clientScopeLabel } from './toolsCapabilities'

/**
 * 条目的一句话摘要(管理端列表用):不重复 note 全文,只点出「这个工具靠什么生效」。
 * 不含任何路径/命令原文——那些只在下拉与表单里可见。
 */
export function describeActivation(entry: Pick<ToolEntry, 'type' | 'activation' | 'command'>): string {
  const a = entry.activation
  if (!a) return ''
  if (a.mode === 'guide') {
    const n = a.guide?.length ?? 0
    const hot = a.hotkeys?.length ?? 0
    return `本机指引 ${n} 步${hot > 0 ? ` · ${hot} 个热键提示` : ''}${a.popout ? ' · 提供独立窗口' : ''}`
  }
  if (a.mode === 'deeplink') {
    return a.urlTemplate ? `深链交给外部播放器打开(票据短时效)` : ''
  }
  const backend = entry.command?.backend ?? 'transcode-preset'
  if (backend === 'exec') {
    const n = entry.command?.argv?.length ?? 0
    return `受限命令 · allowlist 键 ${entry.command?.binaryKey || '(未选)'} · ${n} 个参数(不回显)`
  }
  const p = entry.command?.presets?.length ?? 0
  return `服务端转码档位 ${p} 个`
}

/** 模式的中文名(表单顶部切换器)。 */
export const MODE_LABELS: Record<ActivationMode, string> = {
  guide: '本机指引(A 类抓屏后处理)',
  deeplink: '外部播放器深链(B 类)',
  transcode: '服务端转码档位(C 类 · transcode)',
  'server-command': '服务端受限命令(C 类 · exec)',
}
