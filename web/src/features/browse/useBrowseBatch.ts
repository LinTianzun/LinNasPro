// 批量进度与「逐项重试」的纯状态机:从 BrowseView 抽出,便于单测。
// 规则:
//  - 单请求操作(移动/复制)用 withBatchRunning:进行中不确定进度,结束就收起;
//  - 条目级操作(删除)用 runPerItem:有失败时**不收起**,留住失败清单供「重试失败项」。
import { ref, type Ref } from 'vue'

export interface BatchState {
  label: string
  total: number
  done: number
  failed: number
  /** 单请求操作没有可数的条目:进度条走不确定态。 */
  indeterminate?: boolean
  /** 失败项清单:只在条目级循环里有,重试按它重跑,不用重新勾选。 */
  failedPaths?: string[]
  retry?: () => void
}

export interface BrowseBatchApi {
  batch: Ref<BatchState | null>
  withBatchRunning: <T>(label: string, fn: () => Promise<T>) => Promise<T>
  runPerItem: (
    label: string,
    targets: string[],
    run: (vp: string) => Promise<unknown>,
    onError: (vp: string, err: unknown) => void,
  ) => Promise<void>
}

export function useBrowseBatch(): BrowseBatchApi {
  const batch = ref<BatchState | null>(null)

  async function withBatchRunning<T>(label: string, fn: () => Promise<T>): Promise<T> {
    batch.value = { label, total: 0, done: 0, failed: 0, indeterminate: true }
    try {
      return await fn()
    } finally {
      batch.value = null
    }
  }

  async function runPerItem(
    label: string,
    targets: string[],
    run: (vp: string) => Promise<unknown>,
    onError: (vp: string, err: unknown) => void,
  ): Promise<void> {
    const state: BatchState = { label, total: targets.length, done: 0, failed: 0, failedPaths: [] }
    batch.value = state
    for (const vp of targets) {
      try {
        await run(vp)
      } catch (e) {
        state.failed++
        state.failedPaths!.push(vp)
        onError(vp, e)
      }
      state.done++
    }
    if (state.failed && state.failedPaths?.length) {
      const failed = [...state.failedPaths]
      // 重试只重跑失败的那几条;成功过的不会再来一次。
      state.retry = () => { void runPerItem(label, failed, run, onError) }
    } else {
      batch.value = null
    }
  }

  return { batch, withBatchRunning, runPerItem }
}
