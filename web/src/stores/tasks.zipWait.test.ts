// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'

const api = vi.hoisted(() => ({
  listTasks: vi.fn(),
  createZipDownload: vi.fn(),
}))

vi.mock('@/api/modules/tasks', async (importOriginal) => {
  const mod = (await importOriginal()) as Record<string, unknown>
  return { ...mod, ...api }
})

import type { Task } from '@/api/modules/tasks'
import { useTaskStore } from './tasks'

function zipTask(id: string): Task {
  return {
    id,
    kind: 'download',
    state: 'done',
    title: 'zip',
    totalBytes: 1,
    doneBytes: 1,
    meta: { url: `/api/downloads/file?id=${id}` },
    createdAt: 1,
    updatedAt: 1,
  }
}

describe('tasks store N2-W-2：waitForZipUrl 兜底轮询要自己 load()', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    vi.clearAllMocks()
    vi.useFakeTimers()
  })

  afterEach(() => {
    vi.useRealTimers()
    vi.restoreAllMocks()
  })

  it('SSE 断流、本地列表为空时，轮询会主动 load() 发现完成的 zip 任务并触发下载', async () => {
    api.createZipDownload.mockResolvedValue({ taskId: 'zip1' })
    api.listTasks
      .mockResolvedValueOnce({ tasks: [] }) // downloadZip 自己的首轮 load()
      .mockResolvedValue({ tasks: [zipTask('zip1')] })
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {})

    const store = useTaskStore()
    const p = store.downloadZip(['/lib1/a.zip'], 'a.zip')
    await vi.advanceTimersByTimeAsync(0)
    expect(api.listTasks).toHaveBeenCalledTimes(1) // i=0 不重复 load

    await vi.advanceTimersByTimeAsync(500) // i=1 的退避等待结束 → 主动 load()
    await p

    expect(api.listTasks).toHaveBeenCalledTimes(2)
    expect(click).toHaveBeenCalledTimes(1)
  })

  it('i=0 已有终态任务时不再 load，直接走 download', async () => {
    api.createZipDownload.mockResolvedValue({ taskId: 'zip2' })
    api.listTasks.mockResolvedValue({ tasks: [zipTask('zip2')] })
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {})

    const store = useTaskStore()
    const p = store.downloadZip(['/lib1/b.zip'], 'b.zip')
    await vi.advanceTimersByTimeAsync(0)
    await p

    expect(api.listTasks).toHaveBeenCalledTimes(1)
    expect(click).toHaveBeenCalledTimes(1)
  })
})
