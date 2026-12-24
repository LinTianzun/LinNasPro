<script setup lang="ts">
// 操作日志:一次拉满(limit 5000)后前端分页;按用户/动作/状态/时间过滤,筛选后重置页码。
import { computed, onMounted, ref, watch } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnChip from '@/components/ui/LnChip.vue'
import LnModal from '@/components/ui/LnModal.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import LnPagination from '@/components/ui/LnPagination.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnErrorState from '@/components/ui/LnErrorState.vue'
import { auditList, type AuditEntry } from '@/api/modules/admin'
import LnPageHead from '@/components/ui/LnPageHead.vue'
import { fmtTime, fmtInt } from '@/lib/format'
import { downloadCsv, toCsv } from '@/lib/csv'
import { toast } from '@/stores/toast'

type StatusFilter = 'all' | 'ok' | 'fail'
type RangeFilter = 'all' | 'today' | '7d'

const raw = ref<AuditEntry[]>([])
const loading = ref(false)
const filter = ref('')
const actionFilter = ref('')
const statusFilter = ref<StatusFilter>('all')
const rangeFilter = ref<RangeFilter>('all')
const sort = ref<'new' | 'old'>('new')
const page = ref(1)
const pageSize = ref(50)
/** 首屏读取失败(整块错误态);已有数据后刷新失败走内联错误条。 */
const loadError = ref('')

async function load() {
  loading.value = true
  loadError.value = ''
  try {
    const r = await auditList(5000)
    raw.value = Array.isArray(r) ? r : r.entries ?? []
    if (page.value > Math.max(1, Math.ceil(shown.value.length / pageSize.value))) page.value = 1
  } catch (e) {
    loadError.value = e instanceof Error ? e.message : '读取日志失败'
  } finally {
    loading.value = false
  }
}
onMounted(() => void load())

const actionCounts = computed(() => {
  const m = new Map<string, number>()
  for (const e of raw.value) {
    if (e.action) m.set(e.action, (m.get(e.action) ?? 0) + 1)
  }
  return m
})
const actions = computed(() => Array.from(actionCounts.value.keys()).slice(0, 16))

const todayStart = (() => {
  const d = new Date()
  d.setHours(0, 0, 0, 0)
  return d.getTime() / 1000
})()

/** 顶部概览:总条数 / 今日 / 失败 / 涉及用户,都从一次拉取的 raw 里算,不再请求接口。 */
const stats = computed(() => {
  const users = new Set(raw.value.map((e) => e.user).filter(Boolean))
  const fail = raw.value.filter((e) => e.status >= 400).length
  return [
    { key: 'total', label: '日志总条数', value: fmtInt(raw.value.length), icon: 'list', tone: 'pri' },
    { key: 'today', label: '今日操作', value: raw.value.filter((e) => e.time >= todayStart).length, icon: 'sun', tone: 'ok' },
    { key: 'fail', label: '失败 / 拒绝', value: fail, icon: 'alert', tone: 'bad' },
    { key: 'users', label: '涉及用户', value: String(users.size), icon: 'user', tone: 'mute' },
  ]
})

const statusCounts = computed(() => {
  const fail = raw.value.filter((e) => e.status >= 400).length
  return { all: raw.value.length, ok: raw.value.length - fail, fail }
})

const shown = computed(() => {
  const q = filter.value.trim().toLowerCase()
  const minTime = rangeFilter.value === 'today'
    ? todayStart
    : rangeFilter.value === '7d'
      ? Math.floor(Date.now() / 1000) - 7 * 86400
      : 0
  const list = raw.value.filter((e) => {
    if (actionFilter.value && e.action !== actionFilter.value) return false
    if (statusFilter.value === 'ok' && e.status >= 400) return false
    if (statusFilter.value === 'fail' && e.status < 400) return false
    if (minTime && e.time < minTime) return false
    if (!q) return true
    return `${e.user} ${e.target} ${e.ip} ${e.action} ${e.method} ${e.path}`.toLowerCase().includes(q)
  })
  return sort.value === 'old' ? [...list].sort((a, b) => a.time - b.time) : [...list].sort((a, b) => b.time - a.time)
})

const activeFilter = computed(
  () => !!filter.value.trim() || !!actionFilter.value || statusFilter.value !== 'all' || rangeFilter.value !== 'all',
)

