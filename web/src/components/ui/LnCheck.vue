<script setup lang="ts">
// 全站统一选中框:圆角方形(5px)+ 主色实底 + 主题前景对勾。
// 原生 input 覆盖整个控件,保留键盘焦点、空格切换与屏幕阅读器语义;
// 视觉层只画一个 span,避免各页面分别用原生 checkbox / square 图标 / 圆点导致形状不一。
import { computed } from 'vue'
import LnIcon from './LnIcon.vue'

const props = withDefaults(
  defineProps<{
    /** 受控选中态(优先于 modelValue)。 */
    checked?: boolean
    /** 支持 v-model:boolean 的别名。 */
    modelValue?: boolean
    indeterminate?: boolean
    disabled?: boolean
    title?: string
    /** 需要 Playwright .check() / input 级 data-testid 时使用(根节点上的 testid 仍可用于点击)。 */
    inputTestId?: string
  }>(),
  { checked: undefined, modelValue: false, indeterminate: false, disabled: false, title: '', inputTestId: '' },
)

const emit = defineEmits<{
  'update:modelValue': [v: boolean]
  change: []
}>()

const on = computed(() => props.checked ?? props.modelValue)

function onChange(e: Event): void {
  const el = e.target as HTMLInputElement
  emit('update:modelValue', el.checked)
  emit('change')
}
</script>

<template>
  <label
    class="ln-check"
    :class="{ 'ln-check--on': on, 'ln-check--indet': props.indeterminate, 'ln-check--disabled': props.disabled }"
    :title="props.title || undefined"
  >
    <input
      class="ln-check__input"
      type="checkbox"
      :checked="on"
      :disabled="props.disabled"
      :indeterminate.prop="props.indeterminate"
      :aria-checked="props.indeterminate ? 'mixed' : on"
      :data-testid="props.inputTestId || undefined"
      @change="onChange"
    >
    <span class="ln-check__box" aria-hidden="true">
      <LnIcon v-if="props.indeterminate" name="minus" :size="12" />
      <LnIcon v-else-if="on" name="check" :size="12" />
    </span>
    <span v-if="$slots.default" class="ln-check__label"><slot /></span>
  </label>
</template>

<style scoped>
.ln-check {
  position: relative;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  flex: none;
  cursor: pointer;
  color: var(--l-text);
  font-size: var(--fs-caption);
  line-height: 1;
  user-select: none;
}
.ln-check__input {
  position: absolute;
  inset: 0;
  z-index: 1;
  width: 100%;
  height: 100%;
  margin: 0;
  opacity: 0;
  cursor: pointer;
}
.ln-check__box {
  display: inline-grid;
  place-items: center;
  flex: none;
  width: 16px;
  height: 16px;
  border: var(--stroke) solid var(--l-outline);
  border-radius: 5px;
  background: var(--l-surface);
  color: transparent;
  transition: background-color var(--dur-fast) var(--ease), border-color var(--dur-fast) var(--ease),
    color var(--dur-fast) var(--ease);
}
.ln-check:hover .ln-check__box { border-color: var(--l-primary); }
.ln-check__input:focus-visible + .ln-check__box {
  outline: 2px solid var(--l-primary);
  outline-offset: 2px;
}
.ln-check--on .ln-check__box,
.ln-check--indet .ln-check__box {
  border-color: var(--l-primary);
  background: var(--l-primary);
  color: var(--l-on-primary, #fff);
}
.ln-check--disabled { opacity: 0.5; cursor: not-allowed; }
.ln-check--disabled .ln-check__input { cursor: not-allowed; }
.ln-check__label { min-width: 0; }
</style>