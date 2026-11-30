<script setup lang="ts">
// 媒体库:视频/图片/音频三态 + 按库筛选 + 排序 + 分页网格 + 按文件夹分组;
// 点击进播放器 / 图片浏览器;卡片 hover「打开所在文件夹」;音频单击直接播放。
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnChip from '@/components/ui/LnChip.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import LnSelect from '@/components/ui/LnSelect.vue'
import { mediaList, type IndexHit, type MediaType } from '@/api/modules/media'
import { rawDownloadUrl, thumbUrl } from '@/api/modules/files'
import { useAppStore } from '@/stores/app'
import { usePlayerStore, useImageViewerStore } from '@/stores/player'
import { toast } from '@/stores/toast'
import { fileKind, fmtSize, fmtTime } from '@/lib/format'

const router = useRouter()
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
const groupMode = ref(false)
const collapsed = ref(new Set<string>())
/** 分组收起时保留一行文件预览的数量(其余用展开按钮兜住) */
const GROUP_PREVIEW = 5
/** 分组条目数不超过该值时不需要折叠——直接整组平铺,不显示展开/收起按钮。
 *  取 2 列宽(约两行预览)的上限:超过才值得折叠。 */
const COLLAPSE_MIN = 2 * GROUP_PREVIEW
/** 分组是否可折叠:条目数超过 COLLAPSE_MIN 才提供展开/收起,小文件夹直接平铺。 */
function groupCollapsible(g: { items: unknown[] }): boolean {
  return g.items.length > COLLAPSE_MIN
}

// 分帧渲染:大库一次性挂载全部卡片会卡顿,每帧最多追加 80 项,直到全部渲染完。
const RENDER_BATCH = 80
/** 列表超过该阈值时给网格加类,用 content-visibility 跳过离屏卡片的布局 / 绘制 */
const VIRTUAL_THRESHOLD = 200
const renderedCount = ref(0)
/** 当前可见(已渲染)的切片;hits 仍是完整数据 */
const visibleHits = computed(() => hits.value.slice(0, renderedCount.value))
const denseGrid = computed(() => hits.value.length > VIRTUAL_THRESHOLD)
let rafId = 0

function cancelRender() {
  if (rafId) {
    cancelAnimationFrame(rafId)
    rafId = 0
  }
}

function pump() {
  rafId = 0
  renderedCount.value = Math.min(renderedCount.value + RENDER_BATCH, hits.value.length)
  if (renderedCount.value < hits.value.length) rafId = requestAnimationFrame(pump)
}

/** 列表重建(切标签 / 换库 / 改排序):先渲染首屏一批,其余分帧补齐 */
function resetRender() {
  cancelRender()
  renderedCount.value = Math.min(RENDER_BATCH, hits.value.length)
  if (renderedCount.value < hits.value.length) rafId = requestAnimationFrame(pump)
}

/** 追加数据(加载更多):保留已渲染卡片,只为新增项分帧补齐 */
function continueRender() {
  if (rafId || renderedCount.value >= hits.value.length) return
  rafId = requestAnimationFrame(pump)
}

onUnmounted(cancelRender)