// 筛选变化后回到第一页。
watch([filter, actionFilter, statusFilter, rangeFilter, sort], () => { page.value = 1 })

const paged = computed(() => {
  const start = (page.value - 1) * pageSize.value
  return shown.value.slice(start, start + pageSize.value)
})

const statusClass = (s: number) => (s >= 400 ? 'bad' : 'ok')

function clearFilters() {
  filter.value = ''
  actionFilter.value = ''
  statusFilter.value = 'all'
  rangeFilter.value = 'all'
}

function dateTimeParts(ts: number): { date: string; time: string } {
  const d = new Date(ts * 1000)
  const p = (n: number) => String(n).padStart(2, '0')
  return {
    date: `${p(d.getMonth() + 1)}-${p(d.getDate())}`,
    time: `${p(d.getHours())}:${p(d.getMinutes())}:${p(d.getSeconds())}`,
  }
}

const toneOf = (action: string): string => {
  let h = 0
  for (let i = 0; i < action.length; i++) h = (h * 31 + action.charCodeAt(i)) >>> 0
  return ['pri', 'ok', 'amber', 'mute'][h % 4]
}
const userInitial = (u: string) => (u || '?').slice(0, 1).toUpperCase()

// ---------- 详情 ----------
const detailOpen = ref(false)
const current = ref<AuditEntry | null>(null)
function openDetail(e: AuditEntry) {
  current.value = e
  detailOpen.value = true
}
async function copyText(text: string, okMsg = '已复制') {
  if (!text) return
  try {
    await navigator.clipboard.writeText(text)
    toast(okMsg, 'ok')
  } catch {
    toast('复制失败，请手动选择文本', 'err')
  }
}

// ---------- 导出 CSV ----------
function exportCsv() {
  const rows = shown.value.map((e) => [
    fmtTime(e.time),
    e.user,
    e.action,
    e.method,
    e.path,
    e.target,
    e.ip,
    e.status,
  ])
  const csv = toCsv(['时间', '用户', '动作', '方法', '路径', '目标', 'IP', '状态'], rows)
  const d = new Date()
  const p = (n: number) => String(n).padStart(2, '0')
  const name = `linnas-audit-${d.getFullYear()}${p(d.getMonth() + 1)}${p(d.getDate())}-${p(d.getHours())}${p(d.getMinutes())}.csv`
  downloadCsv(name, csv)
  toast(`已导出 ${shown.value.length} 条日志`, 'ok')
}
</script>

