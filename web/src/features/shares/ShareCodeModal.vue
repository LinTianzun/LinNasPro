<script setup lang="ts">
// 改分享码弹窗:把 /s/<code> 的 code 换成自定义值(留空恢复默认 id)。
// 从 BrowseView 内联模板块拆出:带格式校验 / 实时链接预览 / Enter 提交,同时给 BrowseView 腾出行数。
import { computed } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnModal from '@/components/ui/LnModal.vue'

const props = withDefaults(
  defineProps<{
    open: boolean
    /** 分享链接前缀,如 https://host/s/ */
    prefix: string
    /** 当前输入值(v-model:value) */
    value: string
    busy?: boolean
  }>(),
  { busy: false },
)
const emit = defineEmits<{
  'update:open': [v: boolean]
  'update:value': [v: string]
  submit: []
}>()

/** 允许留空(恢复默认分享码);非空时必须 4~32 位字母 / 数字 / - / _。 */
const CODE_RE = /^[A-Za-z0-9_-]{4,32}$/
const trimmed = computed(() => (props.value || '').trim())
const invalid = computed(() => trimmed.value.length > 0 && !CODE_RE.test(trimmed.value))
const errorText = computed(() => {
  if (!trimmed.value) return ''
  if (!CODE_RE.test(trimmed.value)) return '需为 4~32 位字母、数字、短横线或下划线'
  return ''
})
const previewUrl = computed(() => `${props.prefix}${trimmed.value || '（默认分享码）'}`)
const canSubmit = computed(() => !invalid.value && !props.busy)

function onInput(e: Event): void {
  emit('update:value', (e.target as HTMLInputElement).value)
}
function onSubmit(): void {
  if (!canSubmit.value) return
  emit('submit')
}
</script>

<template>
  <LnModal :model-value="open" title="修改分享链接" width="440px" @update:model-value="emit('update:open', $event)">
    <div class="sharecode">
      <p class="sharecode__hint">
        分享链接由自己定,便于记忆与分发。只能用 4~32 位字母、数字、<code>-</code> 或 <code>_</code>;留空恢复为系统生成的分享码。
      </p>
      <label class="sharecode__row" :class="{ 'is-err': invalid }">
        <span class="sharecode__pre">{{ prefix }}</span>
        <input
          :value="value"
          class="sharecode__in"
          data-testid="share-code-input"
          spellcheck="false"
          maxlength="32"
          autocomplete="off"
          placeholder="例如 spring-2024"
          @input="onInput"
          @keydown.enter.prevent="onSubmit"
        >
      </label>
      <p class="sharecode__err" role="alert">{{ errorText }}</p>
      <p class="sharecode__live" :title="previewUrl">
        <span>新链接</span>
        <b>{{ previewUrl }}</b>
      </p>
    </div>
    <template #footer>
      <LnBtn variant="ghost" @click="emit('update:open', false)">取消</LnBtn>
      <LnBtn variant="primary" :loading="busy" :disabled="!canSubmit" data-testid="share-code-ok" @click="onSubmit">保存</LnBtn>
    </template>
  </LnModal>
</template>

<style scoped>
.sharecode__row.is-err { border-color: var(--l-danger); }
.sharecode__err { min-height: 16px; margin: 0; color: var(--l-danger); font-size: var(--fs-caption); line-height: 1.4; }
.sharecode__live {
  display: flex; align-items: center; gap: var(--sp-2); min-width: 0; margin: 0;
  padding: 8px 10px; border-radius: var(--radius-sm);
  background: var(--l-surface-high);
  color: var(--l-text-dim); font-size: var(--fs-caption);
}
.sharecode__live b {
  flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
  color: var(--l-primary); font-weight: 600;
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
}
</style>