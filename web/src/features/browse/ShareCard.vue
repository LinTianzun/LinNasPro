<script setup lang="ts">
// 分享范围专属卡片:由 BrowseView 通过 AggScopeView 的 #card slot 使用。
// 逐条保留旧 .sharecard 模板的语义:复制链接/改分享码/访问统计/撤销、chips、
// 链接·有效期·下载·访问字段、双击打开统计、拖拽归类。封面策略=禁用(零缩略图请求)。
import LnIcon from '@/components/ui/LnIcon.vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import { computed } from 'vue'
import type { AggRow } from './agg'

const props = withDefaults(
  defineProps<{
    row: AggRow
    mode?: 'grid' | 'list'
    selected?: boolean
    current?: boolean
    /** 显示勾选框:分享范围此前是四个 scope 里唯一不能多选的,批量撤销只能一条条点。 */
    showFilters?: boolean
  }>(),
  { mode: 'grid', selected: false, current: false, showFilters: false },
)

const emit = defineEmits<{
  (e: 'select', row: AggRow): void
  (e: 'open', row: AggRow): void
  (e: 'action', payload: { row: AggRow; key: string }): void
  (e: 'dragstart', payload: { row: AggRow; event: DragEvent }): void
  (e: 'toggle-select', row: AggRow): void
}>()

/** 字段按「链接 / 有效期 / 下载 / 访问」固定顺序展示,列表模式里其余字段顺延在链接之后。 */
const FACT_ORDER = ['链接', '有效期', '下载', '访问']
const factFields = computed(() => {
  const fields = props.row.fields || []
  return [...fields].sort((a, b) => {
    const ia = FACT_ORDER.indexOf(a.label)
    const ib = FACT_ORDER.indexOf(b.label)
    return (ia < 0 ? FACT_ORDER.length : ia) - (ib < 0 ? FACT_ORDER.length : ib)
  })
})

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
    <!-- 列表模式:一行 = 链接 + 状态 / 有效期·下载·访问 / 操作,整行只排一次基线,不给每个按钮留首字母大写。 -->
    <div v-if="props.mode === 'list'" class="sharelist" @click="emit('select', props.row)" @dblclick="emit('open', props.row)">
      <label v-if="props.showFilters" class="sharecard__check" @click.stop>
        <input type="checkbox" :checked="props.selected" @change="emit('toggle-select', props.row)">
      </label>
      <span class="sharelist__ic"><LnIcon name="link" :size="16" /></span>
      <span class="sharelist__main">
        <span class="sharelist__name" :title="props.row.name">{{ props.row.name }}</span>
        <span class="sharelist__where" :title="props.row.path">{{ props.row.libName }}<template v-if="props.row.path && props.row.path !== '/'"> · {{ props.row.path }}</template></span>
      </span>
      <span class="sharelist__chips">
        <span
          v-for="c in props.row.chips || []"
          :key="c"
          class="sharelist__chip"
          :class="{
            'sharelist__chip--warn': c === '已失效' || c === '禁下载',
            'sharelist__chip--ok': c === '公开',
            'sharelist__chip--info': c === '口令' || c === '一次性',
          }"
        >{{ c }}</span>
      </span>
      <span class="sharelist__facts">
        <span v-for="f in factFields" :key="f.label" class="sharelist__fact" :title="`${f.label}:${f.value}`">
          <em>{{ f.label }}</em>
          <b :class="{ 'is-link': f.label === '链接' }">{{ f.value }}</b>
        </span>
      </span>
      <span class="sharelist__ops">
        <button type="button" class="sharelist__op" title="复制链接" data-testid="share-card-copy" @click.stop="onAction('copy')">
          <LnIcon name="copy" :size="14" /><span>复制</span>
        </button>
        <button type="button" class="sharelist__op" title="修改分享码" data-testid="share-card-edit" @click.stop="onAction('editlink')">
          <LnIcon name="key" :size="14" /><span>改码</span>
        </button>
        <button type="button" class="sharelist__op" title="访问统计" data-testid="share-card-stats" @click.stop="onAction('stats')">
          <LnIcon name="chart" :size="14" /><span>统计</span>
        </button>
        <button type="button" class="sharelist__op sharelist__op--danger" title="撤销分享" data-testid="share-card-revoke" @click.stop="onAction('revoke')">
          <LnIcon name="trash" :size="14" /><span>撤销</span>
        </button>
      </span>
    </div>
    <label v-if="props.showFilters && props.mode !== 'list'" class="sharecard__check" @click.stop>
      <input type="checkbox" :checked="props.selected" @change="emit('toggle-select', props.row)">
    </label>
    <div v-if="props.mode !== 'list'" class="sharecard" @click="emit('select', props.row)" @dblclick="emit('open', props.row)">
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
        <div v-for="f in factFields" :key="f.label" class="sharecard__row">
          <dt>{{ f.label }}</dt>
          <dd :class="{ 'is-link': f.label === '链接' }" :title="f.value">{{ f.value }}</dd>
        </div>
      </dl>
      <div class="sharecard__ops">
        <LnBtn size="sm" data-testid="share-card-copy" @click.stop="onAction('copy')">复制</LnBtn>
        <LnBtn size="sm" data-testid="share-card-edit" @click.stop="onAction('editlink')">改码</LnBtn>
        <LnBtn size="sm" data-testid="share-card-stats" @click.stop="onAction('stats')">统计</LnBtn>
        <LnBtn size="sm" variant="danger" data-testid="share-card-revoke" @click.stop="onAction('revoke')">撤销</LnBtn>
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
/* 勾选框:网格模式浮在卡片左上;列表模式回到行内首列,避免压住 30px 图标。 */
.sharecard__check { position: absolute; top: 6px; left: 6px; z-index: 2; cursor: pointer; }
.sharecard__check input { accent-color: var(--l-primary); width: 17px; height: 17px; }
.sharelist .sharecard__check { position: static; flex: none; display: inline-flex; align-items: center; margin-right: var(--sp-2); }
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
.sharecard__ops :deep(.ln-btn) { flex: 1 1 0; }

