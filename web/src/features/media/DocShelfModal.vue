<script setup lang="ts">
// 小说阅读空间(Web):媒体库文档页的独立书架入口。
// 汇总本机阅读进度 / 多书签 / 书单,支持继续阅读、搜索、筛选、完整书单管理(新建/重命名/删除/加移除文档)、
// 书单与书签导出(JSON / Markdown)和导入合并,并跨设备同步。
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnModal from '@/components/ui/LnModal.vue'
import { lsGet, lsSet } from '@/lib/safeStorage'
import { fmtSize, fmtTime } from '@/lib/format'
import { askConfirm } from '@/lib/confirm'
import { toast } from '@/stores/toast'
import { docProgressList, mediaList, type DocProgress } from '@/api/modules/media'
import {
  addDocToList as addDocToListModel,
  bookmarksForDoc,
  createBookList,
  deleteBookList,
  DOC_BOOKLIST_MAX,
  DOC_BOOKLIST_NAME_MAX,
  removeDocFromList,
  renameBookList,
  type DocBookList,
  type DocBookmark,
  type DocListEntry,
} from './docBookLists'
import {
  applyImportedSaved,
  loadActiveBookLists,
  loadActiveBookmarks,
  notifySavedChanged,
  onSavedChanged,
  recordListTombstone,
  saveActiveBookLists,
  syncDocSaved,
} from './docSavedSync'
import {
  booklistsToMarkdown,
  downloadTextFile,
  exportFileName,
  parseSavedImport,
  savedExportJson,
} from './docExport'

export interface ShelfRow { path: string; name: string; size?: number; modTime?: number }

const props = defineProps<{ modelValue: boolean; rows: ShelfRow[] }>()
const emit = defineEmits<{
  'update:modelValue': [v: boolean]
  open: [row: ShelfRow]
}>()

type Progress = { page?: number; pct?: number; at?: number; platform?: string }
const PROGRESS_KEY = 'linnas.doc.progress.v1'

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
// 书单管理面板(书架内嵌,不做独立整页)
const manageOpen = ref(false)
const mgrListId = ref<string | null>(null)
const newListName = ref('')
const renameId = ref<string | null>(null)
const renameName = ref('')
const mgrQuery = ref('')
const importInput = ref<HTMLInputElement | null>(null)
// 媒体库当前只加载了当前类型的第一页(100 条),书架必须拉全量文档,否则书单 / 进度 /
// 继续阅读在藏书较多时都会漏书;失败时回退到媒体库已加载的 rows。
const allRows = ref<ShelfRow[]>([])
const allRowsLoaded = ref(false)
const shelfSyncing = ref(false)
let shelfSeq = 0

function loadAll() {
  const p = readJson<Record<string, Progress>>(PROGRESS_KEY, {})
  progress.value = p && typeof p === 'object' && !Array.isArray(p) ? p : {}
  bookmarks.value = loadActiveBookmarks()
  lists.value = loadActiveBookLists()
  if (mgrListId.value && !lists.value.some((l) => l.id === mgrListId.value)) mgrListId.value = lists.value[0]?.id ?? null
  if (activeListId.value && !lists.value.some((l) => l.id === activeListId.value)) activeListId.value = null
}

/** 合并服务端阅读进度(与 DocReader 同一 LWW 规则:只接受 at 更新的记录),并落回本机缓存。 */
function mergeRemoteProgress(items: DocProgress[]): boolean {
  let changed = false
  for (const it of items) {
    if (!it || typeof it.vpath !== 'string' || !it.vpath) continue
    const at = num(it.at)
    const local = progress.value[it.vpath]
    if (at <= num(local?.at)) continue
    progress.value[it.vpath] = {
      page: Math.max(0, Math.floor(num(it.page))),
      pct: Math.max(0, Math.min(100, Math.floor(num(it.pct)))),
      at,
      platform: it.platform || '',
    }
    changed = true
  }
  if (changed) {
    const keys = Object.keys(progress.value)
    if (keys.length > 200) {
      keys.sort((a, b) => num(progress.value[b]?.at) - num(progress.value[a]?.at))
      for (const k of keys.slice(200)) delete progress.value[k]
    }
    try { lsSet(PROGRESS_KEY, JSON.stringify(progress.value)) } catch { /* 存储不可用时仅本次会话展示 */ }
  }
  return changed
}

