<script setup lang="ts">
// 回收站专属行:由 TrashScopeView 通过 AggScopeView 的 #card slot 使用。
// 列表=密集操作行(勾选/名称/大小/原位置/删除时间/剩余/恢复+彻底删除);
// 网格=结构化卡片(类型图标砖 + 标题 + 路径 + 信息格 + 剩余紧迫度 + 操作行)。
// 封面策略=禁用(origPath 可能失效,零缩略图请求),用主题化类型图标砖区分种类。
import { computed } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnCheck from '@/components/ui/LnCheck.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import { fileIcon, fileKind, fmtSize, fmtTime } from '@/lib/format'
import type { AggRow } from './agg'
import AggStatusTag from './AggStatusTag.vue'

const props = withDefaults(
  defineProps<{
    row: AggRow
    /** 列表=表格行;网格=结构化卡片。由父级 store.mode 驱动,切换必须真的换 DOM。 */
    mode?: 'grid' | 'list'
    selected?: boolean
    current?: boolean
    remain?: string
    /** 列表头/卡片里提醒列的口径:保留期关闭时显示「保留」而不是「剩余」。 */
    remainLabel?: string
    /** 剩余紧迫度:影响剩余列的配色与过期删除线。 */
    tier?: 'calm' | 'soon' | 'urgent' | 'expired'
  }>(),
  { mode: 'list', selected: false, current: false, remain: '—', remainLabel: '剩余', tier: 'calm' },
)

const remainTone = computed(() => {
  if (props.tier === 'soon') return 'warn' as const
  if (props.tier === 'urgent') return 'urgent' as const
  if (props.tier === 'expired') return 'expired' as const
  return 'neutral' as const
})
const remainIcon = computed(() => {
  if (props.tier === 'expired') return 'x'
  if (props.tier === 'urgent' || props.tier === 'soon') return 'alert'
  return 'info'
})
const kind = computed(() => (props.row.isDir ? 'dir' : fileKind(props.row.name)))

const emit = defineEmits<{
  (e: 'toggle', key: string): void
  (e: 'select', row: AggRow): void
  (e: 'restore', row: AggRow): void
  (e: 'purge', row: AggRow): void
}>()
</script>

<template>
  <div
    class="trash__row"
    :class="{
      'is-sel': props.selected,
      'is-cur': props.current,
      'trash__row--grid': props.mode === 'grid',
      'trash__row--list': props.mode === 'list',
    }"
    :data-mode="props.mode"
  >
    <LnCheck
      class="trash__check"
      data-testid="trash-check"
      :checked="props.selected"
      :title="props.selected ? '取消选择' : '选择'"
      @click.stop
      @change="emit('toggle', props.row.key)"
    />
    <span class="trash__name">
      <span class="trash__ic" :data-kind="kind">
        <LnIcon :name="props.row.isDir ? 'folder' : fileIcon(props.row.name, false)" :size="props.mode === 'grid' ? 22 : 16" />
      </span>
      <span class="trash__nm" :title="props.row.name" @click="emit('select', props.row)">{{ props.row.name }}</span>
    </span>
    <span class="trash__meta">
      <span class="trash__size" data-label="大小">{{ props.row.size ? fmtSize(props.row.size) : '—' }}</span>
      <span class="trash__path" :title="props.row.path || ''">
        <LnIcon name="folder" :size="12" class="trash__path-ic" />
        <span class="trash__pathtxt">{{ props.row.path || '—' }}</span>
      </span>
      <span class="trash__time" data-label="删除时间">{{ fmtTime(props.row.time ?? 0) }}</span>
    </span>
    <span
      class="trash__remain"
      :data-tier="props.tier"
      :data-label="props.remainLabel"
      data-testid="trash-remain"
    >
      <AggStatusTag :label="props.remain" :tone="remainTone" :icon="remainIcon" />
    </span>
    <span class="trash__ops">
      <LnBtn
        size="sm"
        variant="tonal"
        icon="rotate"
        class="trash__restore"
        data-testid="trash-restore"
        title="恢复到原位置或指定目录"
        @click="emit('restore', props.row)"
      >恢复</LnBtn>
      <LnBtn
        size="sm"
        variant="danger"
        class="trash__purge"
        data-testid="trash-purge"
        title="永久删除,无法恢复"
        @click="emit('purge', props.row)"
      >彻底删除</LnBtn>
    </span>
  </div>
</template>

