<script setup lang="ts">
// 回收站专属行:由 BrowseView 通过 AggScopeView 的 #card slot 使用。
// 逐条保留旧 .trash__row 模板:勾选、名称单击选中、size/origPath/删除时间/剩余、
// 恢复(立即执行)与彻底删除(父组件二次确认)。封面策略=禁用(origPath 可能失效,零请求)。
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
    /** 列表=表格行;网格=紧凑卡片。由父级 store.mode 驱动,切换必须真的换 DOM。 */
    mode?: 'grid' | 'list'
    selected?: boolean
    current?: boolean
    remain?: string
    /** 剩余紧迫度:影响剩余列的配色与过期删除线。 */
    tier?: 'calm' | 'soon' | 'urgent' | 'expired'
  }>(),
  { mode: 'list', selected: false, current: false, remain: '—', tier: 'calm' },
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
      <span class="trash__ic" :data-kind="props.row.isDir ? 'dir' : fileKind(props.row.name)">
        <LnIcon :name="props.row.isDir ? 'folder' : fileIcon(props.row.name, false)" :size="16" />
      </span>
      <span class="trash__nm" :title="props.row.name" @click="emit('select', props.row)">{{ props.row.name }}</span>
    </span>
    <span class="trash__size">{{ props.row.size ? fmtSize(props.row.size) : '—' }}</span>
    <span class="trash__path" :title="props.row.path">{{ props.row.path || '—' }}</span>
    <span class="trash__time">{{ fmtTime(props.row.time ?? 0) }}</span>
    <span class="trash__remain" :data-tier="props.tier" data-testid="trash-remain">
      <AggStatusTag :label="props.remain" :tone="remainTone" :icon="remainIcon" />
    </span>
    <span class="trash__ops">
      <LnBtn size="sm" variant="ghost" data-testid="trash-restore" @click="emit('restore', props.row)">恢复</LnBtn>
      <LnBtn size="sm" variant="danger" data-testid="trash-purge" @click="emit('purge', props.row)">彻底删除</LnBtn>
    </span>
  </div>
</template>

<style scoped>
.trash__row {
  display: grid;
  grid-template-columns: var(--trash-cols, 34px minmax(0, 1.6fr) 86px minmax(0, 1.1fr) 132px 96px 168px);
  align-items: center;
  gap: var(--sp-2);
  padding: 0 var(--sp-3);
  min-height: 54px;
  border-bottom: var(--stroke) solid var(--l-outline);
  transition: background-color 0.15s ease, outline-color 0.15s ease;
}
.trash__row:last-child { border-bottom: 0; }
.trash__row:hover { background: var(--l-surface); background: color-mix(in srgb, var(--l-primary) 4%, transparent); }
.trash__row.is-sel { background: var(--l-surface); background: color-mix(in srgb, var(--l-primary) 8%, transparent); }
/* R07:选中态去阴影,改 outline(不占布局宽度)。 */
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
.trash__ic { display: inline-flex; align-items: center; justify-content: center; width: 28px; height: 28px; flex: none;
  border-radius: var(--radius-sm); background: var(--l-surface-high); color: var(--l-primary); }
.trash__ic[data-kind='video'] { color: #7c3aed; }
.trash__ic[data-kind='image'] { color: #3b5bdb; }
.trash__ic[data-kind='doc'] { color: #16a34a; }
.trash__ic[data-kind='archive'] { color: #b45309; }
.trash__nm { min-width: 0; font-size: var(--fs-sm); font-weight: 500; color: var(--l-text); cursor: pointer;
  overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.trash__nm:hover { color: var(--l-primary); }
.trash__size, .trash__time, .trash__remain { font-size: var(--fs-caption); color: var(--l-text-dim); font-variant-numeric: tabular-nums; }
/* 紧迫度配色/图标/删除线统一由 AggStatusTag 提供,外层只保留栅格里的位置。 */
.trash__remain { display: inline-flex; align-items: center; min-width: 0; }
.trash__path { font-size: var(--fs-caption); color: var(--l-text-dim); font-family: ui-monospace, monospace;
  overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.trash__ops { display: flex; gap: 6px; justify-content: flex-end; }
/* 网格模式:紧凑卡片(与原表格行同一份内容/事件,只换排布)。 */
.trash__row--grid {
  position: relative;
  grid-template-columns: 1fr;
  gap: var(--sp-2);
  min-height: 150px;
  padding: var(--sp-3);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
  background: var(--l-surface);
  align-content: start;
  transition: border-color var(--dur-fast) var(--ease), box-shadow var(--dur-fast) var(--ease), transform var(--dur-fast) var(--ease);
}
.trash__row--grid:hover { border-color: var(--l-primary); background: var(--l-surface); background: color-mix(in srgb, var(--l-primary) 4%, var(--l-surface)); box-shadow: var(--sh-2); transform: translateY(-1px); }
.trash__row--grid .trash__check { position: absolute; top: var(--sp-2); right: var(--sp-2); }
.trash__row--grid .trash__name { gap: var(--sp-2); }
.trash__row--grid .trash__ic { width: 36px; height: 36px; flex: none; }
.trash__row--grid .trash__nm { font-size: var(--fs-sm); font-weight: 600; }
.trash__row--grid .trash__size::before { content: '大小 '; color: var(--l-text-dim); }
.trash__row--grid .trash__time::before { content: '删除 '; color: var(--l-text-dim); }
.trash__row--grid .trash__remain::before { content: '剩余 '; color: var(--l-text-dim); }
.trash__row--grid .trash__path { font-size: var(--fs-xs); }
.trash__row--grid .trash__ops { justify-content: flex-start; flex-wrap: wrap; }
@media (max-width: 1200px) {
  .trash__row > .trash__path { display: none; }
}
@media (max-width: 720px) {
  .trash__row > .trash__size, .trash__row > .trash__path, .trash__row > .trash__time { display: none; }
}
</style>