async function load(reset = true) {
  if (loading.value) return
  loading.value = true
  error.value = ''
  try {
    if (reset) {
      offset.value = 0
      exhausted.value = false
      hits.value = []
      collapsed.value.clear()
    }
    const r = await mediaList(type.value, { lib: lib.value, sort: sort.value, offset: offset.value, limit: PAGE })
    hits.value = reset ? r : [...hits.value, ...r]
    if (reset) resetRender()
    else continueRender()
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

/** 打开:图片 → 浏览器;音频/视频 → 播放器。音频单击即播放。 */
function openIn(list: { path: string; name: string }[], i: number) {
  if (i < 0) return
  if (type.value === 'image') {
    viewer.show(list, i)
  } else {
    player.play(list, i, type.value === 'audio' ? 'audio' : 'video')
  }
}
function openAt(i: number) {
  openIn(hits.value.map((h) => ({ path: h.path, name: h.name })), i)
}
/** 分组视图:选集范围收敛到当前文件夹。 */
function openGroup(g: MediaGroup, path: string) {
  openIn(g.items.map((x) => ({ path: x.h.path, name: x.h.name })), g.items.findIndex((x) => x.h.path === path))
}

/** 卡片 hover:打开所在文件夹(跳转浏览页并定位父目录)。 */
function openFolder(h: IndexHit) {
  const idx = h.path.lastIndexOf('/')
  const parent = idx > 0 ? h.path.slice(0, idx) : `/${h.libId}`
  router.push({ path: '/browse', query: { lib: h.libId, path: parent } })
}

const libName = (id: string) => app.libs.find((l) => l.id === id)?.name ?? id

function download(h: IndexHit) {
  toast(`已开始下载:${h.name}`, 'info')
  location.href = rawDownloadUrl(h.path)
}

/** 父目录聚合:组头可折叠,收起时行末「+N 展开」磁贴。 */
interface MediaGroup { key: string; name: string; items: { h: IndexHit; i: number }[] }
const groups = computed<MediaGroup[]>(() => {
  const map = new Map<string, { h: IndexHit; i: number }[]>()
  visibleHits.value.forEach((h, i) => {
    const idx = h.path.lastIndexOf('/')
    const parent = idx > 0 ? h.path.slice(0, idx) : `/${h.libId}`
    const arr = map.get(parent) ?? []
    arr.push({ h, i })
    map.set(parent, arr)
  })
  return Array.from(map.entries()).map(([key, items]) => ({
    key,
    name: key.slice(key.lastIndexOf('/') + 1) || libName(items[0].h.libId),
    items,
  }))
})
function toggleGroup(key: string) {
  if (collapsed.value.has(key)) collapsed.value.delete(key)
  else collapsed.value.add(key)
}

const libOptions = computed(() => [
  { value: '', label: '全部存储库' },
  ...app.enabledLibs.map((l) => ({ value: l.id, label: l.name })),
])
const sortOptions = [
  { value: 'mtime', label: '最新' },
  { value: 'name', label: '名称' },
  { value: 'size', label: '大小' },
]
</script>

<template>
  <div class="media">
    <div class="media__head">
      <div class="media__filters">
        <LnChip v-for="t in TYPES" :key="t.key" :active="type === t.key" clickable @click="type = t.key">
          {{ t.label }}
        </LnChip>
        <LnChip :active="groupMode" clickable @click="groupMode = !groupMode">📁 按文件夹分组</LnChip>
      </div>
      <div class="media__tools">
        <LnSelect v-model="lib" class="media__select" :options="libOptions" title="按存储库筛选" />
        <LnSelect v-model="sort" class="media__select" :options="sortOptions" title="排序" />
      </div>
    </div>

    <div v-if="error" class="media__error">{{ error }}</div>
    <LnEmptyState v-if="!loading && hits.length === 0 && !error" icon="film" title="还没有媒体" hint="索引完成后这里会出现视频 / 图片 / 音频" />
    <LnSpinner v-else-if="loading && hits.length === 0" class="media__loading" />

    <!-- 普通网格 -->
    <div v-else-if="!groupMode" class="media__grid" :class="{ 'media__grid--virtual': denseGrid }">
      <div v-for="(h, i) in visibleHits" :key="h.path" class="mcard" @click="openAt(i)">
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
          <span v-else-if="type === 'audio'" class="mcard__play"><LnIcon name="play" :size="22" /></span>
          <button class="mcard__folder" type="button" title="打开所在文件夹" @click.stop="openFolder(h)">
            <LnIcon name="folder" :size="15" />
          </button>
          <button class="mcard__dl" type="button" title="下载" @click.stop="download(h)">
            <LnIcon name="download" :size="15" />
          </button>
        </div>
        <div class="mcard__label">
          <span class="mcard__name" :title="h.name">{{ h.name }}</span>
          <span class="mcard__meta">{{ libName(h.libId) }} · {{ fmtSize(h.size) }} · {{ fmtTime(h.modTime) }}</span>
        </div>
      </div>
    </div>

    <!-- 按文件夹分组 -->
    <div v-else class="media__groups">
      <div v-for="g in groups" :key="g.key" class="mgroup">
        <div class="mgroup__head">
          <span class="mgroup__title">
            <span class="mgroup__name">{{ g.name }}</span>
            <span class="mgroup__count">{{ g.items.length }}</span>
          </span>
          <button class="mgroup__open" type="button" title="在文件浏览中打开" @click="router.push({ path: '/browse', query: { lib: g.items[0].h.libId, path: g.key } })">
            <LnIcon name="folder" :size="14" />
          </button>
          <button v-if="groupCollapsible(g)" class="mgroup__toggle" type="button" :title="collapsed.has(g.key) ? '展开' : '收起'" @click="toggleGroup(g.key)">
            <LnIcon :name="collapsed.has(g.key) ? 'chevron-right' : 'chevron-down'" :size="16" />
          </button>
        </div>
        <!-- 收起:保留一行文件预览,最后一格是展开按钮 -->
        <div v-if="groupCollapsible(g) && collapsed.has(g.key)" class="media__row">
          <div v-for="it in g.items.slice(0, GROUP_PREVIEW)" :key="it.h.path" class="mcard" @click="openGroup(g, it.h.path)">
            <div class="mcard__thumb">
              <img
                v-if="isThumbable(it.h)"
                :src="thumbUrl(it.h.path, 320)"
                loading="lazy"
                alt=""
                @error="thumbFailedOnce(it.h.path)"
              >
              <LnIcon v-else :name="type === 'audio' ? 'music' : fileKind(it.h.name) === 'video' ? 'video' : 'image'" :size="30" />
              <span v-if="type !== 'image'" class="mcard__play"><LnIcon name="play" :size="22" /></span>
            </div>
            <div class="mcard__label">
              <span class="mcard__name" :title="it.h.name">{{ it.h.name }}</span>
            </div>
          </div>
          <button class="mgroup__expand" type="button" @click="toggleGroup(g.key)">
            <LnIcon name="chevron-down" :size="22" />
            <span>展开全部 {{ g.items.length }}</span>
          </button>
        </div>
        <div v-else class="media__grid" :class="{ 'media__grid--virtual': denseGrid }">
          <div v-for="it in g.items" :key="it.h.path" class="mcard" @click="openGroup(g, it.h.path)">
            <div class="mcard__thumb">
              <img
                v-if="isThumbable(it.h)"
                :src="thumbUrl(it.h.path, 320)"
                loading="lazy"
                alt=""
                @error="thumbFailedOnce(it.h.path)"
              >
              <LnIcon v-else :name="type === 'audio' ? 'music' : fileKind(it.h.name) === 'video' ? 'video' : 'image'" :size="30" />
              <span v-if="type !== 'image'" class="mcard__play"><LnIcon name="play" :size="22" /></span>
              <button class="mcard__folder" type="button" title="打开所在文件夹" @click.stop="openFolder(it.h)">
                <LnIcon name="folder" :size="15" />
              </button>
              <button class="mcard__dl" type="button" title="下载" @click.stop="download(it.h)">
                <LnIcon name="download" :size="15" />
              </button>
            </div>
            <div class="mcard__label">
              <span class="mcard__name" :title="it.h.name">{{ it.h.name }}</span>
              <span class="mcard__meta">{{ fmtSize(it.h.size) }} · {{ fmtTime(it.h.modTime) }}</span>
            </div>
          </div>
        </div>
      </div>
    </div>

    <div v-if="!exhausted && hits.length > 0" class="media__more">
      <LnBtn variant="tonal" size="sm" :loading="loading" @click="load(false)">加载更多</LnBtn>
    </div>
  </div>
</template>

<style scoped>
.media { display: flex; flex-direction: column; gap: var(--sp-3); }
.media__head { display: flex; align-items: center; justify-content: space-between; gap: var(--sp-3); flex-wrap: wrap; }
.media__filters { display: flex; gap: var(--sp-2); flex-wrap: wrap; }
.media__tools { display: flex; gap: var(--sp-2); }
.media__select { width: 132px; }

.media__error { font-size: var(--fs-sm); color: var(--l-danger); padding: var(--sp-3); background: color-mix(in srgb, var(--l-danger) 10%, transparent); border-radius: var(--radius-md); }
.media__loading { align-self: center; margin: var(--sp-8) 0; }

.media__grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(190px, 1fr)); gap: var(--sp-3); }
/* 大列表(>200 项):离屏卡片跳过布局 / 绘制,占位高度避免滚动条跳动 */
.media__grid--virtual > .mcard { content-visibility: auto; contain-intrinsic-size: 260px; }
/* 收起预览固定一行:5 个文件 + 展开磁贴,窄屏等比压缩不换行 */
.media__row { display: flex; gap: var(--sp-3); overflow: hidden; }
.media__row > .mcard { flex: 1 1 0; min-width: 0; }
.media__row > .mgroup__expand { flex: 0 0 130px; align-self: stretch; }
.mcard { position: relative; display: flex; flex-direction: column; background: var(--l-surface); border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-md); overflow: hidden; cursor: pointer; transition: border-color var(--dur-fast) var(--ease); }
.mcard:hover { border-color: var(--l-primary); }
.mcard__thumb { position: relative; aspect-ratio: 1 / 1; display: flex; align-items: center; justify-content: center; background: var(--l-surface-high); color: var(--l-text-dim); overflow: hidden; }
.mcard__thumb img { position: absolute; inset: 0; width: 100%; height: 100%; object-fit: cover; }
.mcard__play { position: absolute; inset: 0; display: flex; align-items: center; justify-content: center; color: rgba(255, 255, 255, 0.85); text-shadow: 0 2px 8px rgba(0, 0, 0, 0.6); }
.mcard__label { padding: var(--sp-2); display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.mcard__name { font-size: var(--fs-sm); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.mcard__meta { font-size: var(--fs-xs); color: var(--l-text-dim); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.mcard__folder, .mcard__dl {
  position: absolute;
  top: 6px;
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
.mcard__folder { right: 38px; }
.mcard__dl { right: 6px; }
.mcard:hover .mcard__folder, .mcard:hover .mcard__dl { opacity: 1; }

/* 分组 */
.media__groups { display: flex; flex-direction: column; gap: var(--sp-4); }
.mgroup { display: flex; flex-direction: column; gap: var(--sp-2); }
.mgroup__head { display: flex; align-items: center; gap: var(--sp-2); padding: var(--sp-1) var(--sp-2); border-radius: var(--radius-md); background: var(--l-surface-high); }
.mgroup__title { display: flex; align-items: center; gap: var(--sp-2); flex: 1; min-width: 0; text-align: left; color: var(--l-text); font-size: var(--fs-md); font-weight: 600; }
.mgroup__title:hover { color: var(--l-primary); }
.mgroup__name { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.mgroup__count { font-size: var(--fs-caption); color: var(--l-text-dim); flex: none; }
.mgroup__open { display: inline-flex; padding: 4px; border-radius: var(--radius-sm); color: var(--l-text-dim); flex: none; }
.mgroup__open:hover { color: var(--l-primary); background: var(--l-surface); }
/* 收起/展开按钮统一放右侧 */
.mgroup__toggle { display: inline-flex; align-items: center; justify-content: center; width: 28px; height: 28px; border-radius: var(--radius-sm); color: var(--l-text-dim); flex: none; }
.mgroup__toggle:hover { color: var(--l-primary); background: var(--l-surface); }
.mgroup__expand { display: flex; flex-direction: column; align-items: center; justify-content: center; gap: var(--sp-2); min-height: 0; border: var(--stroke) dashed var(--l-outline); border-radius: var(--radius-md); color: var(--l-text-dim); font-size: var(--fs-sm); }
.mgroup__expand:hover { color: var(--l-primary); border-color: var(--l-primary); }

.media__more { display: flex; justify-content: center; padding: var(--sp-2) 0 var(--sp-4); }
</style>
