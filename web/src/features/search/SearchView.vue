<script setup lang="ts">
// 全局搜索:文件名(索引)+ 正文内容(命中片段高亮);范围与库可筛选。
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnChip from '@/components/ui/LnChip.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import LnSelect from '@/components/ui/LnSelect.vue'
import { search, searchContent, type ContentHit, type IndexHit } from '@/api/modules/media'
import { rawDownloadUrl, thumbUrl } from '@/api/modules/files'
import { useAppStore } from '@/stores/app'
import { usePlayerStore, useImageViewerStore } from '@/stores/player'
import { toast } from '@/stores/toast'
import { fileIcon, fileKind, fmtSize, fmtTime, type FileKind } from '@/lib/format'
import { isThumbableHit, parseViewMode, type SearchViewMode } from '@/lib/searchView'

const app = useAppStore()
const player = usePlayerStore()
const viewer = useImageViewerStore()
const router = useRouter()

type Scope = 'name' | 'dir' | 'content' | 'all'
const SCOPES: { key: Scope; label: string }[] = [
  { key: 'name', label: '文件名' },
  { key: 'dir', label: '文件夹' },
  { key: 'content', label: '内容' },
  { key: 'all', label: '全部' },
]

const q = ref('')
const scope = ref<Scope>('name')
const lib = ref('')
const nameHits = ref<IndexHit[]>([])
const contentHits = ref<ContentHit[]>([])
const busy = ref(false)
const done = ref(false)
const error = ref('')
const nameTotal = ref(0)
const contentTotal = ref(0)
/** 展开显示片段的正文命中 */
const expanded = ref(new Set<string>())

async function run() {
  const query = q.value.trim()
  if (!query || busy.value) return
  busy.value = true
  error.value = ''
  done.value = false
  nameHits.value = []
  contentHits.value = []
  nameTotal.value = 0
  contentTotal.value = 0
  expanded.value.clear()
  const tasks: Promise<void>[] = []
  if (scope.value !== 'content') {
    const type = scope.value === 'dir' ? 'dir' : scope.value === 'all' ? 'all' : 'file'
    tasks.push(
      search(query, lib.value, type).then((r) => {
        nameHits.value = r
        nameTotal.value = r.length
      }),
    )
  }
  if (scope.value === 'content' || scope.value === 'all') {
    tasks.push(
      searchContent(query, lib.value).then((r) => {
        contentHits.value = r.hits
        contentTotal.value = r.total
      }),
    )
  }
  const results = await Promise.allSettled(tasks)
  for (const r of results) {
    if (r.status === 'rejected') error.value = r.reason instanceof Error ? r.reason.message : '搜索失败'
  }
  busy.value = false
  done.value = true
}

/** 文件命中点开:目录跳转文件浏览,媒体直接播放/看图,其他类型提示下载。 */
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
  else toast('非媒体文件请在文件浏览或菜单中下载', 'info')
}

const isDirHit = (h: IndexHit) => h.kind === 'dir'