<template>
  <div class="pg au">
    <LnPageHead
      :crumb="[{ label: '设备与系统' }, { label: '操作日志' }]"
      title="操作日志"
      sub="删除 / 上传 / 登录 / 分享 / 保险箱等写操作都会记录在这里;按用户、目标、IP 搜索,或按动作筛选"
    >
      <template #actions>
        <LnBtn variant="tonal" size="sm" icon="download" :disabled="shown.length === 0" @click="exportCsv">导出 CSV</LnBtn>
        <LnBtn variant="tonal" size="sm" icon="refresh" :loading="loading" @click="load">刷新</LnBtn>
      </template>
    </LnPageHead>

    <div class="au__stats">
      <div v-for="s in stats" :key="s.key" class="au__stat" :class="`au__stat--${s.tone}`">
        <span class="au__stat-ic"><LnIcon :name="s.icon" :size="16" /></span>
        <span class="au__stat-tx"><b>{{ s.value }}</b><small>{{ s.label }}</small></span>
      </div>
    </div>

    <div class="pgcard au__panel">
      <div class="au__bar">
        <div class="au__searchw">
          <LnIcon name="search" :size="14" class="au__search-ic" />
          <LnInput v-model="filter" placeholder="搜索用户 / 目标 / IP / 动作…" class="au__search" />
          <LnBtn v-if="filter" variant="ghost" size="sm" icon="x" class="au__search-clr" title="清空关键词" @click="filter = ''" />
        </div>
        <div class="au__seg" role="group" aria-label="状态筛选">
          <LnChip :active="statusFilter === 'all'" clickable @click="statusFilter = 'all'">全部 <small>{{ statusCounts.all }}</small></LnChip>
          <LnChip :active="statusFilter === 'ok'" clickable @click="statusFilter = 'ok'">成功 <small>{{ statusCounts.ok }}</small></LnChip>
          <LnChip :active="statusFilter === 'fail'" clickable @click="statusFilter = 'fail'">失败 <small>{{ statusCounts.fail }}</small></LnChip>
        </div>
        <div class="au__seg" role="group" aria-label="时间筛选">
          <LnChip :active="rangeFilter === 'all'" clickable @click="rangeFilter = 'all'">全部时间</LnChip>
          <LnChip :active="rangeFilter === 'today'" clickable @click="rangeFilter = 'today'">今日</LnChip>
          <LnChip :active="rangeFilter === '7d'" clickable @click="rangeFilter = '7d'">近 7 天</LnChip>
        </div>
        <LnBtn
          variant="ghost"
          size="sm"
          :icon="sort === 'new' ? 'sort-desc' : 'sort-asc'"
          class="au__sort"
          :title="sort === 'new' ? '当前最新在前，点击切换最早在前' : '当前最早在前，点击切换最新在前'"
          @click="sort = sort === 'new' ? 'old' : 'new'"
        >{{ sort === 'new' ? '最新在前' : '最早在前' }}</LnBtn>
      </div>

      <div class="au__filters">
        <LnChip :active="!actionFilter" clickable @click="actionFilter = ''">全部动作</LnChip>
        <LnChip v-for="a in actions" :key="a" :active="actionFilter === a" clickable @click="actionFilter = a">
          {{ a }} <small>{{ actionCounts.get(a) }}</small>
        </LnChip>
      </div>

      <div v-if="activeFilter && raw.length > 0 && !loading" class="au__summary">
        <span>筛选后 <b>{{ shown.length }}</b> / 共 {{ raw.length }} 条</span>
        <LnBtn variant="ghost" size="sm" icon="x" @click="clearFilters">清除筛选</LnBtn>
      </div>

      <LnSpinner v-if="loading && raw.length === 0" class="au__loading" />
      <!-- 首屏整块失败:错误态 + 重试,与「没有日志」空态互斥 -->
      <LnErrorState
        v-else-if="loadError && raw.length === 0"
        title="操作日志没加载出来"
        :hint="loadError"
        :busy="loading"
        data-testid="audit-error"
        @retry="load"
      />
      <div v-else-if="loadError && raw.length > 0" class="au__inline-err" role="alert">
        <LnIcon name="alert" :size="14" />
        <span>{{ loadError }}</span>
        <LnBtn size="sm" variant="ghost" @click="load">重试</LnBtn>
      </div>

      <LnEmptyState
        v-if="!loading && raw.length > 0 && shown.length === 0"
        icon="search"
        title="没有匹配的日志"
        hint="试试更换关键词、动作，或放宽时间范围"
      >
        <LnBtn size="sm" variant="tonal" icon="refresh" @click="clearFilters">清除筛选</LnBtn>
      </LnEmptyState>
      <LnEmptyState v-else-if="!loading && raw.length === 0 && !loadError" icon="list" title="还没有操作日志" hint="删除 / 上传 / 登录等写操作都会记录在这里" />

      <template v-else-if="shown.length > 0">
        <div class="au__table">
          <div class="au__tr au__tr--head">
            <span>时间</span><span>用户</span><span>动作</span><span>目标</span><span>IP</span><span>状态</span>
          </div>
          <div
            v-for="(e, i) in paged"
            :key="`${(page - 1) * pageSize + i}`"
            class="au__tr"
            tabindex="0"
            role="button"
            @click="openDetail(e)"
            @keydown.enter="openDetail(e)"
          >
            <span class="au__time">
              <b>{{ dateTimeParts(e.time).date }}</b>
              <small>{{ dateTimeParts(e.time).time }}</small>
            </span>
            <span class="au__user">
              <i class="au__avatar">{{ userInitial(e.user) }}</i>
              <span class="au__uname">{{ e.user || '—' }}</span>
            </span>
            <span class="au__action">
              <span class="au__atag" :class="`au__atag--${toneOf(e.action)}`">{{ e.action }}</span>
            </span>
            <span class="au__target" :title="e.target || `${e.method} ${e.path}`">{{ e.target || '—' }}</span>
            <span class="au__ip">{{ e.ip || '—' }}</span>
            <span class="au__cell-status">
              <span class="au__status" :class="`au__status--${statusClass(e.status)}`">{{ e.status }}</span>
            </span>
          </div>
        </div>
        <div class="au__pager">
          <LnPagination v-model:page="page" v-model:page-size="pageSize" :total="shown.length" :sizes="[50, 100, 200]" />
        </div>
      </template>
    </div>

    <LnModal v-model="detailOpen" title="日志详情" width="520px">
      <div v-if="current" class="aud">
        <div class="aud__hero">
          <span class="aud__status" :class="`aud__status--${statusClass(current.status)}`">
            <LnIcon :name="statusClass(current.status) === 'ok' ? 'check' : 'alert'" :size="15" />
            {{ current.status }}
          </span>
          <div class="aud__hero-tx">
            <b>{{ current.action }}</b>
            <span>{{ fmtTime(current.time) }}</span>
          </div>
          <span class="aud__method">{{ current.method || '—' }}</span>
        </div>
        <div class="aud__grid">
          <div class="aud__cell"><span>用户</span><b>{{ current.user || '—' }}</b></div>
          <div class="aud__cell"><span>来源 IP</span><b>{{ current.ip || '—' }}</b></div>
        </div>
        <div class="aud__block">
          <div class="aud__block-head">
            <span>目标</span>
            <LnBtn v-if="current.target" variant="ghost" size="sm" icon="copy" @click="copyText(current.target, '已复制目标')">复制</LnBtn>
          </div>
          <p>{{ current.target || '—' }}</p>
        </div>
        <div class="aud__block">
          <div class="aud__block-head">
            <span>请求路径</span>
            <LnBtn v-if="current.path" variant="ghost" size="sm" icon="copy" @click="copyText(`${current.method || ''} ${current.path}`.trim(), '已复制请求')">复制</LnBtn>
          </div>
          <p class="aud__code"><em v-if="current.method">{{ current.method }}</em> {{ current.path || '—' }}</p>
        </div>
      </div>
      <template #footer>
        <LnBtn variant="ghost" @click="detailOpen = false">关闭</LnBtn>
      </template>
    </LnModal>
  </div>
