// 存储库健康判定:使用率、该库告警(overview.alerts.libId)与所在磁盘健康三者取最严重级别。
// 纯逻辑,便于单测;界面只负责按 level 渲染对应 pill。

export type LibHealthLevel = 'ok' | 'warn' | 'bad'

export interface LibHealthInfo {
  level: LibHealthLevel
  label: '良好' | '注意' | '警告'
  reasons: string[]
}

export interface LibAlertRef {
  level: string
}

export interface LibDiskRef {
  drive: string
  healthStatus: string
}

/** 从 Windows 路径取出盘符(大写,如 H:);非盘符路径返回空串。 */
export function driveOfPath(path: string): string {
  const m = /^\s*([A-Za-z]):[\\/]/.exec(path ?? '')
  return m ? `${m[1].toUpperCase()}:` : ''
}

function normalizeDrive(drive: string): string {
  const t = (drive ?? '').trim().toUpperCase()
  if (!t) return ''
  return /^[A-Z]:$/.test(t) ? t : /^[A-Z]$/.test(t) ? `${t}:` : t
}

const LEVEL_LABELS: Record<LibHealthLevel, LibHealthInfo['label']> = { ok: '良好', warn: '注意', bad: '警告' }

export function libHealth(input: {
  usedPct: number
  path: string
  alerts?: LibAlertRef[]
  disks?: LibDiskRef[]
  diskSupported?: boolean
  /** 路径当前不可访问(离线/盘符失效) */
  offline?: boolean
  /** 存储库配置为只读 */
  readOnly?: boolean
}): LibHealthInfo {
  const reasons: string[] = []
  let level: LibHealthLevel = 'ok'
  const bump = (next: LibHealthLevel) => {
    if (next === 'bad' || (next === 'warn' && level === 'ok')) level = next
  }

  if (input.offline) {
    bump('bad')
    reasons.push('路径不可访问')
  }
  if (input.readOnly) {
    reasons.push('只读')
  }

  const used = Number.isFinite(input.usedPct) ? Math.max(0, input.usedPct) : 0
  if (used >= 90) {
    bump('warn')
    reasons.push(`使用率 ${Math.round(used)}%`)
  }

  for (const a of input.alerts ?? []) {
    const lv = (a.level || '').toLowerCase()
    if (lv === 'error' || lv === 'critical' || lv === 'bad') {
      bump('bad')
      reasons.push('存在错误告警')
    } else if (lv === 'warn' || lv === 'warning') {
      bump('warn')
      reasons.push('存在告警')
    }
  }

  if (input.diskSupported && input.disks && input.disks.length > 0) {
    const drive = driveOfPath(input.path)
    if (drive) {
      for (const d of input.disks) {
        if (normalizeDrive(d.drive) === drive && d.healthStatus && d.healthStatus !== 'Healthy') {
          bump('bad')
          reasons.push(`磁盘 ${drive} 状态异常`)
          break
        }
      }
    }
  }

  return {
    level,
    label: LEVEL_LABELS[level],
    reasons: [...new Set(reasons)],
  }
}

/** 相对时间:刚刚 / N 分钟前 / N 小时前 / N 天前。 */
export function formatAgo(unix: number, nowSeconds = Date.now() / 1000): string {
  if (!Number.isFinite(unix) || unix <= 0) return '—'
  const diff = Math.max(0, nowSeconds - unix)
  if (diff < 60) return '刚刚'
  if (diff < 3600) return `${Math.floor(diff / 60)} 分钟前`
  if (diff < 86400) return `${Math.floor(diff / 3600)} 小时前`
  return `${Math.floor(diff / 86400)} 天前`
}
