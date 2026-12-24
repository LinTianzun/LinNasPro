<script setup lang="ts">
// 小说阅读空间(Web):媒体库文档页的独立书架入口。
// 汇总本机阅读进度 / 多书签 / 书单,支持继续阅读、搜索、筛选、按书单查看并打开文档。
import { computed, ref, watch } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnModal from '@/components/ui/LnModal.vue'
import { lsGet } from '@/lib/safeStorage'
import { fmtSize, fmtTime } from '@/lib/format'
import {
  bookmarksForDoc,
  bootstrapBookLists,
  DOC_LISTS_KEY,
  DOC_SHELF_LEGACY_KEY,
  type DocBookList,
  type DocBookmark,
} from './docBookLists'

export interface ShelfRow { path: string; name: string; size?: number; modTime?: number }

const props = defineProps<{ modelValue: boolean; rows: ShelfRow[] }>()
const emit = defineEmits<{
  'update:modelValue': [v: boolean]
  open: [row: ShelfRow]
}>()

type Progress = { page?: number; pct?: number; at?: number }
const PROGRESS_KEY = 'linnas.doc.progress.v1'
const BM_V3 = 'linnas.doc.bookmarks.v3'
const BM_V2 = 'linnas.doc.bookmarks.v2'
const BM_V1 = 'linnas.doc.bookmarks.v1'

function readJson<T>(key: string, fallback: T): T {
  try {
    const v = JSON.parse(lsGet(key, JSON.stringify(fallback)))
    return v ?? fallback
  } catch {
    return fallback
  }
}
const num = (v: unknown) => {
  const n = Number(v)
  return Number.isFinite(n) ? n : 0
}

const progress = ref<Record<string, Progress>>({})
const bookmarks = ref<DocBookmark[]>([])
const lists = ref<DocBookList[]>([])
const query = ref('')
const filter = ref<'all' | 'reading' | 'bookmarked'>('all')
const sortBy = ref<'recent' | 'name'>('recent')
const activeListId = ref<string | null>(null)

function loadAll() {
  const p = readJson<Record<string, Progress>>(PROGRESS_KEY, {})
  progress.value = p && typeof p === 'object' && !Array.isArray(p) ? p : {}
  const rawBm = readJson<unknown[]>(BM_V3, [])
  const v3 = Array.isArray(rawBm) ? rawBm : []
  const raw = v3.length ? v3 : readJson<unknown[]>(BM_V2, [])
  const seen = new Set<string>()
  const out: DocBookmark[] = []
  for (const it of Array.isArray(raw) ? raw : []) {
    if (!it || typeof it !== 'object') continue
    const b = it as Partial<DocBookmark>
    if (typeof b.path !== 'string' || !b.path) continue
    const id = typeof b.id === 'string' && b.id ? b.id : `legacy-${b.path}-${num(b.page)}-${num(b.at)}`
    if (seen.has(id)) continue
    seen.add(id)
    out.push({
      id,
      path: b.path,
      name: typeof b.name === 'string' && b.name ? b.name : (b.path.split('/').pop() || b.path),
      page: Math.max(1, Math.floor(num(b.page)) || 1),
      pct: Math.max(0, Math.min(100, Math.floor(num(b.pct)))),
      at: num(b.at),
    })
  }
  if (!out.length) {
    const legacy = readJson<unknown[]>(BM_V1, [])
    for (const x of Array.isArray(legacy) ? legacy : []) {
      if (typeof x === 'string' && x) out.push({ id: `legacy-${x}`, path: x, name: x.split('/').pop() || x, page: 1, pct: 0, at: 0 })
    }
  }
  bookmarks.value = out
  const rawLists = readJson<unknown[]>(DOC_LISTS_KEY, [])
  lists.value = bootstrapBookLists(Array.isArray(rawLists) ? rawLists : [], readJson<unknown[]>(DOC_SHELF_LEGACY_KEY, []))
}
watch(() => props.modelValue, (open) => { if (open) loadAll() }, { immediate: true })

interface ShelfDoc {
  row: ShelfRow
  pct: number
  page: number
  at: number
  bmCount: number
  inList: boolean
  ext: string
}
const extOf = (name: string) => (name.split('.').pop() || '').toLowerCase()

const allDocs = computed<ShelfDoc[]>(() => {
  const active = activeListId.value ? lists.value.find((l) => l.id === activeListId.value) : null
  const allowed = active ? new Set(active.items.map((x) => x.path)) : null
  return props.rows.map((row) => {
    const p = progress.value[row.path]
    const bms = bookmarksForDoc(bookmarks.value, row.path)
    const rawPct = Math.max(0, Math.min(100, Math.floor(num(p?.pct))))
    const page = Math.max(0, Math.floor(num(p?.page)))
    return {
      row,
      pct: rawPct,
      page,
      at: num(p?.at),
      bmCount: bms.length,
      inList: lists.value.some((l) => l.items.some((x) => x.path === row.path)),
      ext: extOf(row.name),
    }
  }).filter((d) => !allowed || allowed.has(d.row.path))
})

