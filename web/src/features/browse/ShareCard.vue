<script setup lang="ts">
// 分享范围专属卡片:由 BrowseView 通过 AggScopeView 的 #card slot 使用。
// 逐条保留旧 .sharecard 模板的语义:复制链接/改分享码/访问统计/撤销、chips、
// 链接·有效期·下载·访问字段、双击打开统计、拖拽归类。封面策略=禁用(零缩略图请求)。
import LnIcon from '@/components/ui/LnIcon.vue'
import type { AggRow } from './agg'

const props = withDefaults(
  defineProps<{
    row: AggRow
    mode?: 'grid' | 'list'
    selected?: boolean
    current?: boolean
  }>(),
  { mode: 'grid', selected: false, current: false },
)

const emit = defineEmits<{
  (e: 'select', row: AggRow): void
  (e: 'open', row: AggRow): void
  (e: 'action', payload: { row: AggRow; key: string }): void
  (e: 'dragstart', payload: { row: AggRow; event: DragEvent }): void
}>()

function onDrag(event: DragEvent): void {
  emit('dragstart', { row: props.row, event })
}
function onAction(key: string): void {
  emit('action', { row: props.row, key })
}
</script>

<template>
  <div
    class="aggcard aggcard--share"
    :class="{ 'aggcard--sel': props.selected, 'aggcard--cur': props.current, 'sharecard--list': props.mode === 'list' }"
    :title="props.row.path || props.row.name"
    draggable="true"
    @dragstart="onDrag"
  >
    <div class="sharecard" @click="emit('select', props.row)" @dblclick="emit('open', props.row)">
      <div class="sharecard__head">
        <span class="sharecard__ic"><LnIcon name="link" :size="18" /></span>
        <span class="sharecard__name" :title="props.row.name">{{ props.row.name }}</span>
        <span
          v-for="c in props.row.chips || []"
          :key="c"
          class="sharecard__chip"
          :class="{
            'sharecard__chip--warn': c === '已失效' || c === '禁下载',
            'sharecard__chip--ok': c === '公开',
            'sharecard__chip--info': c === '口令' || c === '一次性',
          }"
        >{{ c }}</span>
      </div>
      <p class="sharecard__path" :title="props.row.path">{{ props.row.libName }} · {{ props.row.path || '/' }}</p>
      <dl class="sharecard__rows">
        <div v-for="f in props.row.fields || []" :key="f.label" class="sharecard__row">
          <dt>{{ f.label }}</dt>
          <dd :class="{ 'is-link': f.label === '链接' }" :title="f.value">{{ f.value }}</dd>
        </div>
      </dl>
      <div class="sharecard__ops">
        <button type="button" class="sharecard__op" data-testid="share-card-copy" @click.stop="onAction('copy')">复制</button>
        <button type="button" class="sharecard__op" data-testid="share-card-edit" @click.stop="onAction('editlink')">改码</button>
        <button type="button" class="sharecard__op" data-testid="share-card-stats" @click.stop="onAction('stats')">统计</button>
        <button type="button" class="sharecard__op sharecard__op--danger" data-testid="share-card-revoke" @click.stop="onAction('revoke')">撤销</button>
      </div>
    </div>
  </div>
</template>

<style scoped>
.aggcard--share { position: relative; padding: 0; min-width: 0; overflow: hidden; text-align: left; cursor: pointer;
  border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-md); background: var(--l-surface); color: var(--l-text); }
.aggcard--share:hover { border-color: var(--l-outline); border-color: color-mix(in srgb, var(--l-primary) 55%, var(--l-outline)); }
/* 选中态:描边 + outline,零 box-shadow(六主题一致)。 */
.aggcard--sel { border-color: var(--l-primary); outline: 1px solid var(--l-primary); outline-offset: -1px; }
.aggcard--cur { border-color: var(--l-primary); outline: 1px solid var(--l-primary); outline-offset: -1px; }
.sharecard { display: flex; flex-direction: column; min-width: 0; padding: 13px 14px 12px; cursor: pointer; }
.sharecard__head { display: flex; align-items: center; gap: 8px; min-width: 0; }
.sharecard__ic { display: inline-flex; align-items: center; justify-content: center; width: 30px; height: 30px; flex: none;
  border-radius: 9px; color: var(--l-primary);
  background: var(--l-surface-high);
  background: color-mix(in srgb, var(--l-primary) 11%, var(--l-surface-high)); }
