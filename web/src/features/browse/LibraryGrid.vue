<script setup lang="ts">
// 「全部文件」= 各存储库的根；跨库不能批量操作，故卡片不带勾选/⋯
// 单击 = 选中并在右侧显示库信息；双击 = 进入该库
import LnIcon from '@/components/ui/LnIcon.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import type { OverviewResp } from '@/api/modules/storage'
import { fmtInt } from '@/lib/format'

type LibInfo = OverviewResp['libs'][number]

defineProps<{ libs: LibInfo[]; activeId?: string; mode?: 'list' | 'grid' }>()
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
  <div class="libgrid" :class="{ 'libgrid--list': mode === 'list' }">
    <button
      v-for="l in libs"
      :key="l.id"
      class="libcard"
      :data-testid="`lib-card-${l.id}`"
      :class="{ 'libcard--on': activeId === l.id, 'libcard--off': l.offline, 'libcard--list': mode === 'list' }"
      type="button"
      :title="`${l.name} · ${l.path} · 双击进入`"
      @click="emit('select', l)"
      @dblclick="emit('open', l)"
    >
      <div class="libcard__preview">
        <LnIcon name="drive" :size="38" />
        <span v-if="l.offline || l.readOnly" class="libcard__badge">{{ l.offline ? '离线' : '只读' }}</span>
      </div>
      <div class="libcard__body">
        <span class="libcard__name" :title="l.name">{{ l.name }}</span>
        <span class="libcard__meta">{{ tb(usedMB(l)) }} / {{ tb(l.totalMB) }}</span>
        <div class="libcard__bar" aria-hidden="true"><i :style="{ width: pct(l) + '%' }" /></div>
        <div class="libcard__foot">
          <span>{{ fmtInt(l.files || 0) }} 个文件</span>
          <span>{{ pct(l) }}%</span>
        </div>
      </div>
    </button>
    <LnEmptyState v-if="!libs.length" compact icon="folder" class="libgrid__empty" title="还没有启用存储库" hint="可在「系统设置 → 存储与索引」或「存储空间」里添加。" />
  </div>
</template>

<style scoped>
.libgrid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(160px, 1fr));
  gap: var(--sp-3);
}
.libcard {
  display: flex;
  flex-direction: column;
  min-width: 0;
  padding: 0;
  overflow: hidden;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface);
  color: var(--l-text);
  text-align: left;
  cursor: pointer;
  transition: border-color var(--dur-fast) var(--ease), box-shadow var(--dur-fast) var(--ease);
}
.libcard:hover {
  border-color: var(--l-outline); /* fallback: color-mix 不支持时 */
  border-color: color-mix(in srgb, var(--l-primary) 55%, var(--l-outline));
  box-shadow: 0 6px 18px -8px rgb(15 23 42 / 0.28);
  box-shadow: 0 6px 18px -8px color-mix(in srgb, var(--l-ink) 28%, transparent);
}
.libcard--on {
  border-color: var(--l-primary);
  box-shadow: 0 0 0 2px rgb(40 91 200 / 0.22);
  box-shadow: 0 0 0 2px color-mix(in srgb, var(--l-primary) 22%, transparent);
}
.libcard--off { opacity: 0.68; }
.libcard__preview {
  position: relative;
  display: grid;
  place-items: center;
  aspect-ratio: 4 / 3;
  background: var(--l-primary); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-primary) 9%, var(--l-surface-high));
  color: var(--l-primary);
}
.libcard__badge {
  position: absolute;
  top: 7px;
  right: 7px;
  padding: 2px 6px;
  border: 1px solid var(--l-outline); /* fallback: color-mix 不支持时 */
  border: var(--stroke) solid color-mix(in srgb, var(--l-outline) 70%, transparent);
  border-radius: 6px;
  background: var(--l-surface); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-surface) 88%, transparent);
  color: var(--l-text-dim);
  font-size: 11px;
  line-height: 1.4;
}
.libcard__body {
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
  padding: 9px 11px 10px;
}
.libcard__name,
.libcard__meta {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.libcard__name { font-size: var(--fs-sm); font-weight: 500; }
.libcard__meta,
.libcard__foot {
  color: var(--l-text-dim);
  font-size: var(--fs-xs);
  font-variant-numeric: tabular-nums;
}
.libcard__bar {
  height: 3px;
  margin-top: 5px;
  overflow: hidden;
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
}
.libcard__bar > i {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: var(--l-primary);
}
.libcard__foot { display: flex; justify-content: space-between; gap: var(--sp-2); }
.libgrid__empty {
  grid-column: 1 / -1;
  margin: 0;
  padding: var(--sp-8) var(--sp-5);
  color: var(--l-text-dim);
  font-size: var(--fs-sm);
  text-align: center;
}
/* 列表模式:库行(图标 + 名称/用量 + 文件数/占比),与文件行视觉一致。 */
.libgrid--list { grid-template-columns: 1fr; gap: var(--sp-1); }
.libcard--list { flex-direction: row; align-items: center; padding: 0; }
.libcard--list .libcard__preview {
  width: 42px;
  height: 42px;
  aspect-ratio: auto;
  flex: none;
  border-radius: var(--radius-sm);
}
.libcard--list .libcard__badge { top: 3px; right: 3px; padding: 1px 5px; font-size: 10px; }
.libcard--list .libcard__body { flex: 1 1 auto; padding: 8px 12px; }
.libcard--list .libcard__bar { display: none; }
.libcard--list:hover { border-color: var(--l-primary); }
</style>