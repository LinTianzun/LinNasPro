// tasks store 单测:验证过滤、控制操作转发与 SSE 生命周期。
// 服务端是单一真源,store 只拉取 / 渲染 / 转发;这里 mock 掉 API 模块,
// 只验证 store 自身的编排逻辑(不真发网络请求)。
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { setLocalTaskDriver, useTaskStore } from './tasks'
import type { Task, TaskState } from '@/api/modules/tasks'

// mock 掉 API 模块:openTaskStream 返回一个永不 resolve 的 promise,
// 这样 start() 后 SSE 处于「已连接」挂起态,便于断言 connected / stopStream。
vi.mock('@/api/modules/tasks', () => {
  let resolveStream: (() => void) | null = null
  return {
    isTerminal: (s: TaskState) => s === 'done' || s === 'failed' || s === 'canceled',
    listTasks: vi.fn(async () => ({ tasks: currentTasks })),
    pauseTask: vi.fn(async () => ({ ok: true })),
    resumeTask: vi.fn(async () => ({ ok: true })),
    cancelTask: vi.fn(async () => ({ ok: true })),
    removeTask: vi.fn(async () => ({ ok: true })),
    openTaskStream: vi.fn(
      (_onEvent: unknown, signal: AbortSignal, onOpen?: () => void) =>
        new Promise<void>((resolve) => {
          resolveStream = resolve
          onOpen?.()
          signal.addEventListener('abort', () => resolveStream?.())
        }),
    ),
  }
})

import {
  cancelTask,
  listTasks,
  openTaskStream,
  pauseTask,
  removeTask,
  resumeTask,
} from '@/api/modules/tasks'

// listTasks mock 读取的可变数据源;每个用例通过改写它来构造不同列表。
let currentTasks: Task[] = []

function mkTask(id: string, kind: Task['kind'], state: TaskState, done = 0, total = 100): Task {
  return {
    id,
    kind,
    state,
    title: `任务${id}`,
    totalBytes: total,
    doneBytes: done,
    createdAt: 1,
    updatedAt: 1,
  }
}

beforeEach(() => {
  setActivePinia(createPinia())
  currentTasks = []
  vi.clearAllMocks()
})

describe('tasks store 过滤与派生', () => {
  it('filter=all 返回全部,按 kind 过滤正确', async () => {
    currentTasks = [
      mkTask('u1', 'upload', 'running'),
      mkTask('d1', 'download', 'done'),
      mkTask('b1', 'photo_backup', 'failed'),
    ]
    const store = useTaskStore()
    await store.load()
    expect(store.filtered).toHaveLength(3)
    expect(store.activeCount).toBe(1) // 仅 running
    expect(store.errorCount).toBe(1)

    store.setFilter('upload')
    expect(store.filtered.map((t) => t.id)).toEqual(['u1'])
    store.setFilter('download')
    expect(store.filtered.map((t) => t.id)).toEqual(['d1'])
    store.setFilter('photo_backup')
    expect(store.filtered.map((t) => t.id)).toEqual(['b1'])
  })

  it('totalProgress 按活跃任务聚合,无活跃任务时为 0', async () => {
    currentTasks = [
      mkTask('u1', 'upload', 'running', 50, 100),
      mkTask('d1', 'download', 'done', 100, 100),
    ]
    const store = useTaskStore()
    await store.load()
    // 活跃只有 u1:50/100 = 50%;done 不计入
    expect(store.totalProgress).toBe(50)

    currentTasks = [mkTask('d1', 'download', 'done', 100, 100)]
    await store.load()
    expect(store.totalProgress).toBe(0)
  })

  it('totalBytes 为 0 的活跃任务不产生除零,progress 为 0', async () => {
    currentTasks = [mkTask('u1', 'upload', 'running', 0, 0)]
    const store = useTaskStore()
    await store.load()
    expect(store.totalProgress).toBe(0)
  })
})

