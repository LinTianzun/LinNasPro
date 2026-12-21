<script setup lang="ts">
// 浮动菜单:弹层 Teleport 到 body 并用 fixed 定位,避免被卡片 overflow / 相邻层叠上下文裁切;
// 点击外部 / ESC 收起,空间不足时自动向上翻转。
import { nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import LnIcon from './LnIcon.vue'

export interface MenuItem {
  key: string
  label: string
  icon?: string
  danger?: boolean
  disabled?: boolean
  /** 可选分组标题；相邻不同分组的菜单项之间渲染分组标题与分隔线。 */
  group?: string
}

const props = defineProps<{ items: MenuItem[]; open: boolean }>()
const emit = defineEmits<{ 'update:open': [v: boolean]; select: [key: string] }>()

const anchor = ref<HTMLElement | null>(null)
const pop = ref<HTMLElement | null>(null)
const popStyle = ref<Record<string, string>>({ left: '0px', top: '0px' })

function place(): void {
  const a = anchor.value
  const p = pop.value
  if (!a || !p) return
  const r = a.getBoundingClientRect()
  const pr = p.getBoundingClientRect()
  const margin = 8
  const w = pr.width || 140
  const h = pr.height || 200
  let left = r.right - w
  left = Math.max(margin, Math.min(left, window.innerWidth - w - margin))
  let top = r.bottom + 4
  if (top + h > window.innerHeight - margin) top = r.top - h - 4
  top = Math.max(margin, Math.min(top, window.innerHeight - h - margin))
  popStyle.value = { left: `${Math.round(left)}px`, top: `${Math.round(top)}px` }
}

function toggle(): void {
  const next = !props.open
  emit('update:open', next)
  if (next) void nextTick(place)
}

function onAnchorClick(e: MouseEvent): void {
  const t = e.target as Node | null
  if (!t || !anchor.value?.contains(t)) return
  e.stopPropagation()
  toggle()
}

function onDocClick(e: MouseEvent) {
  if (!props.open) return
  const t = e.target as Node
  if (anchor.value?.contains(t) || pop.value?.contains(t)) return
  emit('update:open', false)
}
function onKey(e: KeyboardEvent) {
  if (e.key === 'Escape' && props.open) emit('update:open', false)
}
function onViewport(): void {
  if (props.open) place()
}
onMounted(() => {
  document.addEventListener('click', onDocClick)
  document.addEventListener('keydown', onKey)
  window.addEventListener('resize', onViewport)
  window.addEventListener('scroll', onViewport, true)
})
onBeforeUnmount(() => {
  document.removeEventListener('click', onDocClick)
  document.removeEventListener('keydown', onKey)
  window.removeEventListener('resize', onViewport)
  window.removeEventListener('scroll', onViewport, true)
})

function pick(item: MenuItem) {
  if (item.disabled) return
  emit('update:open', false)
  emit('select', item.key)
}
</script>

<template>
  <!-- 用捕获阶段直接接管锚点点击:即使插槽里的按钮自己写了 @click.stop,也能稳定打开菜单。 -->
  <div class="ln-menu" @click.capture="onAnchorClick">
    <span ref="anchor" class="ln-menu__anchor"><slot /></span>
    <Teleport to="body">
      <Transition name="pop">
        <div v-if="open" ref="pop" class="ln-menu__pop ln-pop" :style="popStyle" role="menu">
          <button
            v-for="it in items"
            :key="it.key"
            class="ln-menu__item ln-pop__item"
            :class="{ 'ln-pop__item--danger': it.danger, 'ln-pop__item--disabled': it.disabled }"
            type="button"
            role="menuitem"
            @click.stop="pick(it)"
          >
            <LnIcon v-if="it.icon" :name="it.icon" :size="15" class="ln-pop__icon" />
            <span class="ln-pop__label">{{ it.label }}</span>
          </button>
        </div>
      </Transition>
    </Teleport>
  </div>
</template>

<style scoped>
.ln-menu {
  position: relative;
  display: inline-flex;
}
.ln-menu__anchor {
  display: inline-flex;
  cursor: pointer;
}
.ln-menu__pop {
  position: fixed;
  min-width: 140px;
  z-index: 1200;
  max-height: min(70vh, 520px);
  overflow-y: auto;
}
.pop-enter-active, .pop-leave-active { transition: opacity var(--dur-fast) var(--ease), transform var(--dur-fast) var(--ease); }
.pop-enter-from, .pop-leave-to { opacity: 0; transform: translateY(-4px); }
</style>