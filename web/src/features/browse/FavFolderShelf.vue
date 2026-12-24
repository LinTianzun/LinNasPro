<script setup lang="ts">
// 我的收藏 · 收藏夹卡片区:小节头(可折叠) + 收藏夹卡片网格。
// 从 BrowseView 拆出:卡片模板、封面拼贴档位与整套样式都收在本组件(scoped 不外泄,也压住 BrowseView 行数)。
import { computed } from 'vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import type { FavFolder } from '@/api/modules/favorites'
import { fmtTime } from '@/lib/format'

const props = defineProps<{
  folders: FavFolder[]
  /** 每个收藏夹的封面缩略图(最多 4 张,已按图片/视频筛选) */
  covers: Map<string, string[]>
  collapsed: boolean
  /** 当前选中的聚合行 key(收藏夹行是 `favfolder:<id>`) */
  activeKey?: string
  /** 正在被拖入的收藏夹 id */
  dropKey?: string
  mode: 'grid' | 'list'
}>()

const emit = defineEmits<{
  (e: 'toggle-collapse'): void
  (e: 'select', folder: FavFolder): void
  (e: 'open', folder: FavFolder): void
  (e: 'drag-enter', payload: { folder: FavFolder; event: DragEvent }): void
  (e: 'drag-leave', folder: FavFolder): void
  (e: 'drop', payload: { folder: FavFolder; event: DragEvent }): void
}>()

const itemTotal = computed(() => props.folders.reduce((n, f) => n + (f.count ?? 0), 0))

/** 封面拼贴档位:1 张铺满、2 张并排、3 张首图占左列两行、4 张 2×2(避免单图只占左上角)。 */
function thumbClass(f: FavFolder): string {
  const n = Math.min(4, props.covers.get(f.id)?.length ?? 0)
  return n ? `favfoldercard__thumb--collage favfoldercard__thumb--n${n}` : ''
}

/** 单张封面失败只隐藏该图,不影响其余拼贴与图标兜底。 */
function hideBrokenImage(e: Event): void {
  const el = e.target as HTMLImageElement | null
  if (el) el.style.display = 'none'
}
</script>

<template>
  <div class="favmain">
    <!-- 收藏夹独立小节头:与散落收藏拉开层级,可折叠(折叠态不留空网格)。 -->
    <div class="favmain__head" data-testid="favfolder-section">
      <button
        type="button"
        class="favmain__toggle"
        :aria-expanded="!props.collapsed"
        data-testid="favfolder-collapse"
        @click="emit('toggle-collapse')"
      >
        <LnIcon :name="props.collapsed ? 'chevron-right' : 'chevron-down'" :size="14" />
        <LnIcon name="folder" :size="15" class="favmain__ic" />
        <span class="favmain__title">收藏夹</span>
        <span class="favmain__count">{{ props.folders.length }} 个 · 共 {{ itemTotal }} 项</span>
      </button>
    </div>
    <div v-if="!props.collapsed" class="favmain__grid" :class="{ 'agg__grid--list': props.mode === 'list' }">
      <div
        v-for="f in props.folders"
        :key="f.id"
        class="favfoldercard"
        role="button"
        tabindex="0"
        :aria-label="`收藏夹 ${f.name}，${f.count} 项内容`"
        :class="{ 'is-cur': props.activeKey === 'favfolder:' + f.id, 'is-drop': props.dropKey === f.id }"
        :data-testid="'favfolder-' + f.id"
        @click="emit('select', f)"
        @dblclick="emit('open', f)"
        @keydown.enter.prevent="emit('open', f)"
        @keydown.space.prevent="emit('select', f)"
        @dragenter="emit('drag-enter', { folder: f, event: $event })"
        @dragover="emit('drag-enter', { folder: f, event: $event })"
        @dragleave="emit('drag-leave', f)"
        @drop="emit('drop', { folder: f, event: $event })"
      >
        <div class="favfoldercard__thumb" :class="thumbClass(f)">
          <LnIcon class="favfoldercard__ficon" name="folder" :size="30" />
          <img
            v-for="(u, i) in props.covers.get(f.id) ?? []"
            :key="`${f.id}-${i}`"
            class="favfoldercard__tile"
            :class="{ 'favfoldercard__tile--hero': i === 0 }"
            :src="u"
            alt=""
            loading="lazy"
            decoding="async"
            @error="hideBrokenImage"
          >
          <span class="favfoldercard__veil" aria-hidden="true" />
          <span class="favfoldercard__badge">
            <LnIcon name="folder" :size="12" />{{ f.count }} 项
          </span>
          <button
            class="favfoldercard__open"
            type="button"
            title="打开收藏夹"
            data-testid="favfolder-open"
            @click.stop="emit('open', f)"
          >
            <span>打开</span><LnIcon name="chevron-right" :size="13" />
          </button>
        </div>
        <div class="favfoldercard__body">
          <div class="favfoldercard__name" :title="f.name">{{ f.name }}</div>
          <div class="favfoldercard__meta" :title="`${f.count} 项内容`">
            <span>{{ f.count }} 项内容</span>
            <span v-if="f.updatedAt" class="favfoldercard__time">{{ fmtTime(f.updatedAt) }} 更新</span>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