const activeList = computed(() => lists.value.find((l) => l.id === activeListId.value) || null)

const filtered = computed(() => {
  const kw = query.value.trim().toLowerCase()
  const arr = allDocs.value.filter((d) => {
    if (kw && !d.row.name.toLowerCase().includes(kw) && !d.row.path.toLowerCase().includes(kw)) return false
    if (filter.value === 'reading' && d.pct <= 0) return false
    if (filter.value === 'bookmarked' && d.bmCount <= 0) return false
    return true
  })
  if (sortBy.value === 'name') return [...arr].sort((a, b) => a.row.name.localeCompare(b.row.name, 'zh-CN'))
  return [...arr].sort((a, b) => b.at - a.at || a.row.name.localeCompare(b.row.name, 'zh-CN'))
})

const continueDoc = computed<ShelfDoc | null>(() => {
  const list = allDocs.value.filter((d) => d.at > 0 && d.pct < 100)
  return list.sort((a, b) => b.at - a.at)[0] || null
})
const readingCount = computed(() => allDocs.value.filter((d) => d.pct > 0 && d.pct < 100).length)
const bookmarkCount = computed(() => allDocs.value.reduce((n, d) => n + d.bmCount, 0))

function openDoc(row: ShelfRow) {
  emit('open', row)
  emit('update:modelValue', false)
}
function toggleList(id: string) {
  activeListId.value = activeListId.value === id ? null : id
}
function pctText(d: ShelfDoc): string {
  if (d.at <= 0 && d.pct <= 0) return '未开始阅读'
  if (d.pct >= 100) return '已读完'
  return d.pct > 0 ? `已读 ${d.pct}%` : `读到第 ${d.page || 1} 页`
}
</script>

<template>
  <LnModal :model-value="modelValue" title="小说阅读空间" width="880px" @update:model-value="emit('update:modelValue', $event)">
    <div class="ds" data-testid="doc-shelf">
      <div v-if="continueDoc" class="ds__hero">
        <div class="ds__hero-main">
          <span class="ds__hero-tag">继续阅读</span>
          <b :title="continueDoc.row.name">{{ continueDoc.row.name }}</b>
          <small>{{ pctText(continueDoc) }} · 最近阅读 {{ fmtTime(continueDoc.at) }}</small>
          <div class="ds__bar"><i :style="{ width: `${continueDoc.pct}%` }" /></div>
        </div>
        <LnBtn variant="primary" size="sm" icon="play" @click="openDoc(continueDoc.row)">继续阅读</LnBtn>
      </div>

      <div class="ds__stats">
        <span><b>{{ allDocs.length }}</b> 篇文档</span>
        <span><b>{{ readingCount }}</b> 本在读</span>
        <span><b>{{ bookmarkCount }}</b> 个书签</span>
        <span><b>{{ lists.length }}</b> 个书单</span>
      </div>

      <div class="ds__tools">
        <input v-model="query" class="ds__search" placeholder="搜索书名 / 路径…">
        <div class="ds__chips">
          <LnBtn size="sm" :variant="filter === 'all' ? 'primary' : 'ghost'" @click="filter = 'all'">全部</LnBtn>
          <LnBtn size="sm" :variant="filter === 'reading' ? 'primary' : 'ghost'" @click="filter = 'reading'">在读</LnBtn>
          <LnBtn size="sm" :variant="filter === 'bookmarked' ? 'primary' : 'ghost'" @click="filter = 'bookmarked'">有书签</LnBtn>
        </div>
        <LnBtn size="sm" variant="ghost" icon="sort-desc" :title="sortBy === 'recent' ? '按最近阅读排序' : '按名称排序'" @click="sortBy = sortBy === 'recent' ? 'name' : 'recent'">
          {{ sortBy === 'recent' ? '最近阅读' : '名称' }}
        </LnBtn>
      </div>

      <div v-if="lists.length" class="ds__lists">
        <span class="ds__lists-label">书单</span>
        <button type="button" class="ds__listchip" :class="{ on: !activeListId }" @click="activeListId = null">全部书单</button>
        <button v-for="l in lists" :key="l.id" type="button" class="ds__listchip" :class="{ on: activeListId === l.id }" :title="l.name" @click="toggleList(l.id)">
          {{ l.name }} <small>{{ l.items.length }}</small>
        </button>
      </div>

      <div v-if="filtered.length" class="ds__grid">
        <button v-for="d in filtered" :key="d.row.path" type="button" class="ds__card" :title="d.row.path" @click="openDoc(d.row)">
          <span class="ds__cover" :class="`ds__cover--${d.ext || 'doc'}`">
            <LnIcon name="file" :size="20" />
            <small>{{ (d.ext || 'DOC').toUpperCase() }}</small>
          </span>
          <span class="ds__info">
            <b>{{ d.row.name }}</b>
            <small>{{ pctText(d) }}<template v-if="d.bmCount"> · ★ {{ d.bmCount }}</template></small>
            <span class="ds__bar ds__bar--sm"><i :style="{ width: `${d.pct}%` }" /></span>
            <small class="ds__sub">{{ d.row.size ? fmtSize(d.row.size) : '' }}<template v-if="d.at"> · {{ fmtTime(d.at) }}</template></small>
          </span>
        </button>
      </div>
      <p v-else class="ds__empty">
        {{ activeList ? `书单「${activeList.name}」里还没有文档，在阅读器顶部点「书单」加入。` : (props.rows.length ? '当前筛选下没有文档。' : '媒体库里还没有文档，上传 TXT / EPUB / PDF 后会出现在这里。') }}
      </p>
    </div>
    <template #footer>
      <LnBtn variant="ghost" @click="emit('update:modelValue', false)">关闭</LnBtn>
    </template>
  </LnModal>
