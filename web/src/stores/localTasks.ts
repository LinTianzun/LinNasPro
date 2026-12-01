// 本地（页面内）长任务的展示登记簿。
//
// 统一任务中心的「展示层汇总」（审查报告 §7 改进方案 1）：ZIP 打包、自动整理、
// 存储快照备份、保险箱导入导出这类操作**执行层不动**——各自仍在自己的页面里跑、
// 用自己的轮询拿进度——只是把「正在做什么、到哪一步了」登记到这里，
// 任务中心据此多渲染几行，用户不必为了看进度在页面间来回找。
//
// 约定：
// - 只登记**用户可感知的长任务**（几秒以上、有进度或阶段），不要登记单次请求。
// - id 用 `kind:业务键` 形状，保证同一操作重复登记时能就地更新而不是刷屏。
// - 生产者负责在操作结束时调 remove(id) / 把 state 置为 done|failed；
//   组件卸载导致的登记残留由 clearFinished() 与页面进入时的 stale 清理兜住。
import { defineStore } from 'pinia'
import { computed, ref } from 'vue'

/** 汇总面板里可见的本地任务类别。 */
export type LocalTaskKind = 'zip' | 'organize' | 'backup' | 'vault' | 'other'

/** 本地任务状态：只有「进行中 / 已完成 / 失败」三态，暂停等控制仍由各页面自己负责。 */
export type LocalTaskState = 'running' | 'done' | 'failed'

export interface LocalTask {
  /** 稳定 id，形如 `zip:打包下载`，同 id 重复登记会就地更新。 */
  id: string
  kind: LocalTaskKind
  /** 面板里显示的主文案，例如「打包下载 12 项」。 */
  title: string
  /** 可选的次要文案，例如「3/12 项」「正在扫描」。 */
  detail?: string
  state: LocalTaskState
  /** 0-100；没有确定进度时留空，面板显示不确定进度条。 */
  percent?: number
  /** 首次登记时间（毫秒），用于排序；更新时保留原值。 */
  startedAt: number
}

export const LOCAL_TASK_KIND_LABEL: Record<LocalTaskKind, string> = {
  zip: '打包下载',
  organize: '自动整理',
  backup: '存储备份',
  vault: '保险箱',
  other: '其他',
}

export const useLocalTaskStore = defineStore('localTasks', () => {
  const items = ref<LocalTask[]>([])

  /** 按 startedAt 倒序：最新登记的在最上面，与服务端任务列表的观感一致。 */
  const ordered = computed(() => [...items.value].sort((a, b) => b.startedAt - a.startedAt))

  const runningCount = computed(() => items.value.filter((t) => t.state === 'running').length)

  /**
   * 登记或更新一个任务。
   *
   * 已存在同 id 时只覆盖传入字段（`startedAt` 保持首次登记时间），
   * 这样可以「先登记为 running，结束时只改 state」，不必重复传 title。
   */
  function upsert(patch: Pick<LocalTask, 'id' | 'kind' | 'title'> & Partial<LocalTask>): void {
    const idx = items.value.findIndex((t) => t.id === patch.id)
    if (idx >= 0) {
      const prev = items.value[idx]
      items.value[idx] = { ...prev, ...patch, startedAt: prev.startedAt }
      return
    }
    items.value.push({ state: 'running', startedAt: Date.now(), ...patch })
  }

  function remove(id: string): void {
    const idx = items.value.findIndex((t) => t.id === id)
    if (idx >= 0) items.value.splice(idx, 1)
  }

  /** 清掉已结束（done / failed）的条目；「全部完成」与页面切走时调用。 */
  function clearFinished(): void {
    items.value = items.value.filter((t) => t.state === 'running')
  }

  function reset(): void {
    items.value = []
  }

  return { items, ordered, runningCount, upsert, remove, clearFinished, reset }
})