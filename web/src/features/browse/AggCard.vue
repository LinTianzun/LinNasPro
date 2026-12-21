<script setup lang="ts">
// 聚合卡片:封面 + 失效角标 + 更多菜单,收编 BrowseView 里 aggcard / favDrill / collDrill
// 三处重复卡片模板。共用外壳在 AggScopeView,每张卡的语义由 scope 专属 slot 决定。
import { computed, ref } from 'vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnCheck from '@/components/ui/LnCheck.vue'
import LnMenu from '@/components/ui/LnMenu.vue'
import type { MenuItem } from '@/components/ui/LnMenu.vue'
import { fileIcon, fmtSize } from '@/lib/format'
import type { AggRow, AggScope } from './agg'
import AggStatusTag from './AggStatusTag.vue'
import { useCover } from './useCover'

const props = withDefaults(
  defineProps<{
    row: AggRow
    scope: AggScope
    selected?: boolean
    /** 详情光标(单击选中的那一行);与批量勾选 selected 分开,避免两套视觉互相顶掉。 */
    current?: boolean
    mode?: 'grid' | 'list'
    /** 外部显式指定的封面 URL;不传时由 useCover 按 scope 策略生成。 */
    coverUrl?: string
    /** 批 2 预留:开启卡片左上角勾选框。 */
    showFilters?: boolean
    /** 批 2 预留:传入后用页内 LnMenu;不传则把「更多」事件抛给父组件的浮动菜单。 */
    moreActions?: MenuItem[]
    draggable?: boolean
  }>(),
  {
    selected: false,
    current: false,
    mode: 'grid',
    coverUrl: '',
    showFilters: false,
    moreActions: () => [],
    draggable: false,
  },
)

const emit = defineEmits<{
  (e: 'select', row: AggRow): void
  (e: 'open', row: AggRow): void
  (e: 'more', payload: { row: AggRow; event: MouseEvent }): void
  (e: 'action', payload: { row: AggRow; key: string }): void
  (e: 'dragstart', payload: { row: AggRow; event: DragEvent }): void
  (e: 'toggle-select', row: AggRow): void
}>()

// 封面策略分流(方案 §12.4):只有收藏允许拼贴;合集列表(以及分享/回收站)只用图标 +
// 状态色,不发缩略图请求——合集封面只在进入合集后的条目里出现。
const coverAllowed = computed(() => props.scope === 'favorites')
const hasMenu = computed(() => props.moreActions.length > 0)
const cover = useCover({
  vpath: () => props.row.vpath || '',
  isDir: () => props.row.isDir,
  // 收藏的真实文件夹由 useCover 视口内懒加载 ls。
  children: () => [],
  // 失效条目不再发缩略图请求(必然 404),直接图标 + 角标降级。目录行允许拼贴。
  enabled: () => coverAllowed.value && !props.row.missing,
})
const { root, visible, url, collage, isCollage, onError } = cover
const shownCover = computed(() => props.coverUrl || (visible.value ? url.value : ''))
/** 2×2 拼贴候选:外部 coverUrl 优先单图;未进视口时为空,从源头避免并发请求。 */
const shownCollage = computed(() => (props.coverUrl || !visible.value ? [] : collage.value))
const icon = computed(() => (props.row.isDir ? 'folder' : fileIcon(props.row.name, false)))
const menuOpen = ref(false)

const meta = computed(() => props.row.sub || (props.row.libName ? `${props.row.libName} · ${props.row.path || '/'}` : ''))
/** 角标文案:收藏条目整体失效 / 合集内含 N 个失效条目(共用同一视觉槽位)。 */
const badgeText = computed(() => {
  if (props.row.missing) return '已失效'
  if (props.row.missingCount) return `${props.row.missingCount} 项失效`
  return ''
})

function onContext(event: MouseEvent): void {
  emit('more', { row: props.row, event })
}
function onDrag(event: DragEvent): void {
  emit('dragstart', { row: props.row, event })
}
/** 直接传 URL 而非 img.src:后者是绝对地址,与 collage 里的相对 URL 对不上会永久重试。 */
function onImgError(url: string): void {
  onError(url)
}
/** 函数式 ref:把 thumb 容器交给 useCover 的 IntersectionObserver 观察。 */
function setRoot(el: unknown): void {
  root.value = (el as HTMLElement | null) ?? null
}
</script>