</template>

<style scoped>
.ds { display: flex; flex-direction: column; gap: 12px; max-height: 68vh; overflow: auto; padding-right: 2px; }
.ds__hero { display: flex; align-items: center; gap: 16px; padding: 14px 16px; border-radius: var(--radius-lg); border: var(--stroke) solid var(--l-outline); border: var(--stroke) solid color-mix(in srgb, var(--l-primary) 28%, var(--l-outline)); background: var(--l-surface); background: linear-gradient(120deg, color-mix(in srgb, var(--l-primary) 13%, var(--l-surface)), var(--l-surface) 72%); }
.ds__hero-main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 5px; }
.ds__hero-tag { align-self: flex-start; padding: 2px 8px; border-radius: var(--radius-pill); background: var(--l-primary); color: #fff; font-size: var(--fs-micro); }
.ds__hero b { font-size: var(--fs-md); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.ds__hero small { font-size: var(--fs-xs); color: var(--l-text-dim); }
.ds__bar { height: 5px; border-radius: var(--radius-pill); background: var(--l-surface-high); overflow: hidden; }
.ds__bar i { display: block; height: 100%; border-radius: inherit; background: var(--l-primary); transition: width var(--dur-fast) var(--ease); }
.ds__bar--sm { height: 4px; }
.ds__stats { display: flex; flex-wrap: wrap; gap: 8px; }
.ds__stats span { padding: 4px 10px; border-radius: var(--radius-pill); border: var(--stroke) solid var(--l-outline); background: var(--l-surface-high); font-size: var(--fs-xs); color: var(--l-text-dim); }
.ds__stats b { color: var(--l-text); }
.ds__tools { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; }
.ds__search { flex: 1 1 180px; min-width: 140px; height: 32px; padding: 0 10px; border-radius: var(--radius-sm); border: var(--stroke) solid var(--l-outline); background: var(--l-surface); color: var(--l-text); font-size: var(--fs-sm); }
.ds__chips { display: flex; gap: 4px; }
.ds__lists { display: flex; align-items: center; flex-wrap: wrap; gap: 6px; }
.ds__lists-label { font-size: var(--fs-xs); color: var(--l-text-dim); }
.ds__listchip { max-width: 180px; padding: 4px 10px; border-radius: var(--radius-pill); border: var(--stroke) solid var(--l-outline); background: var(--l-surface); color: var(--l-text); font-size: var(--fs-xs); cursor: pointer; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; transition: background var(--dur-fast) var(--ease), border-color var(--dur-fast) var(--ease); }
.ds__listchip:hover { background: var(--l-surface-high); }
.ds__listchip.on { border-color: var(--l-primary); background: var(--l-surface-high); background: color-mix(in srgb, var(--l-primary) 12%, var(--l-surface)); color: var(--l-primary); }
.ds__listchip small { opacity: .7; margin-left: 2px; }
.ds__grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(240px, 1fr)); gap: 10px; }
.ds__card { display: flex; align-items: stretch; gap: 10px; padding: 10px; text-align: left; border-radius: var(--radius-lg); border: var(--stroke) solid var(--l-outline); background: var(--l-surface); color: var(--l-text); cursor: pointer; transition: border-color var(--dur-fast) var(--ease), background var(--dur-fast) var(--ease), transform var(--dur-fast) var(--ease); }
.ds__card:hover { border-color: var(--l-primary); border-color: color-mix(in srgb, var(--l-primary) 45%, var(--l-outline)); background: var(--l-surface-high); transform: translateY(-1px); }
.ds__cover { flex: none; width: 46px; min-height: 62px; display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 4px; border-radius: var(--radius-md); background: var(--l-surface-high); background: color-mix(in srgb, var(--l-primary) 12%, var(--l-surface-high)); color: var(--l-primary); }
.ds__cover small { font-size: var(--fs-micro); font-weight: 700; letter-spacing: .04em; }
.ds__info { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 4px; }
.ds__info b { font-size: var(--fs-sm); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.ds__info small { font-size: var(--fs-micro); color: var(--l-text-dim); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.ds__sub { opacity: .82; }
.ds__empty { margin: 0; padding: 28px 12px; text-align: center; font-size: var(--fs-sm); color: var(--l-text-dim); }
</style>