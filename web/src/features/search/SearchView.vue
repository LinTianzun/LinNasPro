<script setup lang="ts">
// 全局搜索:文件名(索引)+ 正文内容(命中片段高亮);范围与库可筛选。
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnErrorState from '@/components/ui/LnErrorState.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import LnSelect from '@/components/ui/LnSelect.vue'
import { search, searchContent, type ContentHit, type IndexHit, type SearchSort } from '@/api/modules/media'
import { rawDownloadUrl, thumbUrl } from '@/api/modules/files'
import { useAppStore } from '@/stores/app'
import { useTaskStore } from '@/stores/tasks'
import { usePlayerStore, useImageViewerStore } from '@/stores/player'
import { toast } from '@/stores/toast'
import { fileIcon, fileKind, fmtSize, fmtTime, type FileKind } from '@/lib/format'
import { highlightParts } from '@/lib/highlight'
import { lsGet, lsRemove, lsSet } from '@/lib/safeStorage'
import {
  RECENT_SEARCH_KEY,
  isPdfName,
  isThumbableHit,
  parseRecentSearches,
  parseViewMode,
  pushRecentSearch,
  splitSnippet,
  type SearchViewMode,
} from '@/lib/searchView'
import { searchHotWords, searchHotTestId } from './searchHotWords'

const app = useAppStore()
const tasks = useTaskStore()
const player = usePlayerStore()
const viewer = useImageViewerStore()
const router = useRouter()
const route = useRoute()

type Scope = 'name' | 'dir' | 'content' | 'all'
const SCOPES: { key: Scope; label: string }[] = [
  { key: 'name', label: '文件名' },
  { key: 'dir', label: '文件夹' },
  { key: 'content', label: '内容' },
  { key: 'all', label: '全部' },
]

const SORTS: { value: SearchSort; label: string }[] = [
  { value: 'name', label: '名称' },
  { value: 'mtime', label: '修改时间' },
  { value: 'size', label: '大小' },
]

const q = ref('')
/** 默认「全部」:文件名与正文同时返回,与参考图的双栏结果一致 */
const scope = ref<Scope>('all')
const lib = ref('')
const nameHits = ref<IndexHit[]>([])
const contentHits = ref<ContentHit[]>([])
const busy = ref(false)
const done = ref(false)
const error = ref('')
const nameTotal = ref(0)
const contentTotal = ref(0)
/** 名称结果排序(正文搜索不受影响) */
const sortBy = ref<SearchSort>('name')
const order = ref<'asc' | 'desc'>('asc')
/** 仅显示 PDF 命中 */
const pdfOnly = ref(false)
/** 最近搜索(最多 8 条,仅搜索成功后写入) */
const recent = ref<string[]>(parseRecentSearches(lsGet(RECENT_SEARCH_KEY)))
/** 热门搜索:空关键词时的静态推荐(无需后端;点击即回填并搜索)。 */
const hotSearches = searchHotWords()
/** 展开显示片段的正文命中 */
const expanded = ref(new Set<string>())
/** 结果类型筛选(纯前端,不重跑搜索)。 */
type KindFilter = 'all' | 'video' | 'image' | 'audio' | 'doc' | 'dir'
const kindFilter = ref<KindFilter>('all')
const KIND_FILTERS: { key: KindFilter; label: string }[] = [
  { key: 'all', label: '全部类型' },
  { key: 'video', label: '视频' },
  { key: 'image', label: '图片' },
  { key: 'audio', label: '音频' },
  { key: 'doc', label: '文档' },
  { key: 'dir', label: '文件夹' },
]
const hitKind = (h: { name: string; kind?: string }): KindFilter => (h.kind === 'dir' ? 'dir' : (fileKind(h.name) as KindFilter))
const filteredNameHits = computed(() => {
  let list = nameHits.value
  if (pdfOnly.value) list = list.filter((h) => isPdfName(h.name))
  if (kindFilter.value !== 'all') list = list.filter((h) => hitKind(h) === kindFilter.value)
  return list
})
/** 服务端已按 sortBy/order 返回(上限 200 条),切排序时本地重排即可,不必重跑整条搜索。
 *  但命中满 200 条时结果可能被截断,本地排序只覆盖这 200 条、与服务端全局排序不一致,
 *  此时由 watch 回退到重跑。 */
const SEARCH_LIMIT = 200
const nameHitsComplete = computed(() => nameHits.value.length < SEARCH_LIMIT)
const sortedNameHits = computed(() => {
  const list = filteredNameHits.value
  const dir = order.value === 'asc' ? 1 : -1
  if (sortBy.value === 'name') return [...list].sort((a, b) => a.name.localeCompare(b.name, 'zh-Hans-CN', { numeric: true }) * dir)
  if (sortBy.value === 'size') return [...list].sort((a, b) => (a.size - b.size) * dir)
  return [...list].sort((a, b) => (a.modTime - b.modTime) * dir)
})
const filteredContentHits = computed(() => {
  let list = contentHits.value
  if (pdfOnly.value) list = list.filter((h) => isPdfName(h.name))
  if (kindFilter.value !== 'all') list = list.filter((h) => (kindFilter.value === 'dir' ? false : (fileKind(h.name) as KindFilter) === kindFilter.value))
  return list
})
const hasActiveFilter = computed(() => pdfOnly.value || kindFilter.value !== 'all')
/** 各类型命中数量:筛选胶囊上直接显示,零结果类型一眼可见。 */
const kindCounts = computed(() => {
  const source = nameHits.value.length ? nameHits.value : contentHits.value
  const base = pdfOnly.value ? source.filter((h) => isPdfName(h.name)) : source
  const out: Record<KindFilter, number> = { all: base.length, video: 0, image: 0, audio: 0, doc: 0, dir: 0 }
  for (const h of base) out[hitKind(h)] += 1
  return out
})
const shownNameTotal = computed(() => (hasActiveFilter.value ? filteredNameHits.value.length : nameTotal.value))
const shownContentTotal = computed(() => (hasActiveFilter.value ? filteredContentHits.value.length : contentTotal.value))
/** 正文卡片只算一次高亮分段,避免模板里每个片段重复 Array.from / 三次调用。 */
const contentCards = computed(() =>
  filteredContentHits.value.map((h) => {
    const all = h.snippets ?? []
    const list = expanded.value.has(h.path) ? all : all.slice(0, 2)
    return {
      hit: h,
      total: all.length,
      snippets: list.map((sn) => splitSnippet(sn.text, sn.start, sn.len, q.value)),
    }
  }),
)