// ---------- 列表 / 网格展示 ----------
const viewMode = ref<SearchViewMode>(parseViewMode(localStorage.getItem('search.viewMode')))
const thumbFailed = ref(new Set<string>())
function setView(m: SearchViewMode) {
  viewMode.value = m
  try {
    localStorage.setItem('search.viewMode', m)
  } catch {
    /* 隐私模式下忽略 */
  }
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

/** 按 snippet 的 start/len 高亮命中词。 */
function renderSnippet(sn: { text: string; start: number; len: number }): { before: string; hit: string; after: string } {
  const runes = Array.from(sn.text)
  const before = runes.slice(0, sn.start).join('')
  const hit = runes.slice(sn.start, sn.start + sn.len).join('')
  const after = runes.slice(sn.start + sn.len).join('')
  return { before, hit, after }
}

function downloadHit(h: IndexHit) {
  toast(`已开始下载:${h.name}`, 'info')
  location.href = rawDownloadUrl(h.path)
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
const empty = computed(() => done.value && !busy.value && nameHits.value.length === 0 && contentHits.value.length === 0)
const nameScopeLabel = computed(() => (scope.value === 'dir' ? '文件夹' : scope.value === 'all' ? '文件与文件夹' : '文件名'))
</script>

<template>
  <div class="search">
    <div class="search__bar">
      <LnInput v-model="q" placeholder="搜索文件名、文件夹或正文内容…" @enter="run" />
      <LnBtn variant="primary" :loading="busy" @click="run">搜索</LnBtn>
    </div>

    <div class="search__filters">
      <LnChip v-for="s in SCOPES" :key="s.key" :active="scope === s.key" clickable @click="scope = s.key">
        {{ s.label }}
      </LnChip>
      <div class="search__right">
        <div class="search__viewtoggle">
          <button class="search__vt" :class="{ on: viewMode === 'list' }" type="button" title="列表" @click="setView('list')">
            <LnIcon name="list" :size="16" />
          </button>
          <button class="search__vt" :class="{ on: viewMode === 'grid' }" type="button" title="网格" @click="setView('grid')">
            <LnIcon name="grid" :size="16" />
          </button>
        </div>
        <LnSelect v-model="lib" class="search__lib" :options="libOptions" title="限定存储库" />
      </div>
    </div>

    <div v-if="error" class="search__error">{{ error }}</div>

    <LnSpinner v-if="busy" class="search__loading" />

    <LnEmptyState
      v-else-if="empty"
      icon="search"
      :title="q ? '没有找到匹配结果' : '输入关键词开始搜索'"
      hint="文件名走索引即时返回;正文内容支持 txt/md/docx/xlsx/pptx 等格式"
    />

    <template v-else>
      <!-- 文件名 / 文件夹命中 -->
      <section v-if="nameHits.length > 0" class="search__sec">
        <h2 class="search__sec-title">{{ nameScopeLabel }} · {{ nameTotal }} 个结果</h2>
        <!-- 列表 -->
        <div v-if="viewMode === 'list'" class="search__rows">
          <div v-for="h in nameHits" :key="h.path" class="srow" @click="openHit(h)">
            <span v-if="listThumb(h)" class="srow__thumb"><img :src="listThumb(h)" loading="lazy" alt="" @error="failThumb('l:' + h.path)"></span>
            <span v-else class="srow__ic"><LnIcon :name="fileIcon(h.name, isDirHit(h))" :size="17" /></span>
            <span class="srow__name" :title="h.path">{{ h.name }}</span>
            <span class="srow__meta">{{ hitMeta(h) }}</span>
            <button v-if="!isDirHit(h)" class="srow__dl" type="button" title="下载" @click.stop="downloadHit(h)">
              <LnIcon name="download" :size="15" />
            </button>
          </div>
        </div>
        <!-- 网格 -->
        <div v-else class="search__grid">
          <div v-for="h in nameHits" :key="h.path" class="mcard" @click="openHit(h)">
            <div class="mcard__thumb">
              <img v-if="gridThumb(h)" :src="gridThumb(h)" loading="lazy" alt="" @error="failThumb('g:' + h.path)">
              <LnIcon v-else :name="gridIcon(h)" :size="28" />
              <span v-if="isPlayableHit(h)" class="mcard__play"><LnIcon name="play" :size="20" /></span>
            </div>
            <div class="mcard__label">
              <span class="mcard__name" :title="h.path">{{ h.name }}</span>
              <span class="mcard__meta">{{ hitMeta(h) }}</span>
            </div>
          </div>
        </div>
      </section>

      <!-- 正文命中 -->
      <section v-if="contentHits.length > 0" class="search__sec">
        <h2 class="search__sec-title">正文内容 · {{ contentTotal }} 个文件</h2>
        <div class="search__cards">
          <div v-for="h in contentHits" :key="h.path" class="scard">
            <button class="scard__head" type="button" @click="openHit(h)">
              <span class="srow__ic"><LnIcon :name="fileIcon(h.name, false)" :size="16" /></span>
              <span class="srow__name">{{ h.name }}</span>
              <span class="srow__meta">{{ libName(h.libId) }} · {{ fmtTime(h.modTime) }}</span>
            </button>
            <div class="scard__snips" :class="{ 'scard__snips--open': expanded.has(h.path) }">
              <p v-for="(sn, i) in h.snippets" :key="i" class="scard__snip">
                <span class="scard__dots">…</span>{{ renderSnippet(sn).before }}<mark class="scard__hit">{{ renderSnippet(sn).hit }}</mark>{{ renderSnippet(sn).after }}<span class="scard__dots">…</span>
              </p>
            </div>
            <button v-if="h.snippets.length > 2" class="scard__more" type="button" @click="toggleExpand(h.path)">
              {{ expanded.has(h.path) ? '收起' : `展开全部 ${h.snippets.length} 处命中` }}
            </button>
          </div>
        </div>
      </section>
    </template>
  </div>
</template>

<style scoped>
.search {
  display: flex;
  flex-direction: column;
  gap: var(--sp-3);
}
.search__bar {
  display: flex;
  gap: var(--sp-2);
  align-items: stretch;
}
.search__bar > :first-child { flex: 1; }

.search__filters {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  flex-wrap: wrap;
}
.search__right { display: flex; align-items: center; gap: var(--sp-2); margin-left: auto; }
.search__lib { margin-left: 0; }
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
.search__error {
  font-size: var(--fs-sm);
  color: var(--l-danger);
}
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
  min-height: 46px;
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
  text-shadow: 0 2px 8px rgba(0, 0, 0, 0.6);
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
  background: color-mix(in srgb, var(--l-primary) 25%, transparent);
  color: var(--l-text);
  border-radius: 3px;
  padding: 0 2px;
}
.scard__more {
  align-self: flex-start;
  font-size: var(--fs-caption);
  color: var(--l-primary);
}
</style>