<template>
  <div
    class="aggcard"
    :class="{
      'aggcard--sel': props.selected,
      'aggcard--cur': props.current,
      'aggcard--missing': !!props.row.missing,
      'aggcard--drag': props.draggable,
      'aggcard--list': props.mode === 'list',
      'aggcard--menu-open': menuOpen,
    }"
    :data-scope="props.scope"
    :draggable="props.draggable"
    :title="props.row.path || props.row.name"
    @click="emit('select', props.row)"
    @dblclick="emit('open', props.row)"
    @contextmenu="onContext"
    @dragstart="onDrag"
  >
    <LnCheck
      v-if="props.showFilters"
      class="aggcard__check"
      :checked="props.selected"
      :title="props.selected ? '取消选择' : '选择'"
      @click.stop
      @change="emit('toggle-select', props.row)"
    />
    <button class="aggcard__main" type="button">
      <span
        :ref="setRoot"
        class="aggcard__thumb"
        data-testid="agg-cover"
        :class="{ 'aggcard__thumb--collage': shownCollage.length > 0 }"
        :data-kind="props.row.isDir ? 'dir' : 'file'"
        :data-collage="isCollage ? '1' : '0'"
      >
        <template v-if="shownCollage.length">
          <img
            v-for="(u, i) in shownCollage"
            :key="`${u}-${i}`"
            class="aggcard__img aggcard__img--tile"
            :src="u"
            :alt="`${props.row.name} 封面 ${i + 1}`"
            loading="lazy"
            @error="onImgError(u)" decoding="async"
          >
        </template>
        <img
          v-else-if="shownCover"
          class="aggcard__img"
          :src="shownCover"
          :alt="props.row.name"
          loading="lazy"
          @error="onImgError(shownCover)" decoding="async"
        >
        <LnIcon v-else :name="icon" :size="26" />
        <span v-if="badgeText" class="aggcard__badge" data-testid="agg-missing-badge">
          <AggStatusTag :label="badgeText" tone="urgent" icon="alert" />
        </span>
      </span>
      <span class="aggcard__name">{{ props.row.name }}</span>
      <span v-if="badgeText" class="aggcard__tag" data-testid="agg-missing-tag">
        <AggStatusTag :label="badgeText" tone="urgent" icon="alert" />
      </span>
      <span class="aggcard__meta">{{ meta }}</span>
      <span v-if="!props.row.isDir && !!props.row.size" class="aggcard__size">{{ fmtSize(props.row.size) }}</span>
    </button>
    <LnMenu
      v-if="hasMenu"
      class="aggcard__menu"
      :items="props.moreActions"
      :open="menuOpen"
      @update:open="menuOpen = $event"
      @select="(key) => emit('action', { row: props.row, key })"
    >
      <button class="aggcard__more" type="button" title="更多操作" data-testid="agg-more">
        <LnIcon name="more" :size="14" />
      </button>
    </LnMenu>
    <button
      v-else
      class="aggcard__more"
      type="button"
      title="更多操作"
      data-testid="agg-more"
      @click.stop="emit('more', { row: props.row, event: $event })"
    >
      <LnIcon name="more" :size="14" />
    </button>
  </div>
</template>

<style scoped>
.aggcard {
  position: relative;
  display: flex;
  flex-direction: column;
  min-width: 0;
  padding: 0 0 10px;
  overflow: hidden;
  text-align: left;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
  background: var(--l-surface);
  color: var(--l-text);
  cursor: pointer;
  transition: border-color var(--dur-fast) var(--ease), background-color var(--dur-fast) var(--ease),
    box-shadow var(--dur-fast) var(--ease), transform var(--dur-fast) var(--ease);
}
.aggcard:not(.aggcard--sel):not(.aggcard--cur):not(.aggcard--list):hover {
  border-color: var(--l-outline);
  border-color: color-mix(in srgb, var(--l-primary) 55%, var(--l-outline));
  box-shadow: var(--sh-2);
  transform: translateY(-1px);
}
/* 选中态:2px 主色内描边 + 12% 主色底 + 名称主色加粗,零 box-shadow(硬约束:扁平无阴影)。
   刻意比 hover(只换 1px 描边)重一档,松手后一眼能看出「它还选着」。 */