const inputEl = ref<HTMLInputElement | null>(null)
const activeIndex = ref(-1)
let requestSeq = 0
let abortCtl: AbortController | null = null
let autoTimer: number | undefined
let lastRanQuery = ''

function cancelAuto() {
  if (autoTimer !== undefined) {
    window.clearTimeout(autoTimer)
    autoTimer = undefined
  }
}

function resetResults() {
  abortCtl?.abort()
  abortCtl = null
  requestSeq++
  busy.value = false
  done.value = false
  error.value = ''
  nameHits.value = []
  contentHits.value = []
  nameTotal.value = 0
  contentTotal.value = 0
  expanded.value.clear()
  activeIndex.value = -1
}

async function run() {
  const query = q.value.trim()
  if (!query) return
  cancelAuto()
  // 查询串写进地址栏,方便刷新 / 分享 / 前进后退复现同一次搜索
  if (route.query.q !== query) void router.replace({ query: { ...route.query, q: query } })
  // 取消上一次还在飞的请求:快速改词 / 切范围 / 离开页面都不会留下旧响应写回。
  abortCtl?.abort()
  const ctrl = new AbortController()
  abortCtl = ctrl
  const seq = ++requestSeq
  lastRanQuery = query
  busy.value = true
  error.value = ''
  done.value = false
  nameHits.value = []
  contentHits.value = []
  nameTotal.value = 0
  contentTotal.value = 0
  expanded.value.clear()
  activeIndex.value = -1
  const tasks: Promise<void>[] = []
  if (scope.value !== 'content') {
    const type = scope.value === 'dir' ? 'dir' : scope.value === 'all' ? 'all' : 'file'
    tasks.push(
      search(query, lib.value, type, SEARCH_LIMIT, { sort: sortBy.value, order: order.value, signal: ctrl.signal }).then((r) => {
        if (seq !== requestSeq) return
        nameHits.value = r
        nameTotal.value = r.length
      }),
    )
  }
  if (scope.value === 'content' || scope.value === 'all') {
    tasks.push(
      searchContent(query, lib.value, 50, ctrl.signal).then((r) => {
        if (seq !== requestSeq) return
        contentHits.value = r.hits
        contentTotal.value = r.total
      }),
    )
  }
  const results = await Promise.allSettled(tasks)
  if (seq !== requestSeq) return
  for (const r of results) {
    if (r.status === 'rejected') {
      const reason = r.reason as { name?: string; message?: string }
      if (reason?.name !== 'AbortError') error.value = reason?.message || '搜索失败'
    }
  }
  busy.value = false
  done.value = true
  if (!error.value) rememberSearch(query)
}

// 输入停顿 420ms 自动搜索(≥2 字符),点击按钮 / 回车立即执行并取消待触发的自动搜索。
watch(q, (value) => {
  cancelAuto()
  activeIndex.value = -1
  const query = value.trim()
  if (!query) {
    lastRanQuery = ''
    if (done.value || error.value) resetResults()
    return
  }
  if (query === lastRanQuery || query.length < 2) return
  autoTimer = window.setTimeout(() => {
    autoTimer = undefined
    if (q.value.trim() === query) void run()
  }, 420)
})

watch([sortBy, order], () => {
  // 未截断时 computed 已本地重排,无需再发请求;只有满 200 条可能截断时才重跑。
  if (!nameHitsComplete.value && done.value && q.value.trim() && scope.value !== 'content' && !busy.value) void run()
})

function rememberSearch(query: string) {
  recent.value = pushRecentSearch(recent.value, query)
  lsSet(RECENT_SEARCH_KEY, JSON.stringify(recent.value))
}

function clearRecent() {
  recent.value = []
  lsRemove(RECENT_SEARCH_KEY)
}

function runRecent(query: string) {
  q.value = query
  void run()
}

function clearQuery() {
  q.value = ''
  resetResults()
  nextTick(() => inputEl.value?.focus())
}

function flipOrder() {
  order.value = order.value === 'asc' ? 'desc' : 'asc'
}

function clearFilters() {
  pdfOnly.value = false
  kindFilter.value = 'all'
}

function moveActive(delta: number) {
  const len = sortedNameHits.value.length
  if (!len) return
  activeIndex.value = activeIndex.value < 0
    ? (delta > 0 ? 0 : len - 1)
    : (activeIndex.value + delta + len) % len
  void nextTick(() => document.querySelector('.srow--active')?.scrollIntoView({ block: 'nearest' }))
}

function onInputKeydown(e: KeyboardEvent) {
  if (e.key === 'ArrowDown') {
    e.preventDefault()
    moveActive(1)
  } else if (e.key === 'ArrowUp') {
    e.preventDefault()
    moveActive(-1)
  } else if (e.key === 'Enter') {
    e.preventDefault()
    if (activeIndex.value >= 0 && sortedNameHits.value[activeIndex.value]) openHit(sortedNameHits.value[activeIndex.value])
    else void run()
  } else if (e.key === 'Escape') {
    e.preventDefault()
    activeIndex.value = -1
    inputEl.value?.blur()
  }
}

function onGlobalSlash(e: KeyboardEvent) {
  if (e.key !== '/' || e.ctrlKey || e.metaKey || e.altKey) return
  const t = e.target as HTMLElement | null
  if (t && (t.tagName === 'INPUT' || t.tagName === 'TEXTAREA' || t.isContentEditable)) return
  e.preventDefault()
  inputEl.value?.focus()
  inputEl.value?.select()
}

/** 文件命中点开:目录跳转文件浏览;媒体在播放器中打开;文档等走文件预览。 */
function openHit(h: { path: string; name: string; kind?: string; libId?: string }) {
  if (h.kind === 'dir') {
    if (h.libId) router.push({ path: '/browse', query: { lib: h.libId, path: h.path } })
    return
  }
  const kind = fileKind(h.name) as FileKind | 'other'
  const item = { path: h.path, name: h.name }
  if (kind === 'video') player.play([item], 0, 'video')
  else if (kind === 'audio') player.play([item], 0, 'audio')
  else if (kind === 'image') viewer.show([item], 0)
  else {
    const cut = h.path.lastIndexOf('/')
    const parent = cut > 0 ? h.path.slice(0, cut) : '/'
    void router.push({ path: '/browse', query: { lib: h.libId ?? '', path: parent, play: h.path } })
  }
}

const isDirHit = (h: IndexHit) => h.kind === 'dir'

