<script setup lang="ts">
// 「全部文件」= 各存储库的根；跨库不能批量操作，故卡片不带勾选/⋯
// 单击 = 选中并在右侧显示库信息；双击 = 进入该库
// 视觉按参考图:白底圆角卡片 + 顶部淡色渐变封面区 + 居中圆角字母图标 + 名称/用量/进度条/文件数与占比。
// 列表模式保留一条「库行」，同一套主色（蓝 / 紫 / 青三色轮换）保持一致。
import LnIcon from '@/components/ui/LnIcon.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import AggStatusTag from './AggStatusTag.vue'
import type { OverviewResp } from '@/api/modules/storage'
import { fmtSize } from '@/lib/format'
import { libCapacity, libInitial } from '@/lib/libraryCard'

type LibInfo = OverviewResp['libs'][number]

defineProps<{ libs: LibInfo[]; activeId?: string; mode?: 'list' | 'grid' }>()
const emit = defineEmits<{ (e: 'select', lib: LibInfo): void; (e: 'open', lib: LibInfo): void }>()

const TONES = ['blue', 'purple', 'teal'] as const
function toneOf(i: number): string {
  return TONES[i % TONES.length]
}
function cap(l: LibInfo) {
  return libCapacity(l)
}
function usageLabel(l: LibInfo): string {
  const c = cap(l)
  if (!l.totalMB) return '容量未知'
  return `已用 ${fmtSize(c.usedMB * 1024 * 1024)} / 共 ${fmtSize(l.totalMB * 1024 * 1024)}`
}
/**
 * 列表行的容量文案去掉「已用 / 共」两个词:进度条 + 右侧百分比已经把语义讲完了,
 * 留着只是把窄列撑到省略号。aria-label 仍用 usageLabel 的完整说法。
 */
function usageShort(l: LibInfo): string {
  const c = cap(l)
  if (!l.totalMB) return '容量未知'
  return `${fmtSize(c.usedMB * 1024 * 1024)} / ${fmtSize(l.totalMB * 1024 * 1024)}`
}
/** 服务端 mediaType 是 SSD / HDD / Unspecified;后者没有信息量,不占位。 */
function mediaLabel(l: LibInfo): string {
  const t = (l.mediaType || '').trim()
  return t && t.toLowerCase() !== 'unspecified' ? t.toUpperCase() : ''
}
</script>

<template>
  <div class="libgrid" :class="{ 'libgrid--list': mode === 'list' }">
    <button
      v-for="(l, i) in libs"
      :key="l.id"
      class="libcard"
      :data-testid="`lib-card-${l.id}`"
      :class="[
        `libcard--tone-${toneOf(i)}`,
        {
          'libcard--on': activeId === l.id,
          'libcard--off': l.offline,
          'libcard--list': mode === 'list',
        },
        `libcard--${cap(l).level}`,
      ]"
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
            <!-- 列表行窄,状态标不带图标:文字 + 语义色已经够读,把宽度留给库名。 -->
            <AggStatusTag v-if="l.offline" label="离线" tone="warn" />
            <AggStatusTag v-else-if="l.readOnly" label="只读" tone="neutral" />
            <AggStatusTag v-if="mediaLabel(l)" :label="mediaLabel(l)" tone="info" />
          </span>
          <span class="librow__path" :title="l.path">{{ l.path }}</span>
        </span>
        <span class="librow__usage">
          <span class="librow__bar" aria-hidden="true"><i :style="{ width: cap(l).pct + '%' }" /></span>
          <span class="librow__used">{{ usageShort(l) }}</span>
        </span>
        <span class="librow__stat">
          <b>{{ cap(l).filesLabel }}</b>
          <small>{{ l.totalMB ? cap(l).pct + '% 已用' : '—' }}</small>
        </span>
        <span class="librow__go" :class="{ 'is-on': activeId === l.id }" aria-hidden="true">
          <LnIcon name="chevron-right" :size="16" />
        </span>
      </template>

      <!-- 网格模式:淡色渐变封面 + 圆角字母图标 + 名称 + 用量 + 进度条 + 文件数/占比 -->
      <template v-else>
        <div class="libcard__preview">
          <span class="libcard__mono" aria-hidden="true">{{ libInitial(l.name) }}</span>
          <AggStatusTag
            v-if="l.offline || l.readOnly"
            class="libcard__badge"
            :label="l.offline ? '离线' : '只读'"
            :tone="l.offline ? 'warn' : 'neutral'"
            :icon="l.offline ? 'alert' : 'lock'"
          />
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
  grid-template-columns: repeat(auto-fill, minmax(220px, 1fr));
  gap: var(--sp-4);
}
.libcard {
  --lib-tone: var(--l-primary);
  --lib-level: var(--lib-tone);
  display: flex;
  flex-direction: column;
  min-width: 0;
  padding: 0;
  overflow: hidden;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
  background: var(--l-surface);
  color: var(--l-text);
  text-align: left;
  cursor: pointer;
  transition: border-color var(--dur-fast) var(--ease), box-shadow var(--dur-fast) var(--ease),
    transform var(--dur-fast) var(--ease), background-color var(--dur-fast) var(--ease);
}
.libcard--tone-blue { --lib-tone: var(--l-primary); }
.libcard--tone-purple { --lib-tone: #6366f1; }
.libcard--tone-teal { --lib-tone: #0d9488; }
.libcard:not(.libcard--on):hover {
  border-color: var(--l-outline); /* fallback: color-mix 不支持时 */
  border-color: color-mix(in srgb, var(--lib-tone) 55%, var(--l-outline));
  background: var(--l-surface); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--lib-tone) 4%, var(--l-surface));
  box-shadow: var(--sh-2);
  transform: translateY(-1px);
}
/* 选中态:边框 + 内描边,零 box-shadow(与 AggCard / ShareCard 同一写法)。
   注意 outline 必须 2px 且 offset -2px —— 否则圆角外会露出方角。 */
