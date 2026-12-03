<script setup lang="ts" generic="T extends string | number">
// 自定义下拉框:按钮 + 浮层选项,替代原生 select 统一视觉。
// 复用 LnMenu 的浮层/外点关闭/ESC 模式,补充 ↑↓ Enter 键盘导航与选中打勾。
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import LnIcon from './LnIcon.vue'

export interface LnSelectOption {
  value: string | number
  label: string
  disabled?: boolean
}

const props = withDefaults(
  defineProps<{
    modelValue: T
    options: LnSelectOption[]
    disabled?: boolean
    full?: boolean
    placeholder?: string
    title?: string
  }>(),
  { disabled: false, full: false, placeholder: '请选择', title: '' },
)
const emit = defineEmits<{ 'update:modelValue': [v: T]; change: [v: T] }>()

const open = ref(false)
const wrap = ref<HTMLElement | null>(null)
const pop = ref<HTMLElement | null>(null)
const btn = ref<HTMLElement | null>(null)
const active = ref(0)
/** 浮层用 fixed + Teleport:工具条等滚动容器里的 overflow:hidden 不会把它裁掉。 */
const popStyle = ref<Record<string, string>>({ left: '0px', top: '0px', minWidth: '0px' })

function place() {
  const b = btn.value
  if (!b) return
  const r = b.getBoundingClientRect()
  const vh = window.innerHeight
  const vw = window.innerWidth
  const h = pop.value?.offsetHeight ?? Math.min(280, props.options.length * 36 + 12)
  const w = Math.max(pop.value?.offsetWidth ?? 0, r.width)
  const below = r.bottom + 4
  const top = below + h > vh - 8 && r.top - 4 - h > 8 ? r.top - 4 - h : below
  const left = Math.min(r.left, Math.max(8, vw - w - 8))
  popStyle.value = { left: `${left}px`, top: `${top}px`, minWidth: `${r.width}px` }
}

const current = computed(() => props.options.find((o) => String(o.value) === String(props.modelValue)))
const currentLabel = computed(() => current.value?.label ?? props.placeholder)

function onDocClick(e: MouseEvent) {
  const t = e.target as Node
  if (open.value && wrap.value && !wrap.value.contains(t) && !(pop.value && pop.value.contains(t))) open.value = false
}
function onKey(e: KeyboardEvent) {
  if (props.disabled) return
  if (e.key === 'Escape' && open.value) {
    open.value = false
    return
  }
  if (!open.value) return
  if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
    e.preventDefault()
    const n = props.options.length
    if (!n) return
    active.value = e.key === 'ArrowDown' ? (active.value + 1) % n : (active.value - 1 + n) % n
  } else if (e.key === 'Enter') {
    e.preventDefault()
    const o = props.options[active.value]
    if (o) pick(o)
  }
}
onMounted(() => {
  document.addEventListener('click', onDocClick)
  document.addEventListener('keydown', onKey)
  window.addEventListener('resize', place)
  window.addEventListener('scroll', place, true)
})
onBeforeUnmount(() => {
  document.removeEventListener('click', onDocClick)
  document.removeEventListener('keydown', onKey)
  window.removeEventListener('resize', place)
  window.removeEventListener('scroll', place, true)
})

function toggle() {
  if (props.disabled) return
  if (!open.value) {
    const idx = props.options.findIndex((o) => String(o.value) === String(props.modelValue))
    active.value = idx >= 0 ? idx : 0
  }
  open.value = !open.value
  if (open.value) void nextTick(place)
}
function pick(o: LnSelectOption) {
  if (o.disabled) return
  open.value = false
  if (String(o.value) === String(props.modelValue)) return
  emit('update:modelValue', o.value as T)
  emit('change', o.value as T)
}
watch(open, (v) => {
  if (!v) return
  const idx = props.options.findIndex((o) => String(o.value) === String(props.modelValue))
  active.value = idx >= 0 ? idx : 0
  void nextTick(place)
})
</script>