/** 分页拉取全部文档(上限 5000,与 Android 书架一致),避免书架只看到媒体库第一页。 */
async function fetchAllDocRows(): Promise<ShelfRow[] | null> {
  const out: ShelfRow[] = []
  for (let offset = 0; out.length < 5000; ) {
    const batch = await mediaList('doc', { offset, limit: 500 })
    const rows = (batch || []).map((h) => ({ path: h.path, name: h.name, size: h.size, modTime: h.modTime }))
    out.push(...rows)
    if (rows.length < 500) break
    offset += rows.length
  }
  return out
}

async function refreshFromServer(seq: number) {
  shelfSyncing.value = true
  try {
    const [docsRes, progressRes] = await Promise.allSettled([
      fetchAllDocRows(),
      docProgressList(),
      syncDocSaved(),
    ])
    if (seq !== shelfSeq || !props.modelValue) return
    if (docsRes.status === 'fulfilled' && docsRes.value) {
      allRows.value = docsRes.value
      allRowsLoaded.value = true
    }
    if (progressRes.status === 'fulfilled') mergeRemoteProgress(progressRes.value?.items || [])
    loadAll()
  } finally {
    if (seq === shelfSeq) shelfSyncing.value = false
  }
}
let offSavedChanged: (() => void) | undefined
onMounted(() => {
  offSavedChanged = onSavedChanged(() => { if (props.modelValue) loadAll() })
})
onBeforeUnmount(() => {
  offSavedChanged?.()
  offSavedChanged = undefined
})
watch(() => props.modelValue, (open) => {
  if (!open) return
  loadAll()
  // 打开小说阅读空间时拉取其它设备同步的书签 / 书单 / 阅读进度,并补全文档列表。
  const seq = ++shelfSeq
  void refreshFromServer(seq)
}, { immediate: true })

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

const sourceRows = computed(() => (allRowsLoaded.value ? allRows.value : props.rows))

const allDocsUnfiltered = computed<ShelfDoc[]>(() =>
  sourceRows.value.map((row) => {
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
  }),
)

const allDocs = computed<ShelfDoc[]>(() => {
  const active = activeListId.value ? lists.value.find((l) => l.id === activeListId.value) : null
  const allowed = active ? new Set(active.items.map((x) => x.path)) : null
  return allDocsUnfiltered.value.filter((d) => !allowed || allowed.has(d.row.path))
})

const activeList = computed(() => lists.value.find((l) => l.id === activeListId.value) || null)
const mgrList = computed(() => lists.value.find((l) => l.id === mgrListId.value) || null)

/** 管理面板:当前书单里尚未加入的文档(按搜索词过滤,最多显示 80 条,避免大库铺满 DOM)。 */
const mgrCandidates = computed(() => {
  const inList = new Set((mgrList.value?.items || []).map((x) => x.path))
  const kw = mgrQuery.value.trim().toLowerCase()
  return allDocsUnfiltered.value
    .filter((d) => !inList.has(d.row.path) && (!kw || d.row.name.toLowerCase().includes(kw) || d.row.path.toLowerCase().includes(kw)))
    .slice(0, 80)
})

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
function readText(pct: number, page: number): string {
  if (pct <= 0 && page <= 0) return '未开始阅读'
  if (pct >= 100) return '已读完'
  return pct > 0 ? `已读 ${pct}%` : `读到第 ${page || 1} 页`
}
function pctText(d: ShelfDoc): string {
  if (d.at <= 0 && d.pct <= 0) return '未开始阅读'
  return readText(d.pct, d.page)
}

