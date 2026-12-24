<script setup lang="ts">
import { computed, ref } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import * as filesApi from '@/api/modules/files'
import type { KindHit } from '@/api/modules/files'
import { fileIcon, fmtSize, fmtTime } from '@/lib/format'

/**
 * 「按类型」浏览(跨库同类型文件列表)。
 * 数据与虚拟滚动窗口仍由 BrowseView 持有(滚动容器在它手里),本组件只负责渲染一页与空/加载态。
 */
const props = defineProps<{
  kind: string
  rows: KindHit[]
  itemCount: number
  total: number
  loading: boolean
  mode: string
  selectedVpath: string | null
}>()
const emit = defineEmits<{
  (e: 'select', vpath: string): void
  (e: 'activate', hit: KindHit): void
  (e: 'load-more'): void
}>()

const TYPE_LABELS: Record<string, string> = {
  doc: '文档', image: '图片', video: '视频', audio: '音乐', archive: '压缩包', other: '其他文件',
}
function typeLabel(kind: string): string {
  return TYPE_LABELS[kind] ?? '按类型'
}

/** 图片/视频直接出缩略图(失败后回退图标)。 */
const thumbable = computed(() => props.kind === 'image' || props.kind === 'video')
const thumbFailed = ref<Set<string>>(new Set())
function markThumbFailed(vpath: string) {
  const next = new Set(thumbFailed.value)
  next.add(vpath)
  thumbFailed.value = next
}
/** 列表行只显示小图,没必要拉 320px;网格卡才需要大图。 */
const thumbW = computed(() => (props.mode === 'grid' ? 320 : 96))
</script>

<template>
  <div class="tv">
    <!-- 标题与计数已上移到工具栏 / 底部统计行,内容区不再多一行。 -->
    <div class="tv__list" :class="{ 'tv__list--grid': mode === 'grid' }">
      <button
        v-for="h in rows"
        :key="h.vpath"
        class="tvrow"
        :class="{ 'is-cur': selectedVpath === h.vpath }"
        type="button"
        :data-type-vpath="h.vpath"
        :title="h.vpath"
        @click="emit('select', h.vpath)"
        @dblclick="emit('activate', h)"
      >
        <span class="tvrow__thumb" :data-kind="kind">
          <img
            v-if="thumbable && !thumbFailed.has(h.vpath)"
            :src="filesApi.thumbUrl(h.vpath, thumbW)"
            alt=""
            loading="lazy"
            decoding="async"
            @error="markThumbFailed(h.vpath)"
          >
          <LnIcon v-else :name="fileIcon(h.name, false)" :size="30" />
          <span v-if="kind === 'video'" class="tvrow__play"><LnIcon name="play" :size="20" /></span>
          <span class="tvrow__kbd">{{ typeLabel(kind) }}</span>
        </span>
        <span class="tvrow__main">
          <span class="tvrow__name" :title="h.name">{{ h.name }}</span>
          <span class="tvrow__dir">{{ h.libName }} · {{ h.dir }}</span>
        </span>
        <span class="tvrow__size">{{ fmtSize(h.size) }}</span>
        <span class="tvrow__time">{{ fmtTime(h.modTime) }}</span>
      </button>
    </div>
    <div v-if="loading" class="tv__more"><LnSpinner /></div>
    <div v-else-if="itemCount && itemCount < total" class="tv__more">
      <LnBtn variant="tonal" size="sm" data-testid="type-load-more" @click="emit('load-more')">
        加载更多 · 还有 {{ total - itemCount }} 项
      </LnBtn>
    </div>
    <LnEmptyState
      v-else-if="!itemCount"
      icon="info"
      title="这个类型下还没有文件"
      hint="换个类型看看,或者先把文件上传到存储库"
    />
  </div>
</template>

