// 侧栏收藏面板的数据源：走服务端 starred=1 查询，覆盖当前会话的全部历史收藏，
// 不再只从前端已加载的那一页消息里 filter。旧服务端忽略该参数时本地再过滤一次兜底。
import { ref, watch, type Ref } from 'vue'
import { listSpaceMessages, type SpaceMessage } from '@/api/modules/space'

export function useSpaceStarred(deps: {
  activeConvId: Ref<string>
  convParam: (id?: string) => string | undefined
}) {
  const starred = ref<SpaceMessage[]>([])
  const loading = ref(false)

  async function refresh(): Promise<void> {
    loading.value = true
    try {
      const r = await listSpaceMessages({ conv: deps.convParam(), starred: true, limit: 1000 })
      starred.value = (r.messages ?? []).filter((m) => m.starred).sort((a, b) => a.created - b.created)
    } catch {
      // 旧服务端或离线：保留空列表，不影响消息区本身。
      starred.value = []
    } finally {
      loading.value = false
    }
  }

  watch(deps.activeConvId, () => {
    starred.value = []
    void refresh()
  })

  return { starred, loading, refresh }
}
