import { nextTick, onBeforeUnmount, onMounted, ref, type Ref } from 'vue'

/** 工具条右端「⋯」更多菜单里可触发的动作。 */
export type ComboMoreAction = 'add' | 'rename' | 'delete' | 'refresh'

/**
 * 工具条右端「⋯」更多菜单(2026-12-17 自 ComboView.vue 拆出)。
 *
 * 添加内容 / 重命名 / 删除 / 刷新收进按需挂载的菜单,给胶囊、搜索、视图、全选、最近腾宽度。
 * 菜单 Teleport 到 body:工具条是 overflow-x:auto,菜单留在里面会被裁掉。
 * 组合式自己注册 / 注销 document 监听(点击外部关闭、Esc 关闭),不外泄给主文件。
 */
export function useComboMorePop(deps: {
  onAction: (action: ComboMoreAction) => void
  /** 触发按钮与弹层节点:由主文件本地声明(模板 ref 要在 setup 作用域里解析),
   *  组合式只负责定位与开关,不自己声明 DOM ref。 */
  btn: Ref<HTMLElement | null>
  pop: Ref<HTMLElement | null>
}) {
  const { onAction, btn, pop } = deps

  const moreOpen = ref(false)
  const morePopStyle = ref<Record<string, string>>({ left: '0px', top: '0px' })

  function placeMorePop(): void {
    const b = btn.value
    if (!b) return
    const r = b.getBoundingClientRect()
    morePopStyle.value = { left: `${Math.max(8, r.right - 168)}px`, top: `${r.bottom + 4}px` }
  }

  function toggleMore(): void {
    moreOpen.value = !moreOpen.value
    if (moreOpen.value) void nextTick(placeMorePop)
  }

  function closeMore(): void {
    moreOpen.value = false
  }

  function onMoreDocDown(e: PointerEvent): void {
    if (!moreOpen.value) return
    const t = e.target as Node
    if (btn.value?.contains(t) || pop.value?.contains(t)) return
    moreOpen.value = false
  }

  function onMoreKey(e: KeyboardEvent): void {
    if (e.key === 'Escape' && moreOpen.value) {
      e.stopPropagation()
      moreOpen.value = false
    }
  }

  /** 关闭菜单后把动作交给主文件执行(主文件才知道怎么开弹窗 / 删合集)。 */
  function runMore(action: ComboMoreAction): void {
    closeMore()
    onAction(action)
  }

  onMounted(() => {
    document.addEventListener('pointerdown', onMoreDocDown)
    document.addEventListener('keydown', onMoreKey)
  })

  onBeforeUnmount(() => {
    document.removeEventListener('pointerdown', onMoreDocDown)
    document.removeEventListener('keydown', onMoreKey)
  })

  return {
    moreOpen,
    morePopStyle,
    toggleMore,
    closeMore,
    runMore,
  }
}
