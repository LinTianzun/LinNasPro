<script setup lang="ts">
// 文件条目:列表行 / 网格卡两种形态。网格下图片/视频走服务端缩略图。
import { computed, ref } from 'vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import AggStatusTag from './AggStatusTag.vue'
import { fileIcon, fileKind, fmtSize, fmtTime } from '@/lib/format'
import type { LsEntry } from '@/api/modules/files'
import { thumbUrl } from '@/api/modules/files'

const props = withDefaults(
  defineProps<{
    entry: LsEntry
    vpath: string
    mode?: 'list' | 'grid'
    selected?: boolean
    /** 当前正在右侧详情中展示,与批量选中状态分离。 */
    active?: boolean
    clipboardActive?: boolean
    /** 是否被「不在媒体库展示」隐藏(显示闭眼徽标) */
    hidden?: boolean
  }>(),
  { mode: 'list', selected: false, active: false, clipboardActive: false, hidden: false },
)

const emit = defineEmits<{
  open: [e: MouseEvent]
  toggleSelect: []
  menu: [e: MouseEvent]
  dragStart: [e: DragEvent]
  dropOn: [e: DragEvent]
}>()

const isMedia = computed(() => ['video', 'image'].includes(fileKind(props.entry.name)))
const listThumbFailed = ref(false)
const gridThumbFailed = ref(false)
/** 卡片类型类名:用于缩略区按文件类型着色(图片/视频/音频/文档/压缩包/文件夹) */
const cardKindClass = computed(() => {
  if (props.entry.isDir) return 'feg--dir'
  const k = fileKind(props.entry.name)
  return k === 'image' ? 'feg--img' : k === 'video' ? 'feg--vid' : k === 'audio' ? 'feg--aud' : k === 'archive' ? 'feg--zip' : 'feg--doc'
})
/** 按实际显示尺寸请求缩略图:列表 40px、网格约 160px,均按 2× DPR 留余量。
 *  原版固定请求 160/420,列表浪费约 4× 带宽、网格约 2×。 */
const listThumb = computed(() => (props.mode === 'list' && isMedia.value && !listThumbFailed.value ? thumbUrl(props.vpath, 80) : ''))
const thumb = computed(() => (props.mode === 'grid' && isMedia.value && !gridThumbFailed.value ? thumbUrl(props.vpath, 320) : ''))
const timeText = computed(() => fmtTime(props.entry.modTime))
const sizeText = computed(() => (props.entry.isDir ? '文件夹' : fmtSize(props.entry.size)))

function onDragStart(e: DragEvent) {
  e.dataTransfer?.setData('application/x-linnaspro-vpaths', JSON.stringify([props.vpath]))
  e.dataTransfer!.effectAllowed = 'move'
  emit('dragStart', e)
}
function onDrop(e: DragEvent) {
  e.preventDefault()
  emit('dropOn', e)
}
function allowDrop(e: DragEvent) {
  if (props.entry.isDir) e.preventDefault()
}
</script>

