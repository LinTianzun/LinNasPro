import { overview, type OverviewResp } from '@/api/modules/storage'
import * as filesApi from '@/api/modules/files'
import { toast } from '@/stores/toast'
import { useAuthStore } from '@/stores/auth'
import { useRouter } from 'vue-router'
import type { Ref } from 'vue'

export function useBrowseRail(deps: {
  route: { query: Record<string, unknown> }
  store: { libId: string; path: string }
  auth: { isAdmin: boolean }
  mainRef: Ref<HTMLElement | null>
}) {
type RailLib = OverviewResp['libs'][number]
const router = useRouter()
const auth = useAuthStore()
const railLibs = ref<RailLib[]>([])
// 跨库「按类型」视图:数据来自服务端索引(已排除媒体库不可见内容)
const typeKind = ref('')
const typeItems = ref<KindHit[]>([])
const typeTotal = ref(0)
const typeLoading = ref(false)
// 左栏徽标计数(懒加载,失败不打扰)
const counts = ref({
  all: 0,
  libs: {} as Record<string, number>,
  types: {} as Record<string, number>,
  favorites: 0,
  collections: 0,
  shares: 0,
  trash: 0,
})
// 左栏徽标:服务端 /api/counts 一次算完(以前这里是 5 次 by-kind + 4 个列表请求)
let countsSeq = 0
async function loadCounts() {
  const libs: Record<string, number> = {}
  let all = 0
  for (const l of railLibs.value) {
    libs[l.id] = l.files ?? 0
    all += l.files ?? 0
  }
  const seq = ++countsSeq
  try {
    const r = await filesApi.counts()
    // 并发去重:只有最后一次请求的结果落地,避免慢响应把新数字覆盖回旧值
    if (seq !== countsSeq) return
    // 旧服务端不带该字段时按 30 天兜底(与服务端默认值一致);0 必须原样保留。
    trashRetentionDays.value = r.trashRetentionDays ?? 30
    counts.value = {
      all,
      libs,
      types: { ...r.kinds },
      favorites: r.favorites,
      collections: r.collections,
      shares: r.shares,
      trash: r.trash,
    }
  } catch {
    if (seq !== countsSeq) return
    counts.value = { ...counts.value, all, libs }
  }
}
// 写操作后集中刷新:300ms 去抖,连续删除/上传不会各打一次
let countsTimer: ReturnType<typeof setTimeout> | undefined
function scheduleCounts(delay = 300) {
  if (countsTimer) clearTimeout(countsTimer)
  countsTimer = setTimeout(() => {
    countsTimer = undefined
    void loadCounts()
  }, delay)
}
const showDetail = computed(() => !!detailTag.value)
const scopeActive = computed(() => {
  // 聚合范围(收藏/合集/分享/回收站)也要点亮左栏对应项,否则看起来仍停在「全部文件」
  if (aggScope.value) return aggScope.value
  if (typeKind.value) return `type:${typeKind.value}`
  return store.libId ? `lib:${store.libId}` : 'all'
})
const FILTER_LABELS: Record<string, string> = {
  all: '全部', folder: '文件夹', video: '视频', image: '图片', audio: '音乐', doc: '文档', archive: '压缩包', other: '其他',
}

async function loadRailLibs() {
  try {
    const o = await overview()
    railLibs.value = o.libs ?? []
    scheduleCounts(0)
  } catch {
    railLibs.value = []
  }
  if (aggScope.value) void loadAgg()
}

function clearLib() {
  store.clearSelection()
  store.$patch({ libId: '', libName: '', path: '', entries: [] })
  detailEntry.value = null
  detailLib.value = null
}

function onRailSelect(key: string) {
  railOpen.value = false
  if (key === 'all') {
    typeKind.value = ''
    typeRow.value = null
    clearLib()
    void router.replace({ query: {} })
    return
  }
  if (key.startsWith('lib:')) {
    const lib = railLibs.value.find((x) => x.id === key.slice(4))
    if (lib) {
      store.clearSelection()
      typeKind.value = ''
      typeRow.value = null
      detailLib.value = null
      detailEntry.value = null
      void store.open(lib.id, lib.name)
      void setDirQuery(lib.id, `/${lib.id}`)
    }
    return
  }
  if (key === 'favorites' || key === 'collections' || key === 'shares' || key === 'trash') {
    typeKind.value = ''
    typeRow.value = null
    clearLib()
    aggRow.value = null
    void router.replace({ query: { scope: key } })
    return
  }
  if (key.startsWith('type:')) {
    openTypeScope(key.slice(5))
    void router.replace({ query: { scope: key } })
  }
}

  return {
    railLibs, counts, narrow, sheetOpen,
    loadCounts, scheduleCounts, loadRailLibs, onRailSelect, clearLib,
  }
}