.sharecard__name { min-width: 0; flex: 1 1 auto; font-size: var(--fs-sm); font-weight: 600; color: var(--l-text);
  overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.sharecard__chip { flex: none; padding: 1px 8px; border-radius: 999px; font-size: 11px; line-height: 17px;
  color: var(--l-text-dim); background: var(--l-surface-high); border: var(--stroke) solid var(--l-outline); }
.sharecard__chip--ok { color: #15803d; border-color: #bbf7d0; background: #f0fdf4; }
.sharecard__chip--warn { color: var(--l-danger); border-color: var(--l-danger); border-color: color-mix(in srgb, var(--l-danger) 30%, transparent); }
.sharecard__chip--info { color: var(--l-primary); border-color: var(--l-primary); border-color: color-mix(in srgb, var(--l-primary) 28%, transparent); }
.sharecard__path { margin: 7px 0 0 38px; font-size: 11px; color: var(--l-text-dim); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.sharecard__rows { margin: 9px 0 0; padding: 8px 0 0; border-top: var(--stroke) dashed var(--l-outline); display: flex; flex-direction: column; gap: 6px; }
.sharecard__row { display: flex; align-items: baseline; justify-content: space-between; gap: var(--sp-3); min-width: 0; }
.sharecard__row dt { flex: none; font-size: var(--fs-xs); color: var(--l-text-dim); }
.sharecard__row dd { margin: 0; min-width: 0; font-size: var(--fs-xs); font-weight: 600; color: var(--l-text);
  overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-variant-numeric: tabular-nums; }
.sharecard__row dd.is-link { color: var(--l-primary); font-family: var(--font-mono, ui-monospace, monospace); }
.sharecard__ops { display: flex; gap: 8px; margin-top: 11px; }
.sharecard__op { flex: 1 1 0; padding: 5px 0; border-radius: 8px; border: var(--stroke) solid var(--l-outline);
  background: transparent; color: var(--l-text-dim); font-size: var(--fs-xs); cursor: pointer;
  transition: border-color 0.15s ease, color 0.15s ease, background-color 0.15s ease; }
.sharecard__op:hover { border-color: var(--l-primary); color: var(--l-primary);
  background: var(--l-surface); background: color-mix(in srgb, var(--l-primary) 6%, transparent); }
.sharecard__op--danger { color: var(--l-danger); }
.sharecard__op--danger:hover { border-color: var(--l-danger); color: var(--l-danger);
  background: transparent; background: color-mix(in srgb, var(--l-danger) 7%, transparent); }

/* 列表模式:头部 + 字段 + 操作压成一行(与旧 BrowseView .agg__grid--list .sharecard 一致)。 */
.sharecard--list { flex-direction: row; align-items: center; gap: var(--sp-3); padding: 9px var(--sp-3); min-height: 56px; }
.sharecard--list .sharecard__head { flex: 0 1 30%; min-width: 0; }
.sharecard--list .sharecard__path { display: none; }
.sharecard--list .sharecard__rows { flex: 1 1 auto; min-width: 0; flex-direction: row; flex-wrap: nowrap; gap: var(--sp-3);
  margin: 0; padding: 0; border-top: 0; overflow: hidden; }
.sharecard--list .sharecard__row { flex: 0 1 auto; min-width: 0; justify-content: flex-start; gap: 6px; }
.sharecard--list .sharecard__row:first-child { flex: 1 1 auto; min-width: 0; }
.sharecard--list .sharecard__row dd { flex: 0 1 auto; min-width: 0; }
.sharecard--list .sharecard__row dt { flex: none; font-size: 11px; }
.sharecard--list .sharecard__ops { flex: none; margin: 0; gap: 6px; }
.sharecard--list .sharecard__op { flex: none; padding: 4px 10px; }
@media (max-width: 1200px) {
  .sharecard--list .sharecard__rows { display: none; }
}
</style>