<style scoped>
.trash__row {
  display: grid;
  grid-template-columns: var(--trash-cols, 34px minmax(0, 1.6fr) 86px minmax(0, 1.1fr) 132px 100px 184px);
  align-items: center;
  gap: var(--sp-2);
  padding: 0 var(--sp-3);
  min-height: 54px;
  border-bottom: var(--stroke) solid var(--l-outline);
  transition: background-color var(--dur-fast) var(--ease), outline-color var(--dur-fast) var(--ease);
}
.trash__row:last-child { border-bottom: 0; }
/* 桌面宽容器:meta 容器不参与布局,大小/原位置/删除时间仍是栅格里的三列。 */
.trash__meta { display: contents; }
/* 悬停 / 选中一律「底色 + outline」,不叠 box-shadow(与 FileEntry 同一套扁平语言)。 */
.trash__row:hover { background: var(--l-surface); background: color-mix(in srgb, var(--l-primary) 4%, transparent); }
.trash__row.is-sel {
  background: var(--l-surface);
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 9%, transparent);
  outline: var(--stroke) solid var(--l-primary);
  outline: var(--l-primary);  outline: 1px solid color-mix(in srgb, var(--l-primary) 45%, transparent);
  outline-offset: -1px;
}
.trash__row.is-sel .trash__nm { color: var(--l-primary); font-weight: 600; }
/* R07:当前行用 outline(不占布局宽度)。 */
.trash__row.is-cur { outline: 1px solid var(--l-primary); outline-offset: -1px; }
/* 勾选框默认隐藏:hover / 已选中 / 键盘聚焦才显现,触摸设备常显(与 FileEntry opacity 方案一致)。
   回收站是密集交互行,用 opacity 而非 visibility/display,保持布局列宽稳定、不产生行高跳动。 */
.trash__check { width: 22px; height: 22px; justify-content: center;
  opacity: 0; transition: opacity var(--dur-fast) var(--ease); }
.trash__row:hover .trash__check,
.trash__row.is-sel .trash__check,
.trash__check:focus-within { opacity: 1; }
@media (hover: none) { .trash__check { opacity: 1; } }
.trash__name { display: flex; align-items: center; gap: 9px; min-width: 0; }
.trash__ic {
  --ic: var(--l-primary);
  display: inline-flex; align-items: center; justify-content: center;
  width: 30px; height: 30px; flex: none;
  border-radius: var(--radius-md);
  background: var(--l-surface-high);
  background: var(--ic);  background: color-mix(in srgb, var(--ic) 12%, var(--l-surface-high));
  border: var(--stroke) solid var(--l-primary);
  border: var(--stroke);  border: var(--stroke) solid color-mix(in srgb, var(--ic) 24%, transparent);
  color: var(--ic);
  transition: background-color var(--dur-fast) var(--ease), transform var(--dur-fast) var(--ease);
}
.trash__ic[data-kind='dir'] { --ic: var(--l-amber); }
.trash__ic[data-kind='video'] { --ic: var(--l-primary); }
.trash__ic[data-kind='image'] { --ic: var(--l-success); }
.trash__ic[data-kind='audio'] { --ic: var(--l-mint); }
.trash__ic[data-kind='doc'] { --ic: color-mix(in srgb, var(--l-primary) 55%, var(--l-success)); }
.trash__ic[data-kind='archive'] { --ic: var(--l-amber); }
.trash__ic[data-kind='other'] { --ic: var(--l-text-dim); }
.trash__row:hover .trash__ic { transform: scale(1.04); }
.trash__nm { min-width: 0; font-size: var(--fs-sm); font-weight: 500; color: var(--l-text); cursor: pointer;
  overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.trash__nm:hover { color: var(--l-primary); }
.trash__size, .trash__time, .trash__remain { font-size: var(--fs-caption); color: var(--l-text-dim); font-variant-numeric: tabular-nums; }
/* 紧迫度配色/图标/删除线统一由 AggStatusTag 提供,外层只保留栅格里的位置。 */
.trash__remain { display: inline-flex; align-items: center; min-width: 0; }
.trash__path {
  display: inline-flex; align-items: center; gap: 5px; min-width: 0;
  font-size: var(--fs-caption); color: var(--l-text-dim); font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
}
.trash__path-ic { flex: none; opacity: 0.6; }
.trash__pathtxt { min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.trash__ops { display: flex; gap: 6px; justify-content: flex-end; align-items: center; }
/* 恢复是主操作:主题色描边 + 淡主题底;彻底删除保持危险轮廓,悬停才填充,避免误触。 */
.trash__restore {
  color: var(--l-primary);
  border-color: var(--l-outline);
  border-color: var(--l-primary);  border-color: color-mix(in srgb, var(--l-primary) 34%, var(--l-outline));
  background: var(--l-surface-high);
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 8%, var(--l-surface-high));
}
.trash__restore:not(:disabled):hover {
  background: var(--l-surface-high);
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 16%, var(--l-surface-high));
}
.trash__purge {
  border-color: var(--l-outline);
  border-color: var(--l-danger);  border-color: color-mix(in srgb, var(--l-danger) 42%, transparent);
  color: var(--l-danger);
  color: var(--l-danger);  color: color-mix(in srgb, var(--l-danger) 86%, var(--l-text));
}
/* 网格模式:结构化卡片(与原表格行同一份内容/事件,只换排布)。 */
.trash__row--grid {
  position: relative;
  grid-template-columns: minmax(0, 1fr) auto;
  grid-template-rows: auto auto auto auto 1fr;
  grid-template-areas:
    "name name"
    "path path"
    "size time"
    "remain remain"
    "ops ops";
  gap: var(--sp-2) var(--sp-3);
  min-height: 212px;
  padding: var(--sp-3);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
  background: var(--l-surface);
  transition: border-color var(--dur-fast) var(--ease), background-color var(--dur-fast) var(--ease),
    outline-color var(--dur-fast) var(--ease), transform var(--dur-fast) var(--ease);
}
.trash__row--grid:hover {
  border-color: var(--l-outline);
  border-color: var(--l-primary);  border-color: color-mix(in srgb, var(--l-primary) 55%, var(--l-outline));
  background: var(--l-surface);
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 4%, var(--l-surface));
  transform: translateY(-1px);
}
.trash__row--grid.is-sel {
  border-color: var(--l-primary);
  border-color: var(--l-primary);  border-color: color-mix(in srgb, var(--l-primary) 60%, var(--l-outline));
  background: var(--l-surface);
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 8%, var(--l-surface));
  outline: 1px solid var(--l-primary);
  outline-offset: 0;
}
.trash__row--grid .trash__check {
  position: absolute; top: var(--sp-2); right: var(--sp-2); z-index: 1;
}
.trash__row--grid .trash__name {
  grid-area: name;
  align-items: flex-start;
  gap: var(--sp-2);
  padding-right: 26px;
}
.trash__row--grid .trash__ic { width: 44px; height: 44px; border-radius: var(--radius-lg); }
.trash__row--grid .trash__nm {
  font-size: var(--fs-sm); font-weight: 600; line-height: 1.45;
  white-space: normal; overflow-wrap: anywhere;
  display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical;
}
.trash__row--grid .trash__path { grid-area: path; font-size: var(--fs-xs); }
.trash__row--grid .trash__size { grid-area: size; }
.trash__row--grid .trash__time { grid-area: time; justify-self: end; text-align: right; }
.trash__row--grid .trash__remain { grid-area: remain; justify-self: start; gap: 6px; }
.trash__row--grid .trash__ops { grid-area: ops; align-self: end; justify-content: stretch; gap: var(--sp-2); }
.trash__row--grid .trash__restore { flex: 1 1 auto; }
.trash__row--grid .trash__size,
.trash__row--grid .trash__time { font-size: var(--fs-xs); color: var(--l-text); }
.trash__row--grid .trash__size::before,
.trash__row--grid .trash__time::before,
.trash__row--grid .trash__remain::before {
  content: attr(data-label);
  font-size: var(--fs-micro);
  font-weight: 400;
  color: var(--l-text-dim);
}
.trash__row--grid .trash__size::before,
.trash__row--grid .trash__time::before { display: block; margin-bottom: 2px; }
.trash__row--grid .trash__remain::before { flex: none; }
/* 窄容器(例如右侧详情面板展开后内容区只剩 ~470px)按容器自身宽度收列,
   不能只看视口宽度,否则 7 列会在窄内容区里互相挤压。 */