// ---------- 列表 / 网格展示 ----------
const viewMode = ref<SearchViewMode>(parseViewMode(lsGet('search.viewMode')))
const thumbFailed = ref(new Set<string>())
function setView(m: SearchViewMode) {
  viewMode.value = m
  lsSet('search.viewMode', m)
}
const canThumb = (h: IndexHit) => isThumbableHit(h.name, isDirHit(h))
const listThumb = (h: IndexHit) => (canThumb(h) && !thumbFailed.value.has('l:' + h.path) ? thumbUrl(h.path, 160) : '')
const gridThumb = (h: IndexHit) => (canThumb(h) && !thumbFailed.value.has('g:' + h.path) ? thumbUrl(h.path, 320) : '')
const gridIcon = (h: IndexHit) => (isDirHit(h) ? 'folder' : fileIcon(h.name, false))
const isPlayableHit = (h: IndexHit) => !isDirHit(h) && ['video', 'audio'].includes(fileKind(h.name))
function failThumb(key: string) {
  thumbFailed.value.add(key)
}

function toggleExpand(path: string) {
  if (expanded.value.has(path)) expanded.value.delete(path)
  else expanded.value.add(path)
}

function downloadHit(h: IndexHit) {
  toast(`已开始下载:${h.name}`, 'info')
  void tasks.downloadRaw(h.path, h.name, rawDownloadUrl(h.path))
}

const libOptions = computed(() => [
  { value: '', label: '全部存储库' },
  ...app.enabledLibs.map((l) => ({ value: l.id, label: l.name })),
])
const libName = (id: string) => app.libs.find((l) => l.id === id)?.name ?? id
/** 结果行副标题:目录显示路径,文件保留库名/大小/时间。 */
function hitMeta(h: IndexHit): string {
  if (isDirHit(h)) return `${libName(h.libId)} · ${h.path}`
  return `${libName(h.libId)} · ${fmtSize(h.size)} · ${fmtTime(h.modTime)}`
}
const empty = computed(
  () =>
    // 空关键词:立即显示「输入关键词开始搜索」引导,无需等 done(初始 mount 时 run() 不会被调用)。
    (!q.value.trim() || done.value) && !busy.value && !error.value && filteredNameHits.value.length === 0 && filteredContentHits.value.length === 0,
)
/** 是否有命中结果:用来区分「搜索失败」与「真的没匹配到」,也决定错误态是整块还是内联。 */
const hasHits = computed(() => filteredNameHits.value.length > 0 || filteredContentHits.value.length > 0)
const baseHasHits = computed(() => nameHits.value.length > 0 || contentHits.value.length > 0)
const filteredOut = computed(() => hasActiveFilter.value && baseHasHits.value && !hasHits.value)
/** 是否渲染结果区:有命中才渲染(失败但有命中时保留旧结果,失败且无命中时由错误态接管)。 */
const showResults = computed(() => hasHits.value)
onMounted(() => {
  window.addEventListener('keydown', onGlobalSlash)
  const initial = String(route.query.q ?? '').trim()
  if (initial) {
    q.value = initial
    void run()
  }
  void nextTick(() => inputEl.value?.focus())
})
onBeforeUnmount(() => {
  cancelAuto()
  abortCtl?.abort()
  abortCtl = null
  requestSeq++
  window.removeEventListener('keydown', onGlobalSlash)
})

</script>

