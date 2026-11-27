// 播放进度策略 —— 与 Android 端 PlaybackProgressPolicy 同源语义:
// - 保存条件:播放超过 10 秒,且距结尾超过 30 秒(片尾/试听片段不保存)
// - 清除条件:进度小于 3 秒(重看)或距结尾不足 3 秒(看完了)
// - 恢复:本地与服务端进度取"更新时间较新"者;不足 5 秒不恢复

const SAVE_MIN_INTO = 10
const SAVE_MIN_TAIL = 30
const CLEAR_MIN_INTO = 3
const CLEAR_MIN_TAIL = 3
const RESUME_MIN = 5

export interface ProgressRecord {
  position: number
  duration: number
  updated: number // unix 秒
}

/** 是否应把该进度持久化(本地与服务端同规则)。 */
export function shouldSave(position: number, duration: number): boolean {
  if (duration <= 0 || position <= 0) return false
  if (position < SAVE_MIN_INTO) return false
  if (duration - position < SAVE_MIN_TAIL) return false
  return true
}

/** 是否应清除已有进度(重看 / 看完)。 */
export function shouldClear(position: number, duration: number): boolean {
  if (duration <= 0) return false
  return position < CLEAR_MIN_INTO || duration - position < CLEAR_MIN_TAIL
}

/** 恢复位置:取较新的一方;太靠前(不足 5 秒)返回 0 不恢复。 */
export function resumePosition(local: ProgressRecord | null, remote: ProgressRecord | null, duration: number): number {
  let pick: ProgressRecord | null = null
  if (local && remote) pick = local.updated >= remote.updated ? local : remote
  else pick = local ?? remote
  if (!pick) return 0
  if (pick.position < RESUME_MIN) return 0
  if (duration > 0 && pick.position > duration - CLEAR_MIN_TAIL) return 0
  return pick.position
}

/** 本地进度 localStorage 键(与旧版 Web 兼容:linnas_pos:<vpath>)。 */
export function localPosKey(vpath: string): string {
  return `linnas_pos:${vpath}`
}

export function loadLocalPos(vpath: string): ProgressRecord | null {
  try {
    const raw = localStorage.getItem(localPosKey(vpath))
    if (!raw) return null
    const obj = JSON.parse(raw) as { p?: number; d?: number; t?: number }
    if (!obj || typeof obj.p !== 'number') return null
    return { position: obj.p, duration: obj.d ?? 0, updated: obj.t ?? 0 }
  } catch {
    return null
  }
}

export function saveLocalPos(vpath: string, position: number, duration: number): void {
  try {
    if (duration > 0 && shouldClear(position, duration)) {
      localStorage.removeItem(localPosKey(vpath))
      return
    }
    localStorage.setItem(
      localPosKey(vpath),
      JSON.stringify({ p: position, d: duration, t: Math.floor(Date.now() / 1000) }),
    )
  } catch {
    /* 忽略隐私模式等存储失败 */
  }
}
