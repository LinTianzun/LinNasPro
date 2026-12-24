<script setup lang="ts">
// 收件与审核:统一列出全部收集箱的待审核 / 已入库 / 已拒绝记录,支持搜索、状态筛选、批量入库与拒绝。
import { computed, ref, watch } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnChip from '@/components/ui/LnChip.vue'
import LnCheck from '@/components/ui/LnCheck.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import { fmtSize } from '@/lib/format'
import { kindOfExt, reviewTimeText, type ReviewRow, type ReviewStatus } from './inboxUi'

const props = defineProps<{
  rows: ReviewRow[]
  filterInboxId?: string
  filterInboxName?: string
  busy?: boolean
}>()
const emit = defineEmits<{
  archive: [rows: ReviewRow[]]
  discard: [rows: ReviewRow[]]
  restore: [row: ReviewRow]
  archiveRow: [row: ReviewRow]
  discardRow: [row: ReviewRow]
  preview: [row: ReviewRow]
  locate: [row: ReviewRow]
  clearFilter: []
}>()

const query = ref('')
const status = ref<'all' | ReviewStatus>('all')
const selKeys = ref<string[]>([])

const scoped = computed(() => (props.filterInboxId ? props.rows.filter((r) => r.inboxId === props.filterInboxId) : props.rows))
const counts = computed(() => {
  const c = { all: scoped.value.length, pending: 0, archived: 0, rejected: 0 }
  for (const r of scoped.value) c[r.status]++
  return c
})
const searched = computed(() => {
  const q = query.value.trim().toLowerCase()
  if (!q) return scoped.value
  return scoped.value.filter((r) =>
    [r.name, r.uploader, r.message, r.inboxName, r.ext].some((s) => (s || '').toLowerCase().includes(q)),
  )
})
const visible = computed(() => (status.value === 'all' ? searched.value : searched.value.filter((r) => r.status === status.value)))
const pendingVisible = computed(() => visible.value.filter((r) => r.status === 'pending'))
const selSet = computed(() => new Set(selKeys.value))
const selectedRows = computed(() => scoped.value.filter((r) => r.status === 'pending' && selSet.value.has(r.key)))
const allChecked = computed(() => pendingVisible.value.length > 0 && pendingVisible.value.every((r) => selSet.value.has(r.key)))
const someChecked = computed(() => pendingVisible.value.some((r) => selSet.value.has(r.key)))
const pendingScoped = computed(() => scoped.value.filter((r) => r.status === 'pending'))

watch(() => props.rows, () => {
  const valid = new Set(props.rows.filter((r) => r.status === 'pending').map((r) => r.key))
  selKeys.value = selKeys.value.filter((k) => valid.has(k))
})
watch(() => props.filterInboxId, () => { status.value = 'all'; query.value = '' })

const TABS: { key: 'all' | ReviewStatus; label: string }[] = [
  { key: 'all', label: '全部' },
  { key: 'pending', label: '待审核' },
  { key: 'archived', label: '已入库' },
  { key: 'rejected', label: '已拒绝' },
]
const STATUS_TEXT: Record<ReviewStatus, string> = { pending: '待审核', archived: '已入库', rejected: '已拒绝' }

function toggle(k: string, on: boolean): void {
  selKeys.value = on ? Array.from(new Set([...selKeys.value, k])) : selKeys.value.filter((x) => x !== k)
}
function toggleAll(): void {
  const keys = pendingVisible.value.map((r) => r.key)
  if (allChecked.value) selKeys.value = selKeys.value.filter((k) => !keys.includes(k))
  else selKeys.value = Array.from(new Set([...selKeys.value, ...keys]))
}
function clearSel(): void { selKeys.value = [] }
function archiveSelected(): void {
  if (!selectedRows.value.length) return
  emit('archive', selectedRows.value)
}
function discardSelected(): void {
  if (!selectedRows.value.length) return
  emit('discard', selectedRows.value)
}
function archiveAll(): void {
  if (!pendingScoped.value.length) return
  emit('archive', pendingScoped.value)
}
</script>