<template>
  <div class="search search--v2">

    <header class="src-hero">
      <div class="src-head">
        <div class="src-head__main">
          <p class="src-head__crumb"><LnIcon name="search" :size="13" /> 全局搜索</p>
          <h1 class="src-head__h1" data-testid="search-title">{{ q.trim() ? `搜索「${q.trim()}」` : '全局搜索' }}</h1>
          <p class="src-head__sub">文件名即时匹配 + 已索引文档的正文内容；支持键盘选择与按类型筛选</p>
        </div>
        <div v-if="done" class="src-head__stat" aria-live="polite">
          <span class="src-stat"><i class="src-stat__dot src-stat__dot--file"></i>文件<b>{{ shownNameTotal }}</b></span>
          <span class="src-stat"><i class="src-stat__dot src-stat__dot--doc"></i>正文<b>{{ shownContentTotal }}</b></span>
        </div>
      </div>

      <div class="src-bar">
        <LnIcon name="search" :size="18" class="src-bar__ic" />
        <input
          ref="inputEl"
          v-model="q"
          class="src-bar__in"
          data-testid="search-input"
          type="search"
          autocomplete="off"
          spellcheck="false"
          placeholder="搜索文件名、文件夹或正文内容…"
          aria-label="搜索关键词"
          @keydown="onInputKeydown"
        >
        <kbd v-if="!q" class="src-bar__kbd" title="按 / 聚焦输入框">/</kbd>
        <button v-if="q" class="src-bar__clear" type="button" title="清空" aria-label="清空搜索" @click="clearQuery">
          <LnIcon name="x" :size="14" />
        </button>
        <div class="src-scopes src-seg" role="tablist" aria-label="搜索范围">
          <button
            v-for="sc in SCOPES"
            :key="sc.key"
            class="src-scope"
            :data-testid="`search-scope-${sc.key}`"
            :class="{ 'src-scope--on': scope === sc.key }"
            type="button"
            role="tab"
            :aria-selected="scope === sc.key"
            @click="scope = sc.key"
          >
            {{ sc.label }}
          </button>
        </div>
        <LnBtn variant="primary" :loading="busy" class="src-bar__go" data-testid="search-submit" @click="run">搜索</LnBtn>
      </div>

      <div v-if="recent.length && !q.trim()" class="search__recent" data-testid="search-recent">
        <span class="search__recent-label"><LnIcon name="rotate" :size="13" /> 最近搜索</span>
        <button v-for="r in recent" :key="r" class="search__recent-item" type="button" data-testid="search-recent-item" @click="runRecent(r)">
          {{ r }}
        </button>
        <LnBtn variant="ghost" size="sm" class="search__recent-clear" @click="clearRecent">清空</LnBtn>
      </div>

      <div class="src-tips">
        <span><kbd>/</kbd> 聚焦</span>
        <span><kbd>↑</kbd><kbd>↓</kbd> 选择结果</span>
        <span><kbd>Enter</kbd> 打开 / 搜索</span>
        <span class="src-tips__auto">停顿 0.4 秒自动搜索</span>
      </div>
    </header>

    <div v-if="done && baseHasHits" class="search__filters">
      <div v-if="nameHits.length || contentHits.length" class="search__kinds" aria-label="按类型筛选">
        <LnBtn
          v-for="k in KIND_FILTERS"
          :key="k.key"
          size="sm"
          class="src-kind"
          :variant="kindFilter === k.key ? 'primary' : 'ghost'"
          :data-testid="`search-kind-${k.key}`"
          @click="kindFilter = k.key"
        >
          {{ k.label }}<em v-if="kindCounts[k.key]">{{ kindCounts[k.key] }}</em>
        </LnBtn>
        <span class="search__kinds-sep" aria-hidden="true"></span>
        <LnBtn
          size="sm"
          class="src-kind"
          :variant="pdfOnly ? 'primary' : 'ghost'"
          data-testid="search-pdf-only"
          @click="pdfOnly = !pdfOnly"
        >仅 PDF</LnBtn>
        <LnBtn v-if="hasActiveFilter" size="sm" variant="ghost" icon="x" data-testid="search-clear-filters" @click="clearFilters">清除</LnBtn>
      </div>
      <div class="search__right">
        <div class="search__sort">
          <LnSelect v-model="sortBy" :options="SORTS" :disabled="scope === 'content'" title="排序方式" />
          <button
            class="search__order"
            type="button"
            :disabled="scope === 'content'"
            :title="order === 'asc' ? '升序' : '降序'"
            :aria-label="order === 'asc' ? '升序' : '降序'"
            @click="flipOrder"
          >
            <LnIcon :name="order === 'asc' ? 'arrow-up' : 'arrow-down'" :size="15" />
          </button>
        </div>
        <div class="search__viewtoggle">
          <button class="search__vt" :class="{ on: viewMode === 'list' }" type="button" title="列表" aria-label="列表视图" @click="setView('list')">
            <LnIcon name="list" :size="16" />
          </button>
          <button class="search__vt" :class="{ on: viewMode === 'grid' }" type="button" title="网格" aria-label="网格视图" @click="setView('grid')">
            <LnIcon name="grid" :size="16" />
          </button>
        </div>
        <LnSelect v-model="lib" class="search__lib" :options="libOptions" title="限定存储库" />
      </div>
    </div>

    <!-- N-19:搜索失败必须持久可见(不能只飘一条 toast):
         没有命中结果时给整块错误态 + 重试,已有命中时给内联错误条(保留结果)。 -->
    <LnErrorState
      v-if="!busy && error && !hasHits"
      title="搜索没跑通"
      :hint="error"
      :busy="busy"
      data-testid="search-error"
      @retry="run()"
    />
    <div v-if="!busy && error && hasHits" class="search__inline-error" role="alert" data-testid="search-inline-error">
      <LnIcon name="alert" :size="14" />
      <span>{{ error }}</span>
      <LnBtn size="sm" variant="ghost" data-testid="search-error-retry" @click="run()">重试</LnBtn>
    </div>

    <LnSpinner v-if="busy" class="search__loading" />

    <LnEmptyState
      v-if="!busy && empty"
      icon="search"
      :title="q.trim() ? (filteredOut ? '当前筛选下没有匹配' : '没有找到匹配结果') : '输入关键词开始搜索'"
      :hint="filteredOut ? '命中的结果被类型或 PDF 筛选隐藏了,清除筛选即可查看。' : '文件名走索引即时返回;正文内容支持 txt/md/docx/xlsx/pptx 等格式'"
    >
      <LnBtn v-if="filteredOut" size="sm" variant="tonal" icon="x" data-testid="search-empty-clear" @click="clearFilters">清除筛选</LnBtn>
      <div v-if="!q.trim()" class="search__hot" data-testid="search-hot">
        <span class="search__hot-label">热门</span>
        <LnBtn
          v-for="h in hotSearches"
          :key="h"
          class="search__hot-item"
          size="sm"
          variant="ghost"
          :data-testid="searchHotTestId(h)"
          @click="runRecent(h)"
        >{{ h }}</LnBtn>
      </div>
    </LnEmptyState>

    <div v-if="!busy && showResults" class="src-cols" :class="{ 'src-cols--single': !(sortedNameHits.length && filteredContentHits.length) }">
      <!-- 文件名 / 文件夹命中 -->
      <section v-if="sortedNameHits.length > 0" class="search__sec" data-testid="search-section-files">
        <h2 class="search__sec-title">
          <span><LnIcon name="file" :size="15" /> 文件</span>
          <span class="search__sec-count">{{ shownNameTotal }} 项</span>
        </h2>
        <!-- 列表 -->
        <div v-if="viewMode === 'list'" class="search__rows">
          <div
            v-for="(h, i) in sortedNameHits"
            :key="h.path"
            class="srow"
            :class="{ 'srow--active': i === activeIndex }"
            data-testid="search-row"
            @mouseenter="activeIndex = i"
            @click="openHit(h)"
          >
            <span v-if="listThumb(h)" class="srow__thumb"><img decoding="async" :src="listThumb(h)" loading="lazy" alt="" @error="failThumb('l:' + h.path)"></span>
            <span v-else class="srow__ic" :data-kind="isDirHit(h) ? 'dir' : fileKind(h.name)"><LnIcon :name="fileIcon(h.name, isDirHit(h))" :size="18" /></span>
            <span class="srow__txt">
              <span class="srow__nm" :title="h.path">
                <template v-for="(p, j) in highlightParts(h.name, q)" :key="j">
                  <mark v-if="p.hit" class="search__hit">{{ p.text }}</mark>
                  <template v-else>{{ p.text }}</template>
                </template>
              </span>
              <span class="srow__meta">{{ hitMeta(h) }}</span>
            </span>
            <button v-if="!isDirHit(h)" class="srow__dl" type="button" title="下载" aria-label="下载" @click.stop="downloadHit(h)">
              <LnIcon name="download" :size="15" />
            </button>
          </div>
        </div>
        <!-- 网格 -->
        <div v-else class="search__grid">
          <div
            v-for="(h, i) in sortedNameHits"
            :key="h.path"
            class="mcard"
            :class="{ 'mcard--active': i === activeIndex }"
            @mouseenter="activeIndex = i"
            @click="openHit(h)"
          >
            <div class="mcard__thumb">
              <img decoding="async" v-if="gridThumb(h)" :src="gridThumb(h)" loading="lazy" alt="" @error="failThumb('g:' + h.path)">
              <LnIcon v-else :name="gridIcon(h)" :size="30" />
              <span v-if="isPlayableHit(h)" class="mcard__play"><LnIcon name="play" :size="20" /></span>
            </div>
            <div class="mcard__label">
              <span class="mcard__name" :title="h.path">
                <template v-for="(p, j) in highlightParts(h.name, q)" :key="j">
                  <mark v-if="p.hit" class="search__hit">{{ p.text }}</mark>
                  <template v-else>{{ p.text }}</template>
                </template>
              </span>
              <span class="mcard__meta">{{ hitMeta(h) }}</span>
            </div>
          </div>
        </div>
      </section>

      <!-- 正文命中 -->
      <section v-if="contentCards.length > 0" class="search__sec" data-testid="search-section-content">
        <h2 class="search__sec-title">
          <span><LnIcon name="file" :size="15" /> 正文命中</span>
          <span class="search__sec-count">{{ shownContentTotal }} 项</span>
        </h2>
        <div class="search__cards">
          <div v-for="c in contentCards" :key="c.hit.path" class="scard">
            <button class="scard__head" type="button" @click="openHit(c.hit)">
              <span class="srow__ic"><LnIcon :name="fileIcon(c.hit.name, false)" :size="16" /></span>
              <span class="srow__name">{{ c.hit.name }}</span>
              <span class="srow__meta">{{ libName(c.hit.libId) }} · {{ fmtTime(c.hit.modTime) }}</span>
            </button>
            <div class="scard__snips" :class="{ 'scard__snips--open': expanded.has(c.hit.path) }">
              <p v-for="(sn, i) in c.snippets" :key="i" class="scard__snip">
                <span class="scard__dots">…</span>{{ sn.before }}<mark v-if="sn.hit" class="scard__hit">{{ sn.hit }}</mark>{{ sn.after }}<span class="scard__dots">…</span>
              </p>
            </div>
            <button v-if="c.total > 2" class="scard__more" type="button" @click="toggleExpand(c.hit.path)">
              {{ expanded.has(c.hit.path) ? '收起' : `展开全部 ${c.total} 处命中` }}
            </button>
          </div>
        </div>
      </section>
    </div>
  </div>
