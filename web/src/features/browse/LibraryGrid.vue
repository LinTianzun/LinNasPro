<script setup lang="ts">
// 「全部文件」= 各存储库的根；跨库不能批量操作，故卡片不带勾选/⋯
// 单击 = 选中并在右侧显示库信息；双击 = 进入该库
import LnIcon from '@/components/ui/LnIcon.vue'
import type { OverviewResp } from '@/api/modules/storage'

type LibInfo = OverviewResp['libs'][number]

defineProps<{ libs: LibInfo[]; activeId?: string }>()
const emit = defineEmits<{ (e: 'select', lib: LibInfo): void; (e: 'open', lib: LibInfo): void }>()

function tb(mb: number): string {
  if (!mb || mb <= 0) return '—'
  const gb = mb / 1024
  return gb >= 1024 ? `${(gb / 1024).toFixed(2)} TB` : `${gb.toFixed(0)} GB`
}
function pct(l: LibInfo): number {
  const total = l.totalMB || 0
  if (!total) return 0
  return Math.max(0, Math.min(100, Math.round(((total - (l.freeMB || 0)) / total) * 100)))
}
function usedMB(l: LibInfo): number {
  return Math.max(0, (l.totalMB || 0) - (l.freeMB || 0))
}
</script>

<template>
  <div class="libgrid">
    <button
      v-for="l in libs"
      :key="l.id"
      class="libcard"
      :class="{ 'libcard--on': activeId === l.id, 'libcard--off': l.offline }"
      type="button"
      @click="emit('select', l)"
      @dblclick="emit('open', l)"
    >
      <div class="libcard__top">
        <span class="libcard__ico"><LnIcon name="drive" :size="18" /></span>
        <span class="libcard__name" :title="l.path">{{ l.name }}</span>
        <span class="libcard__badge">{{ l.offline ? '离线' : l.readOnly ? '只读' : '可用' }}</span>
      </div>
      <div class="libcard__bar"><i :style="{ width: pct(l) + '%' }" /></div>
      <div class="libcard__meta">
        <span>{{ tb(usedMB(l)) }} / {{ tb(l.totalMB) }}</span>
        <span>{{ pct(l) }}%</span>
      </div>
      <div class="libcard__foot">
        <span>{{ (l.files || 0).toLocaleString() }} 个文件</span>
        <span class="libcard__go">双击进入 <LnIcon name="next" :size="13" /></span>
      </div>
    </button>
    <p v-if="!libs.length" class="libgrid__empty">还没有启用存储库，可在「系统设置 → 存储与索引」或「存储空间」里添加。</p>
  </div>
</template>

<style scoped>
.libgrid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(240px, 1fr));
  gap: var(--sp-3);
}
.libcard {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: var(--sp-4);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
  background: var(--l-surface);
  box-shadow: var(--card-shadow);
  text-align: left;
  cursor: pointer;
  transition: border-color var(--dur-fast) var(--ease), transform var(--dur-fast) var(--ease),
    box-shadow var(--dur-fast) var(--ease);
}
.libcard:hover {
  transform: translateY(-1px);
  border-color: color-mix(in srgb, var(--l-primary) 40%, var(--l-outline));
  box-shadow: 0 8px 24px rgb(15 23 42 / 8%);
}
.libcard--on {
  border-color: var(--l-primary);
  box-shadow: 0 0 0 2px color-mix(in srgb, var(--l-primary) 24%, transparent);
}
.libcard--off { opacity: 0.72; }
.libcard__top { display: flex; align-items: center; gap: 8px; }
.libcard__ico {
  display: inline-grid;
  place-items: center;
  width: 32px;
  height: 32px;
  border-radius: 10px;
  background: color-mix(in srgb, var(--l-primary) 12%, transparent);
  color: var(--l-primary);
}
.libcard__name {
  flex: 1;
  min-width: 0;
  font-size: var(--fs-md);
  font-weight: 600;
  color: var(--l-text);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.libcard__badge {
  flex: none;
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
  color: var(--l-text-dim);
  font-size: 11px;
}
.libcard__bar {
  height: 6px;
  border-radius: 99px;
  background: var(--l-surface-high);
  overflow: hidden;
}
.libcard__bar > i {
  display: block;
  height: 100%;
  border-radius: 99px;
  background: var(--l-primary);
}
.libcard__meta {
  display: flex;
  justify-content: space-between;
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
  font-variant-numeric: tabular-nums;
}
.libcard__foot {
  display: flex;
  justify-content: space-between;
  align-items: center;
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.libcard__go { display: inline-flex; align-items: center; gap: 2px; color: var(--l-primary); }
.libgrid__empty {
  margin: 0;
  padding: var(--sp-5);
  border: var(--stroke) dashed var(--l-outline);
  border-radius: var(--radius-lg);
  color: var(--l-text-dim);
  font-size: var(--fs-sm);
  text-align: center;
}
</style>