// ---- 书单管理 ----
function persistLists(next: DocBookList[]) {
  lists.value = next
  saveActiveBookLists(next)
  // 通知阅读器 / 其它订阅方刷新,并防抖回推服务端(与阅读器内改动同一同步链路)。
  notifySavedChanged()
  if (mgrListId.value && !next.some((l) => l.id === mgrListId.value)) mgrListId.value = next[0]?.id ?? null
  if (activeListId.value && !next.some((l) => l.id === activeListId.value)) activeListId.value = null
}

function toggleManage() {
  manageOpen.value = !manageOpen.value
  if (manageOpen.value && !mgrListId.value) mgrListId.value = activeListId.value || lists.value[0]?.id || null
}
function pickMgrList(id: string) {
  if (mgrListId.value === id) return
  mgrListId.value = id
  mgrQuery.value = ''
}

function createListFromShelf() {
  const res = createBookList(lists.value, newListName.value, Date.now())
  if (!res) {
    toast(
      lists.value.length >= DOC_BOOKLIST_MAX
        ? `最多创建 ${DOC_BOOKLIST_MAX} 个书单`
        : '请输入不为空且不重名的书单名称',
      'info',
    )
    return
  }
  persistLists(res.lists)
  mgrListId.value = res.list.id
  mgrQuery.value = ''
  newListName.value = ''
  toast(`已创建书单「${res.list.name}」`, 'ok')
}

function startRename(l: DocBookList) {
  renameId.value = l.id
  renameName.value = l.name
  mgrListId.value = l.id
}
function cancelRename() {
  renameId.value = null
  renameName.value = ''
}
function commitRename() {
  const id = renameId.value
  if (!id) return
  const next = renameBookList(lists.value, id, renameName.value, Date.now())
  if (!next) {
    const cur = lists.value.find((l) => l.id === id)
    if (cur && renameName.value.trim() === cur.name) {
      cancelRename()
      return
    }
    toast('名称不能为空且不能与已有书单重名', 'info')
    return
  }
  persistLists(next)
  const name = next.find((l) => l.id === id)?.name || ''
  cancelRename()
  toast(`已重命名为「${name}」`, 'ok')
}

async function confirmDeleteList(l: DocBookList) {
  const ok = await askConfirm({
    title: `删除书单「${l.name}」？`,
    text: '书单内的文档不会被删除，阅读进度与书签也不受影响。',
    confirmText: '删除书单',
  })
  if (!ok) return
  recordListTombstone(l, l.id)
  persistLists(deleteBookList(lists.value, l.id))
  if (renameId.value === l.id) cancelRename()
  toast(`已删除书单「${l.name}」`, 'ok')
}

function addDocToMgrList(listId: string, d: ShelfDoc) {
  const entry: DocListEntry = {
    path: d.row.path,
    name: d.row.name,
    size: d.row.size || 0,
    modTime: d.row.modTime || 0,
    page: d.page,
    pct: d.pct,
    at: Date.now(),
  }
  const next = addDocToListModel(lists.value, listId, entry, Date.now())
  persistLists(next)
  const name = next.find((l) => l.id === listId)?.name || '书单'
  toast(`已加入「${name}」`, 'ok')
}

function removeDocFromMgrList(listId: string, path: string) {
  const name = lists.value.find((l) => l.id === listId)?.name || '书单'
  persistLists(removeDocFromList(lists.value, listId, path, Date.now()))
  toast(`已从「${name}」移出`, 'ok')
}

