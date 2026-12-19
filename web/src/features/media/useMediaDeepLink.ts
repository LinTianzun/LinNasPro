import { nextTick, watch, type Ref } from 'vue'
import type { RouteLocationNormalizedLoaded } from 'vue-router'

/** 深链打开一条/一批媒体:由 /media?type=video&play=<vpath>&list=<json> 驱动,不等索引加载。 */
export interface PlayerRow {
  path: string
  name: string
  size: number
  modTime: number
}

export function useMediaDeepLink(deps: {
  route: RouteLocationNormalizedLoaded
  type: Ref<string>
  autoPlayType: Ref<string | null>
  openIn: (rows: PlayerRow[], idx: number, opts?: { preserveOrder?: boolean }) => void
  applyDeepLinkProfile: (profile?: string | string[]) => void
  closePlayers: (clearLists: boolean) => void
}) {
  const { route, type, autoPlayType, openIn, applyDeepLinkProfile, closePlayers } = deps

  /** 合集/收藏夹双击深链 /media?type=video&play=<vpath>&list=<json>:直接用传入列表进播放态,不等索引加载。 */
  function openDeepLink(): void {
    const play = String(route.query.play || '')
    if (!play) return
    let rows: PlayerRow[] = []
    try {
      const raw = JSON.parse(String(route.query.list || '[]')) as unknown
      if (Array.isArray(raw)) {
        rows = raw
          .filter((x): x is { path: string; name: string } =>
            !!x && typeof x === 'object' && typeof (x as { path?: unknown }).path === 'string')
          .map((x) => ({ path: x.path, name: x.name || x.path.split('/').pop() || '', size: 0, modTime: 0 }))
      }
    } catch {
      /* 坏深链只退化为单条播放,不影响媒体库本身 */
    }
    if (!rows.length) rows = [{ path: play, name: play.split('/').pop() || '媒体', size: 0, modTime: 0 }]
    const idx = Math.max(0, rows.findIndex((x) => x.path === play))
    void nextTick(() => {
      openIn(rows, idx, { preserveOrder: true })
      if (type.value === 'video') {
        const p = route.query.profile
        void applyDeepLinkProfile(typeof p === 'string' ? p : undefined)
      }
    })
  }

  // 深链切换类型(如 /media?type=video)时彻底退出播放态并清空各类型列表,
  // 避免上一类型的路径串进新类型的播放器。
  watch(
    () => route.query.type,
    () => {
      closePlayers(true)
      autoPlayType.value = null
    },
  )

  return { openDeepLink }
}
