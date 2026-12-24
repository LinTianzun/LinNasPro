// 照片备份状态:把服务端返回的设备状态归纳成一眼可读的健康度与摘要。
// 纯函数,供设备页与单测共用。

import type { PhotoBackupDevice } from '@/api/modules/backup'

export type PhotoBackupHealth = 'disabled' | 'idle' | 'failed' | 'stale' | 'ok'

/**
 * 归纳设备备份健康度:
 * - disabled:设备上已关闭自动备份
 * - idle:开启过但还没有运行记录
 * - failed:最近一次有失败项
 * - stale:超过 staleHours 没有运行(可能未连接 / 后台被系统限制)
 * - ok:正常
 */
export function photoBackupHealth(
  d: Pick<PhotoBackupDevice, 'enabled' | 'failed' | 'ranAt'>,
  nowSec: number,
  staleHours = 48,
): PhotoBackupHealth {
  if (!d.enabled) return 'disabled'
  if (!(d.ranAt > 0)) return 'idle'
  if (d.failed > 0) return 'failed'
  if (nowSec > 0 && nowSec - d.ranAt > staleHours * 3600) return 'stale'
  return 'ok'
}

export const photoBackupHealthLabel: Record<PhotoBackupHealth, string> = {
  disabled: '已关闭',
  idle: '待运行',
  failed: '有失败',
  stale: '已停滞',
  ok: '正常',
}

/** 数量摘要:上传 / 跳过 / 失败 / 已记录。 */
export function photoBackupSummary(
  d: Pick<PhotoBackupDevice, 'uploaded' | 'skipped' | 'failed' | 'keys'>,
): string {
  // 旧版服务端 / 未跑完一轮的状态可能缺字段，缺省按 0 展示，避免出现 "undefined"。
  return `上传 ${d.uploaded ?? 0} · 跳过 ${d.skipped ?? 0} · 失败 ${d.failed ?? 0} · 已记录 ${d.keys ?? 0}`
}