.libcard--on {
  border-color: var(--lib-tone);
  outline: 2px solid var(--lib-tone);
  outline-offset: -2px;
  background: var(--l-surface);
  background: color-mix(in srgb, var(--lib-tone) 8%, var(--l-surface));
}
.libcard--off { opacity: 0.68; }

/* 容量告警配色:进度条与百分比一起变,列表模式不靠颜色也读得懂(百分比是文本)。 */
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
  height: 108px;
  background: var(--l-surface-high);
  background: linear-gradient(
    160deg,
    color-mix(in srgb, var(--lib-tone) 14%, var(--l-surface)),
    color-mix(in srgb, var(--lib-tone) 5%, var(--l-surface))
  );
}
.libcard__mono {
  display: grid;
  place-items: center;
  width: 52px;
  height: 52px;
  border-radius: var(--radius-md);
  background: var(--lib-tone);
  background: linear-gradient(135deg, color-mix(in srgb, var(--lib-tone) 72%, #fff), var(--lib-tone));
  color: #fff;
  font-size: var(--fs-xl);
  font-weight: 700;
  box-shadow: var(--sh-2);
}
/* 状态标在封面右上角:位置由这里定,外观交给 AggStatusTag(全站一份)。 */
.libcard__preview .libcard__badge {
  position: absolute;
  top: 8px;
  right: 8px;
}
.libcard__body {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
  padding: var(--sp-3) var(--sp-4) var(--sp-3);
  text-align: center;
}
.libcard__name { font-size: var(--fs-md); font-weight: 700; }
.libcard__meta,
.libcard__foot {
  color: var(--l-text-dim);
  font-size: var(--fs-xs);
  font-variant-numeric: tabular-nums;
}
.libcard__meta { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.libcard__bar {
  height: 5px;
  margin-top: 4px;
  overflow: hidden;
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
  background: color-mix(in srgb, var(--lib-tone) 10%, var(--l-surface-high));
}
.libcard__bar > i,
.librow__bar > i {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: var(--lib-level);
  background: linear-gradient(90deg, var(--lib-level), color-mix(in srgb, var(--lib-level) 72%, #fff));
  transition: width var(--dur) var(--ease);
}
.libcard__foot { display: flex; justify-content: space-between; gap: var(--sp-2); margin-top: 2px; }
.libcard--warn .libcard__foot > :last-child { color: var(--l-amber); }
.libcard--high .libcard__foot > :last-child { color: var(--l-danger); }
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
  /* 库名列优先:右侧详情面板一开,主区只剩一半宽,状态标不能把库名挤成省略号。 */
  grid-template-columns: 40px minmax(0, 1.8fr) minmax(124px, 1fr) minmax(88px, auto) 28px;
  align-items: center;
  gap: var(--sp-3);
  padding: 10px 10px 10px 12px;
  border-color: transparent;
  border-radius: var(--radius-md);
  background: transparent;
  overflow: visible;
}
.libcard--list:hover {
  border-color: transparent;
  box-shadow: none;
  background: var(--l-surface);
  transform: none;
}
.libcard--list.libcard--on {
  border-color: var(--lib-tone); /* fallback: color-mix 不支持时 */
  border-color: color-mix(in srgb, var(--lib-tone) 45%, transparent);
  background: var(--l-surface-high); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--lib-tone) 10%, var(--l-surface));
  outline: none;
}
.libcard__mark {
  display: grid;
  place-items: center;
  width: 40px;
  height: 40px;
  border-radius: var(--radius-md);
  background: var(--lib-tone);
  background: linear-gradient(135deg, color-mix(in srgb, var(--lib-tone) 72%, #fff), var(--lib-tone));
  color: #fff;
  font-size: var(--fs-md);
  font-weight: 700;
  line-height: 1;
}
.libcard--off .libcard__mark { color: #fff; filter: saturate(0.5); }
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
.librow__title .libcard__name { font-size: var(--fs-sm); font-weight: 600; }
/* 状态标不参与收缩,否则窄列下会先被压成「离…」而不是让库名省略。 */
.librow__title > :deep(.aggstatus) { flex: none; }
.librow__path {
  overflow: hidden;
  color: var(--l-text-dim);
  font-size: var(--fs-xs);
  text-overflow: ellipsis;
  white-space: nowrap;
}
.librow__usage {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}
.librow__bar {
  display: block;
  height: 5px;
  overflow: hidden;
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
  background: color-mix(in srgb, var(--lib-tone) 10%, var(--l-surface-high));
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
.librow__go.is-on { color: var(--lib-tone); opacity: 1; }

/* 窄屏:省掉路径与指标列,只留库标 + 名称 + 容量。 */
@media (max-width: 720px) {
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