<template>
  <!-- 列表行 -->
  <div
    v-if="mode === 'list'"
    class="fe"
    data-testid="file-entry"
    :data-vpath="vpath"
    :class="{ 'fe--selected': selected, 'fe--active': active, 'fe--cut': clipboardActive }"
    draggable="true"
    @dragstart="onDragStart"
    @dragover="allowDrop"
    @drop="onDrop"
    @click="emit('open', $event)"
  >
    <button class="fe__check" data-testid="entry-check" type="button" :title="selected ? '取消选择' : '选择'" @click.stop="emit('toggleSelect')">
      <LnIcon :name="selected ? 'check' : 'square'" :size="17" :class="selected ? 'fe__check-on' : 'fe__check-off'" />
    </button>
    <span v-if="listThumb" class="fe__thumb">
      <img decoding="async" :src="listThumb" loading="lazy" alt="" @error="listThumbFailed = true">
    </span>
    <span v-else class="fe__ic" :class="entry.isDir ? 'fe__ic--dir' : ''">
      <LnIcon :name="fileIcon(entry.name, entry.isDir)" :size="18" />
    </span>
    <span class="fe__name">{{ entry.name }}</span>
    <span v-if="hidden" class="fe__hide" title="不在媒体库展示">
      <AggStatusTag label="隐藏" tone="neutral" icon="eye-off" />
    </span>
    <span class="fe__meta">{{ sizeText }}</span>
    <span class="fe__meta fe__time">{{ timeText }}</span>
    <button class="fe__more" data-testid="entry-more" type="button" title="更多操作" @click.stop="emit('menu', $event)">
      <LnIcon name="more" :size="16" />
    </button>
  </div>

  <!-- 网格卡 -->
  <div
    v-else
    class="feg"
    data-testid="file-card"
    :data-vpath="vpath"
    :class="[cardKindClass, { 'feg--selected': selected, 'feg--active': active, 'feg--cut': clipboardActive }]"
    draggable="true"
    @dragstart="onDragStart"
    @dragover="allowDrop"
    @drop="onDrop"
    @click="emit('open', $event)"
  >
    <div class="feg__thumb">
      <img decoding="async" v-if="thumb" :src="thumb" loading="lazy" alt="" @error="gridThumbFailed = true">
      <LnIcon v-else :name="fileIcon(entry.name, entry.isDir)" :size="34" />
      <button class="feg__check" data-testid="entry-check" type="button" :title="selected ? '取消选择' : '选择'" @click.stop="emit('toggleSelect')">
        <LnIcon :name="selected ? 'check' : 'square'" :size="17" :class="selected ? 'fe__check-on' : 'fe__check-off'" />
      </button>
      <button class="feg__more" data-testid="entry-more" type="button" title="更多操作" @click.stop="emit('menu', $event)">
        <LnIcon name="more" :size="15" />
      </button>
      <span v-if="hidden" class="feg__hide" title="不在媒体库展示">
        <AggStatusTag label="隐藏" tone="neutral" icon="eye-off" />
      </span>
    </div>
    <div class="feg__label">
      <span class="feg__name" :title="entry.name">{{ entry.name }}</span>
      <span class="feg__meta">{{ sizeText }} · {{ timeText }}</span>
    </div>
  </div>
</template>

<style scoped>
.fe {
  display: flex;
  align-items: center;
  gap: var(--sp-3);
  min-height: 52px;
  padding: var(--sp-1) var(--sp-3);
  border-radius: var(--radius-md);
  cursor: pointer;
  position: relative;
  transition: background var(--dur-fast) var(--ease), transform var(--dur-fast) var(--ease);
}
.fe::before {
  content: '';
  position: absolute;
  left: 0;
  top: 20%;
  bottom: 20%;
  width: 3px;
  border-radius: var(--radius-pill);
  background: var(--l-primary);
  opacity: 0;
  transition: opacity var(--dur-fast) var(--ease);
}
.fe:not(.fe--selected):not(.fe--active):hover { background: var(--l-surface-high); transform: translateX(2px); }
.fe:not(.fe--selected):not(.fe--active):hover::before { opacity: 0.7; }
/* 选中态:主色左条 + 14% 主色底 + 名称主色加粗,和悬停(仅浅底)一眼可分。 */
.fe--selected {
  background: var(--l-surface);
  background: color-mix(in srgb, var(--l-primary) 14%, var(--l-surface));
  outline: var(--stroke) solid var(--l-primary);
  outline: var(--stroke) solid color-mix(in srgb, var(--l-primary) 55%, transparent);
  outline-offset: -1px;
}
.fe--selected::before { opacity: 1; }
.fe--selected .fe__nm { color: var(--l-primary); font-weight: 600; }
/* 扁平约束:当前详情行用内描边标出,不用 inset 阴影。 */
.fe--active {
  background: var(--l-surface);
  background: color-mix(in srgb, var(--l-primary) 7%, var(--l-surface));
  outline: var(--stroke) solid rgb(40 91 200 / 0.45);
  outline: var(--stroke) solid color-mix(in srgb, var(--l-primary) 45%, transparent);
  outline-offset: -1px;
}
.fe--cut { opacity: 0.55; }

