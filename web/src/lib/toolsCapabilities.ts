// 能力标签展示助手(§4.1 枚举 / §4.4 类型矩阵 / §4.3 notApplicableReason 渲染分支)。
//
// 三条原则:
//   1. 标签→文案/色阶的映射固定写在这张表里;标签是**闭合枚举**,表外字符串按「未知」降级展示,
//      绝不让自由字符串进 UI(服务端已拒绝写入,这里只是兜底)。
//   2. 拦截性标签(blocking)只用于「警示 + 说明为什么不能存/不能启用」,前端**不做安全判定**——
//      真正的拒绝在服务端(创建/加载/闸门三重校验)。
//   3. 不适用原因(notApplicableReason)的文案**只来自服务端**,前端只决定渲染位置与样式,
//      绝不按场景自己拼一句「此工具对手机无效」之类的承诺。
import type { Capability, PublicTool, ToolType } from '@/api/modules/tools'

/** 语义色阶:AggStatusTag 的 tone 与之一一对应(状态标不手写色值)。 */
export type CapabilityTone = 'neutral' | 'ok' | 'warn' | 'urgent' | 'info'

export interface CapabilityMeta {
  value: Capability
  label: string
  /** 图标名(lib/icons.ts;未命中时 LnIcon 不渲染,不报错)。 */
  icon: string
  tone: CapabilityTone
  /** 拦截性:命中即框架层拒绝,不可保存、不可启用。 */
  blocking: boolean
  hint: string
}

/** 10 个标签的固定展示表(顺序即徽章渲染顺序)。 */
export const CAPABILITY_META: Record<Capability, CapabilityMeta> = {
  'screen-capture': {
    value: 'screen-capture',
    label: '抓屏后处理',
    icon: 'monitor',
    tone: 'info',
    blocking: false,
    hint: '抓屏后处理:只对本机屏幕画面生效,不解码视频本身。',
  },
  'network-stream': {
    value: 'network-stream',
    label: '网络流播放',
    icon: 'wifi',
    tone: 'info',
    blocking: false,
    hint: '把视频流交给外部播放器,播放发生在客户端。',
  },
  'read-only': {
    value: 'read-only',
    label: '只读',
    icon: 'shield',
    tone: 'ok',
    blocking: false,
    hint: '只使用短时效只读凭据/指引,不写文件、不改配置。',
  },
  'needs-client-app': {
    value: 'needs-client-app',
    label: '需客户端安装播放器',
    icon: 'download',    tone: 'neutral',
    blocking: false,
    hint: '需要客户端已安装对应播放器;未安装时链接打不开,不影响其他功能。',
  },
  'needs-admin': {
    value: 'needs-admin',
    label: '仅管理员',
    icon: 'lock',
    tone: 'warn',
    blocking: false,
    hint: '仅管理员可用(受限命令需双闸门)。',
  },
  'paid-license': {
    value: 'paid-license',
    label: '需自备授权',
    icon: 'key',
    tone: 'warn',
    blocking: false,
    hint: '需用户自备付费授权;本项目不捆绑、不分发任何可执行文件。',
  },
  'offline-file-process': {
    value: 'offline-file-process',
    label: '离线处理文件',
    icon: 'alert',
    tone: 'urgent',
    blocking: true,
    hint: '离线处理文件需要新依赖且不属于抓屏后处理语义,框架层拒绝保存/启用。',
  },
  'new-runtime-dep': {
    value: 'new-runtime-dep',
    label: '需新运行时依赖',
    icon: 'alert',
    tone: 'urgent',
    blocking: true,
    hint: '会破坏「单 exe」约束,框架层拒绝保存/启用。',
  },
  'needs-elevation': {
    value: 'needs-elevation',
    label: '需系统提权',
    icon: 'alert',
    tone: 'urgent',
    blocking: true,
    hint: '需要 UAC 提权,等价于本地提权后门,框架层拒绝保存/启用。',
  },
  'writes-registry': {
    value: 'writes-registry',
    label: '需写注册表',
    icon: 'alert',
    tone: 'urgent',
    blocking: true,
    hint: '需要写系统注册表,可能与同机共存的其他服务冲突,框架层拒绝保存/启用。',
  },
}

