<script setup lang="ts">
// 保险箱排序菜单:名称 / 修改时间 / 大小 + 升降序切换;状态由 useVaultSort 持有并持久化。
import { nextTick, onBeforeUnmount, ref } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import { defaultDesc, type VaultSort, type VaultSortKey } from './useVaultSort'

const props = defineProps<{ sort: VaultSort }>()
const emit = defineEmits<{ 'update:sort': [v: VaultSort] }>()

const OPTIONS: { key: VaultSortKey; label: string; icon: string }[] = [
  { key: 'name', label: '按名称', icon: 'sort-asc' },
  { key: 'mtime', label: '按修改时间', icon: 'clock' },
  { key: 'size', label: '按大小', icon: 'archive' },
]
const LABEL: Record<VaultSortKey, string> = { name: '名称', mtime: '修改时间', size: '大小' }

const open = ref(false)
const pos = ref({ x: 0, y: 0 })
const btn = ref<HTMLElement | null>(null)

function toggle() {
  if (open.value) { open.value = false; return }
  const r = btn.value?.getBoundingClientRect()
  // 贴在按钮下方右对齐;小屏时保证不超出右边缘。
  const w = 176
  const x = r ? Math.max(8, Math.min(r.right - w, window.innerWidth - w - 8)) : 8
  pos.value = { x, y: r ? r.bottom + 6 : 52 }
  open.value = true
  void nextTick(() => document.addEventListener('pointerdown', onOutside, true))
}
function close() {
  open.value = false
  document.removeEventListener('pointerdown', onOutside, true)
}
function onOutside(e: PointerEvent) {
  const el = e.target as HTMLElement | null
  if (el?.closest('.vsort-pop') || el?.closest('[data-testid="vault-sort-btn"]')) return
  close()
}
function pick(key: VaultSortKey) {
  emit('update:sort', { key, desc: defaultDesc(key) })
  close()
}
function flip() {
  emit('update:sort', { key: props.sort.key, desc: !props.sort.desc })
}
onBeforeUnmount(() => document.removeEventListener('pointerdown', onOutside, true))
</script>

<template>
  <span ref="btn" class="vsort" data-testid="vault-sort-btn">
    <LnBtn variant="ghost" size="sm" :icon="sort.desc ? 'sort-desc' : 'sort-asc'" title="排序方式" @click.stop="toggle">
      {{ LABEL[sort.key] }}
      <LnIcon :name="sort.desc ? 'arrow-down' : 'arrow-up'" :size="12" />
    </LnBtn>
  </span>
  <Teleport to="body">
    <div v-if="open" class="vsort-pop" role="menu" :style="{ left: `${pos.x}px`, top: `${pos.y}px` }">
      <p class="vsort-pop__title">排序方式</p>
      <LnBtn
        v-for="o in OPTIONS"
        :key="o.key"
        class="vsort-pop__item"
        :class="{ 'is-on': sort.key === o.key }"
        variant="ghost"
        size="sm"
        :icon="o.icon"
        :data-testid="`vault-sort-${o.key}`"
        role="menuitemradio"
        :aria-checked="sort.key === o.key"
        @click="pick(o.key)"
      >{{ o.label }}<LnIcon v-if="sort.key === o.key" name="check" :size="13" /></LnBtn>
      <div class="vsort-pop__sep" />
      <LnBtn class="vsort-pop__item" variant="ghost" size="sm" icon="sort-asc" data-testid="vault-sort-dir" role="menuitem" @click="flip">
        {{ sort.desc ? '当前:降序,点击切换升序' : '当前:升序,点击切换降序' }}
      </LnBtn>
    </div>
  </Teleport>
</template>

<style scoped>
.vsort { display: inline-flex; }
.vsort :deep(.ln-btn) { min-height: 0; height: 30px; padding: 0 8px; gap: 4px; color: var(--l-text-dim); }
.vsort :deep(.ln-btn):hover { color: var(--l-text); }
.vsort-pop {
  position: fixed; z-index: 1000; width: 176px; display: flex; flex-direction: column; gap: 1px;
  padding: 5px; border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-md);
  background: var(--l-surface); box-shadow: var(--sh-2);
}
.vsort-pop__title { margin: 4px 8px 3px; font-size: var(--fs-micro); color: var(--l-text-dim); letter-spacing: 0.04em; }
.vsort-pop__item { justify-content: flex-start; min-height: 0; height: 32px; padding: 0 8px; gap: 8px; width: 100%; color: var(--l-text); font-size: var(--fs-sm); }
.vsort-pop__item.is-on { color: var(--l-primary); background: var(--l-surface-high); }
.vsort-pop__item :deep(.ln-ic:last-child) { margin-left: auto; }
.vsort-pop__sep { height: var(--stroke); background: var(--l-outline); margin: 4px 6px; }
.vsort-pop__item:last-child { color: var(--l-text-dim); font-size: var(--fs-xs); }
</style>