</template>

<style scoped>
/* 搜索栏里的类型胶囊 */
.src-scopes {
  display: flex;
  align-items: center;
  gap: 6px;
  flex: none;
  margin-left: auto;
}
.src-scope {
  height: 30px;
  padding: 0 12px;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-pill);
  background: var(--l-surface);
  color: var(--l-text-dim);
  font-size: var(--fs-caption);
  cursor: pointer;
  white-space: nowrap;
  transition: color var(--dur-fast) var(--ease), border-color var(--dur-fast) var(--ease),
    background var(--dur-fast) var(--ease);
}
.src-scope:hover {
  color: var(--l-primary);
  border-color: var(--l-outline); /* fallback: color-mix 不支持时 */
  border-color: var(--l-primary);  border-color: color-mix(in srgb, var(--l-primary) 40%, var(--l-outline));
}
.src-scope--on {
  color: var(--l-on-primary);
  background: var(--l-primary);
  border-color: var(--l-primary);
}
.src-bar__go { margin-left: var(--sp-1); }

/* 结果卡片 */
.search__sec {
  padding: var(--sp-4);
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
  box-shadow: var(--card-shadow);
}
.search__sec-title {
  margin: 0 0 var(--sp-3);
  font-size: var(--fs-md);
  font-weight: 600;
  color: var(--l-text);
}
.search__sec-count { color: var(--l-text-dim); font-weight: 500; font-size: var(--fs-sm); }
.srow { border-radius: var(--radius-md); }
.srow::after {
  content: "›";
  flex: none;
  margin-left: var(--sp-2);
  color: var(--l-text-dim);
  font-size: var(--fs-lg);
  line-height: 1;
}
.srow:hover { background: var(--l-surface-high); }

.search {
  display: flex;
  flex-direction: column;
  gap: var(--sp-3);
}

/* 页头 */
.src-head { display: flex; align-items: flex-end; gap: var(--sp-3); flex-wrap: wrap; }
.src-head__main { min-width: 0; flex: 1; }
.src-head__crumb { font-size: var(--fs-xs); color: var(--l-text-dim); }
.src-head__h1 { margin: 2px 0 0; font-size: var(--fs-2xl); font-weight: 700; letter-spacing: -0.01em; }
.src-head__sub { margin: 4px 0 0; font-size: var(--fs-caption); color: var(--l-text-dim); }
.src-head__stat { display: flex; gap: var(--sp-4); font-size: var(--fs-caption); color: var(--l-text-dim); }
.src-head__stat b { color: var(--l-text); font-size: var(--fs-md); margin-left: 4px; }

/* 搜索卡（原型：图标 + 无边框输入 + 主按钮） */
.src-bar {
  display: flex; align-items: center; gap: var(--sp-2);
  padding: 8px 10px 8px 14px;
  background: var(--l-surface); border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg); box-shadow: var(--card-shadow);
  transition: border-color 0.16s, box-shadow 0.16s;
}
.src-bar:focus-within {
  border-color: var(--l-primary);
  box-shadow: var(--sh-ring-primary);
}
.src-bar__ic { flex: none; color: var(--l-text-dim); }
.src-bar__in {
  flex: 1; min-width: 0; height: 36px; border: 0; background: none; outline: none;
  font: inherit; font-size: var(--fs-md); color: var(--l-text);
}
.src-bar__in::placeholder { color: var(--l-text-dim); }
.src-bar__clear {
  flex: none; width: 26px; height: 26px; border-radius: var(--radius-pill);
  color: var(--l-text-dim); font-size: var(--fs-caption);
}
.src-bar__clear:hover { background: var(--l-surface-high); color: var(--l-text); }

/* 结果两栏 */
.src-cols { display: grid; grid-template-columns: minmax(0, 1.4fr) minmax(0, 1fr); gap: var(--sp-3); align-items: start; }
.src-cols--single { grid-template-columns: minmax(0, 1fr); }
.src-cols > .search__sec {
  background: var(--l-surface); border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg); box-shadow: var(--card-shadow);
  padding: var(--sp-2) var(--sp-3) var(--sp-3); min-width: 0;
}
@media (max-width: 900px) {
  .src-cols { grid-template-columns: minmax(0, 1fr); }
}

