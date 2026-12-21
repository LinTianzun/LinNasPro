// 「视频画质增强」接口(与 server/quality*.go 契约对应;见 docs/VIDEO_QUALITY_ARCHITECTURE.md §4.5)。
import { api } from '../client'
import type { FilterKind } from '@/lib/qualityFilters'

/** 客户端作用域:服务端按 clients 过滤档位。 */
export type QualityClient = 'pc' | 'android'

/** 档位上的 clients 字段是服务端 ClientScope 枚举(与请求里的 client=pc/android 不同)。 */
export type QualityClientScope = 'server-local-pc' | 'any-pc' | 'android' | 'all'

export interface FilterSpec {
  kind: FilterKind
  value: number
}

export type ClarityMode = 'direct' | 'transcode'

export interface ClaritySpec {
  mode: ClarityMode
  maxWidth?: number
  maxHeight?: number
  videoBps?: number
  audioBps?: number
  /** 当前仅支持 "frag-mp4"。 */
  container?: string
}

export type SuperResMode = 'off' | 'sharpen' | 'ai'

export interface SuperResSpec {
  mode: SuperResMode
  modelId?: string
  scale?: number
}

/** 普通登录用户可见的脱敏档位。 */
export interface PublicQualityProfile {
  id: string
  /** clarity = 清晰度档位;filter = 纯滤镜档(保留源分辨率只烧滤镜),不在清晰度菜单展示。 */
  kind?: 'clarity' | 'filter'
  /** 内置/管理端的滤镜预设档位标记(用户烧录的 filter-* 档位不带此标记)。 */
  preset?: boolean
  label: string
  clarity: ClaritySpec
  filters?: FilterSpec[]
  superRes: SuperResSpec
  burnEnabled: boolean
  note: string
  available: boolean
  reason?: string
}

/** 管理端完整档位(多出 enabled / userUsable / clients / origin / revision / updatedAt)。 */
export interface QualityProfile {
  id: string
  label: string
  enabled: boolean
  userUsable: boolean
  clients: QualityClientScope[]
  clarity: ClaritySpec
  filters?: FilterSpec[]
  superRes: SuperResSpec
  note: string
  origin?: string
  revision: number
  updatedAt: number
}

/** 新增 / 更新档位时提交的字段(id 只在更新时必填,新增可由服务端生成)。 */
export interface QualityProfileInput {
  id?: string
  label: string
  enabled: boolean
  userUsable: boolean
  clients: QualityClientScope[]
  clarity: ClaritySpec
  filters: FilterSpec[]
  superRes: SuperResSpec
  note: string
}

export interface QualitySettings {
  defaultProfile: string
  allowSuperRes: boolean
  superResCacheMB: number
}

export interface QualityAvailableResp {
  profiles: PublicQualityProfile[]
  defaultProfile: string
}

export interface QualityActivateResp {
  kind: 'stream'
  url: string
  note: string
  available: boolean
}

export interface QualityFilterApplyResp {
  ok: boolean
  /** 服务端保存的自定义档位 id(形如 filter-xxxxxxxx)。 */
  profileId: string
  /** 可直接播放的流地址(/api/stream?vpath=..&profile=..&client=pc)。 */
  url: string
  /** 服务端保存的自定义档位展示名(可选)。 */
  label?: string
  note?: string
  burnEnabled?: boolean
}

export interface QualityProfilesResp {
  profiles: QualityProfile[]
  settings?: QualitySettings
  defaultProfile?: string
  version?: number
}

export interface SuperResModelStatus {
  id?: string
  ok?: boolean
  reason?: string
}

/** 服务端当前恒返回 {available:false, mode:"off", reason, models:[]};保留未来探测字段。 */
export interface SuperResStatus {
  available: boolean
  mode: string
  reason?: string
  models: SuperResModelStatus[]
  engine?: string
  gpu?: { vulkan: boolean; device?: string }
}

/** 服务端质量相关错误码;前端按 code 做提示分流。 */
export type QualityErrorCode =
  | 'profile_not_found'
  | 'profile_disabled'
  | 'profile_not_applicable'
  | 'profile_invalid_field'
  | 'superres_disabled'
  | 'superres_unavailable'
  | 'superres_model_invalid'

/** 请求体的发送形态(与服务端 JSON 字段名一致)。 */
const Q = {
  available: '/api/quality/available',
  activate: '/api/quality/activate',
  profiles: '/api/quality/profiles',
  profileUpdate: '/api/quality/profiles/update',
  profileDelete: '/api/quality/profiles/delete',
  profileToggle: '/api/quality/profiles/toggle',
  filterApply: '/api/quality/filters/apply',
  settings: '/api/quality/settings',
  superresStatus: '/api/quality/superres/status',
} as const

/** 客户端可用档位(任意登录用户)。Cookie / X-Token 由 api 客户端自动携带。 */
export function qualityAvailable(client: QualityClient = 'pc'): Promise<QualityAvailableResp> {
  return api(`${Q.available}?client=${encodeURIComponent(client)}`)
}

/** 切换档位:成功返回带 profile 的流地址;调用方负责替换 <video src> 并保留播放位置。 */
export function qualityActivate(
  vpath: string,
  profileId: string,
  client: QualityClient = 'pc',
): Promise<QualityActivateResp> {
  return api(Q.activate, { method: 'POST', body: { vpath, profileId, client } })
}

/**
 * T06 服务端滤镜烧录:把白名单滤镜保存成一个自定义档位,返回可直接播放的流地址。
 * 服务端会对未知/越界滤镜返回 400 `profile_invalid_field`。
 */
export function qualityFilterBurn(
  vpath: string,
  filters: FilterSpec[],
  client: QualityClient = 'pc',
): Promise<QualityFilterApplyResp> {
  return api(Q.filterApply, { method: 'POST', body: { vpath, filters, client } })
}

/** 管理端:全部档位 + 全局设置。 */
export function qualityProfiles(): Promise<QualityProfilesResp> {
  return api(Q.profiles)
}

export function qualityProfileCreate(input: QualityProfileInput): Promise<{ ok: boolean; profile: QualityProfile }> {
  return api(Q.profiles, { method: 'POST', body: input })
}

export function qualityProfileUpdate(
  input: QualityProfileInput & { id: string },
): Promise<{ ok: boolean; profile: QualityProfile }> {
  return api(Q.profileUpdate, { method: 'POST', body: input })
}

export function qualityProfileDelete(id: string): Promise<{ ok: boolean }> {
  return api(Q.profileDelete, { method: 'POST', body: { id } })
}

export function qualityProfileToggle(
  id: string,
  enabled: boolean,
): Promise<{ ok: boolean; profile: QualityProfile }> {
  return api(Q.profileToggle, { method: 'POST', body: { id, enabled } })
}

export function qualitySettingsSave(
  settings: Partial<QualitySettings>,
): Promise<{ ok: boolean; settings: QualitySettings }> {
  return api(Q.settings, { method: 'POST', body: settings })
}

/** 管理端:AI 超分探测状态(仅用于展示,不发起生成;Q8 已决定不做 AI 超分)。 */
export function qualitySuperResStatus(): Promise<SuperResStatus> {
  return api(Q.superresStatus)
}