/* 我的收藏:收藏夹像文件夹一样展示(单击选中,双击/回车下钻) */
.favmain { padding: 0 0 var(--sp-2); }
.favmain__head { display: flex; align-items: center; gap: var(--sp-2); margin-bottom: var(--sp-3); }
.favmain__toggle {
  display: inline-flex; align-items: center; gap: 6px; padding: 5px 10px 5px 6px; margin-left: -6px;
  border: 0; border-radius: var(--radius-pill); background: transparent; color: var(--l-text);
  font: inherit; font-size: var(--fs-sm); font-weight: 600; cursor: pointer;
  transition: background-color var(--dur-fast) var(--ease);
}
.favmain__toggle:hover { background: var(--l-surface-high); }
.favmain__toggle:focus-visible { outline: 2px solid var(--l-primary); outline-offset: 1px; }
.favmain__toggle > .ln-ic:first-child { color: var(--l-text-dim); }
.favmain__ic { color: var(--l-primary); }
.favmain__title { line-height: 1; }
.favmain__count { font-size: var(--fs-xs); font-weight: 500; color: var(--l-text-dim); font-variant-numeric: tabular-nums; }
.favmain__grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(212px, 1fr)); gap: var(--sp-4); }
.favfoldercard {
  position: relative; display: flex; flex-direction: column; min-width: 0; overflow: hidden; text-align: left;
  border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-lg);
  background: var(--l-surface); color: var(--l-text); cursor: pointer;
  transition: border-color var(--dur-fast) var(--ease), box-shadow var(--dur-fast) var(--ease),
    background-color var(--dur-fast) var(--ease), transform var(--dur-fast) var(--ease);
}
.favfoldercard:hover {
  border-color: var(--l-outline);
  border-color: var(--l-primary);  border-color: color-mix(in srgb, var(--l-primary) 50%, var(--l-outline));
  box-shadow: var(--sh-2);
  transform: translateY(-2px);
}
.favfoldercard:active { transform: translateY(0) scale(0.99); }
.favfoldercard:focus-visible { outline: 2px solid var(--l-primary); outline-offset: 2px; }
.favfoldercard.is-cur {
  border-color: var(--l-primary);
  box-shadow: var(--sh-ring-primary);
}
/* 拖入态:整卡描边高亮,明确「松手就放进这个收藏夹」 */
.favfoldercard.is-drop {
  border-color: var(--l-primary);
  background: var(--l-surface-high);
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 10%, var(--l-surface));
  outline: 2px dashed var(--l-primary);
  outline-offset: -2px;
}
.favfoldercard__thumb {
  position: relative;
  aspect-ratio: 16 / 10;
  display: grid;
  grid-template-columns: 1fr;
  grid-template-rows: 1fr;
  gap: 1px;
  place-items: center;
  overflow: hidden;
  background: var(--l-surface-high);
  background: var(--l-primary);  background: linear-gradient(160deg, color-mix(in srgb, var(--l-primary) 12%, var(--l-surface)), color-mix(in srgb, var(--l-primary) 4%, var(--l-surface)));
  color: var(--l-primary);
}
.favfoldercard__ficon { grid-area: 1 / 1; z-index: 0; opacity: 0.55; }
.favfoldercard__thumb--collage { gap: 1px; place-items: stretch; }
.favfoldercard__thumb--collage .favfoldercard__ficon { display: none; }
/* 封面拼贴按张数排布:1 张铺满 / 2 张并排 / 3 张首图占左列两行 / 4 张 2×2 */
.favfoldercard__thumb--n1 { grid-template-columns: 1fr; grid-template-rows: 1fr; }
.favfoldercard__thumb--n2 { grid-template-columns: repeat(2, 1fr); grid-template-rows: 1fr; }
.favfoldercard__thumb--n3 { grid-template-columns: 1.3fr 1fr; grid-template-rows: repeat(2, 1fr); }
.favfoldercard__thumb--n3 .favfoldercard__tile--hero { grid-row: span 2; }
.favfoldercard__thumb--n4 { grid-template-columns: repeat(2, 1fr); grid-template-rows: repeat(2, 1fr); }
.favfoldercard__tile { width: 100%; height: 100%; min-width: 0; min-height: 0; object-fit: cover; display: block; }
.favfoldercard__veil {
  position: absolute; inset: 0; z-index: 1; pointer-events: none;
  background: linear-gradient(180deg, rgba(0, 0, 0, 0) 48%, rgba(0, 0, 0, 0.42) 100%);
  background: transparent;  background: linear-gradient(180deg, rgba(0, 0, 0, 0) 48%, color-mix(in srgb, #000 42%, transparent) 100%);
  transition: opacity var(--dur-fast) var(--ease);
}
.favfoldercard__badge {
  position: absolute; left: 8px; bottom: 8px; z-index: 2;
  display: inline-flex; align-items: center; gap: 4px;
  padding: 2px 8px; border-radius: var(--radius-pill);
  background: rgba(0, 0, 0, 0.46);
  background: transparent;  background: color-mix(in srgb, #000 46%, transparent);
  color: #fff; font-size: var(--fs-xs); line-height: 1.5; font-variant-numeric: tabular-nums;
}
.favfoldercard__open {
  position: absolute; right: 8px; bottom: 8px; z-index: 3;
  display: inline-flex; align-items: center; gap: 1px;
  height: 26px; padding: 0 7px 0 10px; border: 0; border-radius: var(--radius-pill);
  background: var(--l-surface);
  background: var(--l-surface);  background: color-mix(in srgb, var(--l-surface) 94%, transparent);
  color: var(--l-primary);
  font-size: var(--fs-xs); font-weight: 600; cursor: pointer;
  box-shadow: var(--sh-ink-tight);
  opacity: 0; transform: translateY(3px);
  transition: opacity var(--dur-fast) var(--ease), transform var(--dur-fast) var(--ease),
    background-color var(--dur-fast) var(--ease), color var(--dur-fast) var(--ease);
}
.favfoldercard:hover .favfoldercard__open,
.favfoldercard:focus-within .favfoldercard__open,
.favfoldercard.is-cur .favfoldercard__open,
.favfoldercard__open:focus-visible { opacity: 1; transform: translateY(0); }
@media (hover: none) { .favfoldercard__open { opacity: 1; transform: none; } }
.favfoldercard__open:hover { background: var(--l-primary); color: var(--l-on-primary); }
.favfoldercard__body { display: flex; flex-direction: column; gap: 3px; min-width: 0; padding: 10px 12px 12px; }
.favfoldercard__name { font-size: var(--fs-sm); font-weight: 600; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.favfoldercard__meta {
  display: flex; align-items: center; justify-content: space-between; gap: 8px;
  min-width: 0; color: var(--l-text-dim); font-size: var(--fs-xs);
}
.favfoldercard__meta > span { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.favfoldercard__time { flex: none; font-variant-numeric: tabular-nums; }
/* 列表模式:收藏夹卡片压成行(与 aggcard 列表行一致) */
.favmain__grid.agg__grid--list { display: flex; flex-direction: column; gap: 0; padding: 0; background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-lg); overflow: hidden; }
.favmain__grid.agg__grid--list .favfoldercard { flex-direction: row; align-items: center; padding: 0 var(--sp-3); border: 0;
  border-bottom: var(--stroke) solid var(--l-outline); border-radius: 0; background: transparent; min-height: 52px; }
.favmain__grid.agg__grid--list .favfoldercard:last-child { border-bottom: 0; }
.favmain__grid.agg__grid--list .favfoldercard:hover { background: var(--l-surface-high); box-shadow: none; transform: none; }
.favmain__grid.agg__grid--list .favfoldercard:active { transform: none; }
/* 选中态:整行通栏底色,与容器圆角对齐;卡片自身不再画一圈内缩 outline。 */
.favmain__grid.agg__grid--list .favfoldercard.is-cur {
  outline: 0;
  box-shadow: none;
  background: var(--l-surface-high);
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 8%, var(--l-surface));
}
.favmain__grid.agg__grid--list .favfoldercard.is-drop { outline: 2px dashed var(--l-primary); outline-offset: -3px; }
.favmain__grid.agg__grid--list .favfoldercard__thumb { aspect-ratio: auto; width: 34px; height: 34px; flex: none; border-radius: var(--radius-sm); }
/* 列表模式只留首张封面(按 hero 类排除,不再用 nth-child——图标 svg 占第 1 个子元素会误伤首图)。 */
.favmain__grid.agg__grid--list .favfoldercard__tile:not(.favfoldercard__tile--hero) { display: none; }
/* 缩到 34px 后必须把封面拼贴退回成一格,否则 n2/n3/n4 仍保留多列网格,首图会被压成细条。 */
.favmain__grid.agg__grid--list .favfoldercard__thumb--collage { grid-template-columns: 1fr; grid-template-rows: 1fr; gap: 0; }
.favmain__grid.agg__grid--list .favfoldercard__tile--hero { grid-row: auto; grid-column: auto; }
.favmain__grid.agg__grid--list .favfoldercard__veil,
.favmain__grid.agg__grid--list .favfoldercard__badge { display: none; }
.favmain__grid.agg__grid--list .favfoldercard__body { flex: 1; flex-direction: row; align-items: center; gap: 8px; padding: 0; }
.favmain__grid.agg__grid--list .favfoldercard__name { flex: 0 1 auto; }
.favmain__grid.agg__grid--list .favfoldercard__meta { margin-left: auto; padding-left: var(--sp-3); flex: 0 1 auto; max-width: 42%; justify-content: flex-end; }
.favmain__grid.agg__grid--list .favfoldercard__time { display: none; }
.favmain__grid.agg__grid--list .favfoldercard__open { position: static; opacity: 1; transform: none; width: 26px; padding: 0; justify-content: center; flex: none; margin-left: 6px; background: transparent; box-shadow: none; }
.favmain__grid.agg__grid--list .favfoldercard__open span { display: none; }
</style>