</template>

<style scoped>
.au { display: flex; flex-direction: column; gap: var(--sp-4); }

/* 概览统计卡 */
.au__stats { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: var(--sp-3); }
.au__stat {
  display: flex; align-items: center; gap: var(--sp-3);
  padding: var(--sp-3) var(--sp-4); border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg); background: var(--l-surface);
  transition: border-color var(--dur-fast) var(--ease);
}
.au__stat:hover { border-color: var(--l-primary); }
.au__stat-ic {
  display: grid; place-items: center; flex: none;
  width: 36px; height: 36px; border-radius: var(--radius-md);
  background: var(--l-text-dim); /* fallback: color-mix 不支持时 */
  background: var(--l-text-dim);  background: color-mix(in srgb, var(--l-text-dim) 12%, transparent); color: var(--l-text-dim);
}
.au__stat--pri .au__stat-ic { background: rgb(40 91 200 / 0.14); background: color-mix(in srgb, var(--l-primary) 14%, transparent); color: var(--l-primary); }
.au__stat--ok .au__stat-ic { background: rgb(22 163 74 / 0.16); background: color-mix(in srgb, var(--l-success) 16%, transparent); color: var(--l-success); }
.au__stat--bad .au__stat-ic { background: rgb(220 38 38 / 0.14); background: color-mix(in srgb, var(--l-danger) 14%, transparent); color: var(--l-danger); }
.au__stat-tx { display: flex; flex-direction: column; gap: 1px; line-height: 1.25; min-width: 0; }
.au__stat-tx b { font-size: var(--fs-xl); font-weight: 700; font-variant-numeric: tabular-nums; color: var(--l-text); }
.au__stat-tx small { font-size: var(--fs-caption); color: var(--l-text-dim); }
.au__stat--bad .au__stat-tx b { color: var(--l-danger); }