<template>
  <div ref="wrap" class="ln-select" :class="{ 'ln-select--full': full, 'ln-select--disabled': disabled }" :title="title">
    <button
      ref="btn"
      type="button"
      class="ln-select__btn"
      :disabled="disabled"
      :aria-expanded="open"
      aria-haspopup="listbox"
      @click.stop="toggle"
    >
      <span class="ln-select__label">{{ currentLabel }}</span>
      <LnIcon name="chevron-down" :size="15" class="ln-select__caret" :class="{ 'ln-select__caret--open': open }" />
    </button>
    <Teleport to="body">
    <Transition name="pop">
      <div v-if="open" ref="pop" class="ln-select__pop ln-select__pop--fixed" :style="popStyle" role="listbox">
        <button
          v-for="(o, i) in options"
          :key="String(o.value)"
          type="button"
          role="option"
          :aria-selected="String(o.value) === String(modelValue)"
          class="ln-select__opt"
          :class="{ 'ln-select__opt--active': i === active, 'ln-select__opt--sel': String(o.value) === String(modelValue), 'ln-select__opt--disabled': o.disabled }"
          @mouseenter="active = i"
          @click.stop="pick(o)"
        >
          <span class="ln-select__opt-label">{{ o.label }}</span>
          <LnIcon v-if="String(o.value) === String(modelValue)" name="check" :size="15" />
        </button>
      </div>
    </Transition>
    </Teleport>
  </div>
</template>

<style scoped>
.ln-select { position: relative; display: inline-flex; min-width: 0; }
.ln-select--full { width: 100%; }
.ln-select__btn {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-2);
  width: 100%;
  min-height: calc(var(--touch-target) - 12px);
  padding: 0 10px 0 var(--sp-3);
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  color: var(--l-text);
  font-size: var(--fs-sm);
  font-weight: 500;
  text-align: left;
  cursor: pointer;
  transition: border-color var(--dur-fast) var(--ease), background var(--dur-fast) var(--ease),
    box-shadow var(--dur-fast) var(--ease);
}
.ln-select--full .ln-select__btn { min-height: calc(var(--touch-target) - 2px); padding: 0 var(--sp-3); }
.ln-select__btn:hover:not(:disabled) {
  border-color: --l-outline; /* fallback: color-mix 不支持时 */
  border-color: color-mix(in srgb, var(--l-primary) 46%, var(--l-outline));
  background: var(--l-primary); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-primary) 6%, var(--l-surface));
}
.ln-select__btn:focus-visible {
  outline: none;
  border-color: var(--l-primary);
  box-shadow: 0 0 0 3px rgb(40 91 200 / 0.14);
  box-shadow: 0 0 0 3px color-mix(in srgb, var(--l-primary) 14%, transparent);
}
.ln-select__label { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.ln-select__caret { flex: none; color: var(--l-text-dim); transition: transform var(--dur-fast) var(--ease); }
.ln-select__caret--open { transform: rotate(180deg); }
.ln-select--disabled .ln-select__btn { opacity: 0.5; cursor: not-allowed; }
.ln-select__pop {
  position: absolute;
  top: calc(100% + 4px);
  left: 0;
  min-width: 100%;
  max-height: 280px;
  overflow-y: auto;
  padding: var(--sp-1);
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  box-shadow: 0 8px 24px rgb(0 0 0 / 12%);
  z-index: 300;
}
.ln-select__pop--fixed {
  position: fixed;
  top: auto;
  left: auto;
  min-width: 0;
  z-index: 900;
}
.ln-select__opt {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-3);
  width: 100%;
  min-height: 34px;
  padding: 0 var(--sp-2) 0 var(--sp-3);
  border-radius: var(--radius-sm);
  color: var(--l-text);
  font-size: var(--fs-sm);
  text-align: left;
  white-space: nowrap;
}
.ln-select__opt--active { background: var(--l-surface-high); }
.ln-select__opt--sel { color: var(--l-primary); }
.ln-select__opt--disabled { opacity: 0.45; cursor: not-allowed; }
.pop-enter-active, .pop-leave-active { transition: opacity var(--dur-fast) var(--ease), transform var(--dur-fast) var(--ease); }
.pop-enter-from, .pop-leave-to { opacity: 0; transform: translateY(-4px); }
</style>
