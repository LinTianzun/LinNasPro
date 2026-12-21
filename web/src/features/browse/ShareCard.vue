<script setup lang="ts">
// 分享范围专属卡片:由 BrowseView 通过 AggScopeView 的 #card slot 使用。
// 逐条保留旧 .sharecard 模板的语义:复制链接/改分享码/访问统计/撤销、chips、
// 链接·有效期·下载·访问字段、双击打开统计、拖拽归类。封面策略=禁用(零缩略图请求)。
import LnIcon from '@/components/ui/LnIcon.vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnCheck from '@/components/ui/LnCheck.vue'
import { computed } from 'vue'
import type { AggRow } from './agg'
import AggStatusTag from './AggStatusTag.vue'

type StatusTone = 'neutral' | 'ok' | 'warn' | 'urgent' | 'info'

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

/** 卡片角标只看第一个状态 chip,避免分享卡堆一排标记(完整状态在详情面板)。 */
const statusLabel = computed(() => props.row.chips?.[0] || '有效')
function statusToneOf(s: string): StatusTone {
  if (s === '已失效' || s === '已停用') return 'urgent'
  if (s === '禁下载') return 'warn'
  if (s === '口令' || s === '一次性') return 'info'
  return 'ok'
}
function statusIconOf(tone: StatusTone): string {
  return tone === 'ok' ? 'check' : tone === 'info' ? 'key' : 'alert'
}
const statusTone = computed(() => statusToneOf(statusLabel.value))
/** 一行元信息:来源库 · 访问数 · 下载数,链接不进卡片(单行省略也读不出东西)。 */
const metaLine = computed(() => {
  const sh = props.row.stats || []
  const visits = sh.find((x) => x.label === '访问次数')?.value
  const downloads = sh.find((x) => x.label === '下载次数')?.value
  const bits = [props.row.libName, visits ? `访问 ${visits}` : '', downloads ? `下载 ${downloads}` : ''].filter(Boolean)
  return bits.join(' · ')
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
    <!-- 列表模式:一行 = 名称(含来源) + 状态 + 有效期/下载/访问 + 操作。
         操作一律图标按钮(带 title/aria-label):五个文字按钮会吃掉 300px,
         把名称与字段挤成省略号——这就是之前那一版「很难看」的根因。 -->
    <div v-if="props.mode === 'list'" class="sharelist" @click="emit('select', props.row)" @dblclick="emit('open', props.row)">
      <LnCheck
        v-if="props.showFilters"
        class="sharecard__check"
        :checked="props.selected"
        :title="props.selected ? '取消选择' : '选择'"
        @click.stop
        @change="emit('toggle-select', props.row)"
      />
      <span class="sharelist__ic"><LnIcon name="link" :size="16" /></span>
      <span class="sharelist__main">
        <span class="sharelist__name" :title="props.row.name">{{ props.row.name }}</span>
        <span class="sharelist__sub">
          <span class="sharelist__where" :title="props.row.path">{{ props.row.libName }}<template v-if="props.row.path && props.row.path !== '/'"> · {{ props.row.path }}</template></span>
          <span class="sharelist__chips">
            <span v-for="c in props.row.chips || []" :key="c" class="sharelist__chip">
              <AggStatusTag :label="c" :tone="statusToneOf(c)" :icon="statusIconOf(statusToneOf(c))" />
            </span>
          </span>
          <span class="sharelist__facts">
            <span v-for="f in factFields" :key="f.label" class="sharelist__fact" :title="`${f.label}:${f.value}`">
              <em>{{ f.label }}</em>
              <b :class="{ 'is-link': f.label === '链接' }">{{ f.value }}</b>
            </span>
          </span>
        </span>
      </span>
      <span class="sharelist__ops" @click.stop>
        <LnBtn class="sharecard__iconbtn" size="sm" variant="ghost" icon="copy" title="复制链接" aria-label="复制链接" data-testid="share-card-copy" @click="onAction('copy')" />
        <LnBtn class="sharecard__iconbtn" size="sm" variant="ghost" icon="grid" title="二维码" aria-label="二维码" data-testid="share-card-qr" @click="onAction('qr')" />
        <LnBtn class="sharecard__iconbtn" size="sm" variant="ghost" icon="key" title="修改分享码" aria-label="修改分享码" data-testid="share-card-edit" @click="onAction('editlink')" />
        <LnBtn class="sharecard__iconbtn" size="sm" variant="ghost" icon="chart" title="访问统计" aria-label="访问统计" data-testid="share-card-stats" @click="onAction('stats')" />
        <LnBtn class="sharecard__iconbtn sharecard__iconbtn--danger" size="sm" variant="ghost" icon="trash" title="撤销分享" aria-label="撤销分享" data-testid="share-card-revoke" @click="onAction('revoke')" />
      </span>
    </div>

    <!-- 网格模式:与 AggCard / LibraryGrid 同一骨架 —— 顶部一行(勾选 + 状态标)、
         图标区、名称、一行元信息、分隔线、操作。勾选与状态标不再绝对定位压住图标。 -->
    <div v-if="props.mode !== 'list'" class="sharecard" @click="emit('select', props.row)" @dblclick="emit('open', props.row)">
      <div class="sharecard__top">
        <LnCheck
          v-if="props.showFilters"
          class="sharecard__check"
          :checked="props.selected"
          :title="props.selected ? '取消选择' : '选择'"
          @click.stop
          @change="emit('toggle-select', props.row)"
        />
        <span v-else class="sharecard__check-ph" aria-hidden="true" />
        <span class="sharecard__status">
          <AggStatusTag :label="statusLabel" :tone="statusTone" :icon="statusIconOf(statusTone)" />
        </span>
      </div>
      <span class="sharecard__ic" data-testid="share-card-thumb"><LnIcon name="link" :size="24" /></span>
      <span class="sharecard__name" :title="props.row.name">{{ props.row.name }}</span>
      <span class="sharecard__meta" :title="metaLine">{{ metaLine }}</span>
      <div class="sharecard__ops">
        <LnBtn class="sharecard__copy" size="sm" variant="tonal" icon="copy" data-testid="share-card-copy" @click.stop="onAction('copy')">复制</LnBtn>
        <LnBtn class="sharecard__iconbtn" size="sm" variant="ghost" icon="grid" title="二维码" aria-label="二维码" data-testid="share-card-qr" @click.stop="onAction('qr')" />
        <LnBtn class="sharecard__iconbtn" size="sm" variant="ghost" icon="key" title="修改分享码" aria-label="修改分享码" data-testid="share-card-edit" @click.stop="onAction('editlink')" />
        <LnBtn class="sharecard__iconbtn" size="sm" variant="ghost" icon="chart" title="访问统计" aria-label="访问统计" data-testid="share-card-stats" @click.stop="onAction('stats')" />
        <LnBtn class="sharecard__iconbtn sharecard__iconbtn--danger" size="sm" variant="ghost" icon="trash" title="撤销分享" aria-label="撤销分享" data-testid="share-card-revoke" @click.stop="onAction('revoke')" />
      </div>
    </div>
  </div>
</template>

<style scoped>
.aggcard--share { position: relative; padding: 0; min-width: 0; overflow: hidden; text-align: left; cursor: pointer;
  border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-lg); background: var(--l-surface); color: var(--l-text);
  transition: border-color var(--dur-fast) var(--ease), box-shadow var(--dur-fast) var(--ease), transform var(--dur-fast) var(--ease); }
.aggcard--share:not(.aggcard--sel):not(.aggcard--cur):not(.sharecard--list):hover {
  border-color: var(--l-outline);
  border-color: color-mix(in srgb, var(--l-primary) 55%, var(--l-outline));
  box-shadow: var(--sh-2);
  transform: translateY(-1px);
}
/* 选中态:描边 + outline,零 box-shadow(六主题一致)。 */
.aggcard--sel {
  border-color: var(--l-primary);
  outline: 2px solid var(--l-primary);
  outline-offset: -2px;
  background: var(--l-surface);
  background: color-mix(in srgb, var(--l-primary) 12%, var(--l-surface));
}
.aggcard--sel .aggcard__name { color: var(--l-primary); font-weight: 600; }
.aggcard--cur {
  border-color: var(--l-primary);
  outline: 1px solid var(--l-primary);
  outline-offset: -1px;
  background: var(--l-surface);
  background: color-mix(in srgb, var(--l-primary) 6%, var(--l-surface));
}

/* ---------- 网格模式 ---------- */
.sharecard { display: flex; flex-direction: column; align-items: flex-start; min-width: 0; padding: 10px 12px 12px; cursor: pointer; }
/* 顶部一行:勾选在左、状态标在右。都不再绝对定位,不会压住下面的图标。 */
.sharecard__top { display: flex; align-items: center; justify-content: space-between; gap: var(--sp-2); width: 100%; min-height: 20px; }
/* 勾选框在两种模式里共用同一个钩子(.sharecard__check),列表里只是不再绝对定位。
   默认隐藏(hover / 已选中 / 键盘聚焦才显现),触摸设备常显;opacity 方案见 FileEntry。 */
.sharecard__check { justify-content: center; width: 22px; height: 22px;
  opacity: 0; transition: opacity var(--dur-fast) var(--ease); }
.aggcard--share:hover .sharecard__check,
.aggcard--sel .sharecard__check,
.sharecard__check:focus-within { opacity: 1; }
@media (hover: none) { .sharecard__check { opacity: 1; } }
/* showFilters 关闭时的占位:保留 17px 让顶部一行高度不跳。 */
.sharecard__check-ph { display: inline-block; width: 17px; height: 17px; }
.sharecard__status { display: inline-flex; flex: none; }
.sharecard__ic { margin-top: 8px; width: 42px; height: 42px; flex: none; display: inline-flex; align-items: center; justify-content: center;
  border-radius: var(--radius-md); color: var(--l-primary);
  background: var(--l-surface-high);
  background: color-mix(in srgb, var(--l-primary) 11%, var(--l-surface-high)); }
.sharecard__name { margin-top: 10px; width: 100%; min-width: 0; font-size: var(--fs-sm); font-weight: 600; color: var(--l-text);
  overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.sharecard__meta { margin-top: 3px; width: 100%; min-width: 0; font-size: var(--fs-xs); color: var(--l-text-dim);
  overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-variant-numeric: tabular-nums; }
/* 操作行:与信息区用一条淡线隔开;复制保留文字(主操作),其余纯图标,五个按钮才排得下。 */
.sharecard__ops { display: flex; align-items: center; gap: 4px; width: 100%; margin-top: 10px; padding-top: 9px;
  border-top: var(--stroke) solid var(--l-outline); }
.sharecard__copy { flex: 0 0 auto; min-height: var(--icon-hit-sm); padding: 0 8px; font-size: var(--fs-xs); }
.sharecard__iconbtn { flex: 0 0 auto; width: var(--icon-hit-sm); min-height: var(--icon-hit-sm); padding: 0; color: var(--l-text-dim); }
.sharecard__iconbtn:hover:not(:disabled) { color: var(--l-text); }
/* 撤销只把图标染成危险色:四张卡同时挂红框会把整页衬得像告警面板。 */
.sharecard__iconbtn--danger:hover:not(:disabled) { color: var(--l-danger); }

/* ---------- 列表模式 ---------- */
.sharelist {
  /* 用 flex 而不是 grid:勾选框是可选子项(showFilters),写死列数时一旦多一个子项,
     操作列会被挤进隐式列并竖排——之前「五个按钮竖成一摞」就是这么来的。
     内容分两行:第一行名称 + 操作,第二行来源 / 状态 / 字段——四列硬塞进 480px 时
     名称会被挤成「家…」,两行是这一宽度的唯一解。 */
  display: flex;
  align-items: center;
  gap: var(--sp-3);
  min-height: 60px;
  padding: 8px var(--sp-3);
  cursor: pointer;
}
.sharelist__ic {
  display: grid;
  place-items: center;
  width: 30px;
  height: 30px;
  border-radius: var(--radius-sm);
  background: var(--l-surface-high); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-primary) 11%, var(--l-surface-high));
  color: var(--l-primary);
}
.sharelist__main {
  display: flex;
  flex-direction: column;
  gap: 3px;
  flex: 1 1 auto;
  min-width: 0;
}
/* 第二行:来源 · 状态 · 字段,一行内按需换行,不参与第一行的宽度竞争。 */
.sharelist__sub {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 4px var(--sp-3);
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
  flex: 0 0 auto;
  justify-content: flex-start;
}
/* chip 只做排布,视觉由 AggStatusTag 统一,避免列表态又出现一套配色。 */
.sharelist__chip { display: inline-flex; white-space: nowrap; }
/* 键值用「标签 + 值」的横排小段,值过长省略;链接段可以更宽。 */
.sharelist__facts {
  display: flex;
  align-items: baseline;
  flex-wrap: wrap;
  gap: 2px var(--sp-3);
  flex: 1 1 auto;
  min-width: 0;
}
.sharelist__fact {
  display: inline-flex;
  align-items: baseline;
  gap: 5px;
  min-width: 0;
  font-size: var(--fs-xs);
  white-space: nowrap;
}
.sharelist__fact:first-child { flex: 0 1 auto; max-width: 46%; }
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
  font-family: ui-monospace, monospace;
  font-weight: 500;
}
.sharelist__ops {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  flex: 0 0 auto;
  gap: 2px;
  margin-left: auto;
}
/* 窄屏:先丢字段,再丢 chip,名称永远留最宽的那一段。 */
@media (max-width: 1200px) {
  .sharelist__facts { display: none; }
}
@media (max-width: 900px) {
  .sharelist__chips { display: none; }
}
</style>