describe('tasks store 控制操作', () => {
  it('pause/cancel/remove 转发到对应 API 并重新拉取', async () => {
    currentTasks = [
      mkTask('u1', 'upload', 'running'),
      mkTask('d1', 'download', 'done'),
    ]
    const store = useTaskStore()
    await store.load()

    await store.pause('u1')
    expect(pauseTask).toHaveBeenCalledWith('u1')

    await store.cancel('u1')
    expect(cancelTask).toHaveBeenCalledWith('u1')

    await store.remove('d1')
    expect(removeTask).toHaveBeenCalledWith('d1')
  })

  it('resume 转发到 resumeTask(暂停/失败任务恢复)', async () => {
    currentTasks = [mkTask('u1', 'upload', 'paused')]
    const store = useTaskStore()
    await store.load()
    await store.resume('u1')
    expect(resumeTask).toHaveBeenCalledWith('u1')
  })

  it('clearFinished 只移除终端态任务', async () => {
    currentTasks = [
      mkTask('u1', 'upload', 'running'),
      mkTask('d1', 'download', 'done'),
      mkTask('b1', 'photo_backup', 'failed'),
    ]
    const store = useTaskStore()
    await store.load()
    await store.clearFinished()
    // 只对 done / failed 调用 remove,running 不动
    expect(removeTask).toHaveBeenCalledTimes(2)
    expect(removeTask).toHaveBeenCalledWith('d1')
    expect(removeTask).toHaveBeenCalledWith('b1')
  })

  it('pauseAll 只暂停 running / pending 任务', async () => {
    currentTasks = [
      mkTask('u1', 'upload', 'running'),
      mkTask('u2', 'upload', 'pending'),
      mkTask('u3', 'upload', 'paused'),
      mkTask('u4', 'upload', 'done'),
    ]
    const store = useTaskStore()
    await store.load()
    await store.pauseAll()
    expect(pauseTask).toHaveBeenCalledTimes(2)
    expect(pauseTask).toHaveBeenCalledWith('u1')
    expect(pauseTask).toHaveBeenCalledWith('u2')
  })
})

describe('tasks store SSE 生命周期', () => {
  it('start 在已连接时幂等,不重复建连', async () => {
    currentTasks = [mkTask('u1', 'upload', 'running')]
    const store = useTaskStore()
    store.start()
    await vi.waitFor(() => expect(openTaskStream).toHaveBeenCalled())
    expect(store.connected).toBe(true)

    // 已连接时再次 start:abortCtl 仍在,不应重复拉取 / 建连
    vi.clearAllMocks()
    store.start()
    expect(openTaskStream).not.toHaveBeenCalled()
    expect(listTasks).not.toHaveBeenCalled()

    store.stopStream()
  })

  it('start 在已停止后可重新连接', async () => {
    const store = useTaskStore()
    store.start()
    await vi.waitFor(() => expect(openTaskStream).toHaveBeenCalled())
    store.stopStream()

    vi.clearAllMocks()
    store.start()
    await vi.waitFor(() => expect(openTaskStream).toHaveBeenCalled())
    store.stopStream()
  })
})

describe('tasks store 驱动本地上传执行器', () => {
  it('pause/resume/cancel 会按 taskId 驱动本地协程(桥接),动作与状态一致', async () => {
    currentTasks = [mkTask('u1', 'upload', 'running')]
    const store = useTaskStore()
    await store.load()

    const calls: Array<[string, string]> = []
    setLocalTaskDriver((id, action) => calls.push([id, action]))

    await store.pause('u1')
    await store.resume('u1')
    await store.cancel('u1')

    expect(calls).toEqual([
      ['u1', 'pause'],
      ['u1', 'resume'],
      ['u1', 'cancel'],
    ])
    // 桥接不重复调服务端接口:每次操作只调一次对应 API
    expect(pauseTask).toHaveBeenCalledTimes(1)
    expect(resumeTask).toHaveBeenCalledTimes(1)
    expect(cancelTask).toHaveBeenCalledTimes(1)

    setLocalTaskDriver(() => {})
  })

  it('未注册桥接时控制操作不抛异常(仅服务端状态)', async () => {
    currentTasks = [mkTask('u2', 'upload', 'running')]
    const store = useTaskStore()
    await store.load()
    setLocalTaskDriver(() => {})
    await expect(store.pause('u2')).resolves.toBeUndefined()
  })
})