<template>
  <section class="ibrev">
    <header class="ibrev__hd">
      <div class="ibrev__title-wrap">
        <h2 class="ibrev__title">收件与审核</h2>
        <span v-if="counts.pending > 0" class="ibrev__title-pend">{{ counts.pending }} 待审核</span>
        <LnChip v-if="filterInboxName" :active="true" @click="emit('clearFilter')">
          只看：{{ filterInboxName }} ✕
        </LnChip>
      </div>
      <div class="ibrev__tools">
        <div class="ibrev__search">
          <LnIcon name="search" :size="14" />
          <input
            v-model="query"
            class="ibrev__search-el"
            type="search"
            placeholder="搜索文件名 / 上传者 / 留言..."
            aria-label="搜索收件记录"
          >
          <LnBtn v-if="query" class="ibrev__search-clear" size="sm" variant="ghost" icon="x" title="清空搜索" @click="query = ''" />
        </div>
        <LnBtn
          v-if="pendingScoped.length"
          size="sm"
          variant="primary"
          icon="check"
          :loading="busy"
          @click="archiveAll"
        >全部入库</LnBtn>
      </div>
    </header>

    <div class="ibrev__bar">
      <div class="ibrev__tabs" role="tablist">
        <LnChip
          v-for="t in TABS"
          :key="t.key"
          :active="status === t.key"
          role="tab"
          :aria-selected="status === t.key"
          @click="status = t.key"
        >{{ t.label }} <span class="ibrev__tab-n">{{ counts[t.key] }}</span></LnChip>
      </div>
      <div v-if="selectedRows.length > 0" class="ibrev__bulk">
        <span class="ibrev__selcount">已选 {{ selectedRows.length }} 项</span>
        <LnBtn size="sm" variant="primary" icon="check" :loading="busy" @click="archiveSelected">入库选中</LnBtn>
        <LnBtn size="sm" variant="danger" icon="trash" :loading="busy" @click="discardSelected">拒绝选中</LnBtn>
        <LnBtn size="sm" variant="ghost" @click="clearSel">取消选择</LnBtn>
      </div>
    </div>

    <div v-if="visible.length === 0" class="ibrev__empty">
      <LnEmptyState
        compact
        icon="inbox"
        :title="scoped.length === 0 ? '还没有收件记录' : '没有匹配的记录'"
        :hint="scoped.length === 0 ? '把收集链接发给对方，上传的文件会先出现在这里等你审核。' : '换个关键词或状态筛选试试。'"
      >
        <LnBtn v-if="scoped.length > 0" size="sm" variant="tonal" @click="query = ''; status = 'all'">清空筛选</LnBtn>
      </LnEmptyState>
    </div>

    <div v-else class="ibrev__table" role="table" aria-label="收件与审核列表">
      <div class="ibrev__tr ibrev__tr--head" role="row">
        <span class="ibrev__check">
          <LnCheck
            :checked="allChecked"
            :indeterminate="someChecked && !allChecked"
            :disabled="pendingVisible.length === 0"
            title="全选待审核"
            @change="toggleAll"
          />
        </span>
        <span>文件</span>
        <span class="ibrev__col-src">来源收集箱</span>
        <span class="ibrev__col-size">大小</span>
        <span class="ibrev__col-time">提交时间</span>
        <span class="ibrev__col-status">状态</span>
        <span class="ibrev__col-ops">操作</span>
      </div>
      <div
        v-for="r in visible"
        :key="r.key"
        class="ibrev__tr"
        :class="[`is-${r.status}`, { sel: selSet.has(r.key) }]"
        role="row"
        @click="emit('preview', r)"
      >
        <span class="ibrev__check" @click.stop>
          <LnCheck
            v-if="r.status === 'pending'"
            :checked="selSet.has(r.key)"
            :title="`选择 ${r.name}`"
            @update:model-value="toggle(r.key, $event)"
          />
          <span v-else class="ibrev__check-ph" />
        </span>
        <span class="ibrev__file">
          <span class="ibrev__fic" :class="`k-${kindOfExt(r.ext)}`">
            <LnIcon :name="kindOfExt(r.ext) === 'image' ? 'image' : kindOfExt(r.ext) === 'video' ? 'video' : kindOfExt(r.ext) === 'audio' ? 'music' : kindOfExt(r.ext) === 'archive' ? 'archive' : 'file'" :size="16" />
          </span>
          <span class="ibrev__ftx">
            <span class="ibrev__fname-row">
              <b class="ibrev__fname" :title="r.name">{{ r.name }}</b>
              <span v-if="r.ext" class="ibrev__fext">{{ r.ext.toUpperCase() }}</span>
            </span>
            <small class="ibrev__fsub" :title="`${r.uploader || '匿名访客'}${r.message ? ' · ' + r.message : ''}`">
              {{ r.uploader || '匿名访客' }}<template v-if="r.message"> · {{ r.message }}</template>
            </small>
          </span>
        </span>
        <span class="ibrev__src" :title="r.inboxName">
          <LnIcon name="upload" :size="12" />{{ r.inboxName }}
        </span>
        <span class="ibrev__size">{{ fmtSize(r.size) }}</span>
        <span class="ibrev__time" :title="reviewTimeText(r.time)">{{ reviewTimeText(r.time) }}</span>
        <span class="ibrev__status">
          <span class="ibrev__pill" :class="`st-${r.status}`"><i />{{ STATUS_TEXT[r.status] }}</span>
        </span>
        <span class="ibrev__ops" @click.stop>
          <LnBtn class="ibrev__op-ico" size="sm" variant="ghost" icon="eye" title="查看详情" aria-label="查看详情" @click="emit('preview', r)" />
          <template v-if="r.status === 'pending'">
            <LnBtn size="sm" variant="primary" icon="check" :loading="busy" @click="emit('archiveRow', r)">入库</LnBtn>
            <LnBtn size="sm" variant="ghost" icon="x" :loading="busy" @click="emit('discardRow', r)">拒绝</LnBtn>
          </template>
          <template v-else-if="r.status === 'archived'">
            <LnBtn v-if="r.storedVpath" size="sm" variant="tonal" icon="folder" @click="emit('locate', r)">位置</LnBtn>
            <LnBtn size="sm" variant="ghost" icon="undo" :loading="busy" @click="emit('restore', r)">撤销</LnBtn>
          </template>
          <span v-else class="ibrev__noop">—</span>
        </span>
      </div>
    </div>
  </section>