.aggcard--sel {
  border-color: var(--l-primary);
  outline: 2px solid var(--l-primary);
  outline-offset: -2px;
  background: var(--l-surface);
  background: color-mix(in srgb, var(--l-primary) 12%, var(--l-surface));
}
.aggcard--sel .aggcard__name { color: var(--l-primary); font-weight: 600; }
/* 详情光标:单击选中(看详情)的既有视觉;与批量勾选并存,互不影响。 */
.aggcard--cur {
  border-color: var(--l-primary);
  outline: 1px solid var(--l-primary);
  outline-offset: -1px;
  background: var(--l-surface);
  background: color-mix(in srgb, var(--l-primary) 6%, var(--l-surface));
}
/* R02 失效降级:整卡降透明度 + 封面灰阶,颜色只走主题 token,不硬编码灰。 */
.aggcard--missing { opacity: 0.82; }
.aggcard--missing .aggcard__name { color: var(--l-text-dim); text-decoration: line-through; }
.aggcard--missing .aggcard__img { filter: grayscale(1); opacity: 0.6; }
.aggcard--missing .aggcard__meta,
.aggcard--missing .aggcard__size { color: var(--l-text-dim); }
.aggcard__main {
  display: flex;
  flex-direction: column;
  min-width: 0;
  padding: 0;
  border: 0;
  background: transparent;
  color: inherit;
  font: inherit;
  text-align: left;
  cursor: pointer;
}
.aggcard__thumb {
  position: relative;
  width: 100%;
  min-width: 0;
  min-height: 0;
  aspect-ratio: 16 / 10;
  display: grid;
  place-items: center;
  overflow: hidden;
  /* 封面严格自包含:任何子项都不允许把卡片撑破(截图6 的文件夹卡片文字溢出)。 */
  contain: paint;
  background: var(--l-surface-high);
  background: linear-gradient(
    160deg,
    color-mix(in srgb, var(--l-primary) 12%, var(--l-surface)),
    color-mix(in srgb, var(--l-primary) 4%, var(--l-surface))
  );
  color: var(--l-primary);
}
.aggcard__img { display: block; width: 100%; height: 100%; min-width: 0; min-height: 0; object-fit: cover; }
/* R10 拼贴:2×2 网格,1px 缝用主题描边色,扁平无阴影。
   必须用 minmax(0,1fr):普通 1fr 的隐式 min-height:auto 会让竖长图(如文字截图)
   撑开行高,卡片被顶高且文字铺满封面。 */