.fe__check { color: var(--l-text-dim); display: inline-flex; }
/* 选中勾:主色实底 + 主题前景,不依赖图标本身的颜色。 */
.fe__check-on { color: var(--l-primary); }
.fe--selected .fe__check {
  border-radius: 5px;
  background: var(--l-primary);
  color: var(--l-on-primary, #fff);
}
.fe__check-off { opacity: 0.35; }
.fe:hover .fe__check-off { opacity: 0.8; }
/* 选中勾:主色实底 + 主题前景,网格与列表同一套(修掉网格选中只剩一圈白边的观感)。*/
/* 选中只保留「主色实底 + 白色对勾」:不再给内圈加描边/内边距,
   否则 check-square 图标自身的外框会在实底上再画一圈白边。 */
.feg--selected .feg__check,
.fe--selected .fe__check {
  border: 0;
  padding: 0;
  background: var(--l-primary);
  color: var(--l-on-primary, #fff);
}
.feg--selected .feg__check :deep(.lnicon),
.fe--selected .fe__check :deep(.lnicon),
.feg--selected .fe__check-on,
.fe--selected .fe__check-on { color: inherit; }

.fe__ic {
  display: inline-flex;
  width: 34px;
  height: 34px;
  align-items: center;
  justify-content: center;
  border-radius: var(--radius-md);
  background: var(--l-surface-high);
  color: var(--l-text-dim);
  flex: none;
}
.fe__ic--dir { color: var(--l-primary); }
.fe__thumb {
  width: 40px;
  height: 40px;
  flex: none;
  border-radius: var(--radius-sm);
  overflow: hidden;
  background: var(--l-surface-high);
}
.fe__thumb img { width: 100%; height: 100%; object-fit: cover; display: block; }
.fe__name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--fs-md);
}
.fe__meta {
  flex: none;
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.fe__time { width: 96px; text-align: right; }
.fe__more {
  flex: none;
  width: 30px;
  height: 30px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: var(--radius-sm);
  color: var(--l-text-dim);
}
.fe__more:hover { color: var(--l-text); background: var(--l-outline); }
.fe__hide {
  display: inline-flex;
  flex: none;
  align-items: center;
}

/* 网格 */
.feg {
  display: flex;
  flex-direction: column;
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  overflow: hidden;
  cursor: pointer;
  transition: border-color var(--dur-fast) var(--ease), background-color var(--dur-fast) var(--ease);
}
/* 扁平约束:悬停只提亮描边与底色,不再投影。 */
.feg:not(.feg--selected):not(.feg--active):hover {
  border-color: var(--l-surface); /* fallback */
  border-color: color-mix(in srgb, var(--l-primary) 45%, var(--l-outline));
  background: var(--l-surface); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-primary) 4%, var(--l-surface));
}
/* 选中:1px 主色描边(outline 内缩,不加阴影)+ 14% 主色底 + 名称主色加粗。 */
/* 选中:2px 主色内描边(offset -2 完全落在卡片内,不会在圆角外侧露出一圈白)+ 12% 主色底。 */
.feg--selected {
  border-color: var(--l-primary);
  outline: 2px solid var(--l-primary);
  outline-offset: -2px;
  background: var(--l-surface);
  background: color-mix(in srgb, var(--l-primary) 12%, var(--l-surface));
}
.feg--selected .feg__name { color: var(--l-primary); font-weight: 600; }
/* 当前详情光标:边框 + 内描边(outline 1px/-1px,2px 会在圆角外侧露方角)。 */
.feg--active {
  border-color: var(--l-primary);
  outline: 1px solid var(--l-primary);
  outline-offset: -1px;
  background: var(--l-surface);
  background: color-mix(in srgb, var(--l-primary) 6%, var(--l-surface));
}
.feg--cut { opacity: 0.55; }
/* 已选中的卡片不再叠外圈焦点环(外圈会在白底上留一道白缝,观感像重影)。 */
.feg:focus-visible:not(.feg--selected), .fe:focus-visible:not(.fe--selected) {
  outline: 2px solid var(--l-primary);
  outline-offset: -2px;
}

