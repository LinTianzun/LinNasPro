<script setup lang="ts">
// 分享范围专属卡片:由 BrowseView 通过 AggScopeView 的 #card slot 使用。
// 视觉与合集卡片(AggCard)同一套语言:16/10 封面区(状态色渐变 + 图标瓦片 + 链接胶囊
// + 悬停「打开 ›」) → 名称 / 一行元信息 → 分隔线 → 操作行(复制 + 二维码/改分享码/统计/撤销)。
// 封面策略=禁用(零缩略图请求),纯主题色块,避免 vpath 失效造成的 404。
import LnIcon from '@/components/ui/LnIcon.vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnCheck from '@/components/ui/LnCheck.vue'
import { computed } from 'vue'
import { fileIcon } from '@/lib/format'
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
const coverIcon = computed(() => (props.row.isDir ? 'folder' : fileIcon(props.row.name, false)))
const sharePath = computed(() => props.row.url || '/s/…')
/** 一行元信息:来源库 · 访问数 · 下载数,链接不进卡片(单行省略也读不出东西)。 */
const metaLine = computed(() => {
  const sh = props.row.stats || []
  const visits = sh.find((x) => x.label === '访问次数')?.value
  const downloads = sh.find((x) => x.label === '下载次数')?.value
  const bits = [props.row.libName, visits ? `访问 ${visits}` : '', downloads ? `下载 ${downloads}` : ''].filter(Boolean)
  return bits.join(' · ') || props.row.sub || '分享链接'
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
    <!-- 列表模式:一行 = 名称(含来源) + 状态 + 有效期/下载/访问 + 操作。 -->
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
        <LnBtn class="sharecard__iconbtn" size="sm" variant="ghost" icon="edit" title="编辑分享" aria-label="编辑分享" data-testid="share-card-fulledit" @click="onAction('edit')" />
        <LnBtn class="sharecard__iconbtn" size="sm" variant="ghost" icon="key" title="修改分享码" aria-label="修改分享码" data-testid="share-card-edit" @click="onAction('editlink')" />
        <LnBtn class="sharecard__iconbtn" size="sm" variant="ghost" icon="image" title="品牌与封面" aria-label="品牌与封面" data-testid="share-card-brand" @click="onAction('brand')" />
        <LnBtn class="sharecard__iconbtn" size="sm" variant="ghost" icon="chart" title="访问统计" aria-label="访问统计" data-testid="share-card-stats" @click="onAction('stats')" />
        <LnBtn class="sharecard__iconbtn sharecard__iconbtn--danger" size="sm" variant="ghost" icon="trash" title="撤销分享" aria-label="撤销分享" data-testid="share-card-revoke" @click="onAction('revoke')" />
      </span>
    </div>

    <!-- 网格模式:封面区(状态色渐变) + 名称 + 元信息 + 操作行,与合集卡片同骨架。 -->
    <div v-if="props.mode !== 'list'" class="sharecard" @click="emit('select', props.row)" @dblclick="emit('open', props.row)">
      <div class="sharecover" :class="[`sharecover--${statusTone}`, { 'sharecover--dir': props.row.isDir }]">
        <LnCheck
          v-if="props.showFilters"
          class="sharecard__check sharecover__check"
          :checked="props.selected"
          :title="props.selected ? '取消选择' : '选择'"
          @click.stop
          @change="emit('toggle-select', props.row)"
        />
        <span class="sharecard__status sharecover__status">
          <AggStatusTag :label="statusLabel" :tone="statusTone" :icon="statusIconOf(statusTone)" />
        </span>
        <span class="sharecover__art" data-testid="share-card-thumb">
          <span class="sharecover__tile"><LnIcon :name="coverIcon" :size="30" /></span>
        </span>
        <span class="sharecover__link" :title="sharePath">
          <LnIcon name="link" :size="12" /><span>{{ sharePath }}</span>
        </span>
        <button
          type="button"
          class="sharecover__open"
          title="打开分享页"
          @click.stop="emit('open', props.row)"
          @dblclick.stop.prevent="emit('open', props.row)"
        >
          <span>打开</span><LnIcon name="chevron-right" :size="13" />
        </button>
      </div>
      <div class="sharecard__body">
        <span class="sharecard__name" :title="props.row.name">{{ props.row.name }}</span>
        <span class="sharecard__meta" :title="metaLine">{{ metaLine }}</span>
      </div>
      <div class="sharecard__ops" @click.stop>
        <LnBtn class="sharecard__copy" size="sm" variant="tonal" icon="copy" data-testid="share-card-copy" @click="onAction('copy')">复制</LnBtn>
        <LnBtn class="sharecard__iconbtn" size="sm" variant="ghost" icon="grid" title="二维码" aria-label="二维码" data-testid="share-card-qr" @click="onAction('qr')" />
        <LnBtn class="sharecard__iconbtn" size="sm" variant="ghost" icon="edit" title="编辑分享" aria-label="编辑分享" data-testid="share-card-fulledit" @click="onAction('edit')" />
        <LnBtn class="sharecard__iconbtn" size="sm" variant="ghost" icon="key" title="修改分享码" aria-label="修改分享码" data-testid="share-card-edit" @click="onAction('editlink')" />
        <LnBtn class="sharecard__iconbtn" size="sm" variant="ghost" icon="image" title="品牌与封面" aria-label="品牌与封面" data-testid="share-card-brand" @click="onAction('brand')" />
        <LnBtn class="sharecard__iconbtn" size="sm" variant="ghost" icon="chart" title="访问统计" aria-label="访问统计" data-testid="share-card-stats" @click="onAction('stats')" />
        <LnBtn class="sharecard__iconbtn sharecard__iconbtn--danger" size="sm" variant="ghost" icon="trash" title="撤销分享" aria-label="撤销分享" data-testid="share-card-revoke" @click="onAction('revoke')" />
      </div>
    </div>
  </div>
</template>

<style scoped>
.aggcard--share { position: relative; padding: 0; min-width: 0; overflow: hidden; text-align: left; cursor: pointer;
  border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-lg); background: var(--l-surface); color: var(--l-text);
  transition: border-color var(--dur-fast) var(--ease), box-shadow var(--dur-fast) var(--ease), transform var(--dur-fast) var(--ease), background-color var(--dur-fast) var(--ease); }
.aggcard--share:not(.aggcard--sel):not(.aggcard--cur):not(.sharecard--list):hover {
  border-color: var(--l-outline);
  border-color: var(--l-primary);  border-color: color-mix(in srgb, var(--l-primary) 55%, var(--l-outline));
  box-shadow: var(--sh-2);
  transform: translateY(-2px);
}
.aggcard--share:not(.aggcard--sel):not(.aggcard--cur):not(.sharecard--list):active { transform: translateY(0) scale(0.99); }
/* 选中态:描边 + outline,零 box-shadow(六主题一致)。 */
.aggcard--sel {
  border-color: var(--l-primary);
  outline: 2px solid var(--l-primary);
  outline-offset: -2px;
  background: var(--l-surface);
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 12%, var(--l-surface));
}
.aggcard--sel .aggcard__name,
.aggcard--sel .sharecard__name { color: var(--l-primary); font-weight: 600; }
.aggcard--cur {
  border-color: var(--l-primary);
  outline: 1px solid var(--l-primary);
  outline-offset: -1px;
  background: var(--l-surface);
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 6%, var(--l-surface));
}

