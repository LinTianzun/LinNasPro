// 总览「继续观看」的行数据(纯函数,便于单测):
// 筛选口径与 Android 媒体页 MediaWatchCard 一致 —— 只保留视频条目,按 updated 倒序取前 N 条。
import type { PlaybackInfo } from '@/api/modules/media'
import { fileKind, fmtTime } from '@/lib/format'

export interface ResumeRow {
  vpath: string
  name: string
  kind: string
  icon: string
  pct: number
  /** 剩余时长文案(「8 分钟」) */
  left: string
  /** 兜底副标题(行内实际只渲染 还剩 / 已看 两段,保留给 e2e 与无障碍 title) */
  sub: string
  item: PlaybackInfo
}

const RESUME_ICON: Record<string, string> = { video: 'play', audio: 'music', image: 'image' }

/** 虚拟路径末段文件名。 */
export function resumeName(vpath: string): string {
  return vpath.split('/').filter(Boolean).pop() ?? vpath
}

/** 剩余时长文案:不足 1 分钟按秒,否则「N 分钟」。 */
export function fmtRemain(sec: number): string {
  const s = Math.max(0, Math.round(sec))
  if (s < 60) return s + ' 秒'
  const m = Math.round(s / 60)
  if (m < 60) return m + ' 分钟'
  return Math.floor(m / 60) + ' 小时 ' + (m % 60) + ' 分'
}

/** 从 /api/playback/recent 的条目生成「继续观看」行:只留视频、按更新时间倒序、取前 max 条。 */
export function resumeRowsOf(items: PlaybackInfo[], max = 3): ResumeRow[] {
  return items
    .filter((i) => i.duration > 0 && i.position > 0)
    .filter((i) => fileKind(resumeName(i.vpath)) === 'video')
    .slice()
    .sort((a, b) => b.updated - a.updated)
    .slice(0, max)
    .map((i) => {
      const name = resumeName(i.vpath)
      const kind = fileKind(name)
      const pct = Math.min(100, Math.round((i.position / i.duration) * 100))
      return {
        vpath: i.vpath,
        name,
        kind,
        icon: RESUME_ICON[kind] ?? 'file',
        pct,
        left: fmtRemain(i.duration - i.position),
        sub: '已看 ' + pct + '% · 还剩 ' + fmtRemain(i.duration - i.position) + ' · ' + fmtTime(i.updated),
        item: i,
      }
    })
}