// ---- 导出 / 导入 ----
function exportJson() {
  const text = savedExportJson(lists.value, bookmarks.value, Date.now())
  downloadTextFile(exportFileName('json', Date.now()), text, 'application/json;charset=utf-8')
  toast(`已导出 ${lists.value.length} 个书单、${bookmarks.value.length} 个书签（JSON）`, 'ok')
}
function exportMarkdown() {
  const md = booklistsToMarkdown(lists.value, bookmarks.value, Date.now())
  downloadTextFile(exportFileName('md', Date.now()), md, 'text/markdown;charset=utf-8')
  toast('已导出书单 Markdown', 'ok')
}
function pickImport() {
  importInput.value?.click()
}
async function onImportFile(e: Event) {
  const input = e.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return
  try {
    const text = await file.text()
    const raw = parseSavedImport(text)
    if (!raw) {
      toast('导入失败：不是有效的书单 JSON 文件', 'info')
      return
    }
    const res = applyImportedSaved(raw)
    if (!res.ok) {
      toast('导入文件里没有可合并的书单或书签', 'info')
      return
    }
    loadAll()
    toast(`导入合并完成：共 ${res.lists} 个书单、${res.bookmarks} 个书签`, 'ok')
  } catch {
    toast('导入失败：文件无法读取', 'info')
  }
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
        <span v-if="shelfSyncing">同步中…</span>
      </div>

      <div class="ds__tools">
        <input v-model="query" class="ds__search" type="search" aria-label="搜索书架文档" placeholder="搜索书名 / 路径…">
        <div class="ds__chips">
          <LnBtn size="sm" :variant="filter === 'all' ? 'primary' : 'ghost'" @click="filter = 'all'">全部</LnBtn>
          <LnBtn size="sm" :variant="filter === 'reading' ? 'primary' : 'ghost'" @click="filter = 'reading'">在读</LnBtn>
          <LnBtn size="sm" :variant="filter === 'bookmarked' ? 'primary' : 'ghost'" @click="filter = 'bookmarked'">有书签</LnBtn>
        </div>
        <LnBtn size="sm" variant="ghost" icon="sort-desc" :title="sortBy === 'recent' ? '按最近阅读排序' : '按名称排序'" @click="sortBy = sortBy === 'recent' ? 'name' : 'recent'">
          {{ sortBy === 'recent' ? '最近阅读' : '名称' }}
        </LnBtn>
      </div>

      <div class="ds__lists">
        <span class="ds__lists-label">书单</span>
        <button v-if="lists.length" type="button" class="ds__listchip" :class="{ on: !activeListId }" @click="activeListId = null">全部书单</button>
        <button v-for="l in lists" :key="l.id" type="button" class="ds__listchip" :class="{ on: activeListId === l.id }" :title="l.name" @click="toggleList(l.id)">
          {{ l.name }} <small>{{ l.items.length }}</small>
        </button>
        <LnBtn size="sm" variant="ghost" icon="edit" data-testid="doc-shelf-manage" @click="toggleManage">
          {{ manageOpen ? '收起管理' : '管理书单' }}
        </LnBtn>
      </div>

      <section v-if="manageOpen" class="ds__mgr" data-testid="doc-shelf-manager">
        <div class="ds__mgr-col">
          <div class="ds__mgr-head">
            <b>书单管理</b>
            <small>{{ lists.length }} / {{ DOC_BOOKLIST_MAX }}</small>
          </div>
          <div class="ds__mgr-create">
            <input
              v-model="newListName"
              class="ds__search"
              data-testid="doc-shelf-newlist"
              :maxlength="DOC_BOOKLIST_NAME_MAX"
              placeholder="新建书单名称…"
              @keyup.enter="createListFromShelf"
            >
            <LnBtn variant="primary" size="sm" icon="plus" data-testid="doc-shelf-create" :disabled="!newListName.trim()" @click="createListFromShelf">新建</LnBtn>
          </div>
          <div class="ds__mgr-list">
            <div v-for="l in lists" :key="l.id" class="ds__mgr-lrow" :class="{ on: mgrListId === l.id }">
              <template v-if="renameId === l.id">
                <input
                  v-model="renameName"
                  class="ds__search ds__rename"
                  data-testid="doc-shelf-rename-input"
                  :maxlength="DOC_BOOKLIST_NAME_MAX"
                  @keyup.enter="commitRename"
                  @keyup.esc="cancelRename"
                >
                <LnBtn size="sm" variant="primary" icon="check" data-testid="doc-shelf-rename-save" @click="commitRename">保存</LnBtn>
                <LnBtn size="sm" variant="ghost" icon="x" title="取消重命名" @click="cancelRename" />
              </template>
              <template v-else>
                <LnBtn
                  size="sm"
                  :variant="mgrListId === l.id ? 'primary' : 'ghost'"
                  class="ds__mgr-lpick"
                  :title="l.name"
                  data-testid="doc-shelf-pick"
                  @click="pickMgrList(l.id)"
                >{{ l.name }} <small>{{ l.items.length }}</small></LnBtn>
                <LnBtn size="sm" variant="ghost" icon="edit" title="重命名" data-testid="doc-shelf-rename" @click="startRename(l)" />
                <LnBtn size="sm" variant="ghost" icon="trash" title="删除书单" data-testid="doc-shelf-delete" @click="confirmDeleteList(l)" />
              </template>
            </div>
            <p v-if="!lists.length" class="ds__mgr-empty">还没有书单，输入名称创建第一个书单。</p>
          </div>
        </div>

        <div class="ds__mgr-col">
          <template v-if="mgrList">
            <div class="ds__mgr-head">
              <b :title="mgrList.name">{{ mgrList.name }}</b>
              <small>{{ mgrList.items.length }} 本</small>
            </div>
            <div class="ds__mgr-items">
              <div v-for="it in mgrList.items" :key="it.path" class="ds__mgr-doc" :title="it.path">
                <span class="ds__mgr-docname">{{ it.name }}</span>
                <small>{{ readText(it.pct, it.page) }}</small>
                <LnBtn size="sm" variant="ghost" icon="x" data-testid="doc-shelf-remove" @click="removeDocFromMgrList(mgrList.id, it.path)">移出</LnBtn>
              </div>
              <p v-if="!mgrList.items.length" class="ds__mgr-empty">书单内暂无文档，从下面添加。</p>
            </div>
            <div class="ds__mgr-add">
              <div class="ds__mgr-head">
                <b>添加文档</b>
                <small>已在书单内会自动隐藏</small>
              </div>
              <input v-model="mgrQuery" class="ds__search" type="search" aria-label="搜索要加入书单的文档" placeholder="搜索要加入的书名 / 路径…">
              <div class="ds__mgr-cands">
                <LnBtn
                  v-for="d in mgrCandidates"
                  :key="d.row.path"
                  size="sm"
                  variant="ghost"
                  class="ds__mgr-cand"
                  :title="d.row.path"
                  data-testid="doc-shelf-add"
                  @click="addDocToMgrList(mgrList.id, d)"
                >
                  <span>{{ d.row.name }}</span>
                  <LnIcon name="plus" :size="14" />
                </LnBtn>
                <p v-if="!mgrCandidates.length" class="ds__mgr-empty">
                  {{ mgrQuery.trim() ? '没有匹配的文档。' : '全部文档都已加入该书单。' }}
                </p>
              </div>
            </div>
          </template>
          <p v-else class="ds__mgr-empty">选择左侧书单查看文档，或先新建一个书单。</p>
        </div>
      </section>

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
        {{ activeList ? `书单「${activeList.name}」里还没有文档，在阅读器顶部点「书单」加入，或在上方「管理书单」里添加。` : (sourceRows.length ? '当前筛选下没有文档。' : '媒体库里还没有文档，上传 TXT / EPUB / PDF 后会出现在这里。') }}
      </p>
    </div>
    <template #footer>
      <LnBtn variant="ghost" icon="download" data-testid="doc-shelf-export-json" @click="exportJson">导出 JSON</LnBtn>
      <LnBtn variant="ghost" icon="download" data-testid="doc-shelf-export-md" @click="exportMarkdown">导出 Markdown</LnBtn>
      <LnBtn variant="ghost" icon="upload" data-testid="doc-shelf-import" @click="pickImport">导入</LnBtn>
      <input ref="importInput" type="file" accept=".json,application/json" class="ds__file" data-testid="doc-shelf-import-input" @change="onImportFile">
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
.ds__search { flex: 1 1 180px; min-width: 120px; height: 32px; padding: 0 10px; border-radius: var(--radius-sm); border: var(--stroke) solid var(--l-outline); background: var(--l-surface); color: var(--l-text); font-size: var(--fs-sm); }
.ds__chips { display: flex; gap: 4px; }
.ds__lists { display: flex; align-items: center; flex-wrap: wrap; gap: 6px; }
.ds__lists-label { font-size: var(--fs-xs); color: var(--l-text-dim); }
.ds__listchip { max-width: 180px; padding: 4px 10px; border-radius: var(--radius-pill); border: var(--stroke) solid var(--l-outline); background: var(--l-surface); color: var(--l-text); font-size: var(--fs-xs); cursor: pointer; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; transition: background var(--dur-fast) var(--ease), border-color var(--dur-fast) var(--ease); }
.ds__listchip:hover { background: var(--l-surface-high); }
.ds__listchip.on { border-color: var(--l-primary); background: var(--l-surface-high); background: color-mix(in srgb, var(--l-primary) 12%, var(--l-surface)); color: var(--l-primary); }
.ds__listchip small { opacity: .7; margin-left: 2px; }
.ds__mgr { display: grid; grid-template-columns: minmax(220px, 0.9fr) minmax(0, 1.25fr); gap: 10px; padding: 12px; border-radius: var(--radius-lg); border: var(--stroke) solid var(--l-outline); background: var(--l-surface-high); }
.ds__mgr-col { display: flex; flex-direction: column; gap: 8px; min-width: 0; }
.ds__mgr-col + .ds__mgr-col { padding-left: 10px; border-left: var(--stroke) solid var(--l-outline); }
.ds__mgr-head { display: flex; align-items: center; justify-content: space-between; gap: 8px; min-width: 0; font-size: var(--fs-xs); color: var(--l-text-dim); }
.ds__mgr-head b { min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; color: var(--l-text); font-size: var(--fs-sm); }
.ds__mgr-create { display: flex; align-items: center; gap: 6px; }
.ds__mgr-list { display: flex; flex-direction: column; gap: 4px; max-height: 190px; overflow: auto; }
.ds__mgr-lrow { display: flex; align-items: center; gap: 2px; padding: 2px 4px; border-radius: var(--radius-sm); border: var(--stroke) solid transparent; }
.ds__mgr-lrow.on { border-color: var(--l-primary); background: var(--l-surface-high); border-color: color-mix(in srgb, var(--l-primary) 40%, var(--l-outline)); background: color-mix(in srgb, var(--l-primary) 9%, var(--l-surface)); }
.ds__mgr-lpick { flex: 1; min-width: 0; justify-content: flex-start; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.ds__mgr-lpick small { opacity: .65; margin-left: 4px; }
.ds__rename { flex: 1; min-width: 80px; }
.ds__mgr-items { display: flex; flex-direction: column; gap: 4px; max-height: 150px; overflow: auto; }
.ds__mgr-doc { display: flex; align-items: center; gap: 8px; padding: 5px 6px; border-radius: var(--radius-sm); background: var(--l-surface); border: var(--stroke) solid var(--l-outline); }
.ds__mgr-docname { flex: 1; min-width: 0; font-size: var(--fs-xs); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.ds__mgr-doc small { flex: none; font-size: var(--fs-micro); color: var(--l-text-dim); }
.ds__mgr-add { display: flex; flex-direction: column; gap: 6px; padding-top: 6px; border-top: var(--stroke) dashed var(--l-outline); }
.ds__mgr-cands { display: flex; flex-direction: column; gap: 3px; max-height: 140px; overflow: auto; }
.ds__mgr-cand { width: 100%; justify-content: space-between; min-width: 0; }
.ds__mgr-cand span { min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.ds__mgr-empty { margin: 0; padding: 10px 6px; text-align: center; font-size: var(--fs-xs); color: var(--l-text-dim); }
.ds__file { display: none; }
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
@media (max-width: 720px) {
  .ds__mgr { grid-template-columns: 1fr; }
  .ds__mgr-col + .ds__mgr-col { padding-left: 0; border-left: 0; padding-top: 10px; border-top: var(--stroke) solid var(--l-outline); }
}
</style>