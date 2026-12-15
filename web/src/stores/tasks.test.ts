// tasks store 单测:验证过滤、控制操作转发与 SSE 生命周期。
// 服务端是单一真源,store 只拉取 / 渲染 / 转发;这里 mock 掉 API 模块,
// 只验证 store 自身的编排逻辑(不真发网络请求)。
import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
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
    getTask: vi.fn(async (id: string) => {
      const t = currentTasks.find((x) => x.id === id)
      if (t) return t
      // 与真实客户端保持一致:任务不存在时抛 ApiError(404),store 据此剔除本地条目
      const { ApiError } = await import('@/api/client')
      throw new ApiError(404, '任务不存在')
    }),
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
  getTask,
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

  it('resumeTask 返回 ok:false 时不启动假 pump,ok:true 才驱动;两种情况下都刷新列表', async () => {
    currentTasks = [mkTask('u1', 'upload', 'failed')]
    const store = useTaskStore()
    const calls: string[] = []
    setLocalTaskDriver((id, action) => calls.push(`${id}:${action}`))

    vi.mocked(resumeTask).mockResolvedValueOnce({ ok: false })
    await store.resume('u1')
    expect(calls).toEqual([])
    expect(listTasks).toHaveBeenCalled()

    vi.mocked(resumeTask).mockResolvedValueOnce({ ok: true })
    await store.resume('u1')
    expect(calls).toEqual(['u1:resume'])

    setLocalTaskDriver(() => {})
  })
})

// ---- SSE 增量合并 ----
// 服务端每个事件只带 {type, id}。验证:单条按 id 精确更新;突发多条合并成一次快照;
// 请求次数与服务端事件条数解耦(大目录打包下载时每写一个文件就推一条 update)。
describe('tasks store SSE 增量合并', () => {
  type StreamHandler = (ev: { type: 'update' | 'remove'; id: string }) => void

  beforeEach(() => {
    vi.useFakeTimers()
  })
  afterEach(() => {
    vi.useRealTimers()
  })

  /** 启动 store 并取出 SSE 事件处理器(start 内同步调用 openTaskStream)。 */
  async function connect(): Promise<{ store: ReturnType<typeof useTaskStore>; emit: StreamHandler }> {
    const store = useTaskStore()
    store.start()
    await vi.advanceTimersByTimeAsync(0)
    const calls = (openTaskStream as unknown as { mock: { calls: unknown[][] } }).mock.calls
    const emit = calls[0][0] as StreamHandler
    vi.clearAllMocks()
    return { store, emit }
  }

  it('单条 update 事件按 id 增量拉取,不再全量重取列表', async () => {
    currentTasks = [mkTask('u1', 'upload', 'running', 10, 100)]
    const store = useTaskStore()
    await store.load()
    const { emit } = await connect()

    currentTasks = [mkTask('u1', 'upload', 'running', 60, 100)]
    emit({ type: 'update', id: 'u1' })
    await vi.advanceTimersByTimeAsync(250)

    expect(getTask).toHaveBeenCalledWith('u1')
    expect(listTasks).not.toHaveBeenCalled()
    expect(store.tasks).toHaveLength(1)
    expect(store.tasks[0].doneBytes).toBe(60)
    store.stopStream()
  })

  it('突发多条事件合并为一次请求,请求次数与事件数解耦', async () => {
    currentTasks = [mkTask('u1', 'upload', 'running'), mkTask('d1', 'download', 'running', 5, 100)]
    const store = useTaskStore()
    await store.load()
    const { emit } = await connect()

    // 模拟大目录打包下载:同一窗口内刷入 50 条事件(只涉及 2 个任务)
    for (let i = 0; i < 50; i++) emit({ type: 'update', id: i % 2 === 0 ? 'u1' : 'd1' })
    await vi.advanceTimersByTimeAsync(250)

    expect(getTask).not.toHaveBeenCalled()
    expect(listTasks).toHaveBeenCalledTimes(1)
    store.stopStream()
  })

  it('remove 事件直接从本地列表剔除,不发任何请求', async () => {
    currentTasks = [mkTask('u1', 'upload', 'running'), mkTask('d1', 'download', 'done')]
    const store = useTaskStore()
    await store.load()
    const { emit } = await connect()

    emit({ type: 'remove', id: 'd1' })
    await vi.advanceTimersByTimeAsync(250)

    expect(store.tasks.map((t) => t.id)).toEqual(['u1'])
    expect(getTask).not.toHaveBeenCalled()
    expect(listTasks).not.toHaveBeenCalled()
    store.stopStream()
  })

  it('任务已被别处移除时返回 404,本地条目随之消失', async () => {
    currentTasks = [mkTask('u1', 'upload', 'running'), mkTask('d1', 'download', 'done')]
    const store = useTaskStore()
    await store.load()
    const { emit } = await connect()

    // d1 已在其它设备被移除:update 事件拉单条会 404
    currentTasks = [mkTask('u1', 'upload', 'running')]
    emit({ type: 'update', id: 'd1' })
    await vi.advanceTimersByTimeAsync(250)

    expect(store.tasks.map((t) => t.id)).toEqual(['u1'])
    store.stopStream()
  })

  it('stopStream 会丢弃未合并的事件,不再触达请求', async () => {
    currentTasks = [mkTask('u1', 'upload', 'running')]
    const store = useTaskStore()
    await store.load()
    const { emit } = await connect()

    emit({ type: 'update', id: 'u1' })
    store.stopStream()
    await vi.advanceTimersByTimeAsync(250)

    expect(getTask).not.toHaveBeenCalled()
    expect(listTasks).not.toHaveBeenCalled()
  })
})