/* 工具栏 */
.au__panel { padding: 0; overflow: hidden; }
.au__bar {
  display: flex; align-items: center; gap: var(--sp-2); flex-wrap: wrap;
  padding: var(--sp-3) var(--sp-4); border-bottom: var(--stroke) solid var(--l-outline);
}
.au__searchw { position: relative; display: flex; align-items: center; flex: 1 1 220px; max-width: 340px; }
.au__search-ic { position: absolute; left: 10px; color: var(--l-text-dim); pointer-events: none; z-index: 1; }
.au__search { width: 100%; }
.au__search :deep(input) { padding-left: 30px; padding-right: 30px; }
.au__search-clr { position: absolute; right: 3px; min-height: var(--icon-hit-sm); width: var(--icon-hit-sm); padding: 0; color: var(--l-text-dim); }
.au__seg { display: inline-flex; align-items: center; gap: var(--sp-1); flex-wrap: wrap; }
.au__seg small { font-size: var(--fs-xs); opacity: 0.72; font-variant-numeric: tabular-nums; }
.au__sort { margin-left: auto; color: var(--l-text-dim); }
.au__filters {
  display: flex; gap: var(--sp-2); flex-wrap: wrap; align-items: center;
  padding: var(--sp-2) var(--sp-4) var(--sp-3);
}
.au__filters small { font-size: var(--fs-xs); opacity: 0.7; font-variant-numeric: tabular-nums; }
.au__summary {
  display: flex; align-items: center; justify-content: space-between; gap: var(--sp-2);
  padding: 0 var(--sp-4) var(--sp-2); font-size: var(--fs-caption); color: var(--l-text-dim);
}
.au__summary b { color: var(--l-text); }
.au__loading { align-self: center; margin: var(--sp-8) 0; }
.au__inline-err {
  display: flex; align-items: center; gap: var(--sp-2); margin: 0 var(--sp-4) var(--sp-3);
  padding: var(--sp-2) var(--sp-3); border: var(--stroke) solid var(--l-danger);
  border-radius: var(--radius-md); color: var(--l-danger); font-size: var(--fs-caption);
}
.au__inline-err span { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }

