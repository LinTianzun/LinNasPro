<script setup lang="ts">
// 分页器:上一页 / 页码 / 下一页 / 跳页 + 每页条数选择 + 共 N 条。
import { computed, ref, watch } from 'vue'
import LnIcon from './LnIcon.vue'

const props = withDefaults(
  defineProps<{
    page: number
    pageSize: number
    total: number
    sizes?: number[]
  }>(),
  { sizes: () => [50, 100, 200] },
)
const emit = defineEmits<{
  'update:page': [v: number]
  'update:pageSize': [v: number]
}>()

const pageCount = computed(() => Math.max(1, Math.ceil(props.total / props.pageSize)))
const jump = ref('')
watch(() => props.page, () => { jump.value = '' })

const pages = computed(() => {
  const n = pageCount.value
  const cur = props.page
  if (n <= 7) return Array.from({ length: n }, (_, i) => i + 1)
  const out: (number | '…')[] = [1]
  if (cur > 4) out.push('…')
  const start = Math.max(2, cur - 2)
  const end = Math.min(n - 1, cur + 2)
  for (let i = start; i <= end; i++) out.push(i)
  if (cur < n - 3) out.push('…')
  out.push(n)
  return out
})

function go(p: number) {
  if (p < 1 || p > pageCount.value || p === props.page) return
  emit('update:page', p)
}
function doJump() {
  const p = Number(jump.value)
  if (Number.isFinite(p) && p >= 1) go(Math.min(pageCount.value, Math.floor(p)))
  jump.value = ''
}
</script>

<template>
  <div class="ln-page">
    <span class="ln-page__total">共 {{ total }} 条</span>
    <div class="ln-page__nav">
      <button class="ln-page__btn" type="button" title="上一页" :disabled="page <= 1" @click="go(page - 1)"><LnIcon name="chevron-left" :size="15" /></button>
      <template v-for="(p, i) in pages" :key="`${p}-${i}`">
        <span v-if="p === '…'" class="ln-page__gap">…</span>
        <button v-else class="ln-page__btn" :class="{ 'ln-page__btn--on': p === page }" type="button" @click="go(p as number)">{{ p }}</button>
      </template>
      <button class="ln-page__btn" type="button" title="下一页" :disabled="page >= pageCount" @click="go(page + 1)"><LnIcon name="chevron-right" :size="15" /></button>
    </div>
    <div class="ln-page__jump">
      <input v-model="jump" type="number" min="1" :max="pageCount" placeholder="跳页" @keyup.enter="doJump">
      <button type="button" @click="doJump">跳转</button>
    </div>
    <label class="ln-page__size">
      每页
      <select :value="pageSize" @change="emit('update:pageSize', Number(($event.target as HTMLSelectElement).value))">
        <option v-for="s in sizes" :key="s" :value="s">{{ s }}</option>
      </select>
      条
    </label>
  </div>
</template>

<style scoped>
.ln-page { display: flex; align-items: center; gap: var(--sp-3); flex-wrap: wrap; font-size: var(--fs-caption); color: var(--l-text-dim); }
.ln-page__total { font-variant-numeric: tabular-nums; }
.ln-page__nav { display: flex; align-items: center; gap: 2px; }
.ln-page__btn { min-width: 30px; height: 30px; padding: 0 6px; display: inline-flex; align-items: center; justify-content: center; border-radius: var(--radius-sm); color: var(--l-text-dim); font-variant-numeric: tabular-nums; }
.ln-page__btn:hover:not(:disabled) { background: var(--l-surface-high); color: var(--l-text); }
.ln-page__btn:disabled { opacity: 0.4; }
.ln-page__btn--on { background: var(--l-primary); color: var(--l-on-primary); }
.ln-page__btn--on:hover { background: var(--l-primary); color: var(--l-on-primary); }
.ln-page__gap { padding: 0 2px; }
.ln-page__jump { display: flex; align-items: center; gap: 4px; }
.ln-page__jump input { width: 56px; min-height: 28px; padding: 0 6px; background: var(--l-surface-high); border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-sm); color: var(--l-text); }
.ln-page__jump button { min-height: 28px; padding: 0 8px; background: var(--l-surface-high); border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-sm); color: var(--l-text); }
.ln-page__jump button:hover { color: var(--l-primary); }
.ln-page__size { display: inline-flex; align-items: center; gap: 4px; }
.ln-page__size select { min-height: 28px; padding: 0 4px; background: var(--l-surface-high); border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-sm); color: var(--l-text); }
</style>
