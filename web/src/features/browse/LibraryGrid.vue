<script setup lang="ts">
// 「全部文件」= 各存储库的根；跨库不能批量操作，故卡片不带勾选/⋯
// 单击 = 选中并在右侧显示库信息；双击 = 进入该库
// 列表模式是一条「库行」：库标 + 名称/路径 + 容量条 + 已用/可用 + 文件数；网格模式是封面卡。
import LnIcon from '@/components/ui/LnIcon.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import type { OverviewResp } from '@/api/modules/storage'
import { fmtSize } from '@/lib/format'
import { libCapacity, libInitial } from '@/lib/libraryCard'

type LibInfo = OverviewResp['libs'][number]

defineProps<{ libs: LibInfo[]; activeId?: string; mode?: 'list' | 'grid' }>()
const emit = defineEmits<{ (e: 'select', lib: LibInfo): void; (e: 'open', lib: LibInfo): void }>()

function cap(l: LibInfo) {
  return libCapacity(l)
}
function usageLabel(l: LibInfo): string {
  const c = cap(l)
  if (!l.totalMB) return '容量未知'
  return `已用 ${fmtSize(c.usedMB * 1024 * 1024)} / 共 ${fmtSize(l.totalMB * 1024 * 1024)}`
}
</script>

<template>
  <div class="libgrid" :class="{ 'libgrid--list': mode === 'list' }">
    <button
      v-for="l in libs"
      :key="l.id"
      class="libcard"
      :data-testid="`lib-card-${l.id}`"
      :class="{
        'libcard--on': activeId === l.id,
        'libcard--off': l.offline,
        'libcard--list': mode === 'list',
        [`libcard--${cap(l).level}`]: true,
      }"
      type="button"
      :aria-label="`${l.name},${l.offline ? '离线' : l.readOnly ? '只读' : '在线'},${usageLabel(l)}`"
      :title="`${l.name} · ${l.path} · 双击进入`"
      @click="emit('select', l)"
      @dblclick="emit('open', l)"
    >
      <!-- 列表模式:库标 + 文本 + 容量条 + 指标 + 进入箭头 -->
      <template v-if="mode === 'list'">
        <span class="libcard__mark" aria-hidden="true">{{ libInitial(l.name) }}</span>
        <span class="librow__main">
          <span class="librow__title">
            <span class="libcard__name" :title="l.name">{{ l.name }}</span>
            <span v-if="l.offline" class="pill pill--off">离线</span>
            <span v-else-if="l.readOnly" class="pill">只读</span>
            <span v-if="l.mediaType" class="pill pill--kind">{{ l.mediaType }}</span>
          </span>
          <span class="librow__path" :title="l.path">{{ l.path }}</span>
        </span>
        <span class="librow__usage">
          <span class="librow__bar" aria-hidden="true"><i :style="{ width: cap(l).pct + '%' }" /></span>
          <span class="librow__used">{{ usageLabel(l) }}</span>
        </span>
        <span class="librow__stat">
          <b>{{ cap(l).filesLabel }}</b>
          <small>{{ l.totalMB ? cap(l).pct + '% 已用' : '—' }}</small>
        </span>
        <span class="librow__go" :class="{ 'is-on': activeId === l.id }" aria-hidden="true">
          <LnIcon name="chevron-right" :size="16" />
        </span>
      </template>

      <!-- 网格模式:封面 + 名称 + 容量条 -->
      <template v-else>
        <div class="libcard__preview">
          <span class="libcard__mono" aria-hidden="true">{{ libInitial(l.name) }}</span>
          <span v-if="l.offline || l.readOnly" class="libcard__badge">{{ l.offline ? '离线' : '只读' }}</span>
        </div>
        <div class="libcard__body">
          <span class="libcard__name" :title="l.name">{{ l.name }}</span>
          <span class="libcard__meta">{{ usageLabel(l) }}</span>
          <div class="libcard__bar" aria-hidden="true"><i :style="{ width: cap(l).pct + '%' }" /></div>
          <div class="libcard__foot">
            <span>{{ cap(l).filesLabel }}</span>
            <span>{{ cap(l).pct }}%</span>
          </div>
        </div>
      </template>
    </button>
    <LnEmptyState
      v-if="!libs.length"
      compact
      icon="folder"
      class="libgrid__empty"
      title="还没有启用存储库"
      hint="可在「系统设置 → 存储与索引」或「存储空间」里添加。"
    />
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
  transition: border-color var(--dur-fast) var(--ease), box-shadow var(--dur-fast) var(--ease),
    background-color var(--dur-fast) var(--ease);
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

/* 容量告警配色:进度条与百分比一起变,列表模式不靠颜色也读得懂(百分比是文本)。 */
.libcard { --lib-level: var(--l-primary); }
.libcard--warn { --lib-level: var(--l-amber); }
.libcard--high { --lib-level: var(--l-danger); }