/* 表格 */
.au__table {
  display: flex; flex-direction: column; margin: 0 var(--sp-4);
  border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-md); overflow: hidden;
}
.au__tr {
  display: grid; grid-template-columns: 86px 130px 150px minmax(0, 1fr) 120px 64px;
  gap: var(--sp-2); align-items: center;
  padding: 10px var(--sp-3); font-size: var(--fs-sm); line-height: 1.45;
  border-bottom: var(--stroke) solid var(--l-outline); min-width: 0;
  transition: background var(--dur-fast) var(--ease);
}
.au__tr:last-child { border-bottom: none; }
.au__tr--head {
  padding: 8px var(--sp-3); font-size: var(--fs-caption); font-weight: 600;
  letter-spacing: 0.02em; color: var(--l-text-dim); background: var(--l-surface-high);
}
.au__tr:not(.au__tr--head) { cursor: pointer; }
.au__tr:not(.au__tr--head):hover { background: var(--l-surface-high); }
.au__tr:not(.au__tr--head):focus-visible { outline: 2px solid var(--l-primary); outline-offset: -2px; }
.au__time { display: flex; flex-direction: column; line-height: 1.3; font-variant-numeric: tabular-nums; }
.au__time b { font-size: var(--fs-caption); font-weight: 600; color: var(--l-text); }
.au__time small { font-size: var(--fs-xs); color: var(--l-text-dim); }
.au__user { display: inline-flex; align-items: center; gap: 6px; min-width: 0; }
.au__avatar {
  width: 22px; height: 22px; flex: none; display: inline-grid; place-items: center;
  border-radius: 50%; background: var(--l-surface-high); color: var(--l-primary);
  font-size: var(--fs-micro); font-weight: 700; font-style: normal;
}
.au__uname { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: var(--fs-caption); }
.au__action { min-width: 0; }
.au__atag {
  display: inline-block; max-width: 100%; overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
  padding: 1px 8px; border-radius: var(--radius-sm); font-size: var(--fs-caption); font-weight: 600;
  background: var(--l-surface-high); color: var(--l-text-dim);
}
.au__atag--pri { color: var(--l-primary); }
.au__atag--ok { color: var(--l-success); }
.au__atag--amber { color: var(--l-amber); }
.au__target { font-size: var(--fs-caption); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; color: var(--l-text); }
.au__ip { font-size: var(--fs-caption); color: var(--l-text-dim); font-variant-numeric: tabular-nums; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.au__cell-status { justify-self: end; }
.au__status {
  display: inline-block; min-width: 44px; text-align: center; padding: 2px 8px;
  border-radius: var(--radius-pill); font-size: var(--fs-xs); font-weight: 700; font-variant-numeric: tabular-nums;
}
.au__status--ok { color: var(--l-success); background: var(--l-surface-high); }
.au__status--bad { color: var(--l-danger); background: var(--l-surface-high); }
.au__pager {
  display: flex; justify-content: center; padding: var(--sp-3) var(--sp-4) var(--sp-4);
}

/* 详情弹窗 */
.aud { display: flex; flex-direction: column; gap: var(--sp-3); }
.aud__hero { display: flex; align-items: center; gap: var(--sp-3); padding: var(--sp-3); border-radius: var(--radius-md); background: var(--l-surface-high); border: var(--stroke) solid var(--l-outline); }
.aud__status { display: inline-flex; align-items: center; gap: 5px; padding: 4px 10px; border-radius: var(--radius-pill); font-size: var(--fs-caption); font-weight: 700; background: var(--l-surface); flex: none; }
.aud__status--ok { color: var(--l-success); }
.aud__status--bad { color: var(--l-danger); }
.aud__hero-tx { display: flex; flex-direction: column; gap: 2px; min-width: 0; flex: 1; }
.aud__hero-tx b { font-size: var(--fs-md); color: var(--l-text); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.aud__hero-tx span { font-size: var(--fs-caption); color: var(--l-text-dim); font-variant-numeric: tabular-nums; }
.aud__method { flex: none; padding: 2px 8px; border-radius: var(--radius-sm); background: var(--l-surface); border: var(--stroke) solid var(--l-outline); font-size: var(--fs-xs); font-weight: 700; color: var(--l-primary); }
.aud__grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: var(--sp-2); }
.aud__cell { display: flex; flex-direction: column; gap: 3px; padding: var(--sp-2) var(--sp-3); border-radius: var(--radius-md); background: var(--l-surface-high); border: var(--stroke) solid var(--l-outline); min-width: 0; }
.aud__cell span { font-size: var(--fs-xs); color: var(--l-text-dim); }
.aud__cell b { font-size: var(--fs-caption); color: var(--l-text); overflow-wrap: anywhere; }
.aud__block { padding: var(--sp-2) var(--sp-3); border-radius: var(--radius-md); background: var(--l-surface-high); border: var(--stroke) solid var(--l-outline); }
.aud__block-head { display: flex; align-items: center; justify-content: space-between; gap: var(--sp-2); font-size: var(--fs-xs); color: var(--l-text-dim); }
.aud__block p { margin: 2px 0 0; font-size: var(--fs-caption); color: var(--l-text); line-height: 1.55; word-break: break-all; }
.aud__code em { font-style: normal; color: var(--l-primary); font-weight: 700; margin-right: 4px; }

@media (max-width: 1200px) {
  .au__tr { grid-template-columns: 80px 110px 130px minmax(0, 1fr) 100px 56px; }
}
@media (max-width: 900px) {
  .au__stats { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .au__searchw { max-width: none; flex-basis: 100%; }
  .au__sort { margin-left: 0; }
  .au__tr--head { display: none; }
  .au__tr:not(.au__tr--head) {
    display: flex; flex-wrap: wrap; align-items: center; gap: 6px 10px;
    padding: var(--sp-3); border-radius: var(--radius-md); margin-bottom: var(--sp-2);
    border: var(--stroke) solid var(--l-outline); background: var(--l-surface);
  }
  .au__table { border: none; margin: 0 var(--sp-3); overflow: visible; }
  .au__time { flex-direction: row; align-items: baseline; gap: 6px; }
  .au__user { order: 3; }
  .au__action { order: 4; }
  .au__cell-status { order: 2; margin-left: auto; }
  .au__target { order: 5; flex-basis: 100%; white-space: normal; word-break: break-all; }
  .au__ip { order: 6; }
  .aud__grid { grid-template-columns: minmax(0, 1fr); }
}
</style>