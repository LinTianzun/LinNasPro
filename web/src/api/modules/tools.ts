// 「外置工具生态」接口(契约见 docs/EXTERNAL_TOOLS_ECOSYSTEM_ARCHITECTURE.md §8 / 上一轮 §3.3)。
//
// 分工:
//   - 管理端(admin):条目 CRUD / 启停 / 预设库 / 类型化 schema;
//   - 播放器入口(任意登录角色):/api/tools/available + /api/tools/activate。
//
// 约定:所有路径写成字符串字面量(api_contract_test.go 要求前后端字面量一致),
// 不用 `/api/tools/${id}` 这种模板路径——查询/写入一律走 body 里的 id 字段。
import { api } from '../client'

/** A=桌面后处理(抓屏+热键) / B=外部播放器深链 / C=服务端受限命令。 */
export type ToolType = 'A' | 'B' | 'C'

/** 适用端:c = PC 浏览器;android = 手机客户端。 */
export type ToolClient = 'pc' | 'android'

export type ClientScope = 'server-local-pc' | 'any-pc' | 'android' | 'all'

/** 四种激活模式(与服务端 ActivationMode 一对一)。 */
export type ActivationMode = 'guide' | 'deeplink' | 'transcode' | 'server-command'

export type CommandBackend = 'transcode-preset' | 'exec'

export type RiskLevel = 'low' | 'medium' | 'high'

/** 能力标签闭合集合(§4.1);新增标签必须同步服务端枚举 + 闸门表 + 文档。 */
export type Capability =
  | 'screen-capture'
  | 'network-stream'
  | 'read-only'
  | 'needs-client-app'
  | 'needs-admin'
  | 'paid-license'
  | 'offline-file-process'
  | 'new-runtime-dep'
  | 'needs-elevation'
  | 'writes-registry'

/** 条目来源:预设生成(builtin,敏感字段锁) / 管理员自建(user)。 */
export type ToolSource = 'builtin' | 'user'

/** A 类本机判定:supported=确认本机 / unknown=判定不可靠(只给指引) / not-applicable=非 A 类。 */
export type LocalCaptureStatus = 'supported' | 'unknown' | 'not-applicable'

export interface TranscodePreset {
  id: string
  label: string
  maxWidth: number
  maxHeight: number
  videoBps: number
  audioBps: number
  /** 当前仅支持 "frag-mp4"。 */
  container: string
  note: string
}

export interface ToolActivation {
  mode: ActivationMode
  /** A 类:逐条指引文案。 */
  guide?: string[]
  /** A 类:热键展示(管理员登记)。 */
  hotkeys?: string[]
  /** A 类:是否给「独立窗口」按钮。 */
  popout?: boolean
  /** B 类:含 {streamUrl} 占位符,不含票据本身。 */
  urlTemplate?: string
  /** 风险/说明文案(诚实边界),激活面板原样展示。 */
  note?: string
}

export interface ToolCommand {
  backend: CommandBackend
  /** backend=transcode-preset:固定档位白名单。 */
  presets?: TranscodePreset[]
  /** backend=exec:allowlist 固定键(绝不接收路径)。 */
  binaryKey?: string
  /** backend=exec:字面量 + 白名单占位符。 */
  argv?: string[]
  timeoutMs?: number
}

/** 管理端完整条目(含 command 等敏感字段;仅 admin 可见)。 */
export interface ToolEntry {
  id: string
  name: string
  type: ToolType
  clients: ClientScope[]
  enabled: boolean
  icon?: string
  description?: string
  order?: number
  visibility?: string
  userUsable: boolean
  activation: ToolActivation
  command?: ToolCommand
  /** 变更计数(票据失效判据)。 */
  revision: number
  updatedAt: number
  /** 以下四项为本轮新增(向后兼容:旧条目缺省 source=user、capabilities=[])。 */
  source?: ToolSource
  presetId?: string
  presetVersion?: number
  capabilities?: Capability[]
}