.libcard__name {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

/* ---------- 网格模式 ---------- */
.libcard__preview {
  position: relative;
  display: grid;
  place-items: center;
  aspect-ratio: 4 / 3;
  background: var(--l-primary); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-primary) 9%, var(--l-surface-high));
  color: var(--l-primary);
}
.libcard__mono {
  display: grid;
  place-items: center;
  width: 52px;
  height: 52px;
  border-radius: var(--radius-md);
  background: var(--l-surface-high); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-primary) 16%, transparent);
  color: var(--l-primary);
  font-size: var(--fs-xl);
  font-weight: 600;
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
.libcard__name { font-size: var(--fs-sm); font-weight: 500; }
.libcard__meta,
.libcard__foot {
  color: var(--l-text-dim);
  font-size: var(--fs-xs);
  font-variant-numeric: tabular-nums;
}
.libcard__meta { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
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
  background: var(--lib-level);
  transition: width var(--dur) var(--ease);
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

/* ---------- 列表模式 ---------- */
.libgrid--list {
  grid-template-columns: 1fr;
  gap: 2px;
}
.libcard--list {
  display: grid;
  grid-template-columns: 40px minmax(0, 1.6fr) minmax(160px, 1fr) minmax(92px, auto) 28px;
  align-items: center;
  gap: var(--sp-3);
  padding: 10px 10px 10px 12px;
  border-color: transparent;
  border-radius: var(--radius-sm);
  background: transparent;
}
.libcard--list:hover {
  border-color: transparent;
  background: var(--l-surface);
  box-shadow: none;
}
.libcard--list.libcard--on {
  border-color: var(--l-primary); /* fallback: color-mix 不支持时 */
  border-color: color-mix(in srgb, var(--l-primary) 45%, transparent);
  background: var(--l-surface-high); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-primary) 10%, var(--l-surface));
  box-shadow: none;
}
.libcard__mark {
  display: grid;
  place-items: center;
  width: 40px;
  height: 40px;
  border-radius: var(--radius-sm);
  background: var(--l-surface-high); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-primary) 14%, var(--l-surface-high));
  color: var(--l-primary);
  font-size: var(--fs-md);
  font-weight: 600;
  line-height: 1;
}
.libcard--off .libcard__mark { color: var(--l-text-dim); }
.librow__main {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.librow__title {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.librow__title .libcard__name { font-size: var(--fs-sm); font-weight: 500; }
.librow__path {
  overflow: hidden;
  color: var(--l-text-dim);
  font-size: var(--fs-xs);
  text-overflow: ellipsis;
  white-space: nowrap;
}
.pill {
  flex: none;
  padding: 1px 6px;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-pill);
  color: var(--l-text-dim);
  font-size: var(--fs-xs);
  line-height: 1.5;
}
.pill--off {
  border-color: var(--l-danger); /* fallback: color-mix 不支持时 */
  border-color: color-mix(in srgb, var(--l-danger) 40%, var(--l-outline));
  color: var(--l-danger);
}
.pill--kind {
  border-color: var(--l-mint); /* fallback: color-mix 不支持时 */
  border-color: color-mix(in srgb, var(--l-mint) 40%, var(--l-outline));
  color: var(--l-mint);
}
.librow__usage {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}
.librow__bar {
  display: block;
  height: 4px;
  overflow: hidden;
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
}
.librow__bar > i {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: var(--lib-level);
  transition: width var(--dur) var(--ease);
}
.librow__used {
  overflow: hidden;
  color: var(--l-text-dim);
  font-size: var(--fs-xs);
  font-variant-numeric: tabular-nums;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.librow__stat {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 2px;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
.librow__stat b { color: var(--l-text); font-size: var(--fs-xs); font-weight: 500; }
.librow__stat small { color: var(--l-text-dim); font-size: var(--fs-xs); }
.libcard--warn .librow__stat small { color: var(--l-amber); }
.libcard--high .librow__stat small { color: var(--l-danger); }
.librow__go {
  display: grid;
  place-items: center;
  color: var(--l-text-dim);
  opacity: 0.55;
  transition: opacity var(--dur-fast) var(--ease), color var(--dur-fast) var(--ease);
}
.libcard--list:hover .librow__go { opacity: 1; }
.librow__go.is-on { color: var(--l-primary); opacity: 1; }

/* 窄屏:省掉路径与指标列,只留库标 + 名称 + 容量。 */
@media (max-width: 760px) {
  .libcard--list {
    grid-template-columns: 36px minmax(0, 1fr) 88px;
    gap: var(--sp-2);
  }
  .libcard__mark { width: 36px; height: 36px; }
  .librow__path,
  .librow__stat,
  .librow__go { display: none; }
}
</style>