</template>

<style scoped>
.ibrev {
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
  background: var(--l-surface);
  overflow: visible;
}
.ibrev__hd { display: flex; align-items: center; justify-content: space-between; gap: var(--sp-3); flex-wrap: wrap; padding: var(--sp-4) var(--sp-4) var(--sp-3); }
.ibrev__title-wrap { display: flex; align-items: center; gap: var(--sp-2); flex-wrap: wrap; min-width: 0; }
.ibrev__title { margin: 0; font-size: var(--fs-lg); font-weight: var(--fw-semibold); color: var(--l-text); }
.ibrev__title-pend { padding: 2px 8px; border-radius: var(--radius-pill); background: var(--l-amber); background: color-mix(in srgb, var(--l-amber) 18%, transparent); color: var(--l-amber); font-size: var(--fs-caption); font-weight: var(--fw-semibold); }
.ibrev__tools { display: flex; align-items: center; gap: var(--sp-2); flex: 1; justify-content: flex-end; min-width: 0; }
.ibrev__search {
  display: flex; align-items: center; gap: 6px; flex: 0 1 280px; min-width: 160px; height: 34px; padding: 0 var(--sp-2) 0 var(--sp-3);
  border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-md); background: var(--l-surface-high); color: var(--l-text-dim);
  transition: border-color var(--dur-fast) var(--ease);
}
.ibrev__search:focus-within { border-color: var(--l-primary); }
.ibrev__search-el { flex: 1; min-width: 0; border: 0; outline: 0; background: transparent; color: var(--l-text); font-size: var(--fs-sm); }
.ibrev__search-el::placeholder { color: var(--l-text-dim); }
.ibrev__search-clear { width: 24px; min-height: 24px; padding: 0; border-radius: var(--radius-sm); }
.ibrev__bar { display: flex; align-items: center; justify-content: space-between; gap: var(--sp-2); flex-wrap: wrap; padding: 0 var(--sp-4) var(--sp-3); }
.ibrev__tabs { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }
.ibrev__tab-n { margin-left: 4px; opacity: 0.72; font-size: var(--fs-caption); }
.ibrev__bulk { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }
.ibrev__selcount { font-size: var(--fs-caption); color: var(--l-text-dim); }
.ibrev__table { display: flex; flex-direction: column; }
.ibrev__tr {
  display: grid;
  grid-template-columns: 28px minmax(180px, 2.4fr) minmax(110px, 1.1fr) 76px 104px 84px minmax(150px, auto);
  align-items: center; gap: var(--sp-2);
  padding: 10px var(--sp-4);
  border-top: var(--stroke) solid var(--l-outline);
  cursor: pointer;
  transition: background var(--dur-fast) var(--ease);
}
.ibrev__tr:not(.ibrev__tr--head):hover { background: var(--l-primary); background: color-mix(in srgb, var(--l-primary) 4%, transparent); }
.ibrev__tr.sel { background: var(--l-primary); background: color-mix(in srgb, var(--l-primary) 6%, transparent); }
.ibrev__tr--head { border-top: 0; padding-top: 8px; padding-bottom: 8px; background: var(--l-surface-high); color: var(--l-text-dim); font-size: var(--fs-caption); font-weight: var(--fw-medium); cursor: default; }
.ibrev__check { display: flex; align-items: center; justify-content: center; }
.ibrev__check-ph { width: 16px; height: 16px; }
.ibrev__file { display: flex; align-items: center; gap: 10px; min-width: 0; }
.ibrev__fic { display: grid; place-items: center; flex: none; width: 32px; height: 32px; border-radius: var(--radius-sm); background: var(--l-surface-high); color: var(--l-text-dim); }
.ibrev__fic.k-image { background: var(--l-success); background: color-mix(in srgb, var(--l-success) 14%, transparent); color: var(--l-success); }
.ibrev__fic.k-video { background: var(--l-primary); background: color-mix(in srgb, var(--l-primary) 12%, transparent); color: var(--l-primary); }
.ibrev__fic.k-audio { background: var(--l-amber); background: color-mix(in srgb, var(--l-amber) 16%, transparent); color: var(--l-amber); }
.ibrev__fic.k-doc { background: var(--l-success); background: color-mix(in srgb, var(--l-success) 12%, transparent); color: var(--l-success); }
.ibrev__fic.k-archive { background: var(--l-amber); background: color-mix(in srgb, var(--l-amber) 16%, transparent); color: var(--l-amber); }
.ibrev__ftx { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.ibrev__fname-row { display: flex; align-items: center; gap: 6px; min-width: 0; }
.ibrev__fname { min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: var(--fs-sm); font-weight: var(--fw-semibold); color: var(--l-text); }
.ibrev__fext { flex: none; padding: 1px 5px; border-radius: var(--radius-xs); background: var(--l-surface-high); color: var(--l-text-dim); font-size: var(--fs-caption); font-weight: var(--fw-medium); }
.ibrev__fsub { display: block; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; color: var(--l-text-dim); font-size: var(--fs-caption); }
.ibrev__src { display: inline-flex; align-items: center; gap: 4px; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; color: var(--l-text-dim); font-size: var(--fs-caption); }
.ibrev__size, .ibrev__time { color: var(--l-text-dim); font-size: var(--fs-caption); white-space: nowrap; }
.ibrev__status { min-width: 0; }
.ibrev__pill { display: inline-flex; align-items: center; gap: 5px; padding: 3px 8px; border-radius: var(--radius-pill); font-size: var(--fs-caption); font-weight: var(--fw-medium); white-space: nowrap; }
.ibrev__pill i { width: 6px; height: 6px; border-radius: 50%; background: currentColor; }
.ibrev__pill.st-pending { background: var(--l-amber); background: color-mix(in srgb, var(--l-amber) 16%, transparent); color: var(--l-amber); }
.ibrev__pill.st-archived { background: var(--l-success); background: color-mix(in srgb, var(--l-success) 13%, transparent); color: var(--l-success); }
.ibrev__pill.st-rejected { background: var(--l-danger); background: color-mix(in srgb, var(--l-danger) 12%, transparent); color: var(--l-danger); }
.ibrev__ops { display: flex; align-items: center; justify-content: flex-end; gap: 4px; flex-wrap: nowrap; }
.ibrev__ops :deep(.ln-btn__text) { white-space: nowrap; }
.ibrev__op-ico { width: 30px; min-height: var(--icon-hit-sm); padding: 0; border-radius: var(--radius-sm); }
.ibrev__noop { color: var(--l-text-dim); font-size: var(--fs-caption); }
.ibrev__empty { padding: var(--sp-4); border-top: var(--stroke) solid var(--l-outline); }
@media (max-width: 1200px) {
  .ibrev__tr { grid-template-columns: 28px minmax(160px, 2fr) minmax(100px, 1.2fr) 72px 90px minmax(140px, auto); }
  .ibrev__col-status, .ibrev__status { display: none; }
}
@media (max-width: 900px) {
  .ibrev__col-src, .ibrev__src, .ibrev__col-size, .ibrev__size { display: none; }
  .ibrev__tr { grid-template-columns: 28px minmax(0, 1fr) 92px minmax(128px, auto); }
}
@media (max-width: 720px) {
  .ibrev__col-time, .ibrev__time { display: none; }
  .ibrev__tr { grid-template-columns: 26px minmax(0, 1fr) auto; padding: 10px var(--sp-3); gap: 6px; }
  .ibrev__col-ops { display: none; }
  .ibrev__ops { grid-column: 2 / -1; justify-content: flex-start; padding-top: 4px; }
}
</style>