/** 客户端脱敏视图:绝不含 binaryKey/argv/绝对路径。 */
export interface PublicTool {
  id: string
  name: string
  type: ToolType
  clients: ClientScope[]
  icon?: string
  description?: string
  order?: number
  activation: ToolActivation
  /** C·transcode:档位展示字段(id/label/note)。 */
  transcode?: TranscodePreset[]
  localCapture: LocalCaptureStatus
  capabilities?: Capability[]
  /** 不适用原因(服务端唯一文案来源,前端只渲染不硬编码)。 */
  notApplicableReason?: string
}

export interface ToolsSettings {
  allowServerCommands: boolean
  ticketTtlSeconds: number
  mobileTranscodeEnabled: boolean
  mobileDefaultPreset: string
}

/** GET /api/tools(admin)。 */
export interface ToolsListResp {
  tools: ToolEntry[]
  settings?: ToolsSettings
}

/** GET /api/tools/available(任意登录角色)。excluded 是本轮新增的纯增量字段。 */
export interface AvailableResult {
  serverLocal: boolean
  tools: PublicTool[]
  /** 因不适用当前端被过滤、但需要向用户解释原因的条目(含 notApplicableReason)。 */
  excluded: PublicTool[]
}

/** 预设模板(只读元数据,不含 exe、不含 exec 后端)。 */
export interface ToolPreset {
  id: string
  presetVersion: number
  name: string
  type: ToolType
  clients: ClientScope[]
  icon?: string
  description?: string
  order?: number
  activationTemplate: ToolActivation
  /** 仅 type=C 时携带固定档位。 */
  transcodePresets?: TranscodePreset[]
  /** 「一键添加」前的诚实提示(不进条目)。 */
  defaultNote: string
  riskLevel: RiskLevel
  prerequisites?: string[]
  capabilities: Capability[]
  /** 首次启动是否自动写入并启用。 */
  builtinEnabled: boolean
}

export interface PresetsResp {
  presetVersion: number
  minAppVersion?: string
  presets: ToolPreset[]
}

/** §5.2 动态表单字段契约;kind 决定渲染控件(映射表见 lib/toolsSchema.ts)。 */
export type FieldKind = 'text' | 'textarea' | 'int' | 'bool' | 'string-array' | 'enum' | 'preset-list'

export interface FieldSchema {
  key: string
  label: string
  kind: FieldKind
  required: boolean
  min?: number
  max?: number
  maxLen?: number
  pattern?: string
  options?: string[]
  help?: string
}

export interface ActivationSchema {
  mode: ActivationMode
  fields: FieldSchema[]
}

export interface CapabilityInfo {
  value: string
  label: string
  blocking: boolean
  hint?: string
}

/** GET /api/tools/schema(admin)。 */
export interface ToolsSchemaResponse {
  schemas: ActivationSchema[]
  capabilities: CapabilityInfo[]
  riskLevels: string[]
  /** 各模式占位符白名单(B:{streamUrl} / exec:{vpath,src,name,out})。 */
  placeholders: Record<string, string[]>
}

/** 创建/更新提交体:字段与服务端 JSON 同名,id 仅更新时必填。 */
export type ToolEntryInput = Omit<ToolEntry, 'revision' | 'updatedAt' | 'source'> & {
  revision?: number
  updatedAt?: number
  source?: ToolSource
}

/**
 * B 类深链模板。服务端下发 urlTemplate 字符串(只允许 {streamUrl} 占位符),
 * 如 "{streamUrl}" / "potplayer://{streamUrl}",客户端把短时效流地址填进去再交给外部播放器。
 */
export type DeeplinkLaunch = string