/** 拦截标签集合(与服务端 blockingCapabilities 同源)。 */
export const BLOCKING_CAPABILITIES: readonly Capability[] = Object.values(CAPABILITY_META)
  .filter((m) => m.blocking)
  .map((m) => m.value)

/** 闭合枚举的取值列表(schema 下发的 capabilities 目录缺项时用它兜底)。 */
export const CAPABILITY_VALUES = Object.keys(CAPABILITY_META) as Capability[]

const UNKNOWN_META = (value: string): CapabilityMeta => ({
  value: value as Capability,
  label: `未知标签 · ${value}`,
  icon: 'help',
  tone: 'neutral',
  blocking: false,
  hint: '服务端枚举外的标签,前端仅原样显示;服务端会在写入时拒绝未知标签。',
})

export function isCapability(v: unknown): v is Capability {
  return typeof v === 'string' && Object.prototype.hasOwnProperty.call(CAPABILITY_META, v)
}

/** 单个标签的展示元数据;未知字符串按「未知标签」降级(不抛错、不隐藏)。 */
export function capabilityMeta(value: string): CapabilityMeta {
  return isCapability(value) ? CAPABILITY_META[value] : UNKNOWN_META(value)
}

/** 按固定表顺序去重渲染标签(未知标签排到末尾、保留原顺序)。 */
export function capabilityBadges(caps: readonly string[] | undefined | null): CapabilityMeta[] {
  const set = new Set((caps ?? []).filter((c): c is string => typeof c === 'string' && c !== ''))
  const known = CAPABILITY_VALUES.filter((c) => set.has(c)).map((c) => CAPABILITY_META[c])
  const unknown = [...set].filter((c) => !isCapability(c)).map((c) => UNKNOWN_META(c))
  return [...known, ...unknown]
}

/** 命中拦截标签的标签列表(用于表单红字与保存前提示)。 */
export function blockingOf(caps: readonly string[] | undefined | null): CapabilityMeta[] {
  return capabilityBadges(caps).filter((m) => m.blocking)
}

export function hasBlockingCapability(caps: readonly string[] | undefined | null): boolean {
  return blockingOf(caps).length > 0
}

/** 拦截标签的合并提示(保存按钮附近的红字);无拦截返回空串。 */
export function blockingHint(caps: readonly string[] | undefined | null): string {
  const hits = blockingOf(caps)
  if (hits.length === 0) return ''
  const names = hits.map((m) => m.label).join('、')
  return `含拦截标签(${names}):保存 / 启用会被服务端拒绝,请先删除这些标签。`
}

/**
 * 标签 × 类型一致性(§4.4「必含」列):A 必含 screen-capture、B 必含 network-stream、
 * C·exec 必含 needs-admin。仅用于表单提示,服务端同样会校验。
 */
export function missingRequiredCapabilities(type: ToolType, caps: readonly string[] | undefined | null): Capability[] {
  const set = new Set(caps ?? [])
  if (type === 'A') return set.has('screen-capture') ? [] : ['screen-capture']
  if (type === 'B') return set.has('network-stream') ? [] : ['network-stream']
  return [] // C 类按后端区分(transcode 无必含标签 / exec 需 needs-admin),由服务端判定
}

// ---- 风险等级(预设库卡片用) ----

export interface RiskMeta {
  value: string
  label: string
  tone: CapabilityTone
}

const RISK_META: Record<string, RiskMeta> = {
  low: { value: 'low', label: '低风险', tone: 'ok' },
  medium: { value: 'medium', label: '中风险', tone: 'warn' },
  high: { value: 'high', label: '高风险', tone: 'urgent' },
}

