// 滚动窗口测速 —— 与 Android 端 SpeedMeter 同源逻辑:保留最近窗口内的
// (时间, 累计字节) 采样,速率 = (尾 - 首) / 时间差。

const WINDOW_MS = 3000

export class SpeedMeter {
  private samples: { t: number; bytes: number }[] = []

  /** 记录一次进度(bytes 为累计已传字节)。 */
  push(bytes: number): void {
    const now = Date.now()
    this.samples.push({ t: now, bytes })
    while (this.samples.length > 2 && now - this.samples[0].t > WINDOW_MS) {
      this.samples.shift()
    }
  }

  /** 当前速率(bytes/s);样本不足返回 0。 */
  speed(): number {
    if (this.samples.length < 2) return 0
    const first = this.samples[0]
    const last = this.samples[this.samples.length - 1]
    const dt = (last.t - first.t) / 1000
    if (dt <= 0) return 0
    return Math.max(0, (last.bytes - first.bytes) / dt)
  }

  reset(): void {
    this.samples = []
  }
}

/** 速率格式化:B/s → MB/s。 */
export function fmtSpeed(bytesPerSec: number): string {
  if (!Number.isFinite(bytesPerSec) || bytesPerSec <= 0) return '0 KB/s'
  if (bytesPerSec < 1024 * 1024) return `${(bytesPerSec / 1024).toFixed(0)} KB/s`
  return `${(bytesPerSec / 1024 / 1024).toFixed(1)} MB/s`
}
