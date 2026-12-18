// 聚合页「按 scope 的空态 CTA」纯逻辑:每个范围给一个明确的下一步出口。
// BrowseView.vue 已在模板/脚本内联实现(352-366 行,不动该文件);这里把
// 「scope → { label, key }」与「key → 动作」收敛成纯函数,便于补单测。
export type AggScopeKey = 'favorites' | 'collections' | 'shares' | 'trash'
export type AggCtaKey = 'browse' | 'newcoll'

export interface AggCta {
  label: string
  key: AggCtaKey
}

/** scope → 空态 CTA。未知/空 scope 返回 null(不显示出口按钮)。 */
export function aggScopeCta(scope: string | null | undefined): AggCta | null {
  switch (scope) {
    case 'favorites': return { label: '去浏览文件', key: 'browse' }
    case 'collections': return { label: '新建合集', key: 'newcoll' }
    case 'shares': return { label: '去创建分享', key: 'browse' }
    case 'trash': return { label: '去我的文件', key: 'browse' }
    default: return null
  }
}

/** key → 具体动作名,供调用方 switch 分发(避免在模板里写动作逻辑)。 */
export function aggCtaAction(cta: AggCta | null): AggCtaKey | null {
  return cta?.key ?? null
}
