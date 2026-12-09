import { describe, expect, it, vi } from 'vitest'
import { effectScope, nextTick, reactive } from 'vue'
import type { LocationQuery, Router } from 'vue-router'
import { useComboDrill } from './useComboDrill'

/** 最小的 router 桩:只记录 push / replace / back 的参数。 */
function fakeRouter() {
  const calls: { kind: string; query?: unknown }[] = []
  const router = {
    push: vi.fn(async (loc: { query?: unknown }) => { calls.push({ kind: 'push', query: loc.query }) }),
    replace: vi.fn(async (loc: { query?: unknown }) => { calls.push({ kind: 'replace', query: loc.query }) }),
    back: vi.fn(() => { calls.push({ kind: 'back' }) }),
  }
  return { router: router as unknown as Router, calls }
}

/** 在 effectScope 里跑,保证 composable 里的 watch 能随作用域销毁。 */
function setup(initial: Record<string, string>, nameOf = (_k: string, id: string) => `名-${id}`) {
  const state = reactive<{ query: LocationQuery }>({ query: initial as LocationQuery })
  const { router, calls } = fakeRouter()
  const scope = effectScope()
  const api = scope.run(() => useComboDrill({
    getQuery: () => state.query,
    router,
    nameOf: (kind, id) => nameOf(kind, id),
  }))!
  return { api, state, calls, router, scope }
}

describe('useComboDrill', () => {
  it('drill 完全由 URL 派生:刷新 / 深链直接进来就能还原', async () => {
    const { api, scope } = setup({ scope: 'favorites', drill: 'favfolder:ff1' })
    expect(api.drill.value).toEqual({ kind: 'favfolder', id: 'ff1' })
    expect(api.drillName.value).toBe('名-ff1')
    scope.stop()
  })

  it('非法 drill 参数当作没有下钻', async () => {
    const { api, scope } = setup({ scope: 'favorites', drill: 'trash:x' })
    expect(api.drill.value).toBeNull()
    expect(api.drillName.value).toBe('')
    scope.stop()
  })

  it('进入下钻:push 带上 drill,并保留 scope', async () => {
    const { api, calls, scope } = setup({ scope: 'collections' })
    api.enter('collection', 'c1')
    await nextTick()
    expect(calls).toEqual([{ kind: 'push', query: { scope: 'collections', drill: 'collection:c1' } }])
    scope.stop()
  })

  it('自己 push 出来的那层:关闭走 back,让地址栏一起回去', async () => {
    const { api, calls, scope } = setup({ scope: 'collections' })
    api.enter('collection', 'c1')
    api.close()
    expect(calls[calls.length - 1]).toEqual({ kind: 'back' })
    scope.stop()
  })

  it('深链直接进来的那层:关闭改成摘参数,不把用户带回站外', async () => {
    const { api, calls, scope } = setup({ scope: 'collections', drill: 'collection:c1' })
    api.close()
    expect(calls).toEqual([{ kind: 'replace', query: { scope: 'collections' } }])
    scope.stop()
  })

  it('URL 已经没有 drill 时关闭不发多余跳转', async () => {
    const { api, calls, scope } = setup({ scope: 'collections' })
    api.close()
    expect(calls).toEqual([])
    scope.stop()
  })

  it('后退把 drill 清掉后,下一次下钻重新按「自己 push 的」处理', async () => {
    const { api, state, calls, scope } = setup({ scope: 'collections' })
    api.enter('collection', 'c1')
    // 模拟浏览器后退:URL 里的 drill 消失
    state.query = { scope: 'collections' } as LocationQuery
    await nextTick()
    expect(api.drill.value).toBeNull()

    api.enter('collection', 'c2')
    api.close()
    expect(calls[calls.length - 1]).toEqual({ kind: 'back' })
    scope.stop()
  })

  it('容器改名后名字跟着已加载的数据走(URL 里没有名字)', async () => {
    const names = reactive<Record<string, string>>({ c1: '旧名字' })
    const { api, scope } = setup({ scope: 'collections', drill: 'collection:c1' }, (_k, id) => names[id] ?? '')
    expect(api.drillName.value).toBe('旧名字')
    names.c1 = '新名字'
    await nextTick()
    expect(api.drillName.value).toBe('新名字')
    scope.stop()
  })
})
