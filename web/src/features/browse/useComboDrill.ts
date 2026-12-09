// 收藏夹 / 合集的页内下钻:状态由 `?drill=kind:id` 派生,界面仍是页内展开。
// 从 BrowseView 里抽出来的原因不只是行数——之前 comboDrill 是 ref + 一个回填 watcher,
// 「scope watch 先清空、drill watch 再装回」依赖两处 watch 的声明顺序,谁挪一下就会
// 出现刷新后下钻丢失。改成 computed 派生后,URL 是唯一真相,不再有顺序问题。
import { computed, watch, type ComputedRef } from 'vue'
import type { LocationQuery, Router } from 'vue-router'
import { drillParam, drillQuery, parseDrillParam } from './aggNav'

export type ComboDrillKind = 'favfolder' | 'collection'

export interface ComboDrill {
  kind: ComboDrillKind
  id: string
}

export interface UseComboDrillOptions {
  /** 当前 query 的取值器(传函数而不是值,才能保持响应式)。 */
  getQuery: () => LocationQuery
  router: Router
  /** 容器名解析:名字不写进 URL,始终从已加载的行里取,改名后深链不会显示旧名。 */
  nameOf: (kind: ComboDrillKind, id: string) => string
}

export interface ComboDrillApi {
  drill: ComputedRef<ComboDrill | null>
  drillName: ComputedRef<string>
  /** 进入下钻:写进地址栏留一条历史,浏览器后退即可退出。 */
  enter: (kind: ComboDrillKind, id: string) => void
  /** 退出下钻:自己 push 的走后退,深链直接进来的摘参数(否则会把用户带回站外)。 */
  close: () => void
}

export function useComboDrill(opts: UseComboDrillOptions): ComboDrillApi {
  const drill = computed(() => parseDrillParam(opts.getQuery().drill))
  const drillName = computed(() => {
    const d = drill.value
    if (!d) return ''
    return opts.nameOf(d.kind, d.id) || ''
  })

  /** 当前这层是不是我们自己 push 出来的(决定 close 走 back 还是 replace)。 */
  let pushed = false
  watch(drill, (v) => { if (!v) pushed = false })

  function enter(kind: ComboDrillKind, id: string): void {
    pushed = true
    void opts.router.push({ query: drillQuery(opts.getQuery(), drillParam({ kind, id })) })
  }

  function close(): void {
    if (pushed) {
      pushed = false
      opts.router.back()
      return
    }
    if (!opts.getQuery().drill) return
    void opts.router.replace({ query: drillQuery(opts.getQuery(), '') })
  }

  return { drill, drillName, enter, close }
}
