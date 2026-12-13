// 分享访问明细 → 「访问统计」弹窗里的行。
// 服务端 GET /api/shares/access?id= 返回 {items:[{at,ip,ua,action,result}],cap}，
// 明细只给管理员/创建者，列表接口只带汇总数字。
import { fmtDateTime } from './format'

export type ShareAccessAction = 'visit' | 'download' | string
export type ShareAccessResult = 'ok' | 'password-fail' | 'expired' | 'blocked' | string

export interface ShareAccessItem {
  at: number
  ip?: string
  ua?: string
  action: ShareAccessAction
  result: ShareAccessResult
}

export interface StatRow {
  label: string
  value: string
}

const ACTION_TEXT: Record<string, string> = {
  visit: '浏览',
  download: '下载',
}
const RESULT_TEXT: Record<string, string> = {
  ok: '成功',
  'password-fail': '密码错误',
  expired: '链接过期',
  blocked: '已拦截',
}

/** UA 只留前 48 字符：弹窗窄，完整串在 title 里也没有可读性。 */
export function shortUa(ua?: string, max = 48): string {
  if (!ua) return ''
  return ua.length > max ? `${ua.slice(0, max)}…` : ua
}

/** 明细区块：一行小标题 + 每条明细一行；没有记录时只留一行占位。 */
export function shareAccessSection(items: ShareAccessItem[], cap = 50): StatRow[] {
  if (!items || items.length === 0) return [{ label: '最近访问明细', value: '暂无记录' }]
  return [{ label: '最近访问明细', value: `最近 ${items.length} 条（最多 ${cap} 条）` }, ...shareAccessRows(items)]
}

/** 把单条明细转成弹窗行（时间 · 动作 · 结果 / IP · UA）。 */
export function shareAccessRows(items: ShareAccessItem[]): StatRow[] {
  return (items || []).map((it) => {
    const action = ACTION_TEXT[it.action] || it.action
    const result = RESULT_TEXT[it.result] || it.result
    const ua = shortUa(it.ua)
    return {
      label: `${fmtDateTime(it.at)} · ${action} · ${result}`,
      value: ua ? `${it.ip || '—'} · ${ua}` : it.ip || '—',
    }
  })
}