.feg__thumb {
  position: relative;
  aspect-ratio: 16 / 10;
  display: flex;
  align-items: center;
  justify-content: center;
  background: var(--l-surface-high);
  color: var(--l-text-dim);
  transition: background-color var(--dur-fast) var(--ease), color var(--dur-fast) var(--ease);
}
/* 非目录卡:图标区带一层主色淡染(以前是 radial-gradient + soft-light 混合,
   在低端 GPU 上会走慢路径,且深浅主题下观感不一致)。 */
.feg:not(.feg--dir) .feg__thumb {
  background: var(--l-surface-high); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-primary) 8%, var(--l-surface-high));
  color: var(--l-primary);
}
.feg:not(.feg--dir):hover .feg__thumb { color: var(--l-primary); }
.feg--selected .feg__thumb {
  background: var(--l-surface-high); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-primary) 14%, var(--l-surface-high));
}
.feg--dir .feg__thumb { color: var(--l-text-dim); }
.feg__thumb img {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  object-fit: cover;
}
/* 勾选框不再自带「白底 + 描边」的方块:那是选中后看起来像多出一圈白边的原因。
   未选中时只画一个淡淡的方框图标,悬停时补一层半透明底保证在缩略图上也能看清。 */
.feg__check {
  position: absolute;
  top: 7px;
  left: 7px;
  width: 22px;
  height: 22px;
  align-items: center;
  justify-content: center;
  padding: 0;
  border: 0;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--l-text-dim);
  color: color-mix(in srgb, var(--l-ink) 42%, transparent);
  transition: background-color var(--dur-fast) var(--ease), color var(--dur-fast) var(--ease);
}
.feg:hover:not(.feg--selected) .feg__check {
  background: var(--l-surface);
  background: color-mix(in srgb, var(--l-surface) 78%, transparent);
  color: var(--l-text-dim);
}
.feg__more {
  position: absolute;
  top: 6px;
  right: 6px;
  width: 26px;
  height: 26px;
  align-items: center;
  justify-content: center;
  padding: 0;
  border-radius: var(--radius-sm);
  background: var(--l-surface); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-surface) 82%, transparent);
  color: var(--l-text-dim);
}
.feg__more:hover { background: var(--l-surface); color: var(--l-text); }
/* 封面右下角的隐藏标:压在半透明深底上,保证浅色缩略图上也能读。 */
.feg .feg__hide {
  position: absolute;
  bottom: 6px;
  right: 6px;
  display: inline-flex;
}
.feg .feg__hide :deep(.aggstatus) {
  border-color: transparent;
  background: var(--l-ink); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-ink) 62%, transparent);
  color: #fff;
}

.feg__label {
  padding: var(--sp-2) var(--sp-2) var(--sp-3);
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.feg__name {
  font-size: var(--fs-sm);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.feg__meta {
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}
</style>

<style scoped>
/* 勾选框默认隐藏(悬停 / 选中 / 键盘聚焦时才显现),更多按钮同理半隐。
   触摸设备没有 hover,直接常显,否则点不到。 */
.feg__check, .fe__check { opacity: 0; transition: opacity var(--dur-fast) var(--ease); }
.feg__more, .fe__more { opacity: 0.5; transition: opacity var(--dur-fast) var(--ease); }
.feg:hover .feg__check, .feg--selected .feg__check, .feg__check:focus-visible,
.fe:hover .fe__check, .fe--selected .fe__check, .fe__check:focus-visible,
.feg:hover .feg__more, .feg--active .feg__more,
.fe:hover .fe__more, .fe--active .fe__more { opacity: 1; }
@media (hover: none) { .feg__check, .fe__check, .feg__more, .fe__more { opacity: 1; } }
</style>