/* ---------- 网格模式 ---------- */
.sharecard { display: flex; flex-direction: column; min-width: 0; cursor: pointer; }
/* 封面区:16/10 主题渐变,状态色只染背景与瓦片描边,保持卡片整体干净。 */
.sharecover {
  position: relative; width: 100%; aspect-ratio: 16 / 10; overflow: hidden; contain: paint;
  border-bottom: var(--stroke) solid var(--l-outline);
  background: var(--l-surface-high);
  background: var(--l-primary);  background: linear-gradient(160deg, color-mix(in srgb, var(--l-primary) 14%, var(--l-surface)), color-mix(in srgb, var(--l-primary) 3%, var(--l-surface)));
}
.sharecover--urgent {
  background: var(--l-surface-high);
  background: var(--l-danger);  background: linear-gradient(160deg, color-mix(in srgb, var(--l-danger) 14%, var(--l-surface)), color-mix(in srgb, var(--l-danger) 3%, var(--l-surface)));
  border-bottom-color: var(--l-outline);
  border-bottom-color: color-mix(in srgb, var(--l-danger) 26%, var(--l-outline));
}
.sharecover--warn {
  background: var(--l-surface-high);
  background: var(--l-amber);  background: linear-gradient(160deg, color-mix(in srgb, var(--l-amber) 16%, var(--l-surface)), color-mix(in srgb, var(--l-amber) 3%, var(--l-surface)));
}
.sharecover--info {
  background: var(--l-surface-high);
  background: var(--l-primary);  background: linear-gradient(160deg, color-mix(in srgb, var(--l-primary) 22%, var(--l-surface)), color-mix(in srgb, var(--l-primary) 5%, var(--l-surface)));
}
.sharecover__status { position: absolute; top: 8px; right: 8px; z-index: 2; display: inline-flex; }
.sharecover__art { position: absolute; inset: 0; display: grid; place-items: center; pointer-events: none; }
.sharecover__tile {
  display: grid; place-items: center; width: 58px; height: 58px;
  border-radius: var(--radius-lg); border: var(--stroke) solid var(--l-outline);
  border-color: var(--l-outline);
  border-color: var(--l-primary);  border-color: color-mix(in srgb, var(--l-primary) 28%, var(--l-outline));
  background: var(--l-surface); color: var(--l-primary); box-shadow: var(--sh-1);
  transition: transform var(--dur-fast) var(--ease), color var(--dur-fast) var(--ease);
}
.sharecover--urgent .sharecover__tile {
  color: var(--l-danger);
  border-color: var(--l-outline);
  border-color: var(--l-danger);  border-color: color-mix(in srgb, var(--l-danger) 32%, var(--l-outline));
}
.sharecover--warn .sharecover__tile {
  color: var(--l-amber);
  border-color: var(--l-outline);
  border-color: var(--l-amber);  border-color: color-mix(in srgb, var(--l-amber) 34%, var(--l-outline));
}
.aggcard--share:hover .sharecover__tile { transform: translateY(-2px) scale(1.04); }
/* 左下链接胶囊:半透明黑底白字,与合集「N 项」角标同一视觉。 */
.sharecover__link {
  position: absolute; left: 8px; bottom: 8px; z-index: 2; display: inline-flex; align-items: center; gap: 4px;
  max-width: 58%; padding: 2px 8px; border-radius: var(--radius-pill);
  background: rgba(0, 0, 0, 0.46);
  background: transparent;  background: color-mix(in srgb, #000 46%, transparent);
  color: #fff; font-size: var(--fs-xs); line-height: 1.5;
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
}
.sharecover__link span { min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
/* 右下悬停「打开 ›」胶囊:与合集卡片 .aggcard__open 同款。 */
.sharecover__open {
  position: absolute; right: 8px; bottom: 8px; z-index: 3;
  display: inline-flex; align-items: center; gap: 1px; height: 26px; padding: 0 7px 0 10px;
  border: 0; border-radius: var(--radius-pill);
  background: var(--l-surface);
  background: var(--l-surface);  background: color-mix(in srgb, var(--l-surface) 94%, transparent);
  color: var(--l-primary); font-size: var(--fs-xs); font-weight: 600; cursor: pointer;
  box-shadow: var(--sh-ink-tight);
  opacity: 0; transform: translateY(3px);
  transition: opacity var(--dur-fast) var(--ease), transform var(--dur-fast) var(--ease),
    background-color var(--dur-fast) var(--ease), color var(--dur-fast) var(--ease);
}
.aggcard--share:hover .sharecover__open,
.aggcard--share:focus-within .sharecover__open,
.aggcard--cur .sharecover__open,
.sharecover__open:focus-visible { opacity: 1; transform: translateY(0); }
@media (hover: none) { .sharecover__open { opacity: 1; transform: none; } }
.sharecover__open:hover { background: var(--l-primary); color: var(--l-on-primary); }

.sharecard__body { display: flex; flex-direction: column; gap: 3px; min-width: 0; padding: 10px 12px 0; }
.sharecard__name { width: 100%; min-width: 0; font-size: var(--fs-sm); font-weight: 600; color: var(--l-text);
  overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.sharecard__meta { width: 100%; min-width: 0; font-size: var(--fs-xs); color: var(--l-text-dim);
  overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-variant-numeric: tabular-nums; }

/* 勾选框全域统一 LnCheck(圆角方形 + 主色实底)。列表模式行内首列,网格模式浮在封面左上角;
   默认隐藏(hover / 已选中 / 键盘聚焦才显现),触摸设备常显。 */
.sharecard__check { justify-content: center; width: 22px; height: 22px; opacity: 0; transition: opacity var(--dur-fast) var(--ease); }
.sharecover__check { position: absolute; top: 8px; left: 8px; z-index: 3; }
.aggcard--share:hover .sharecard__check,
.aggcard--sel .sharecard__check,
.sharecard__check:focus-within { opacity: 1; }
@media (hover: none) { .sharecard__check { opacity: 1; } }

/* 操作行:与信息区用一条淡线隔开;复制保留文字(主操作),其余纯图标。
   网格卡片宽度有限:操作行内命中区收一档(28px)、间距压到 1px,避免最右侧撤销图标溢出卡片圆角。 */
.sharecard__ops { display: flex; align-items: center; gap: 0; margin: 10px 6px 0; padding: 9px 0 10px 1px;
  border-top: var(--stroke) solid var(--l-outline); --icon-hit-sm: 26px; }
.sharecard__copy { flex: 0 0 auto; min-height: var(--icon-hit-sm); padding: 0 4px; font-size: var(--fs-xs); }
.sharecard__iconbtn { flex: 0 0 auto; width: var(--icon-hit-sm); min-height: var(--icon-hit-sm); padding: 0; color: var(--l-text-dim); }
.sharecard__iconbtn:hover:not(:disabled) { color: var(--l-text); }
/* 撤销只把图标染成危险色:四张卡同时挂红框会把整页衬得像告警面板。 */
.sharecard__iconbtn--danger:hover:not(:disabled) { color: var(--l-danger); }

/* ---------- 列表模式 ---------- */
.sharelist {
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
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 11%, var(--l-surface-high));
  color: var(--l-primary);
}
.sharelist__main {
  display: flex;
  flex-direction: column;
  gap: 3px;
  flex: 1 1 auto;
  min-width: 0;
}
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
.sharelist__chip { display: inline-flex; white-space: nowrap; }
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
@media (max-width: 1200px) {
  .sharelist__facts { display: none; }
}
@media (max-width: 900px) {
  .sharelist__chips { display: none; }
}
</style>