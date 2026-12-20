// @vitest-environment jsdom
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { ref } from 'vue'

const apiMocks = vi.hoisted(() => ({
  listSpaceArchives: vi.fn(),
  saveSpaceArchives: vi.fn(),
  deleteSpaceArchive: vi.fn(),
}))

vi.mock('@/api/modules/space', async (importOriginal) => {
  const mod = (await importOriginal()) as Record<string, unknown>
  return { ...mod, ...apiMocks }
})

import { useSpaceArchives } from './useSpaceArchives'
import { ARCHIVES_DEL_KEY, ARCHIVES_KEY, loadArchives, saveArchives } from './spaceLocalState'

function makeStore(conv = '') {
  const activeConvId = ref(conv)
  const api = useSpaceArchives({ activeConvId, chatTitle: () => '测试会话' })
  return { activeConvId, api }
}

describe('useSpaceArchives 服务端同步', () => {
  beforeEach(() => {
    localStorage.clear()
    apiMocks.listSpaceArchives.mockReset()
    apiMocks.saveSpaceArchives.mockReset().mockResolvedValue({ saved: 1 })
    apiMocks.deleteSpaceArchive.mockReset().mockResolvedValue({ deleted: 1 })
  })

  it('refresh 以服务端为准并补传本地独有条目', async () => {
    saveArchives({
      self: [{ id: 'local-1', title: '本地旧归档', targetName: '我的设备', type: 'archive', created: 100, items: [{ seq: 1, kind: 'text', text: '旧', sender: '我', created: 100 }] }],
    })
    apiMocks.listSpaceArchives.mockResolvedValue({
      archives: [
        { id: 'srv-1', conv: 'g:1', title: '群归档', targetName: '群', type: 'archive', created: 200, items: [{ seq: 2, kind: 'text', text: '新', sender: '甲', created: 200 }] },
      ],
    })
    const { api } = makeStore('')
    await api.refresh()
    // 本地独有条目已上传
    expect(apiMocks.saveSpaceArchives).toHaveBeenCalledTimes(1)
    const uploaded = apiMocks.saveSpaceArchives.mock.calls[0][0]
    expect(uploaded[0]).toMatchObject({ id: 'local-1', conv: '', title: '本地旧归档' })
    // 本地缓存已合并服务端与其他端归档
    const cached = loadArchives()
    expect(cached.self.map((a) => a.id)).toEqual(['local-1'])
    expect(cached['g:1'].map((a) => a.id)).toEqual(['srv-1'])
    // 当前 self 会话列表保持本地条目
    expect(api.archives.value.map((a) => a.id)).toEqual(['local-1'])
  })

  it('删除归档调用服务端;失败时记录待删除并在下次 refresh 重放', async () => {
    saveArchives({
      self: [{ id: 'a1', title: '待删', targetName: '', type: 'archive', created: 1, items: [] }],
    })
    apiMocks.deleteSpaceArchive.mockRejectedValueOnce(new Error('offline'))
    const { api } = makeStore('')
    api.removeArchive('a1')
    await Promise.resolve()
    await Promise.resolve()
    await new Promise((r) => setTimeout(r, 0))
    expect(api.archives.value).toHaveLength(0)
    expect(JSON.parse(localStorage.getItem(ARCHIVES_DEL_KEY) || '[]')).toContain('a1')
    // 联网后 refresh:重放删除且不再把已删归档上传回来
    apiMocks.deleteSpaceArchive.mockResolvedValueOnce({ deleted: 1 })
    apiMocks.listSpaceArchives.mockResolvedValue({ archives: [] })
    await api.refresh()
    expect(apiMocks.deleteSpaceArchive).toHaveBeenCalledWith('a1')
    expect(apiMocks.saveSpaceArchives).not.toHaveBeenCalled()
    expect(JSON.parse(localStorage.getItem(ARCHIVES_DEL_KEY) || '[]')).toEqual([])
  })

  it('导入兼容 Android 导出格式并推送服务端', async () => {
    const { api } = makeStore('')
    const text = JSON.stringify([
      {
        id: 'android-1',
        title: '安卓归档',
        targetConv: '',
        conv: '',
        created: 1700000000,
        items: [{ seq: 9, sender: 'alice', device: 'Pixel', time: '2026-12-20 10:00', text: '来自安卓', quote: '原话' }],
      },
    ])
    const r = api.importArchivesFromJson(text)
    expect(r.count).toBe(1)
    expect(api.archives.value[0]).toMatchObject({ id: 'android-1', title: '安卓归档' })
    const item = api.archives.value[0].items[0]
    expect(item.text).toBe('来自安卓')
    expect(item.deviceName).toBe('Pixel')
    expect(item.replyText).toBe('原话')
    expect(apiMocks.saveSpaceArchives).toHaveBeenCalledTimes(1)
    // 再导入同一份:id 冲突自动换新 id,不会覆盖原归档
    const again = api.importArchivesFromJson(text)
    expect(again.count).toBe(1)
    expect(api.archives.value).toHaveLength(2)
    expect(api.archives.value[0].id).not.toBe('android-1')
  })

  it('非法 JSON 返回错误且不改动缓存', () => {
    const { api } = makeStore('')
    const r = api.importArchivesFromJson('{bad json')
    expect(r.count).toBe(0)
    expect(r.error).toBeTruthy()
    expect(JSON.parse(localStorage.getItem(ARCHIVES_KEY) || '{}')).toEqual({})
  })
})