/** 风险等级展示;未知等级按「未知」降级(不写死默认低风险,避免误导)。 */
export function riskMeta(level: string | undefined | null): RiskMeta {
  const key = (level ?? '').trim()
  return RISK_META[key] ?? { value: key || 'unknown', label: key ? `风险等级 · ${key}` : '风险未知', tone: 'neutral' }
}

// ---- 前置条件(prerequisites)→ 可读文案 ----

/** 前置条件里需要「先决」提醒的硬条件;其余按提示展示。 */
export function prerequisiteLabel(code: string): string {
  const raw = (code ?? '').trim()
  if (!raw) return ''
  if (raw.startsWith('needs-client-app:')) {
    return `需已安装 ${raw.slice('needs-client-app:'.length) || '播放器'}`
  }
  const fixed: Record<string, string> = {
    'paid-license': '需自备付费授权',
    'windows-only': '仅 Windows',
    'offline-file-process=false': '不得离线处理文件',
  }
  return fixed[raw] ?? raw
}

export function prerequisiteLabels(codes: readonly string[] | undefined | null): string[] {
  return (codes ?? []).map(prerequisiteLabel).filter((s) => s !== '')
}

// ---- notApplicableReason 渲染分支(§4.3) ----

export type NotApplicableKind = 'hidden' | 'explain' | 'blocked'

export interface NotApplicableView {
  /** hidden=不渲染 / explain=说明「为何此处不可用」 / blocked=其他端的条目列表里也不可用。 */
  kind: NotApplicableKind
  reason: string
  /** 是否在「其他端可用」区块里展示(仅 otherClients 场景)。 */
  inOtherClients: boolean
  tone: CapabilityTone
}

export interface NotApplicableCtx {
  /** 当前端(与服务端 available?client= 一致)。 */
  client: string
  /** 该条目的适用端列表(PublicTool.clients)。 */
  clients?: readonly string[]
  /** 是否属于 excluded[](而不是主 tools[])。 */
  excluded: boolean
}

/**
 * 决定一条「不适用」条目的渲染分支。
 *
 * - 无 notApplicableReason:**不渲染提示**(服务端没给文案就不猜);
 * - 属于 excluded[]:仅当确实不适用当前端时展示说明(explain);若文案存在却不属于 excluded、
 *   且条目声明了适用当前端,则视为 transient(例如刚被停用),展示为 blocked 但仍用服务端文案原文。
 * - 两种分支都**一字不改**地渲染服务端 reason(拿不到文案就什么都不渲染)。
 */
export function notApplicableView(ctx: NotApplicableCtx & { reason?: string }): NotApplicableView {
  const reason = (ctx.reason ?? '').trim()
  if (!reason) return { kind: 'hidden', reason: '', inOtherClients: false, tone: 'neutral' }
  if (ctx.excluded) {
    return { kind: 'explain', reason, inOtherClients: false, tone: 'neutral' }
  }
  return { kind: 'blocked', reason, inOtherClients: false, tone: 'warn' }
}

/** 简写:直接从 PublicTool 取渲染分支(excluded 由调用方标记)。 */
export function toolNotApplicable(tool: Pick<PublicTool, 'clients' | 'notApplicableReason'>, client: string, excluded: boolean): NotApplicableView {
  return notApplicableView({
    client,
    clients: tool.clients,
    excluded,
    reason: tool.notApplicableReason,
  })
}

/** 适用当前端的条目(excluded 里即使有 reason 也不计入)。 */
export function isUsableOnClient(tool: Pick<PublicTool, 'clients'>, client: string): boolean {
  const set = new Set(tool.clients ?? [])
  if (set.has('all')) return true
  if (client === 'android') return set.has('android')
  return set.has('any-pc') || set.has('server-local-pc')
}

/** 适用端展示文案(列表行用)。 */
export function clientScopeLabel(scope: string): string {
  const fixed: Record<string, string> = {
    'server-local-pc': '服务端本机',
    'any-pc': '任意 PC',
    android: 'Android',
    all: '全部端',
  }
  return fixed[scope] ?? scope
}