/* ---------- 列表模式 ---------- */
.sharelist {
  display: grid;
  grid-template-columns: 30px minmax(0, 1.2fr) auto minmax(0, 2fr) auto;
  align-items: center;
  gap: var(--sp-3);
  min-height: 56px;
  padding: 8px var(--sp-3);
  cursor: pointer;
}
.sharelist__ic {
  display: grid;
  place-items: center;
  width: 30px;
  height: 30px;
  border-radius: 9px;
  background: var(--l-surface-high); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-primary) 11%, var(--l-surface-high));
  color: var(--l-primary);
}
.sharelist__main {
  display: flex;
  flex-direction: column;
  gap: 1px;
  min-width: 0;
}
.sharelist__name {
  overflow: hidden;
  color: var(--l-text);
  font-size: var(--fs-sm);
  font-weight: 600;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.sharelist__where {
  overflow: hidden;
  color: var(--l-text-dim);
  font-size: var(--fs-xs);
  text-overflow: ellipsis;
  white-space: nowrap;
}
.sharelist__chips {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
  justify-content: flex-start;
}
.sharelist__chip {
  padding: 0 7px;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
  color: var(--l-text-dim);
  font-size: var(--fs-xs);
  line-height: 17px;
  white-space: nowrap;
}
.sharelist__chip--ok {
  border-color: var(--l-success); /* fallback: color-mix 不支持时 */
  border-color: color-mix(in srgb, var(--l-success) 40%, var(--l-outline));
  color: var(--l-success);
}
.sharelist__chip--warn {
  border-color: var(--l-danger); /* fallback: color-mix 不支持时 */
  border-color: color-mix(in srgb, var(--l-danger) 34%, var(--l-outline));
  color: var(--l-danger);
}
.sharelist__chip--info {
  border-color: var(--l-primary); /* fallback: color-mix 不支持时 */
  border-color: color-mix(in srgb, var(--l-primary) 32%, var(--l-outline));
  color: var(--l-primary);
}
/* 键值用「标签 + 值」的横排小段,值过长省略;链接段可以更宽。 */
.sharelist__facts {
  display: flex;
  align-items: baseline;
  gap: var(--sp-3);
  min-width: 0;
  overflow: hidden;
}
.sharelist__fact {
  display: inline-flex;
  align-items: baseline;
  gap: 5px;
  min-width: 0;
  font-size: var(--fs-xs);
  white-space: nowrap;
}
.sharelist__fact:first-child { flex: 1 1 auto; }
.sharelist__fact em {
  flex: none;
  color: var(--l-text-dim);
  font-style: normal;
}
.sharelist__fact b {
  overflow: hidden;
  color: var(--l-text);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  text-overflow: ellipsis;
}
.sharelist__fact b.is-link {
  color: var(--l-primary);
  font-family: var(--font-mono, ui-monospace, monospace);
  font-weight: 500;
}
.sharelist__ops {
  display: flex;
  align-items: center;
  gap: 2px;
}
.sharelist__op {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 28px;
  padding: 0 8px;
  border: 0;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--l-text-dim);
  font: inherit;
  font-size: var(--fs-xs);
  cursor: pointer;
  transition: background-color var(--dur-fast) var(--ease), color var(--dur-fast) var(--ease);
}
.sharelist__op:hover {
  background: var(--l-surface-high);
  color: var(--l-text);
}
.sharelist__op--danger:hover {
  color: var(--l-danger);
}
@media (max-width: 1180px) {
  .sharelist { grid-template-columns: 30px minmax(0, 1fr) auto auto; }
  .sharelist__facts { display: none; }
}
@media (max-width: 860px) {
  .sharelist { grid-template-columns: 30px minmax(0, 1fr) auto; }
  .sharelist__chips { display: none; }
  .sharelist__op span { display: none; }
}
</style>
