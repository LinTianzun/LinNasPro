// 存储概览「建议操作」生成:按回收站、重复文件、库使用率、未读告警的真实数据给出可操作项。
// 全部正常时返回空数组,由界面展示「状态良好」卡片。
import { fmtSize } from './format'

export type StorageActionKind = 'trash' | 'duplicates' | 'library' | 'alerts' | 'stale'
export type StorageActionTone = 'info' | 'warn' | 'bad'

export interface StorageAction {
  kind: StorageActionKind
  title: string
  hint: string
  tone: StorageActionTone
  /** kind = library 时指向具体存储库 */
  libId?: string
}

export interface StorageActionLib {
  id: string
  name: string
  usedPct: number
  freeBytes: number
}

export interface StorageActionInput {
  trashCount: number
  trashBytes: number
  /** 重复文件是否已扫描过(有扫描时间或已有结果都算) */
  dupScanned: boolean
  /** 重复文件候选组数(优先用服务端 candidateGroups) */
  dupGroups: number
  dupWastedBytes: number
  libs: StorageActionLib[]
  unreadAlerts: number
  /** 超过一年未修改的文件数与占用(索引无访问时间,以修改时间近似) */
  staleCount: number
  staleBytes: number
}

export function buildStorageActions(input: StorageActionInput): StorageAction[] {
  const actions: StorageAction[] = []

  if (input.unreadAlerts > 0) {
    actions.push({
      kind: 'alerts',
      title: `${input.unreadAlerts} 条未读告警`,
      hint: '查看并处理存储告警',
      tone: 'warn',
    })
  }

  for (const lib of input.libs) {
    if (lib.usedPct >= 90) {
      actions.push({
        kind: 'library',
        libId: lib.id,
        title: `「${lib.name}」使用率 ${Math.round(lib.usedPct)}%`,
        hint: `剩余 ${fmtSize(lib.freeBytes)} 可用,建议清理或扩容`,
        tone: 'bad',
      })
    }
  }

  if (!input.dupScanned) {
    actions.push({
      kind: 'duplicates',
      title: '还没有扫描重复文件',
      hint: '扫描只读,清理前需要人工确认',
      tone: 'info',
    })
  } else if (input.dupGroups > 0) {
    actions.push({
      kind: 'duplicates',
      title: `发现 ${input.dupGroups} 组重复文件`,
      hint: `最多可释放 ${fmtSize(input.dupWastedBytes)}`,
      tone: 'warn',
    })
  }

  if (input.trashCount > 0) {
    actions.push({
      kind: 'trash',
      title: `回收站有 ${input.trashCount} 项文件`,
      hint: `占用 ${fmtSize(input.trashBytes)},可清理或恢复`,
      tone: 'warn',
    })
  }

  if (input.staleCount > 0) {
    actions.push({
      kind: 'stale',
      title: `${input.staleCount} 个文件超过一年未变动`,
      hint: `占用 ${fmtSize(input.staleBytes)},可归档或清理`,
      tone: 'info',
    })
  }

  return actions
}