<style scoped>
.tv { display: flex; flex-direction: column; gap: var(--sp-3); }
.tv__list {
  display: flex; flex-direction: column;
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
  overflow: hidden;
}
.tvrow {
  display: grid;
  grid-template-columns: 34px minmax(0, 1fr) 84px 104px;
  align-items: center; gap: var(--sp-3);
  padding: 9px var(--sp-4);
  border: 0; border-bottom: var(--stroke) solid var(--l-outline);
  background: transparent; text-align: left;
  font-size: var(--fs-sm); color: var(--l-text); cursor: pointer;
}
.tvrow:last-child { border-bottom: 0; }
.tvrow:hover { background: rgb(40 91 200 / 0.05); background: color-mix(in srgb, var(--l-primary) 5%, transparent); }
.tvrow.is-cur { background: rgb(40 91 200 / 0.10); background: color-mix(in srgb, var(--l-primary) 10%, transparent); }
/* 缩略图/图标底板:列表态是小方块,网格态是 16:10 封面 */
.tvrow__thumb {
  position: relative; overflow: hidden; flex: none;
  display: flex; align-items: center; justify-content: center;
  width: 34px; height: 34px; border-radius: var(--radius-sm);
  background: var(--l-surface-high);
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 9%, var(--l-surface-high));
  color: var(--l-primary);
}
.tvrow__thumb img { display: block; width: 100%; height: 100%; object-fit: cover; }
.tvrow__thumb[data-kind='video'] { background: var(--l-surface-high); background: color-mix(in srgb, #8b5cf6 12%, var(--l-surface-high)); color: #7c3aed; }
.tvrow__thumb[data-kind='audio'] { background: var(--l-surface-high); background: color-mix(in srgb, #ec4899 12%, var(--l-surface-high)); color: #db2777; }
.tvrow__thumb[data-kind='doc'] { background: var(--l-surface-high); background: color-mix(in srgb, #22c55e 12%, var(--l-surface-high)); color: #16a34a; }
.tvrow__thumb[data-kind='archive'] { background: var(--l-surface-high); background: color-mix(in srgb, #f59e0b 14%, var(--l-surface-high)); color: #b45309; }
.tvrow__play, .tvrow__kbd { display: none; }
.tvrow__name { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-weight: 500; line-height: 1.35; }
.tvrow__main { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.tvrow__dir, .tvrow__time { font-size: var(--fs-caption); color: var(--l-text-dim); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.tvrow__size { font-size: var(--fs-caption); color: var(--l-text-dim); text-align: right; font-variant-numeric: tabular-nums; }
.tv__more { display: flex; justify-content: center; padding: var(--sp-2) 0; }

/* 网格模式:按类型聚合的卡片(参考「媒体库」质感:封面 + 悬浮态 + 类型角标) */
.tv__list--grid {
  display: grid; grid-template-columns: repeat(auto-fill, minmax(184px, 1fr)); gap: var(--sp-3);
  background: transparent; border: 0; border-radius: 0; overflow: visible;
}
.tv__list--grid .tvrow {
  display: flex; flex-direction: column; align-items: stretch; gap: 0;
  padding: 0; overflow: hidden;
  border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-lg);
  background: var(--l-surface); min-height: 0;
  box-shadow: var(--sh-ink-1);
  transition: border-color 0.18s ease, box-shadow 0.18s ease, transform 0.18s ease;
}
.tv__list--grid .tvrow:last-child { border-bottom: var(--stroke) solid var(--l-outline); }
.tv__list--grid .tvrow:hover {
  border-color: var(--l-outline);
  border-color: var(--l-primary);  border-color: color-mix(in srgb, var(--l-primary) 42%, var(--l-outline));
  box-shadow: var(--sh-ink-wide);
  transform: translateY(-1px);
}
.tv__list--grid .tvrow.is-cur {
  border-color: var(--l-outline);
  border-color: var(--l-primary);  border-color: color-mix(in srgb, var(--l-primary) 58%, var(--l-outline));
  background: var(--l-surface);
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 5%, var(--l-surface));
}
.tv__list--grid .tvrow__thumb {
  width: 100%; height: auto; aspect-ratio: 16 / 10; border-radius: 0;
  background: var(--l-surface-high);
}
.tv__list--grid .tvrow__thumb[data-kind='image'] { background: var(--l-surface-high); background: color-mix(in srgb, #4f6ef7 14%, var(--l-surface-high)); color: #3b5bdb; }
.tv__list--grid .tvrow__thumb[data-kind='video'] { background: var(--l-surface-high); background: color-mix(in srgb, #8b5cf6 16%, var(--l-surface-high)); color: #7c3aed; }
.tv__list--grid .tvrow__thumb[data-kind='audio'] { background: var(--l-surface-high); background: color-mix(in srgb, #ec4899 14%, var(--l-surface-high)); color: #db2777; }
.tv__list--grid .tvrow__thumb[data-kind='doc'] { background: var(--l-surface-high); background: color-mix(in srgb, #22c55e 14%, var(--l-surface-high)); color: #16a34a; }
.tv__list--grid .tvrow__thumb[data-kind='archive'] { background: var(--l-surface-high); background: color-mix(in srgb, #f59e0b 16%, var(--l-surface-high)); color: #b45309; }
.tv__list--grid .tvrow__thumb img { width: 100%; height: 100%; object-fit: cover; }
.tv__list--grid .tvrow__play {
  display: flex; position: absolute; inset: 0; align-items: center; justify-content: center;
  color: #fff; background: rgb(15 23 42 / 18%); background: radial-gradient(circle at center, rgb(15 23 42 / 42%), rgb(15 23 42 / 8%) 70%);
  opacity: 0; transition: opacity 0.18s ease;
}
.tv__list--grid .tvrow:hover .tvrow__play, .tv__list--grid .tvrow.is-cur .tvrow__play { opacity: 1; }
.tv__list--grid .tvrow__kbd {
  display: inline-flex; position: absolute; left: 8px; bottom: 8px; padding: 1px 8px;
  border-radius: var(--radius-pill); font-size: var(--fs-xs); line-height: 18px; color: #fff;
  background: rgb(15 23 42 / 55%);
}
.tv__list--grid .tvrow__main { width: auto; padding: 10px 12px 0; gap: 3px; }
.tv__list--grid .tvrow__name { font-size: var(--fs-sm); font-weight: 600; }
.tv__list--grid .tvrow__dir { font-size: var(--fs-xs); }
.tv__list--grid .tvrow__size,
.tv__list--grid .tvrow__time { display: none; }

@media (max-width: 900px) {
  .tvrow { grid-template-columns: 18px minmax(0, 1fr) 84px; }
  .tvrow__time { display: none; }
}


</style>
