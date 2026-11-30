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
