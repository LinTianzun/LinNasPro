// 保险箱导出进度提示的纯文案工具(PlayerModal 的进度 toast 与单测共用)。
export interface ExportProgressInfo {
  state?: string
  queuePosition?: number
  speedBps?: number
  etaSeconds?: number
}

export function formatBytes(n: number): string {
  if (!Number.isFinite(n) || n <= 0) return '0 B'
  if (n < 1024) return `${Math.round(n)} B`
  if (n < 1024 * 1024) return `${(n / 1024).toFixed(1)} KB`
  if (n < 1024 * 1024 * 1024) return `${(n / 1024 / 1024).toFixed(1)} MB`
  return `${(n / 1024 / 1024 / 1024).toFixed(2)} GB`
}

export function formatByteRate(bps: number | undefined): string {
  if (!bps || !Number.isFinite(bps) || bps <= 0) return ''
  return `${formatBytes(bps)}/s`
}

export function formatEta(seconds: number | undefined): string {
  if (!seconds || !Number.isFinite(seconds) || seconds <= 0) return ''
  const s = Math.ceil(seconds)
  if (s < 60) return `${s} 秒`
  const m = Math.floor(s / 60)
  const rs = s % 60
  if (m < 60) return rs > 0 ? `${m} 分 ${rs} 秒` : `${m} 分钟`
  const h = Math.floor(m / 60)
  const rm = m % 60
  return rm > 0 ? `${h} 小时 ${rm} 分` : `${h} 小时`
}

/** 返回 " · 12.3 MB/s · 剩余约 1 分 20 秒" / " · 排队第 2 位" 形态的后缀(无信息时为空串)。 */
export function exportProgressSuffix(info?: ExportProgressInfo): string {
  if (!info) return ''
  const parts: string[] = []
  if (info.state === 'pending' && info.queuePosition && info.queuePosition > 0) {
    parts.push(`排队第 ${info.queuePosition} 位`)
  }
  const rate = formatByteRate(info.speedBps)
  if (rate) parts.push(rate)
  const eta = formatEta(info.etaSeconds)
  if (eta) parts.push(`剩余约 ${eta}`)
  return parts.length ? ` · ${parts.join(' · ')}` : ''
}