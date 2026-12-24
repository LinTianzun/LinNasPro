// 用户反馈:提交到管理员配置的 GitHub 仓库 Issues。
import { api } from '../client'

export type FeedbackCategory = 'bug' | 'feature' | 'experience' | 'other'

export const FEEDBACK_CATEGORIES: { value: FeedbackCategory; label: string; desc: string }[] = [
  { value: 'bug', label: '缺陷反馈', desc: '功能异常、报错、显示错位' },
  { value: 'feature', label: '功能建议', desc: '希望新增的能力或入口' },
  { value: 'experience', label: '体验优化', desc: '操作手感、视觉与文案改进' },
  { value: 'other', label: '其他反馈', desc: '其他想告诉开发者的内容' },
]

export interface FeedbackStatus {
  configured: boolean
  repo: string
  repoUrl: string
  issuesUrl: string
  tokenSource: 'env' | 'config' | ''
}

export interface FeedbackInput {
  category: FeedbackCategory
  title: string
  content: string
  contact?: string
  platform: 'web' | 'android'
  clientVersion?: string
  diagnostics?: string
}

export interface FeedbackSubmitResult {
  ok: boolean
  number: number
  url: string
  repo: string
}

export interface FeedbackHistoryItem {
  id: string
  number: number
  url: string
  repo: string
  category: FeedbackCategory
  categoryLabel?: string
  title: string
  platform: 'web' | 'android'
  clientVersion?: string
  createdAt: number
}

/** 当前账号提交过的反馈（最新在前）；旧版服务端没有该接口时调用方应静默降级。 */
export function feedbackHistory(): Promise<{ items: FeedbackHistoryItem[] }> {
  return api<{ items: FeedbackHistoryItem[] }>('/api/feedback/history', { noCache: true })
}

export function feedbackStatus(): Promise<FeedbackStatus> {
  return api<FeedbackStatus>('/api/feedback/status', { noCache: true })
}

export function submitFeedback(input: FeedbackInput): Promise<FeedbackSubmitResult> {
  return api<FeedbackSubmitResult>('/api/feedback', { method: 'POST', body: input, timeoutMs: 25000 })
}

/** 附加到 Issue 的诊断信息(不含任何账号凭据)。 */
export function buildWebDiagnostics(): string {
  const lines: string[] = []
  lines.push(`Web 管理端 ${typeof __WEB_VERSION__ === 'string' ? __WEB_VERSION__ : 'unknown'}`)
  lines.push(`页面：${location.pathname}${location.hash}`)
  lines.push(`浏览器：${navigator.userAgent}`)
  lines.push(`语言/时区：${navigator.language} / ${Intl.DateTimeFormat().resolvedOptions().timeZone}`)
  lines.push(`视口：${window.innerWidth}×${window.innerHeight} @${window.devicePixelRatio || 1}x`)
  lines.push(`平台：${navigator.platform}`)
  return lines.join('\n')
}