.aggcard__thumb--collage {
  grid-template-columns: repeat(2, minmax(0, 1fr));
  grid-template-rows: repeat(2, minmax(0, 1fr));
  gap: 1px;
  place-items: stretch;
}
.aggcard__img--tile { width: 100%; height: 100%; }
/* 列表模式缩到 34px,拼贴退化为单图(多余子图隐藏)。 */
.aggcard--list .aggcard__thumb--collage { grid-template-columns: 1fr; grid-template-rows: 1fr; }
.aggcard--list .aggcard__img--tile:nth-child(n+2) { display: none; }
/* 分享/回收站:不发缩略图请求,用状态色 + 图标回退(vpath / origPath 可能已失效)。 */
.aggcard[data-scope='shares'] .aggcard__thumb { color: var(--l-primary); }
.aggcard[data-scope='trash'] .aggcard__thumb { color: var(--l-text-dim); }
.aggcard--missing .aggcard__thumb { color: var(--l-danger); }
/* 角标只负责定位,配色/图标/语义全部由 AggStatusTag 统一提供。 */
.aggcard__badge {
  position: absolute;
  left: 6px;
  bottom: 6px;
}
.aggcard__name { display: block; margin: 9px 11px 0; font-size: var(--fs-sm); line-height: 1.35; font-weight: 500; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
/* 列表模式角标(封面缩到 34px 后放不下,改在名称旁内联展示)。 */
.aggcard__tag { display: none; }
.aggcard__meta { display: block; margin: 3px 11px 0; color: var(--l-text-dim); font-size: var(--fs-xs); line-height: 1.3; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.aggcard__size { margin: 3px 11px 0; color: var(--l-text-dim); font-size: var(--fs-xs); font-variant-numeric: tabular-nums; }
/* LnMenu 根节点作为卡片右上角定位锚点;弹层已 Teleport 到 body,不受卡片裁切。 */
.aggcard__menu {
  position: absolute;
  top: 6px;
  right: 6px;
  z-index: 2;
}
.aggcard__more {
  display: grid;
  place-items: center;
  width: 26px;
  height: 26px;
  padding: 0;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface);
  background: color-mix(in srgb, var(--l-surface) 88%, transparent);
  color: var(--l-text-dim);
  cursor: pointer;
  opacity: 0;
  transition: opacity var(--dur-fast) var(--ease), color var(--dur-fast) var(--ease),
    border-color var(--dur-fast) var(--ease);
}
/* 无 moreActions 时按钮直接挂在卡片上(BrowseView 聚合页走浮动菜单),仍定位在右上角。 */
.aggcard > .aggcard__more { position: absolute; top: 6px; right: 6px; z-index: 2; }
.aggcard:hover .aggcard__more,
.aggcard__more:focus-visible,
.aggcard__more:focus,
.aggcard--menu-open .aggcard__more { opacity: 1; }
@media (hover: none) { .aggcard__more { opacity: 1; } }
.aggcard__more:hover { color: var(--l-primary); border-color: var(--l-primary); }
/* 菜单打开时卡片不裁切弹层,并临时抬高层级盖住相邻卡片。 */
.aggcard--menu-open { overflow: visible; z-index: 20; }
/* 勾选框与全站统一走 LnCheck(圆角方形 + 主色实底);悬停 / 已选 / 键盘聚焦时显现。 */
.aggcard__check {
  position: absolute;
  top: 6px;
  left: 6px;
  z-index: 2;
  width: 22px;
  height: 22px;
  justify-content: center;
  opacity: 0;
  transition: opacity var(--dur-fast) var(--ease);
}
.aggcard:hover .aggcard__check,
.aggcard--sel .aggcard__check,
.aggcard__check:focus-within { opacity: 1; }
@media (hover: none) { .aggcard__check { opacity: 1; } }
/* 列表模式:勾选框从「浮在封面左上」改为行内首列——绝对定位会压住 34px 缩略图(用户报重合)。 */
.aggcard--list .aggcard__check { position: static; margin-right: var(--sp-2); }
/* 列表模式:卡片压成行(与 BrowseView 既有 .agg__grid--list 视觉一致)。 */
.aggcard--list { flex-direction: row; align-items: center; padding: 0; }
.aggcard--list .aggcard__main { flex: 1 1 auto; flex-direction: row; align-items: center; gap: var(--sp-3); padding: 8px 0; }
.aggcard--list .aggcard__thumb { width: 34px; height: 34px; aspect-ratio: auto; flex: none; border-radius: var(--radius-sm); }
.aggcard--list .aggcard__name { margin: 0; flex: 0 1 auto; }
.aggcard--list .aggcard__tag {
  display: inline-block;
  flex: none;
}
.aggcard--list .aggcard__meta { margin: 0 0 0 auto; padding-left: var(--sp-3); flex: 0 1 auto; max-width: 42%; }
.aggcard--list .aggcard__size { display: none; }
.aggcard--list .aggcard__menu { position: static; margin-left: var(--sp-2); flex: none; }
.aggcard--list .aggcard__more { position: static; flex: none; }
.aggcard--list .aggcard__badge { display: none; }
/* 列表态选中/详情态交给容器通栏背景:卡片自身不再画内缩 outline。 */
.aggcard--list.aggcard--sel,
.aggcard--list.aggcard--cur {
  outline: 0;
  border-color: transparent;
  background: var(--l-surface-high);
  background: color-mix(in srgb, var(--l-primary) 8%, var(--l-surface));
}
</style>