.search__recent {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  flex-wrap: wrap;
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.search__recent-label { flex: none; }
.search__recent-item {
  max-width: 160px;
  padding: 2px 9px;
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
  border: var(--stroke) solid var(--l-outline);
  color: var(--l-text-dim);
  font-size: var(--fs-caption);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.search__recent-item:hover { color: var(--l-primary); border-color: var(--l-primary); }

/* 热门搜索:空态里的一排推荐词(点击回填并搜索),样式与最近搜索一致。 */
.search__hot {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  flex-wrap: wrap;
  justify-content: center;
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.search__hot-label { flex: none; }
.search__hot-item {
  /* LnBtn ghost 自带内边距与 hover;这里只收敛尺寸与省略。 */
  max-width: 120px;
  font-size: var(--fs-caption);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.src-chip {
  height: 28px; padding: 0 12px; border-radius: var(--radius-pill);
  border: var(--stroke) solid var(--l-outline); background: var(--l-surface);
  color: var(--l-text-dim); font-size: var(--fs-caption); font-weight: 500;
  transition: background 0.14s, border-color 0.14s, color 0.14s;
}
.src-chip:hover { color: var(--l-primary); border-color: var(--l-outline); border-color: color-mix(in srgb, var(--l-primary) 45%, var(--l-outline)); }
.src-chip--on { background: var(--l-primary); border-color: var(--l-primary); color: var(--l-on-primary); }

.search__filters {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  flex-wrap: wrap;
}
.search__right { display: flex; align-items: center; gap: var(--sp-2); margin-left: auto; }
.search__lib { margin-left: 0; }
.search__sort { display: inline-flex; align-items: center; gap: 4px; }
.search__order {
  width: 32px;
  height: 32px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: var(--radius-md);
  border: var(--stroke) solid var(--l-outline);
  background: var(--l-surface-high);
  color: var(--l-text-dim);
}
.search__order:hover:not(:disabled) { color: var(--l-primary); border-color: var(--l-primary); }
.search__order:disabled { opacity: 0.5; }
.search__viewtoggle {
  display: inline-flex;
  background: var(--l-surface-high);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  overflow: hidden;
}
.search__vt { width: 34px; height: 32px; display: inline-flex; align-items: center; justify-content: center; color: var(--l-text-dim); }
.search__vt:hover { color: var(--l-text); }
.search__vt.on { background: var(--l-primary); color: var(--l-on-primary); }
/* 已有命中后失败的内联错误条 */
.search__inline-error {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  padding: var(--sp-2) var(--sp-3);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface);
  color: var(--l-text-dim);
  font-size: var(--fs-caption);
}
.search__inline-error > span { flex: 1 1 auto; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.search__loading { align-self: center; margin: var(--sp-8) 0; }

.search__sec { display: flex; flex-direction: column; gap: var(--sp-2); }
.search__sec-title {
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
  padding-bottom: var(--sp-1);
  border-bottom: var(--stroke) solid var(--l-outline);
}
.search__rows { display: flex; flex-direction: column; gap: 2px; }
.srow {
  display: flex;
  align-items: center;
  gap: var(--sp-3);
  min-height: var(--touch-target);
  padding: var(--sp-1) var(--sp-3);
  border-radius: var(--radius-md);
  cursor: pointer;
}
.srow:hover { background: var(--l-surface-high); }
.srow__ic { color: var(--l-text-dim); display: inline-flex; flex: none; }
.srow__thumb {
  width: 40px;
  height: 40px;
  flex: none;
  border-radius: var(--radius-sm);
  overflow: hidden;
  background: var(--l-surface-high);
}
.srow__thumb img { width: 100%; height: 100%; object-fit: cover; display: block; }
.srow__name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--fs-md);
}
.srow__meta {
  flex: none;
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.search__hit {
  background: var(--l-primary); /* fallback: color-mix 不支持时 */
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 28%, transparent);
  color: var(--l-text);
  border-radius: 3px;
  padding: 0 2px;
}
.srow__dl {
  flex: none;
  width: 28px;
  height: 28px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: var(--radius-sm);
  color: var(--l-text-dim);
  opacity: 0;
}
.srow:hover .srow__dl { opacity: 1; }
.srow__dl:hover { color: var(--l-text); background: var(--l-outline); }

/* 网格结果 */
.search__grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(170px, 1fr)); gap: var(--sp-3); }
.mcard {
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
  aspect-ratio: 1 / 1;
  display: flex;
  align-items: center;
  justify-content: center;
  background: var(--l-surface-high);
  color: var(--l-text-dim);
  overflow: hidden;
}
.mcard__thumb img { position: absolute; inset: 0; width: 100%; height: 100%; object-fit: cover; }
.mcard__play {
  position: absolute;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  color: rgba(255, 255, 255, 0.85);
  text-shadow: var(--sh-text-strong);
}
.mcard__label { padding: var(--sp-2); display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.mcard__name {
  font-size: var(--fs-sm);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.mcard__meta { font-size: var(--fs-xs); color: var(--l-text-dim); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }

.search__cards { display: flex; flex-direction: column; gap: var(--sp-3); }
.scard {
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  padding: var(--sp-3);
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
}
.scard__head {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  text-align: left;
  border-radius: var(--radius-sm);
}
.scard__head:hover .srow__name { color: var(--l-primary); }
.scard__snips {
  display: flex;
  flex-direction: column;
  gap: var(--sp-1);
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
}
.scard__snip {
  overflow: hidden;
  display: -webkit-box;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 1;
}
.scard__snips--open .scard__snip { -webkit-line-clamp: unset; }
.scard__dots { color: var(--l-outline); }
.scard__hit {
  background: var(--l-primary); /* fallback: color-mix 不支持时 */
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 25%, transparent);
  color: var(--l-text);
  border-radius: 3px;
  padding: 0 2px;
}
.scard__more {
  align-self: flex-start;
  font-size: var(--fs-caption);
  color: var(--l-primary);
}

/* ===== 2026-12 视觉重做:对齐参考图(页头 + 搜索卡 + 双栏结果卡) ===== */
.src-head { display: flex; align-items: flex-start; justify-content: space-between; gap: var(--sp-4); }
.src-head__crumb { margin: 0; font-size: var(--fs-caption); color: var(--l-text-dim); }
.src-head__h1 { margin: 2px 0 0; font-size: var(--fs-2xl); font-weight: 700; letter-spacing: -0.01em; }
.src-head__sub { margin: 6px 0 0; font-size: var(--fs-caption); color: var(--l-text-dim); }
.src-head__stat { display: flex; gap: var(--sp-4); flex: none; padding-top: 6px; font-size: var(--fs-caption); color: var(--l-text-dim); }
.src-head__stat b { margin-left: 6px; color: var(--l-text); font-size: var(--fs-md); font-variant-numeric: tabular-nums; }

/* 搜索卡:圆角 16、柔和描边,聚焦时主色描边 */
.search .src-bar {
  padding: 8px 10px 8px 16px;
  border-radius: var(--radius-lg);
  box-shadow: var(--card-shadow);
}
.src-bar__in { height: 40px; font-size: var(--fs-md); }

/* 搜索栏内的分段控件(选中段为主色实心胶囊,与参考图一致) */
.src-seg {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  margin-left: auto;
  padding: 3px;
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
}
.src-seg .src-scope {
  height: 28px;
  padding: 0 14px;
  border: 0;
  border-radius: var(--radius-pill);
  background: transparent;
  color: var(--l-text-dim);
  font-size: var(--fs-caption);
  font-weight: 500;
}
.src-seg .src-scope:hover { color: var(--l-text); background: transparent; }
.src-seg .src-scope--on { background: var(--l-primary); color: var(--l-on-primary); font-weight: 600; }

/* 结果卡片 */
.search__sec {
  padding: 18px 20px 12px;
  border-radius: var(--radius-lg);
  box-shadow: var(--card-shadow);
}
.search__sec-title { margin: 0 0 6px; font-size: var(--fs-md); }
.search__sec-count { font-size: var(--fs-sm); }

/* 文件行:图标底板 + 名称/元信息两行 + 右侧箭头 */
.srow {
  display: grid;
  grid-template-columns: 40px minmax(0, 1fr) auto auto;
  align-items: center;
  gap: 12px;
  padding: 9px 8px;
  border-radius: var(--radius-md);
  cursor: pointer;
}
.srow::after { content: "›"; margin-left: 2px; color: var(--l-text-dim); font-size: var(--fs-lg); line-height: 1; }
.srow:hover { background: var(--l-surface-high); }
.srow__ic, .srow__thumb {
  display: grid;
  place-items: center;
  width: 40px;
  height: 40px;
  flex: none;
  border-radius: var(--radius-md);
  overflow: hidden;
  background: var(--l-surface-high);
  color: var(--l-primary);
}
.srow__thumb img { width: 100%; height: 100%; object-fit: cover; }
/* 按类型给图标底板配色(避免全站一个蓝色) */
.srow__ic[data-kind='video'] { background: rgb(124 58 237 / 14%); color: #7c3aed; }
.srow__ic[data-kind='image'] { background: rgb(16 185 129 / 14%); color: #0f9d76; }
.srow__ic[data-kind='audio'] { background: rgb(245 158 11 / 16%); color: #b45309; }
.srow__ic[data-kind='archive'] { background: rgb(100 116 139 / 16%); color: #475569; }
.srow__ic[data-kind='doc'] { background: rgb(59 130 246 / 14%); color: #1d4ed8; }
.srow__ic[data-kind='dir'] { background: rgb(99 102 241 / 14%); color: #4f46e5; }
.srow__txt { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.srow__nm { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: var(--fs-sm); font-weight: 500; color: var(--l-text); }
.srow__meta { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: var(--fs-caption); color: var(--l-text-dim); }
.srow__dl { display: grid; place-items: center; width: 30px; height: 30px; border-radius: var(--radius-sm); color: var(--l-text-dim); }
.srow__dl:hover { background: var(--l-surface); color: var(--l-primary); }
mark.search__hit { padding: 0 1px; border-radius: 3px; background: rgb(250 204 21 / 30%); color: inherit; }

/* 正文命中:浅底片段卡 + 关键词高亮 */
.scard { border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-md); background: var(--l-surface); overflow: hidden; }
.scard__head { display: flex; align-items: center; gap: 10px; width: 100%; padding: 10px 12px; text-align: left; }
.scard__head:hover { background: var(--l-surface-high); }
.scard__snips { padding: 0 12px 10px; }
.scard__snip { margin: 0 0 6px; padding: 8px 10px; border-radius: var(--radius-sm); background: var(--l-surface-high);
  font-size: var(--fs-caption); line-height: 1.6; color: var(--l-text-dim); }
.scard__snip:last-child { margin-bottom: 0; }
mark.scard__hit { padding: 0 1px; border-radius: 3px; background: rgb(250 204 21 / 30%); color: var(--l-text); font-weight: 600; }
.scard__dots { color: var(--l-text-dim); }
.scard__more { margin: 0 12px 10px; color: var(--l-primary); font-size: var(--fs-caption); }

/* 命中区扩展(不改视觉):伪元素把可点区撑到 ≥36 桌面 / ≥44 移动 */
.src-scope, .src-chip, .search__order, .search__vt, .srow__dl, .src-bar__clear { position: relative; }
.src-scope::after, .src-chip::after, .search__order::after, .search__vt::after, .srow__dl::after, .src-bar__clear::after { content: ''; position: absolute; inset: -7px; border-radius: inherit; }

/* ==== 2026-12 全局搜索 v2:搜索工作台视觉 + 筛选/键盘/空态打磨 ==== */
.search--v2 { gap: var(--sp-4); max-width: var(--page-max-fluid); margin-inline: auto; }
.src-hero {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: var(--sp-3);
  padding: var(--sp-5);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-xl);
  background: var(--l-surface);
  background:
    radial-gradient(520px 220px at 8% -20%, color-mix(in srgb, var(--l-primary) 16%, transparent), transparent 70%),
    linear-gradient(155deg, var(--l-surface-high), var(--l-surface) 58%);
  overflow: hidden;
}
.src-hero .src-head { position: relative; z-index: 1; }
.src-head__crumb { display: inline-flex; align-items: center; gap: 6px; margin: 0; color: var(--l-primary); font-weight: 600; letter-spacing: .03em; }
.src-head__h1 { margin-top: 8px; }
.src-head__sub { max-width: 680px; line-height: 1.55; }
.src-head__stat { align-items: center; gap: var(--sp-2); padding-top: 4px; }
.src-stat {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 34px;
  padding: 0 12px;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-pill);
  background: var(--l-surface);
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
  white-space: nowrap;
}
.src-stat b { margin: 0; color: var(--l-text); font-size: var(--fs-md); font-variant-numeric: tabular-nums; }
.src-stat__dot { width: 7px; height: 7px; border-radius: var(--radius-pill); flex: none; }
.src-stat__dot--file { background: var(--l-primary); }
.src-stat__dot--doc { background: var(--l-amber); }

.search--v2 .src-bar {
  position: relative;
  z-index: 1;
  gap: 10px;
  padding: 7px 8px 7px 16px;
  border-radius: var(--radius-lg);
  background: var(--l-surface);
  box-shadow: var(--sh-1);
}
.search--v2 .src-bar:focus-within { box-shadow: var(--sh-ring-primary); }
.src-bar__in { height: 42px; }
.src-bar__in::-webkit-search-cancel-button { display: none; }
.src-bar__kbd {
  flex: none;
  display: inline-grid;
  place-items: center;
  min-width: 24px;
  height: 24px;
  padding: 0 6px;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-sm);
  background: var(--l-surface-high);
  color: var(--l-text-dim);
  font-family: ui-monospace, monospace;
  font-size: var(--fs-xs);
  line-height: 1;
}
.search--v2 .src-bar__clear {
  display: inline-grid;
  place-items: center;
  width: 30px;
  height: 30px;
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
  color: var(--l-text-dim);
  transition: background var(--dur-fast) var(--ease), color var(--dur-fast) var(--ease);
}
.search--v2 .src-bar__clear:hover { background: var(--l-primary); color: var(--l-on-primary); }
.search--v2 .src-bar__in { padding: 0 2px; }
.search--v2 .src-seg { padding: 3px; background: var(--l-surface-high); border: var(--stroke) solid var(--l-outline); }
.search--v2 .src-bar__go { height: 40px; padding: 0 20px; border-radius: var(--radius-md); }

.search--v2 .search__recent { padding: 2px 2px 0; }
.search--v2 .search__recent-label { display: inline-flex; align-items: center; gap: 5px; font-weight: 600; color: var(--l-text-dim); }
.search--v2 .search__recent-item {
  height: 28px;
  padding: 0 11px;
  border-radius: var(--radius-pill);
  background: var(--l-surface);
  transition: color var(--dur-fast) var(--ease), border-color var(--dur-fast) var(--ease), transform var(--dur-fast) var(--ease);
}
.search--v2 .search__recent-item:hover { color: var(--l-primary); border-color: var(--l-primary); transform: translateY(-1px); }
.search--v2 .search__recent-clear { margin-left: auto; }
.src-tips { display: flex; align-items: center; flex-wrap: wrap; gap: 12px; padding: 0 2px; font-size: var(--fs-xs); color: var(--l-text-dim); }
.src-tips > span { display: inline-flex; align-items: center; gap: 4px; }
.src-tips kbd {
  display: inline-grid;
  place-items: center;
  min-width: 20px;
  height: 20px;
  padding: 0 5px;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-sm);
  background: var(--l-surface);
  color: var(--l-text);
  font-family: ui-monospace, monospace;
  font-size: var(--fs-micro);
  line-height: 1;
}
.src-tips__auto { margin-left: auto; color: var(--l-text-dim); }

.search--v2 .search__filters {
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 8px 10px;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
  background: var(--l-surface);
}
.search__kinds { display: flex; align-items: center; flex-wrap: wrap; gap: 2px; min-width: 0; }
.search__kinds-sep { width: 1px; height: 18px; margin: 0 4px; background: var(--l-outline); flex: none; }
.search--v2 .src-kind {
  height: 30px;
  padding: 0 10px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  font-weight: 500;
  color: var(--l-text-dim);
  gap: 5px;
}
.search--v2 .src-kind em {
  font-style: normal;
  font-size: var(--fs-xs);
  font-variant-numeric: tabular-nums;
  padding: 1px 5px;
  border-radius: var(--radius-pill);
  background: var(--l-outline);
  background: var(--l-text);  background: color-mix(in srgb, var(--l-text) 10%, transparent);
  color: inherit;
}
.search--v2 .src-kind.ln-btn--primary { color: var(--l-on-primary); }
.search--v2 .search__right { gap: 8px; }

.search--v2 .search__sec {
  padding: 14px 16px 12px;
  border-radius: var(--radius-lg);
  border-color: var(--l-outline);
}
.search--v2 .search__sec-title {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  margin: 0 0 8px;
  padding-bottom: 10px;
  border-bottom: var(--stroke) solid var(--l-outline);
  color: var(--l-text);
  font-size: var(--fs-md);
  font-weight: 600;
}
.search--v2 .search__sec-title > span:first-child { display: inline-flex; align-items: center; gap: 7px; }
.search--v2 .search__sec-title > span:first-child :deep(.ln-ic) { color: var(--l-primary); }
.search--v2 .search__sec-count {
  padding: 2px 9px;
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
  color: var(--l-text-dim);
  font-size: var(--fs-caption);
  font-weight: 500;
  white-space: nowrap;
}
.search--v2 .srow {
  border: var(--stroke) solid transparent;
  transition: background var(--dur-fast) var(--ease), border-color var(--dur-fast) var(--ease), transform var(--dur-fast) var(--ease);
}
.search--v2 .srow:hover,
.search--v2 .srow--active {
  background: var(--l-surface-high);
  border-color: var(--l-outline);
  transform: translateX(2px);
}
.search--v2 .srow--active { border-color: var(--l-primary); }
.search--v2 .srow__ic,
.search--v2 .srow__thumb { border: var(--stroke) solid var(--l-outline); }
.search--v2 .srow__dl { width: 32px; height: 32px; transition: opacity var(--dur-fast) var(--ease), background var(--dur-fast) var(--ease); }
.search--v2 .srow--active .srow__dl { opacity: 1; }
.search--v2 .mcard { transition: border-color var(--dur-fast) var(--ease), transform var(--dur-fast) var(--ease); }
.search--v2 .mcard:hover,
.search--v2 .mcard--active { border-color: var(--l-primary); transform: translateY(-2px); }
.search--v2 .mcard__thumb { background: linear-gradient(150deg, var(--l-surface-high), var(--l-surface)); }
.search--v2 .scard {
  border-left: 3px solid var(--l-primary);
  transition: border-color var(--dur-fast) var(--ease), background var(--dur-fast) var(--ease);
}
.search--v2 .scard:hover { background: var(--l-surface-high); }
.search--v2 .scard__snip { line-height: 1.7; }
.search--v2 .scard__more { padding: 2px 0; }
mark.search__hit,
mark.scard__hit {
  background: var(--l-primary);
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 24%, transparent);
  color: var(--l-text);
  font-weight: 600;
}
.search--v2 .search__loading { padding: var(--sp-6) 0; }

@media (max-width: 900px) {
  .src-hero { padding: var(--sp-4); border-radius: var(--radius-lg); }
  .src-head { flex-direction: column; align-items: flex-start; }
  .src-head__stat { padding-top: 0; }
  .search--v2 .src-bar { flex-wrap: wrap; padding: 8px 10px 8px 12px; }
  .search--v2 .src-bar__ic { order: 0; }
  .search--v2 .src-bar__in { order: 1; flex: 1 1 160px; }
  .search--v2 .src-scopes { order: 4; width: 100%; margin-left: 0; justify-content: space-between; }
  .search--v2 .src-scope { flex: 1 1 0; }
  .search--v2 .src-bar__go { order: 3; height: 36px; padding: 0 14px; }
  .search--v2 .search__filters { align-items: stretch; flex-direction: column; }
  .search--v2 .search__right { width: 100%; margin-left: 0; flex-wrap: wrap; }
  .src-tips__auto { display: none; }
  .search--v2 .search__sec { padding: 12px 10px 10px; }
}
@media (max-width: 720px) {
  .src-head__h1 { font-size: var(--fs-xl); }
  .src-stat { height: 30px; padding: 0 9px; }
  .search--v2 .search__right { gap: 6px; }
}
</style>
