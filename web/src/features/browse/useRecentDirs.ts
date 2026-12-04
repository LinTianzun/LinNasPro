import { ref, watch, type Ref } from 'vue'
import { parseRecent, pushRecent, recentLabel, type RecentDir } from '@/lib/recentDirs'

export const RECENT_KEY = 'linnas_recent_dirs'

interface RecentDeps {
  libId: () => string
  libName: () => string
  path: () => string
  libs: Ref<Array<{ id: string; name: string }>>
  /** 跳到某库内路径(同库换目录 / 跨库 open),失败由调用方抛出并由本模块提示。 */
  goTo: (libId: string, vpath: string, libName?: string) => Promise<void>
  onError: (message: string) => void
}

/**
 * 「最近访问」:本机记录(localStorage),同一路径只更新时间并排到最前。
 * 从 BrowseView.vue 抽出——它只依赖「当前库/路径」与跳转函数,和列表渲染无关。
 */
export function useRecentDirs(deps: RecentDeps) {
  const recent = ref<RecentDir[]>(parseRecent(readRaw()))
  const recentOpen = ref(false)
  const recentPos = ref({ x: 0, y: 0 })

  function readRaw(): string | null {
    try {
      return localStorage.getItem(RECENT_KEY)
    } catch {
      return null
    }
  }

  function save() {
    try {
      localStorage.setItem(RECENT_KEY, JSON.stringify(recent.value))
    } catch {
      // 隐私模式写不进去:只影响下次打开,不影响本次使用
    }
  }

  /** 把当前目录记进最近访问(同一路径只更新时间,并排到最前)。 */
  function recordRecent() {
    const libId = deps.libId()
    const path = deps.path()
    if (!libId || !path) return
    const segs = path.split('/').filter(Boolean)
    if (!segs.length || segs[0] !== libId) return
    const name = segs.length > 1 ? segs[segs.length - 1] : ''
    recent.value = pushRecent(
      recent.value,
      { vpath: path, libId, libName: deps.libName() || libId, name },
      Date.now(),
    )
    save()
  }

  /** 展示用标签:首次记录时库名可能还没加载(只剩 libId),这里用当前左栏数据补全。 */
  function recentText(r: RecentDir): string {
    const libName =
      r.libName && r.libName !== r.libId
        ? r.libName
        : deps.libs.value.find((l) => l.id === r.libId)?.name || r.libId
    return recentLabel({ ...r, libName })
  }

  function toggleRecent(ev: MouseEvent) {
    if (recentOpen.value) {
      recentOpen.value = false
      return
    }
    const rect = (ev.currentTarget as HTMLElement).getBoundingClientRect()
    recentPos.value = { x: Math.max(8, rect.left), y: rect.bottom + 6 }
    recentOpen.value = true
  }

  function closeRecent() {
    recentOpen.value = false
  }

  async function openRecent(r: RecentDir) {
    recentOpen.value = false
    try {
      await deps.goTo(r.libId, r.vpath, r.libName)
      recordRecent()
    } catch (e) {
      deps.onError(e instanceof Error ? e.message : '打开失败')
    }
  }

  function clearRecent() {
    recent.value = []
    recentOpen.value = false
    try {
      localStorage.removeItem(RECENT_KEY)
    } catch {
      // 同上
    }
  }

  watch(() => [deps.libId(), deps.path()] as const, ([libId, p]) => {
    if (libId && p) recordRecent()
  }, { immediate: true })

  return { recent, recentOpen, recentPos, recordRecent, recentText, toggleRecent, closeRecent, openRecent, clearRecent }
}