@container trash (max-width: 900px) {
  .trash__row:not(.trash__row--grid) {
    grid-template-columns: 30px minmax(0, 1.6fr) 74px 110px 86px 150px;
  }
  .trash__row:not(.trash__row--grid) > .trash__meta > .trash__path { display: none; }
  /* 窄列先把恢复按钮的图标收掉,给「彻底删除」留出宽度,避免文字被挤换行。 */
  .trash__row:not(.trash__row--grid) .trash__restore :deep(.ln-ic) { display: none; }
}
/* 更窄时改成两行:第一行图标+名称+剩余标签,第二行大小/删除时间+恢复/彻底删除;
   大小与删除时间不再被藏掉,仍然一眼可见(排序入口见筛选条里的「排序」下拉)。 */
@container trash (max-width: 640px) {
  .trash__row:not(.trash__row--grid) {
    grid-template-columns: 28px minmax(0, 1fr) auto;
    grid-template-areas:
      "check name remain"
      "check meta ops";
    column-gap: var(--sp-2);
    row-gap: 6px;
    align-items: center;
    min-height: 64px;
    padding-top: 10px;
    padding-bottom: 10px;
  }
  .trash__row:not(.trash__row--grid) > .trash__check { grid-area: check; }
  .trash__row:not(.trash__row--grid) > .trash__name { grid-area: name; }
  .trash__row:not(.trash__row--grid) > .trash__meta {
    grid-area: meta;
    display: flex; align-items: center; gap: 6px; min-width: 0; overflow: hidden;
  }
  .trash__row:not(.trash__row--grid) > .trash__meta > .trash__size,
  .trash__row:not(.trash__row--grid) > .trash__meta > .trash__time {
    display: inline-flex; align-items: center; white-space: nowrap; flex: none;
  }
  .trash__row:not(.trash__row--grid) > .trash__meta > .trash__size::after {
    content: '·'; margin-left: 6px; color: var(--l-outline);
  }
  .trash__row:not(.trash__row--grid) > .trash__remain { grid-area: remain; justify-self: end; }
  .trash__row:not(.trash__row--grid) > .trash__ops { grid-area: ops; }
  .trash__row--grid { min-height: 0; }
}
</style>