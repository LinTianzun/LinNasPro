// 回收站保留策略的纯逻辑:剩余天数文案与策略说明。
//
// 为什么单独抽出来:保留天数来自 /api/counts 的 trashRetentionDays(设置页可改,
// 0 = 不自动清理),以前在 BrowseView 里写死 30 天,管理员改成 7 天后倒计时仍按
// 30 算、填 0 时还会显示一个永远不会到的倒计时。抽成纯函数后可以直接用单测钉住
// 「0 不显示倒计时」「按传入天数算」两条语义,不必挂载四千行的组件。

/** 默认保留天数,与服务端 defaultTrashRetentionDays 一致(旧服务端不带字段时兜底)。 */
export const DEFAULT_TRASH_RETENTION_DAYS = 30

/**
 * 单条回收站内容的剩余时间文案。
 * @param trashedAt 删除时间(Unix 秒);缺省返回占位符。
 * @param retentionDays 保留天数,0 表示不自动清理。
 * @param now 当前时间(毫秒),便于测试注入。
 */
export function remainText(trashedAt?: number, retentionDays = DEFAULT_TRASH_RETENTION_DAYS, now = Date.now()): string {
  if (!trashedAt) return '—'
  // 0 = 不自动清理:不存在「剩余」这回事,不能倒计时。
  if (!retentionDays) return '长期保留'
  const elapsedDays = (now / 1000 - trashedAt) / 86400
  const days = Math.ceil(retentionDays - elapsedDays)
  return days > 0 ? `${days} 天` : '即将清理'
}

/**
 * 剩余时间紧迫度:>7 天中性、≤3 天提醒、≤1 天紧急、已过期删除线。
 * 0（不自动清理）永远返回 calm——没有倒计时就不该制造紧迫感。
 */
export type RemainTier = 'calm' | 'soon' | 'urgent' | 'expired'
export function remainTier(trashedAt?: number, retentionDays = DEFAULT_TRASH_RETENTION_DAYS, now = Date.now()): RemainTier {
  if (!trashedAt || !retentionDays) return 'calm'
  const days = retentionDays - (now / 1000 - trashedAt) / 86400
  if (days <= 0) return 'expired'
  if (days <= 1) return 'urgent'
  if (days <= 3) return 'soon'
  return 'calm'
}

/** 回收站顶部的策略说明。 */
export function trashPolicyText(retentionDays: number): string {
  return retentionDays
    ? `保留 ${retentionDays} 天,到期自动清理`
    : '不自动清理,文件会一直保留到手动删除'
}

/** 列表头文案:不自动清理时「剩余」不成立,改成「保留」。 */
export function remainHeader(retentionDays: number): string {
  return retentionDays ? '剩余' : '保留'
}

/** 回收站概览:项数、占用与紧迫度分布,用于顶部策略卡的统计条与分段条。 */
export interface TrashSummary {
  count: number
  size: number
  expired: number
  urgent: number
  soon: number
  calm: number
  /** 已到期 + 1 天内 + 3 天内,用于「即将到期」提醒。 */
  expiring: number
}

export function trashSummary(
  rows: readonly { size?: number; time?: number }[],
  retentionDays = DEFAULT_TRASH_RETENTION_DAYS,
  now = Date.now(),
): TrashSummary {
  const out: TrashSummary = { count: 0, size: 0, expired: 0, urgent: 0, soon: 0, calm: 0, expiring: 0 }
  for (const r of rows) {
    out.count++
    out.size += r.size ?? 0
    if (!retentionDays) { out.calm++; continue }
    const tier = remainTier(r.time, retentionDays, now)
    out[tier]++
  }
  out.expiring = out.expired + out.urgent + out.soon
  return out
}
