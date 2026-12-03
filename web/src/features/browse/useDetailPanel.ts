// 右侧详情面板的单一状态源:条目 / 类型行 / 聚合行 / 存储库 四者互斥。
// 之前四个独立 ref 各自赋值,容易出现"同时出现两块详情";现在只有 active 一个真源,
// 其余四个只是带 tag 的读写代理,模板与旧调用点无需改动。
import { computed, ref } from 'vue'

type Tag = 'entry' | 'type' | 'agg' | 'lib'
/** 详情面板四种状态(供子组件 props 使用) */
export type DetailTag = Tag

interface Active {
  tag: Tag
  value: unknown
}

export function useDetailPanel<TEntry, TKind, TAgg, TLib>() {
  const active = ref<Active | null>(null)

  function proxy<T>(tag: Tag) {
    return computed<T | null>({
      get: () => (active.value?.tag === tag ? (active.value.value as T) : null),
      set: (v) => {
        active.value = v == null ? null : { tag, value: v }
      },
    })
  }

  return {
    /** 当前详情是哪一类(null 表示面板收起),用于布局与测试断言 */
    detailTag: computed<Tag | null>(() => active.value?.tag ?? null),
    detailEntry: proxy<TEntry>('entry'),
    typeRow: proxy<TKind>('type'),
    aggRow: proxy<TAgg>('agg'),
    detailLib: proxy<TLib>('lib'),
    /** 收起详情(可只收起某一类,其余忽略) */
    clearDetail(tag?: Tag) {
      if (!tag || active.value?.tag === tag) active.value = null
    },
  }
}
