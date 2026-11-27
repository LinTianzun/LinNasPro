<script setup lang="ts">
// 媒体库:视频/图片/音频三态 + 按库筛选 + 排序 + 分页网格;点击进播放器 / 图片浏览器。
import { computed, onMounted, ref, watch } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnChip from '@/components/ui/LnChip.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import { mediaList, type IndexHit, type MediaType } from '@/api/modules/media'
import { thumbUrl } from '@/api/modules/files'
import { useAppStore } from '@/stores/app'
import { usePlayerStore, useImageViewerStore } from '@/stores/player'
import { toast } from '@/stores/toast'
import { fileKind, fmtSize, fmtTime } from '@/lib/format'

const app = useAppStore()
const player = usePlayerStore()
const viewer = useImageViewerStore()

const TYPES: { key: MediaType; label: string; icon: string }[] = [
  { key: 'video', label: '视频', icon: 'video' },
  { key: 'image', label: '图片', icon: 'image' },
  { key: 'audio', label: '音频', icon: 'music' },
]

const type = ref<MediaType>('video')
const lib = ref('')
const sort = ref<'mtime' | 'name' | 'size'>('mtime')
const hits = ref<IndexHit[]>([])
const loading = ref(false)
const error = ref('')
const offset = ref(0)
const PAGE = 100
const exhausted = ref(false)
const thumbFailed = ref(new Set<string>())

async function load(reset = true) {
  if (loading.value) return
  loading.value = true
  error.value = ''
  try {
    if (reset) {
      offset.value = 0
      exhausted.value = false
      hits.value = []
    }
    const r = await mediaList(type.value, { lib: lib.value, sort: sort.value, offset: offset.value, limit: PAGE })
    hits.value = reset ? r : [...hits.value, ...r]
    if (r.length < PAGE) exhausted.value = true
    offset.value += r.length
  } catch (e) {
    error.value = e instanceof Error ? e.message : '查询失败'
  } finally {
    loading.value = false
  }
}

watch([type, lib, sort], () => void load(true))
onMounted(() => void load(true))

function thumbFailedOnce(p: string) {
  thumbFailed.value.add(p)
}

const isThumbable = (h: IndexHit) => (type.value === 'image' || type.value === 'video') && !thumbFailed.value.has(h.path)

/** 打开:视频/音频 → 播放器(整个当前列表作为播放列表);图片 → 浏览器。 */
function openAt(i: number) {
  const list = hits.value.map((h) => ({ path: h.path, name: h.name }))
  if (type.value === 'image') {
    viewer.show(list, i)
  } else {
    player.play(list, i, type.value === 'audio' ? 'audio' : 'video')
  }
}

const libName = (id: string) => app.libs.find((l) => l.id === id)?.name ?? id

function download(h: IndexHit) {
  toast(`已开始下载:${h.name}`, 'info')
  location.href = `/api/raw?vpath=${encodeURIComponent(h.path)}&dl=1`
}

const sortLabel = computed(() => ({ mtime: '最新', name: '名称', size: '大小' })[sort.value])
</script>

<template>
  <div class="media">
    <div class="media__head">
      <div class="media__filters">
        <LnChip v-for="t in TYPES" :key="t.key" :active="type === t.key" clickable @click="type = t.key">
          {{ t.label }}
        </LnChip>
      </div>
      <div class="media__tools">
        <select v-model="lib" class="media__select" title="按存储库筛选">
          <option value="">全部存储库</option>
          <option v-for="l in app.enabledLibs" :key="l.id" :value="l.id">{{ l.name }}</option>
        </select>
        <select v-model="sort" class="media__select" title="排序">
          <option value="mtime">{{ sortLabel }}</option>
          <option value="name">名称</option>
          <option value="size">大小</option>
        </select>
      </div>
    </div>

    <div v-if="error" class="media__error">{{ error }}</div>
    <LnEmptyState v-if="!loading && hits.length === 0 && !error" icon="film" title="还没有媒体" hint="索引完成后这里会出现视频 / 图片 / 音频" />
    <LnSpinner v-else-if="loading && hits.length === 0" class="media__loading" />

    <div v-else class="media__grid">
      <div v-for="(h, i) in hits" :key="h.path" class="mcard" @click="openAt(i)">
        <div class="mcard__thumb">
          <img
            v-if="isThumbable(h)"
            :src="thumbUrl(h.path, 320)"
            loading="lazy"
            alt=""
            @error="thumbFailedOnce(h.path)"
          >
          <LnIcon v-else :name="type === 'audio' ? 'music' : fileKind(h.name) === 'video' ? 'video' : 'image'" :size="30" />
          <span v-if="type === 'video'" class="mcard__play"><LnIcon name="play" :size="22" /></span>
        </div>
        <div class="mcard__label">
          <span class="mcard__name" :title="h.name">{{ h.name }}</span>
          <span class="mcard__meta">{{ libName(h.libId) }} · {{ fmtSize(h.size) }} · {{ fmtTime(h.modTime) }}</span>
        </div>
        <button class="mcard__dl" type="button" title="下载" @click.stop="download(h)">
          <LnIcon name="download" :size="15" />
        </button>
      </div>
    </div>

    <div v-if="!exhausted && hits.length > 0" class="media__more">
      <LnBtn variant="tonal" size="sm" :loading="loading" @click="load(false)">加载更多</LnBtn>
    </div>
  </div>
</template>

<style scoped>
.media {
  display: flex;
  flex-direction: column;
  gap: var(--sp-3);
}
.media__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-3);
  flex-wrap: wrap;
}
.media__filters { display: flex; gap: var(--sp-2); flex-wrap: wrap; }
.media__tools { display: flex; gap: var(--sp-2); }
.media__select {
  min-height: 34px;
  padding: 0 var(--sp-2);
  background: var(--l-surface-high);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  color: var(--l-text);
  font-size: var(--fs-sm);
}

.media__error {
  font-size: var(--fs-sm);
  color: var(--l-danger);
  padding: var(--sp-3);
  background: color-mix(in srgb, var(--l-danger) 10%, transparent);
  border-radius: var(--radius-md);
}
.media__loading { align-self: center; margin: var(--sp-8) 0; }

.media__grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(190px, 1fr));
  gap: var(--sp-3);
}
.mcard {
  position: relative;
  display: flex;
  flex-direction: column;
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  overflow: hidden;
  cursor: pointer;
  transition: border-color var(--dur-fast) var(--ease);
}
.mcard:hover { border-color: var(--l-primary); }
.mcard__thumb {
  position: relative;
  aspect-ratio: 16 / 10;
  display: flex;
  align-items: center;
  justify-content: center;
  background: var(--l-surface-high);
  color: var(--l-text-dim);
}
.mcard__thumb img {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  object-fit: cover;
}
.mcard__play {
  position: absolute;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  color: rgba(255, 255, 255, 0.85);
  text-shadow: 0 2px 8px rgba(0, 0, 0, 0.6);
}
.mcard__label {
  padding: var(--sp-2);
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.mcard__name {
  font-size: var(--fs-sm);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.mcard__meta {
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.mcard__dl {
  position: absolute;
  top: 6px;
  right: 6px;
  width: 28px;
  height: 28px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: var(--radius-sm);
  background: color-mix(in srgb, var(--l-ink) 50%, transparent);
  color: #eee;
  opacity: 0;
  transition: opacity var(--dur-fast) var(--ease);
}
.mcard:hover .mcard__dl { opacity: 1; }
.media__more { display: flex; justify-content: center; padding: var(--sp-2) 0 var(--sp-4); }
</style>
