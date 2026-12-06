<script setup lang="ts">
// 回收站专属行:由 BrowseView 通过 AggScopeView 的 #card slot 使用。
// 逐条保留旧 .trash__row 模板:勾选、名称单击选中、size/origPath/删除时间/剩余、
// 恢复(立即执行)与彻底删除(父组件二次确认)。封面策略=禁用(origPath 可能失效,零请求)。
import LnBtn from '@/components/ui/LnBtn.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import { fileIcon, fileKind, fmtSize, fmtTime } from '@/lib/format'
import type { AggRow } from './agg'

const props = withDefaults(
  defineProps<{
    row: AggRow
    selected?: boolean
    current?: boolean
    remain?: string
  }>(),
  { selected: false, current: false, remain: '—' },
)

const emit = defineEmits<{
  (e: 'toggle', key: string): void
  (e: 'select', row: AggRow): void
  (e: 'restore', row: AggRow): void
  (e: 'purge', row: AggRow): void
}>()
</script>

<template>
  <div class="trash__row" :class="{ 'is-sel': props.selected, 'is-cur': props.current }">
    <label class="trash__check">
      <input
        type="checkbox"
        data-testid="trash-check"
        :checked="props.selected"
        @change="emit('toggle', props.row.key)"
      >
    </label>
    <span class="trash__name">
      <span class="trash__ic" :data-kind="props.row.isDir ? 'dir' : fileKind(props.row.name)">
        <LnIcon :name="props.row.isDir ? 'folder' : fileIcon(props.row.name, false)" :size="16" />
      </span>
      <span class="trash__nm" :title="props.row.name" @click="emit('select', props.row)">{{ props.row.name }}</span>
    </span>
    <span class="trash__size">{{ props.row.size ? fmtSize(props.row.size) : '—' }}</span>
    <span class="trash__path" :title="props.row.path">{{ props.row.path || '—' }}</span>
    <span class="trash__time">{{ fmtTime(props.row.time ?? 0) }}</span>
    <span class="trash__remain">{{ props.remain }}</span>
    <span class="trash__ops">
      <LnBtn size="sm" variant="ghost" data-testid="trash-restore" @click="emit('restore', props.row)">恢复</LnBtn>
      <LnBtn size="sm" variant="danger" data-testid="trash-purge" @click="emit('purge', props.row)">彻底删除</LnBtn>
    </span>
  </div>
</template>

<style scoped>
.trash__row {
  display: grid;
  grid-template-columns: var(--trash-cols, 34px minmax(0, 1.6fr) 86px minmax(0, 1.1fr) 132px 76px 168px);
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
.trash__check { display: inline-flex; align-items: center; justify-content: center; }
.trash__check input { width: 15px; height: 15px; accent-color: var(--l-primary); cursor: pointer; }
.trash__name { display: flex; align-items: center; gap: 9px; min-width: 0; }
.trash__ic { display: inline-flex; align-items: center; justify-content: center; width: 28px; height: 28px; flex: none;
  border-radius: 8px; background: var(--l-surface-high); color: var(--l-primary); }
.trash__ic[data-kind='video'] { color: #7c3aed; }
.trash__ic[data-kind='image'] { color: #3b5bdb; }
.trash__ic[data-kind='doc'] { color: #16a34a; }
.trash__ic[data-kind='archive'] { color: #b45309; }
.trash__nm { min-width: 0; font-size: var(--fs-sm); font-weight: 500; color: var(--l-text); cursor: pointer;
  overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.trash__nm:hover { color: var(--l-primary); }
.trash__size, .trash__time, .trash__remain { font-size: var(--fs-caption); color: var(--l-text-dim); font-variant-numeric: tabular-nums; }
.trash__path { font-size: var(--fs-caption); color: var(--l-text-dim); font-family: var(--font-mono, ui-monospace, monospace);
  overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.trash__ops { display: flex; gap: 6px; justify-content: flex-end; }
@media (max-width: 1180px) {
  .trash__row > .trash__path { display: none; }
}
@media (max-width: 760px) {
  .trash__row > .trash__size, .trash__row > .trash__path, .trash__row > .trash__time { display: none; }
}
</style>
