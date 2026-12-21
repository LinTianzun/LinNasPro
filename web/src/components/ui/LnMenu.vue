<script setup lang="ts">
// 浮动菜单:锚定在相对定位容器内,点击外部 / ESC 收起。
import { onBeforeUnmount, onMounted, ref } from 'vue'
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

const wrap = ref<HTMLElement | null>(null)

function onDocClick(e: MouseEvent) {
  if (props.open && wrap.value && !wrap.value.contains(e.target as Node)) emit('update:open', false)
}
function onKey(e: KeyboardEvent) {
  if (e.key === 'Escape' && props.open) emit('update:open', false)
}
onMounted(() => {
  document.addEventListener('click', onDocClick)
  document.addEventListener('keydown', onKey)
})
onBeforeUnmount(() => {
  document.removeEventListener('click', onDocClick)
  document.removeEventListener('keydown', onKey)
})

function pick(item: MenuItem) {
  if (item.disabled) return
  emit('update:open', false)
  emit('select', item.key)
}
</script>

<template>
  <div ref="wrap" class="ln-menu">
    <span class="ln-menu__anchor" @click.stop="emit('update:open', !open)"><slot /></span>
    <Transition name="pop">
      <div v-if="open" class="ln-menu__pop" role="menu">
        <button
          v-for="it in items"
          :key="it.key"
          class="ln-menu__item"
          :class="{ 'ln-menu__item--danger': it.danger, 'ln-menu__item--disabled': it.disabled }"
          type="button"
          role="menuitem"
          @click.stop="pick(it)"
        >
          <LnIcon v-if="it.icon" :name="it.icon" :size="15" />
          <span>{{ it.label }}</span>
        </button>
      </div>
    </Transition>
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
  position: absolute;
  top: calc(100% + 4px);
  right: 0;
  min-width: 140px;
  padding: var(--sp-1);
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  z-index: 300;
}
.ln-menu__item {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  width: 100%;
  min-height: var(--icon-hit-sm);
  padding: 0 var(--sp-3);
  border-radius: var(--radius-sm);
  font-size: var(--fs-sm);
  color: var(--l-text);
  text-align: left;
}
.ln-menu__item:hover { background: var(--l-surface-high); }
.ln-menu__item--danger { color: var(--l-danger); }
.ln-menu__item--danger:hover { background: rgb(220 38 38 / 0.12); background: color-mix(in srgb, var(--l-danger) 12%, transparent); }
.ln-menu__item--disabled { opacity: 0.45; }

.pop-enter-active, .pop-leave-active { transition: opacity var(--dur-fast) var(--ease), transform var(--dur-fast) var(--ease); }
.pop-enter-from, .pop-leave-to { opacity: 0; transform: translateY(-4px); }
</style>