/** activate 响应(按类型/后端分派)。 */
export interface ActivateGuideResp {
  kind: 'guide'
  tool: PublicTool
  /** 指引步骤(以服务端为准)。 */
  guide?: string[]
  /** 热键提示,如 ["Alt+Z"]。 */
  hotkeys?: string[]
  /** 是否允许「独立窗口」。 */
  popout?: boolean
  /** 激活时展示给用户的说明。 */
  note?: string
}
export interface ActivateDeeplinkResp {
  kind: 'deeplink'
  url: string
  expiresIn: number
  launch?: DeeplinkLaunch
  note?: string
}
export interface ActivateTranscodeResp {
  kind: 'transcode'
  url: string
  profileId: string
  profileLabel: string
  expiresIn: number
  note?: string
}
export interface ActivateCommandResp {
  kind: 'command'
  status: string
  resultRef?: string
}
export type ActivateResp =
  | ActivateGuideResp
  | ActivateDeeplinkResp
  | ActivateTranscodeResp
  | ActivateCommandResp

/** 本轮新增错误码;前端按 code 做提示分流(ApiError.code)。 */
export type ToolsErrorCode =
  | 'presetlib_not_found'
  | 'presetlib_already_added'
  | 'presetlib_invalid'
  | 'tool_invalid_capability'
  | 'tool_builtin_locked'
  | 'tool_not_found'
  | 'tool_disabled'
  | 'tool_not_applicable'
  | 'tool_invalid_placeholder'
  | 'tool_invalid_type'

/** 路径字面量(与服务端 routes.go 一一对应)。 */
const T = {
  list: '/api/tools',
  update: '/api/tools/update',
  remove: '/api/tools/delete',
  toggle: '/api/tools/toggle',
  settings: '/api/tools/settings',
  available: '/api/tools/available',
  activate: '/api/tools/activate',
  presets: '/api/tools/presets',
  fromPreset: '/api/tools/from-preset',
  schema: '/api/tools/schema',
} as const

// ---- 管理端 ----

/** 管理端全部条目(含敏感字段)。 */
export function listTools(): Promise<ToolsListResp> {
  return api(T.list)
}

export function createTool(input: ToolEntryInput): Promise<{ ok: boolean; tool: ToolEntry }> {
  return api(T.list, { method: 'POST', body: input })
}

export function updateTool(input: ToolEntryInput & { id: string }): Promise<{ ok: boolean; tool: ToolEntry }> {
  return api(T.update, { method: 'POST', body: input })
}

export function deleteTool(id: string): Promise<{ ok: boolean }> {
  return api(T.remove, { method: 'POST', body: { id } })
}

export function toggleTool(id: string, enabled: boolean): Promise<{ ok: boolean; enabled: boolean }> {
  return api(T.toggle, { method: 'POST', body: { id, enabled } })
}

export function saveToolsSettings(settings: Partial<ToolsSettings>): Promise<{ ok: boolean; settings: ToolsSettings }> {
  return api(T.settings, { method: 'POST', body: settings })
}

/** 只读预设库(内嵌)。 */
export function listPresets(): Promise<PresetsResp> {
  return api(T.presets)
}

/** 从预设一键生成条目;重复返回 409 `presetlib_already_added`。 */
export function fromPreset(presetId: string): Promise<{ ok: boolean; tool: ToolEntry }> {
  return api(T.fromPreset, { method: 'POST', body: { presetId } })
}

/** 类型化 schema(动态表单契约)+ 能力标签目录。 */
export function getSchema(): Promise<ToolsSchemaResponse> {
  return api(T.schema)
}

// ---- 播放器入口(任意登录角色) ----

/** 当前端可用工具;不适用但需要解释的条目在 excluded[]。 */
export function listToolsAvailable(client: ToolClient = 'pc'): Promise<AvailableResult> {
  return api(`${T.available}?client=${encodeURIComponent(client)}`)
}

/** 激活一个工具:返回对应该类型/后端的载荷(指引 / 深链 / 转码流 / 受限命令)。 */
export function activateTool(
  id: string,
  vpath: string,
  client: ToolClient = 'pc',
  presetId?: string,
): Promise<ActivateResp> {
  const body: Record<string, string> = { id, vpath, client }
  if (presetId) body.presetId = presetId
  return api(T.activate, { method: 'POST', body })
}
