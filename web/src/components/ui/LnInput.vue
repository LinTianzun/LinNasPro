<script setup lang="ts">
// 输入框:surface-high 底 + radius-md + 聚焦主题色描边;password 类型自带显示/隐藏切换。
import { computed, ref } from 'vue'
import LnIcon from './LnIcon.vue'

const props = withDefaults(
  defineProps<{
    modelValue: string | number
    type?: 'text' | 'password'
    placeholder?: string
    disabled?: boolean
    autoFocus?: boolean
  }>(),
  { type: 'text', placeholder: '', disabled: false, autoFocus: false },
)

const emit = defineEmits<{ 'update:modelValue': [v: string]; enter: [] }>()

const showPw = ref(false)
const inputEl = ref<HTMLInputElement | null>(null)

const realType = computed(() => (props.type === 'password' && showPw.value ? 'text' : props.type))

function onInput(e: Event) {
  emit('update:modelValue', (e.target as HTMLInputElement).value)
}
function onKeydown(e: KeyboardEvent) {
  if (e.key === 'Enter') emit('enter')
}
function focus() {
  inputEl.value?.focus()
}
defineExpose({ focus })
</script>

<template>
  <div class="ln-input">
    <input
      ref="inputEl"
      class="ln-input__el"
      :type="realType"
      :value="modelValue"
      :placeholder="placeholder"
      :disabled="disabled"
      :autofocus="autoFocus"
      @input="onInput"
      @keydown="onKeydown"
    >
    <button
      v-if="type === 'password'"
      class="ln-input__eye"
      type="button"
      :title="showPw ? '隐藏' : '显示'"
      tabindex="-1"
      @click="showPw = !showPw"
    >
      <LnIcon :name="showPw ? 'eye-off' : 'eye'" :size="16" />
    </button>
  </div>
</template>

<style scoped>
.ln-input {
  position: relative;
  display: flex;
  align-items: center;
}
.ln-input__el {
  width: 100%;
  min-height: var(--btn-h);
  padding: 0 var(--sp-3);
  background: var(--l-surface-high);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  color: var(--l-text);
  transition: border-color var(--dur-fast) var(--ease);
}
.ln-input__el:focus {
  outline: none;
  border-color: var(--l-primary);
  box-shadow: 0 0 0 3px var(--l-outline);
  box-shadow: 0 0 0 3px color-mix(in srgb, var(--l-primary) 18%, transparent);
}
.ln-input__el:disabled { opacity: 0.55; }
.ln-input__el[type='password'], .ln-input__el:not([type='password']) { padding-right: 36px; }

.ln-input__eye {
  position: absolute;
  right: var(--sp-1);
  width: 32px;
  height: 32px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: var(--radius-sm);
  color: var(--l-text-dim);
}
.ln-input__eye:hover { color: var(--l-text); background: var(--l-outline); }
</style>
