import { askConfirm } from '@/lib/confirm'
import { toast } from '@/stores/toast'
import type { Ref } from 'vue'

export function useComboMorePop(deps: {
  renameOpen: Ref<boolean>
  renameValue: Ref<string>
  renameBusy: Ref<boolean>
  addOpen: Ref<boolean>
  load: () => Promise<void>
  reloadFlat: () => void
}) {
export function useComboMorePop() {
const moreOpen = ref(false)
const moreBtn = ref<HTMLElement | null>(null)
const morePop = ref<HTMLElement | null>(null)
const morePopStyle = ref<Record<string, string>>({ left: '0px', top: '0px' })

function placeMorePop(): void {
  const b = moreBtn.value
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
  if (moreBtn.value?.contains(t) || morePop.value?.contains(t)) return
  moreOpen.value = false
}
function onMoreKey(e: KeyboardEvent): void {
  if (e.key === 'Escape' && moreOpen.value) {
    e.stopPropagation()
    moreOpen.value = false
  }
}
function runMore(action: 'add' | 'rename' | 'delete' | 'refresh'): void {
  closeMore()
  if (action === 'add') addOpen.value = true
  else if (action === 'rename') renameOpenDialog()
  else if (action === 'delete') void deleteCombo()
  else void load(true)
}
onMounted(() => {
  document.addEventListener('pointerdown', onMoreDocDown)
  document.addEventListener('keydown', onMoreKey)
})
watch(
  () => [kind.value, id.value],
  () => {
    // 不卸载组件就切到另一个合集/收藏夹:清回目录栈与分类,否则会看到上一个容器的筛选态。
    dirRoot()
    kindFilter.value = 'all'
    void load()
  },
)
// embedded 下父组件可能不卸载组件就切换到另一个收藏夹/合集:名称要跟着 props 走,
// 否则在下一次 load 返回前会短暂显示上一个容器的名字。
watch(
  () => props.nameProp,
  (v) => {
    if (props.embedded && v) name.value = v
  },
)

  return {
    moreOpen, moreBtn, morePop, morePopStyle,
    placeMorePop, toggleMore, closeMore, onMoreDocDown, onMoreKey, runMore,
  }
}
