import { api } from '../client'

/** 一次异地备份的结果记录 */
export interface BackupRun {
  id: string
  startedAt: number
  finishedAt: number
  ok: boolean
  trigger: 'schedule' | 'manual'
  file: string
  bytes: number
  files: number
  encrypted: boolean
  error?: string
}

export interface BackupStatus {
  enabled: boolean
  target: string
  intervalHours: number
  keep: number
  hasPassword: boolean
  running: boolean
  lastRun: BackupRun | null
  lastSuccessAt: number
  nextRunAt: number
  staleAfterHours: number
  health: 'disabled' | 'unconfigured' | 'failed' | 'stale' | 'ok' | 'idle'
  archiveCount: number
  archiveBytes: number
  history: BackupRun[]
}

export interface BackupVerifyResult {
  ok: boolean
  file: string
  encrypted: boolean
  createdAt: number
  files: number
  bytes: number
  checked: number
  mismatches: string[]
}

export function getBackupStatus(): Promise<BackupStatus> {
  return api('/api/system/backup/status')
}

/** 异步启动一次手工备份;返回后需轮询状态确认结果 */
export function runBackup(): Promise<{ ok: boolean; running: boolean }> {
  return api('/api/system/backup/run', { method: 'POST', body: {} })
}

/** 恢复演练:解密并校验归档(不覆盖在线数据) */
export function verifyBackup(file?: string): Promise<BackupVerifyResult> {
  return api('/api/system/backup/verify', { method: 'POST', body: file ? { file } : {} })
}

// ---- 照片备份(Android 相册自动备份) ----

/** 一台设备最近一次相册备份的状态,由 Android 端上报并按账号隔离。 */
export interface PhotoBackupDevice {
  /** 服务端按 X-Device-Id 归并的稳定设备标识 */
  id: string
  /** 客户端上报名(机型),为空时前端截取 ID 显示 */
  name?: string
  /** 设备管理里设置的别名(服务端按 X-Device-Id 关联),优先于机型名显示 */
  alias?: string
  /** 备份目标目录(/libN/...) */
  dir?: string
  enabled: boolean
  wifiOnly: boolean
  /** 最近一次结果文案,例如「本次上传 3 张,跳过 1 张,失败 0 张」 */
  result?: string
  uploaded: number
  skipped: number
  failed: number
  /** 已记录指纹数量 */
  keys: number
  lastTs: number
  /** 最近运行时间(unix 秒) */
  ranAt: number
  updated: number
}

/** 当前账号下各设备最近的照片备份状态(按最近运行时间倒序)。 */
export function getPhotoBackupDevices(): Promise<{ devices: PhotoBackupDevice[] }> {
  return api('/api/backup/devices')
}

/** 移除一台设备的备份记录(仅清状态,不影响已上传文件)。 */
export function deletePhotoBackupDevice(deviceId: string): Promise<{ ok: boolean; removed: boolean }> {
  return api('/api/backup/devices/delete', { method: 'POST', body: { deviceId } })
}
