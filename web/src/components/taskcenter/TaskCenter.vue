<script setup lang="ts">
// 统一任务中心面板(右下角唯一入口):上传 / 下载 / 照片备份统一管理,
// 支持暂停 / 恢复 / 重试 / 取消 / 移除。状态真源在服务端,这里只渲染 tasks store
// 并转发控制操作;上传的执行协程在本地引擎里,由 tasks store 通过
// setLocalTaskDriver 桥接驱动(见 stores/upload.ts)。
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnSelect from '@/components/ui/LnSelect.vue'
import { fmtSize } from '@/lib/format'
import { fmtSpeed } from '@/lib/speedmeter'
import { useTaskStore, type TaskFilter, type TaskStateFilter } from '@/stores/tasks'
import { toast } from '@/stores/toast'
import { lsGet, lsSet } from '@/lib/safeStorage'
import { isTerminal, type Task } from '@/api/modules/tasks'
import { LOCAL_TASK_KIND_LABEL, useLocalTaskStore, type LocalTask } from '@/stores/localTasks'

// inline:整页使用时由页面提供卡片容器,不再走右下角浮层/Teleport。
const props = withDefaults(defineProps<{ inline?: boolean; hideFab?: boolean }>(), { inline: false, hideFab: false })
const showPanel = computed(() => props.inline || store.panelOpen)

const store = useTaskStore()
// 本地任务登记簿(§7 展示层汇总):ZIP 打包 / 自动整理 / 存储备份 / 保险箱等
// 仍在自己页面里执行,这里只负责汇总展示,不接管它们的控制流。
const local = useLocalTaskStore()

// ---- 悬浮球可拖动（位置记在 localStorage，与预览 v9 行为一致）----
const LS_FAB = 'linnas_taskfab_pos'
const fabRef = ref<HTMLElement | null>(null)
const fabPos = ref<{ x: number; y: number } | null>(readFabPos())
let drag: { id: number; sx: number; sy: number; x0: number; y0: number; moved: boolean } | null = null
let suppressClick = false

function readFabPos(): { x: number; y: number } | null {
  try {
    const raw = localStorage.getItem(LS_FAB)
    if (!raw) return null
    const v = JSON.parse(raw) as { x?: number; y?: number }
    if (typeof v.x !== 'number' || typeof v.y !== 'number') return null
    return { x: v.x, y: v.y }
  } catch {
    return null
  }
}

// 面板在悬浮球附近展开:拖动过悬浮球后,面板贴着球(空间不够时翻到上方),否则固定右下角。
const panelStyle = computed(() => {
  const p = fabPos.value
  if (!p || typeof window === 'undefined') return undefined
  const w = Math.min(380, window.innerWidth * 0.94)
  const h = Math.min(460, window.innerHeight * 0.64)
  const fab = 52
  const gap = 10
  const left = clamp(p.x + fab - w, 8, Math.max(8, window.innerWidth - w - 8))
  const below = p.y + fab + gap
  const fitsBelow = below + h <= window.innerHeight - 8
  return fitsBelow
    ? { left: `${left}px`, top: `${below}px`, right: 'auto', bottom: 'auto' }
    : { left: `${left}px`, bottom: `${window.innerHeight - p.y + gap}px`, top: 'auto', right: 'auto' }
})

const fabStyle = computed(() =>
  fabPos.value ? { left: `${fabPos.value.x}px`, top: `${fabPos.value.y}px`, right: 'auto', bottom: 'auto' } : undefined,
)

function clamp(v: number, min: number, max: number): number {
  return Math.min(Math.max(v, min), Math.max(min, max))
}

function onFabPointerDown(e: PointerEvent) {
  if (e.button !== 0) return
  const el = fabRef.value
  if (!el) return
  const r = el.getBoundingClientRect()
  drag = { id: e.pointerId, sx: e.clientX, sy: e.clientY, x0: r.left, y0: r.top, moved: false }
  el.setPointerCapture(e.pointerId)
  el.addEventListener('pointermove', onFabPointerMove)
  el.addEventListener('pointerup', onFabPointerUp)
  el.addEventListener('pointercancel', onFabPointerUp)
}

function onFabPointerMove(e: PointerEvent) {
  if (!drag || e.pointerId !== drag.id) return
  const dx = e.clientX - drag.sx
  const dy = e.clientY - drag.sy
  if (!drag.moved && Math.hypot(dx, dy) < 4) return
  drag.moved = true
  const el = fabRef.value
  if (!el) return
  el.classList.add('tcfab--drag')
  fabPos.value = {
    x: clamp(drag.x0 + dx, 6, window.innerWidth - el.offsetWidth - 6),
    y: clamp(drag.y0 + dy, 6, window.innerHeight - el.offsetHeight - 6),
  }
}

function onFabPointerUp(e: PointerEvent) {
  const el = fabRef.value
  if (el) {
    el.removeEventListener('pointermove', onFabPointerMove)
    el.removeEventListener('pointerup', onFabPointerUp)
    el.removeEventListener('pointercancel', onFabPointerUp)
    if (el.hasPointerCapture(e.pointerId)) el.releasePointerCapture(e.pointerId)
    el.classList.remove('tcfab--drag')
  }
  if (drag?.moved) {
    suppressClick = true
    try {
      if (fabPos.value) localStorage.setItem(LS_FAB, JSON.stringify(fabPos.value))
    } catch {
      /* 忽略隐私模式下的写入失败 */
    }
  }
  drag = null
}

function onFabClick() {
  if (suppressClick) {
    suppressClick = false
    return
  }
  store.togglePanel()
}

function clampFabOnResize() {
  if (!fabPos.value) return
  const el = fabRef.value
  const w = el?.offsetWidth ?? 52
  const h = el?.offsetHeight ?? 52
  fabPos.value = {
    x: clamp(fabPos.value.x, 6, window.innerWidth - w - 6),
    y: clamp(fabPos.value.y, 6, window.innerHeight - h - 6),
  }
}

onMounted(() => window.addEventListener('resize', clampFabOnResize))
onBeforeUnmount(() => window.removeEventListener('resize', clampFabOnResize))


const TABS: { key: TaskFilter; label: string; icon: string }[] = [
  { key: 'all', label: '全部', icon: 'list' },
  { key: 'upload', label: '上传', icon: 'upload' },
  { key: 'download', label: '下载', icon: 'download' },
  { key: 'photo_backup', label: '备份', icon: 'image' },
  { key: 'local', label: '其他', icon: 'archive' },
]

const KIND_ICON: Record<string, string> = { upload: 'upload', download: 'download', photo_backup: 'image', vault: 'lock' }
const KIND_LABEL: Record<string, string> = { upload: '上传', download: '下载', photo_backup: '备份', vault: '保险箱' }

function pct(t: Task): number {
  if (t.state === 'done') return 100
  if (t.totalBytes > 0) return Math.min(100, Math.round((t.doneBytes / t.totalBytes) * 100))
  return 0
}

/** photo_backup 任务以「张数」为进度单位(服务端把 uploaded+skipped 记入 doneBytes、total 记入 totalBytes)。 */
function progressText(t: Task): string {
  if (t.kind === 'photo_backup') {
    return t.totalBytes > 0 ? `${t.doneBytes}/${t.totalBytes} 张` : ''
  }
  return t.totalBytes > 0 ? `${fmtSize(t.doneBytes)}/${fmtSize(t.totalBytes)}` : ''
}

/** 状态徽标文案(列表右侧,与进度文字分开显示)。 */
const STATE_LABEL: Record<string, string> = {
  pending: '等待中',
  running: '进行中',
  paused: '已暂停',
  done: '已完成',
  failed: '失败',
  canceled: '已取消',
}
function stateLabel(state: string): string {
  return STATE_LABEL[state] ?? state
}

/** 剩余时间:剩余字节 ÷ 平滑速度。速度为 0 或非 running 时不显示。 */
function etaText(t: Task): string {
  if (t.state !== 'running') return ''
  const speed = t.speedBps || 0
  const left = t.totalBytes - t.doneBytes
  if (speed <= 0 || left <= 0) return ''
  const sec = Math.round(left / speed)
  if (sec < 60) return `剩余 ${sec} 秒`
  const m = Math.round(sec / 60)
  if (m < 60) return `剩余 ${m} 分 ${sec % 60} 秒`
  return `剩余 ${Math.floor(m / 60)} 小时 ${m % 60} 分`
}

/** 总量未知(0)时只显示已传大小,不显示百分比。 */
function hasPct(t: Task): boolean {
  return t.totalBytes > 0
}

function canPause(t: Task): boolean {
  // 保险箱任务只有真正在跑时才可暂停(等待解锁的 pending 由管理器唤醒,不能暂停)。
  if (t.kind === 'vault') return t.state === 'running'
  return t.state === 'running' || t.state === 'pending'
}
function canResume(t: Task): boolean {
  // 保险箱任务失败后不支持原地重试(已失败的条目已被标记完成),仅暂停可继续。
  if (t.kind === 'vault') return t.state === 'paused'
  return t.state === 'paused' || t.state === 'failed'
}
function canCancel(t: Task): boolean {
  // 保险箱任务没有「已取消」态,不提供取消按钮。
  if (t.kind === 'vault') return false
  return !isTerminal(t.state)
}
function canRemove(t: Task): boolean {
  return isTerminal(t.state)
}

const STATE_TABS: { key: TaskStateFilter; label: string }[] = [
  { key: 'all', label: '全部状态' },
  { key: 'running', label: '进行中' },
  { key: 'paused', label: '已暂停' },
  { key: 'done', label: '已完成' },
  { key: 'failed', label: '失败' },
]
type TaskSort = 'smart' | 'newest' | 'name'
const SORTS: { value: TaskSort; label: string }[] = [
  { value: 'smart', label: '进行中优先' },
  { value: 'newest', label: '最新优先' },
  { value: 'name', label: '按名称' },
]
const LS_SORT = 'linnas_tasks_sort'
function readSort(): TaskSort {
  const v = lsGet(LS_SORT, '')
  return v === 'newest' || v === 'name' || v === 'smart' ? v : 'smart'
}
const sortMode = ref<TaskSort>(readSort())
watch(sortMode, (v) => lsSet(LS_SORT, v))
const pendingAction = ref('')
const refreshing = ref(false)

function kindCount(key: TaskFilter): number {
  if (key === 'local') return local.items.length
  if (key === 'all') return store.tasks.length + local.items.length
  return store.tasks.filter((t) => t.kind === key).length
}

function stateMatches(state: string, sf: TaskStateFilter): boolean {
  if (sf === 'all') return true
  if (sf === 'running') return state === 'running' || state === 'pending'
  return state === sf
}

function serverMatchesState(t: Task): boolean {
  return stateMatches(t.state, store.stateFilter)
}

function localMatchesState(t: LocalTask): boolean {
  return stateMatches(t.state, store.stateFilter)
}

/** 状态胶囊上的数量:跟随当前类型 Tab(服务端 + 本地合并统计)。 */
function stateCount(sf: TaskStateFilter): number {
  const serverBase = store.filtered
  const localBase = store.filter === 'all' || store.filter === 'local' ? local.items : []
  return (
    serverBase.filter((t) => stateMatches(t.state, sf)).length +
    localBase.filter((t) => stateMatches(t.state, sf)).length
  )
}

function matchesQuery(title: string, extra = ''): boolean {
  const q = store.searchQuery.trim().toLowerCase()
  if (!q) return true
  return `${title} ${extra}`.toLowerCase().includes(q)
}

const STATE_ORDER: Record<string, number> = { running: 0, pending: 0, paused: 1, failed: 2, canceled: 3, done: 3 }

/** 服务端任务先按类型 Tab、状态筛选与关键词过滤,再按所选排序。 */
const serverRows = computed(() => {
  const list = store.filtered.filter(
    (t) => serverMatchesState(t) && matchesQuery(t.title, `${KIND_LABEL[t.kind] ?? ''} ${t.kind} ${t.error ?? ''}`),
  )
  if (sortMode.value === 'newest') return [...list].sort((a, b) => (b.updatedAt || b.createdAt || 0) - (a.updatedAt || a.createdAt || 0))
  if (sortMode.value === 'name') return [...list].sort((a, b) => a.title.localeCompare(b.title, 'zh-Hans-CN', { numeric: true }))
  return [...list].sort(
    (a, b) =>
      (STATE_ORDER[a.state] ?? 9) - (STATE_ORDER[b.state] ?? 9) ||
      (b.updatedAt || b.createdAt || 0) - (a.updatedAt || a.createdAt || 0),
  )
})

/** 本地任务只在「全部 / 其他」下显示,并跟随状态筛选、关键词与排序。 */
const localRows = computed(() => {
  if (!(store.filter === 'all' || store.filter === 'local')) return []
  const list = local.ordered.filter(
    (t) => localMatchesState(t) && matchesQuery(t.title, `${LOCAL_TASK_KIND_LABEL[t.kind]} ${t.detail ?? ''}`),
  )
  if (sortMode.value === 'name') return [...list].sort((a, b) => a.title.localeCompare(b.title, 'zh-Hans-CN', { numeric: true }))
  if (sortMode.value === 'newest') return list
  return [...list].sort(
    (a, b) => (a.state === 'running' ? 0 : 3) - (b.state === 'running' ? 0 : 3) || b.startedAt - a.startedAt,
  )
})

/** 整页模式按状态分组展示(悬浮面板保持紧凑同样使用分组标题,但高度很小)。 */
interface ServerGroup {
  key: string
  label: string
  tasks: Task[]
}
const STATE_GROUPS: { key: string; label: string; states: string[] }[] = [
  { key: 'active', label: '进行中', states: ['running', 'pending'] },
  { key: 'paused', label: '已暂停', states: ['paused'] },
  { key: 'failed', label: '失败', states: ['failed'] },
  { key: 'finished', label: '已结束', states: ['done', 'canceled'] },
]
const serverGroups = computed<ServerGroup[]>(() => {
  if (sortMode.value !== 'smart') {
    return serverRows.value.length ? [{ key: 'sorted', label: '', tasks: serverRows.value }] : []
  }
  const out: ServerGroup[] = []
  for (const g of STATE_GROUPS) {
    const tasks = serverRows.value.filter((t) => g.states.includes(t.state))
    if (tasks.length) out.push({ key: g.key, label: g.label, tasks })
  }
  return out
})

/** 分组折叠:已结束超过 20 条默认收起,避免长列表淹没有效信息;其他分组可手动折叠。 */
const groupOverride = ref<Record<string, boolean>>({})
function isGroupCollapsed(g: ServerGroup): boolean {
  const v = groupOverride.value[g.key]
  if (typeof v === 'boolean') return v
  return g.key === 'finished' && g.tasks.length > 20
}
function toggleGroup(g: ServerGroup): void {
  groupOverride.value = { ...groupOverride.value, [g.key]: !isGroupCollapsed(g) }
}

/** 已完成任务只显示总量,不再重复「大小/大小」。 */
function doneText(t: Task): string {
  if (t.kind === 'photo_backup') return t.totalBytes > 0 ? `${t.totalBytes} 张` : ''
  const n = t.totalBytes || t.doneBytes
  return n > 0 ? fmtSize(n) : ''
}

/** 可清理的已结束任务数(不受当前筛选影响,避免筛选后按钮被错误禁用)。 */
const finishedAll = computed(
  () =>
    store.tasks.filter((t) => t.state === 'done' || t.state === 'canceled' || t.state === 'failed').length +
    local.items.filter((t) => t.state !== 'running').length,
)

const visibleCount = computed(() => serverRows.value.length + localRows.value.length)

const hasListFilter = computed(
  () => store.filter !== 'all' || store.stateFilter !== 'all' || !!store.searchQuery.trim(),
)
const emptyTitle = computed(() => {
  if (store.searchQuery.trim()) return `没有匹配「${store.searchQuery.trim()}」的任务`
  if (store.stateFilter !== 'all' || store.filter !== 'all') return '当前筛选下暂无任务'
  return '暂无任务'
})
const emptyHint = computed(() => {
  if (store.searchQuery.trim() || store.stateFilter !== 'all' || store.filter !== 'all') return '切换类型标签或清除筛选即可查看全部任务'
  return '把文件拖到页面里即可上传,打包下载等长任务也会出现在这里'
})

function resetViewFilters(): void {
  store.resetListFilters()
}

/** 悬浮球角标:服务端在跑的任务 + 本地在跑的长任务。 */
const activeAll = computed(() => store.activeCount + local.runningCount)

/** 本地任务进度:没有确定百分比时返回 null,由样式渲染不确定进度条。 */
function localPct(t: LocalTask): number | null {
  if (t.state === 'done') return 100
  if (t.percent == null) return null
  return Math.max(0, Math.min(100, Math.round(t.percent)))
}

function localStatus(t: LocalTask): string {
  if (t.state === 'done') return '已完成'
  if (t.state === 'failed') return '失败'
  const p = localPct(t)
  const tail = t.detail ? ` · ${t.detail}` : ''
  return p == null ? (t.detail || '进行中') : `${p}%${tail}`
}

function localTitle(t: LocalTask): string {
  return `${LOCAL_TASK_KIND_LABEL[t.kind]} · ${t.title}`
}

/** 「清除已完成」同时清服务端任务与本地登记。 */
async function clearAllFinished(): Promise<void> {
  if (pendingAction.value) return
  pendingAction.value = 'clear'
  try {
    await store.clearFinished()
    local.clearFinished()
    toast('已清理已结束的任务记录', 'ok')
  } catch (e) {
    toast(e instanceof Error ? e.message : '清理失败', 'err')
  } finally {
    pendingAction.value = ''
  }
}

async function pauseAllSafely(): Promise<void> {
  const n = store.activeCount
  if (pendingAction.value || n === 0) return
  pendingAction.value = 'pauseAll'
  try {
    await store.pauseAll()
    toast(`已暂停 ${n} 个进行中的任务`, 'ok')
  } catch (e) {
    toast(e instanceof Error ? e.message : '暂停失败', 'err')
  } finally {
    pendingAction.value = ''
  }
}

async function refreshTasks(): Promise<void> {
  if (refreshing.value) return
  refreshing.value = true
  try {
    await store.load()
    if (store.loadError) toast(store.loadError, 'err')
  } catch (e) {
    toast(e instanceof Error ? e.message : '刷新任务列表失败', 'err')
  } finally {
    refreshing.value = false
  }
}

/** 单条任务操作统一兜底:失败 toast 提示且不产生未处理的 Promise 拒绝。 */
async function doTaskAction(t: Task, action: 'pause' | 'resume' | 'cancel' | 'remove'): Promise<void> {
  const key = `${t.id}:${action}`
  if (pendingAction.value) return
  pendingAction.value = key
  try {
    if (action === 'pause') await store.pause(t.id)
    else if (action === 'resume') await store.resume(t.id)
    else if (action === 'cancel') await store.cancel(t.id)
    else await store.remove(t.id)
  } catch (e) {
    toast(e instanceof Error ? e.message : '任务操作失败', 'err')
  } finally {
    if (pendingAction.value === key) pendingAction.value = ''
  }
}
</script>

<template>
  <Teleport to="body" :disabled="props.inline">
    <!-- 悬浮球:统一任务中心唯一入口(上传 / 下载 / 备份) -->
    <button
      v-if="!props.inline && !props.hideFab && !store.panelOpen"
      ref="fabRef"
      class="tcfab"
      type="button"
      title="任务中心（可拖动）"
      :style="fabStyle"
      @pointerdown="onFabPointerDown"
      @click="onFabClick"
    >
      <LnIcon name="list" :size="20" />
      <span v-if="store.errorCount > 0" class="tcfab__badge tcfab__badge--err">{{ store.errorCount }}</span>
      <span v-else-if="activeAll > 0" class="tcfab__badge">{{ activeAll }}</span>
      <span v-if="!store.connected" class="tcfab__dot tcfab__dot--off" title="实时连接断开" />
    </button>

    <Transition name="tc">
      <section v-if="showPanel" class="tcpanel" :class="{ 'tcpanel--inline': props.inline }" :style="props.inline ? undefined : panelStyle" aria-label="任务中心">
        <header class="tcpanel__head">
          <h3 class="tcpanel__title">
            <span class="tcpanel__title-ic"><LnIcon name="list" :size="16" /></span>
            {{ props.inline ? '任务列表' : '任务中心' }}
            <span v-if="store.totalProgress > 0" class="tcpanel__pct">{{ store.totalProgress }}%</span>
            <span class="tcpanel__conn" :class="{ 'tcpanel__conn--on': store.connected }" :title="store.connected ? '实时连接正常' : '实时连接断开'">
              <i class="tcpanel__conn-dot" aria-hidden="true"></i>{{ props.inline ? (store.connected ? '实时同步' : '重连中') : '' }}
            </span>
          </h3>
          <div class="tcpanel__head-actions">
            <LnBtn
              variant="ghost"
              size="sm"
              icon="refresh"
              class="tcpanel__op"
              :loading="refreshing"
              title="刷新任务列表"
              aria-label="刷新任务列表"
              data-testid="tasks-refresh"
              @click="refreshTasks"
            />
            <LnBtn
              v-if="store.activeCount > 0"
              variant="ghost"
              size="sm"
              icon="pause"
              class="tcpanel__op"
              :loading="pendingAction === 'pauseAll'"
              :disabled="!!pendingAction"
              title="全部暂停"
              aria-label="全部暂停"
              @click="pauseAllSafely"
            />
            <LnBtn
              variant="ghost"
              size="sm"
              icon="archive"
              class="tcpanel__op"
              :loading="pendingAction === 'clear'"
              :disabled="!!pendingAction || finishedAll === 0"
              title="清除已结束任务"
              aria-label="清除已结束任务"
              @click="clearAllFinished"
            />
            <LnBtn v-if="!props.inline" variant="ghost" size="sm" icon="x" class="tcpanel__op" title="收起" aria-label="收起" @click="store.togglePanel()" />
          </div>
        </header>

        <nav class="tcpanel__tabs" aria-label="任务类型">
          <button
            v-for="tab in TABS"
            :key="tab.key"
            class="tcpanel__tab"
            :class="{ 'tcpanel__tab--on': store.filter === tab.key }"
            type="button"
            @click="store.setFilter(tab.key)"
          >
            <LnIcon :name="tab.icon" :size="13" />
            <span>{{ tab.label }}</span>
            <em v-if="kindCount(tab.key) > 0" class="tcpanel__tab-n">{{ kindCount(tab.key) }}</em>
          </button>
        </nav>

        <div v-if="props.inline" class="tcpanel__tools">
          <div class="tcpanel__search">
            <LnIcon name="search" :size="15" class="tcpanel__search-ic" />
            <input
              v-model="store.searchQuery"
              class="tcpanel__search-in"
              type="search"
              autocomplete="off"
              placeholder="搜索任务名称、类型或错误信息…"
              aria-label="搜索任务"
              data-testid="tasks-search"
            >
            <LnBtn v-if="store.searchQuery" variant="ghost" size="sm" icon="x" class="tcpanel__search-clear" aria-label="清空搜索" @click="store.searchQuery = ''" />
          </div>
          <LnSelect v-model="sortMode" :options="SORTS" class="tcpanel__sort" title="排序方式" />
        </div>

        <div class="tcpanel__states" aria-label="按状态筛选">
          <LnBtn
            v-for="st in STATE_TABS"
            :key="st.key"
            size="sm"
            class="tcstate"
            :class="{ 'tcstate--on': store.stateFilter === st.key }"
            variant="ghost"
            :aria-pressed="store.stateFilter === st.key"
            :data-testid="`tasks-state-${st.key}`"
            @click="store.setStateFilter(st.key)"
          >
            {{ st.label }}<em v-if="stateCount(st.key) > 0">{{ stateCount(st.key) }}</em>
          </LnBtn>
          <LnBtn v-if="hasListFilter" size="sm" variant="ghost" icon="x" class="tcstate-clear" data-testid="tasks-clear-filters" @click="resetViewFilters">清除筛选</LnBtn>
        </div>

        <div v-if="store.loadError && store.tasks.length > 0" class="tcpanel__warn" role="alert">
          <LnIcon name="alert" :size="14" />
          <span>{{ store.loadError }}</span>
          <LnBtn size="sm" variant="ghost" @click="refreshTasks">重试</LnBtn>
        </div>

        <div class="tcpanel__list">
          <template v-if="store.loading && store.tasks.length === 0 && !store.loadError && visibleCount === 0">
            <div v-for="i in 3" :key="`sk${i}`" class="tcskel" aria-hidden="true">
              <span class="tcskel__ic"></span>
              <div class="tcskel__lines"><span class="tcskel__l1"></span><span class="tcskel__l2"></span></div>
            </div>
          </template>
          <LnEmptyState
            v-else-if="visibleCount === 0"
            compact
            icon="list"
            class="tcpanel__empty"
            :title="emptyTitle"
            :hint="emptyHint"
          >
            <LnBtn v-if="hasListFilter" size="sm" variant="tonal" icon="x" data-testid="tasks-empty-clear" @click="resetViewFilters">清除筛选</LnBtn>
          </LnEmptyState>

          <template v-for="g in serverGroups" :key="g.key">
            <div v-if="g.label" class="tcgroup" :class="{ 'tcgroup--collapsed': isGroupCollapsed(g) }">
              <LnBtn
                size="sm"
                variant="ghost"
                class="tcgroup__toggle"
                :aria-expanded="!isGroupCollapsed(g)"
                :title="isGroupCollapsed(g) ? `展开 ${g.label}` : `收起 ${g.label}`"
                @click="toggleGroup(g)"
              >
                <LnIcon :name="isGroupCollapsed(g) ? 'chevron-right' : 'chevron-down'" :size="13" />
                <span class="tcgroup__label">{{ g.label }}</span>
                <span class="tcgroup__count">{{ g.tasks.length }}</span>
              </LnBtn>
              <span class="tcgroup__line" aria-hidden="true"></span>
            </div>
            <template v-if="!isGroupCollapsed(g)">
            <div v-for="t in g.tasks" :key="t.id" class="tctask" :class="`tctask--${t.state}`" :data-testid="`task-${t.id}`">
              <div class="tctask__top">
                <span class="tctask__ic" :data-kind="t.kind">
                  <LnIcon :name="KIND_ICON[t.kind] || 'list'" :size="17" />
                </span>
                <span class="tctask__name" :title="t.title">{{ t.title }}</span>
                <span class="tctask__badge" :data-state="t.state">{{ stateLabel(t.state) }}</span>
              </div>
              <div class="tctask__bar">
                <div
                  class="tctask__fill"
                  :class="{
                    'tctask__fill--err': t.state === 'failed',
                    'tctask__fill--done': t.state === 'done',
                    'tctask__fill--indet': t.state === 'pending' && !hasPct(t),
                  }"
                  :style="{ width: `${pct(t)}%` }"
                />
              </div>
              <!-- 信息行:进度/大小 · 速度 · 剩余时间;右侧是单条操作(参考图:文字按钮) -->
              <div class="tctask__foot">
                <span class="tctask__meta" :class="{ 'tctask__meta--wrap': t.state === 'failed' }" :data-state="t.state" :title="t.error">
                  <template v-if="t.state === 'running' || t.state === 'paused'">
                    <span v-if="hasPct(t)" class="tctask__pct">{{ pct(t) }}%</span>
                    <span v-if="hasPct(t)" class="tctask__dot">·</span>
                    <span>{{ progressText(t) || fmtSize(t.doneBytes) }}</span>
                    <template v-if="t.state === 'running'">
                      <span class="tctask__dot">·</span>
                      <span v-if="t.speedBps" class="tctask__speed">{{ fmtSpeed(t.speedBps) }}</span>
                      <span v-else>速度统计中</span>
                      <template v-if="etaText(t)">
                        <span class="tctask__dot">·</span>
                        <span>{{ etaText(t) }}</span>
                      </template>
                    </template>
                  </template>
                  <span v-else-if="t.state === 'failed'" class="tctask__meta--failed">
                    {{ t.error || '任务失败' }}
                  </span>
                  <span v-else :class="`tctask__meta--${t.state}`">
                    {{ doneText(t) }}
                  </span>
                </span>
                <span class="tctask__ops">
                  <LnBtn
                    v-if="canPause(t)"
                    size="sm"
                    :disabled="!!pendingAction"
                    :loading="pendingAction === `${t.id}:pause`"
                    @click="doTaskAction(t, 'pause')"
                  >暂停</LnBtn>
                  <LnBtn
                    v-if="canResume(t)"
                    size="sm"
                    :disabled="!!pendingAction"
                    :loading="pendingAction === `${t.id}:resume`"
                    @click="doTaskAction(t, 'resume')"
                  >{{ t.state === 'failed' ? '重试' : '继续' }}</LnBtn>
                  <LnBtn
                    v-if="canCancel(t)"
                    variant="danger"
                    size="sm"
                    :disabled="!!pendingAction"
                    :loading="pendingAction === `${t.id}:cancel`"
                    @click="doTaskAction(t, 'cancel')"
                  >取消</LnBtn>
                  <LnBtn
                    v-if="canRemove(t)"
                    variant="danger"
                    size="sm"
                    :disabled="!!pendingAction"
                    :loading="pendingAction === `${t.id}:remove`"
                    @click="doTaskAction(t, 'remove')"
                  >移除</LnBtn>
                </span>
              </div>
            </div>
            </template>
          </template>

          <!-- 本地长任务:由各页面登记(ZIP 打包 / 自动整理 / 存储备份 / 保险箱),
               这里只汇总展示,不提供启停——控制仍在原页面,避免两处都能操作导致状态打架。 -->
          <template v-if="localRows.length > 0">
            <div class="tcgroup tcgroup--local">
              <span class="tcgroup__label">本地任务</span>
              <span class="tcgroup__count">{{ localRows.length }}</span>
              <span class="tcgroup__line" aria-hidden="true"></span>
            </div>
            <div v-for="t in localRows" :key="`local:${t.id}`" class="tctask tctask--local" :class="`tctask--${t.state}`" :data-testid="`local-task-${t.id}`">
              <div class="tctask__top">
                <span class="tctask__ic" data-kind="local"><LnIcon name="archive" :size="17" /></span>
                <span class="tctask__txt">
                  <span class="tctask__name" :title="localTitle(t)">{{ t.title }}</span>
                  <span class="tctask__meta"><span>{{ localStatus(t) }}</span></span>
                </span>
                <span class="tctask__badge" :data-state="t.state === 'running' ? 'running' : t.state">
                  {{ t.state === 'running' ? '进行中' : stateLabel(t.state) }}
                </span>
              </div>
              <div class="tctask__bar">
                <div
                  class="tctask__fill"
                  :class="{
                    'tctask__fill--err': t.state === 'failed',
                    'tctask__fill--done': t.state === 'done',
                    'tctask__fill--indet': localPct(t) === null && t.state === 'running',
                  }"
                  :style="localPct(t) === null ? undefined : { width: `${localPct(t)}%` }"
                />
              </div>
            </div>
          </template>
        </div>
      </section>
    </Transition>
  </Teleport>
</template>

<style scoped>
.tcfab {
  position: fixed;
  right: var(--sp-4);
  bottom: var(--sp-4);
  z-index: 610;
  width: 52px;
  height: 52px;
  border-radius: 50%;
  display: flex;
  align-items: center;
  justify-content: center;
  background: var(--l-primary);
  color: var(--l-on-primary);
  cursor: grab;
  touch-action: none;
  transition: box-shadow var(--dur-fast) var(--ease);
}
.tcfab:hover { box-shadow: var(--sh-ink-3); }
.tcfab--drag { cursor: grabbing; box-shadow: var(--sh-ink-4); transition: none; }
.tcfab__badge {
  position: absolute;
  top: -4px;
  right: -4px;
  min-width: 20px;
  height: 20px;
  padding: 0 5px;
  border-radius: var(--radius-pill);
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  color: var(--l-text);
  font-size: var(--fs-xs);
  display: flex;
  align-items: center;
  justify-content: center;
}
.tcfab__badge--err { color: var(--l-danger); border-color: var(--l-danger); }
.tcfab__dot {
  position: absolute;
  bottom: 4px;
  right: 4px;
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: var(--l-success);
}
.tcfab__dot--off { background: var(--l-text-dim); }

.tcpanel {
  position: fixed;
  right: var(--sp-4);
  bottom: var(--sp-4);
  z-index: 610;
  width: min(408px, 96vw);
  max-height: min(500px, 66vh);
  display: flex;
  flex-direction: column;
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
}
.tcpanel--inline {
  position: static;
  width: 100%;
  max-height: none;
  flex: 1;
  min-height: 0;
}
.tcpanel__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: var(--sp-3) var(--sp-3) var(--sp-2);
}
.tcpanel__title {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  font-size: var(--fs-md);
}
.tcpanel__pct { color: var(--l-primary); font-size: var(--fs-sm); }
.tcpanel__conn { font-size: var(--fs-xs); color: var(--l-text-dim); margin-left: 2px; }
.tcpanel__conn--on { color: var(--l-success); }
.tcpanel__head-actions { display: flex; gap: var(--sp-1); }
.tcpanel__op {
  width: 28px;
  height: 28px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: var(--radius-sm);
  color: var(--l-text-dim);
}
.tcpanel__op:hover { color: var(--l-text); background: var(--l-surface-high); }

.tcpanel__tabs {
  display: flex;
  gap: var(--sp-1);
  padding: 0 var(--sp-3) var(--sp-2);
  border-bottom: var(--stroke) solid var(--l-outline);
}
.tcpanel__tab {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 4px 10px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}
.tcpanel__tab:hover { background: var(--l-surface-high); color: var(--l-text); }
.tcpanel__tab--on { background: var(--l-primary); color: var(--l-on-primary); }

.tcpanel__list {
  overflow-y: auto;
  padding: var(--sp-2) var(--sp-3) var(--sp-3);
  display: flex;
  flex-direction: column;
  gap: var(--sp-3);
}
.tcpanel__empty {
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
  padding: var(--sp-4) 0;
  text-align: center;
}

.tctask {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 13px 2px;
  border-top: var(--stroke) solid var(--l-outline);
}
.tcpanel__list > .tctask:first-child {
  border-top: 0;
  padding-top: var(--sp-1);
}
.tctask__top {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  min-width: 0;
}
/* 类型图标底板:按任务类型淡色区分,替代原来裸图标 */
.tctask__ic {
  flex: none;
  width: 32px;
  height: 32px;
  border-radius: var(--radius-sm);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  background: var(--l-surface-high);
  color: var(--l-text-dim);
}
.tctask__ic[data-kind='upload'] { color: var(--l-primary); }
.tctask__ic[data-kind='download'] { color: var(--l-success); }
.tctask__ic[data-kind='photo_backup'] { color: var(--l-amber); }
.tctask__txt {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.tctask__name {
  font-size: var(--fs-sm);
  font-weight: 500;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.tctask__meta {
  display: flex;
  align-items: center;
  gap: 5px;
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  font-variant-numeric: tabular-nums;
}
.tctask__pct { color: var(--l-primary); }
.tctask__speed { color: var(--l-text); }
.tctask__dot { opacity: 0.5; }
.tctask__meta--failed { color: var(--l-danger); }
.tctask__meta--done { color: var(--l-success); }
.tctask__badge {
  flex: none;
  font-size: var(--fs-xs);
  line-height: 1.5;
  padding: 1px 8px;
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
  color: var(--l-text-dim);
}
.tctask__badge[data-state='running'] { color: var(--l-primary); }
.tctask__badge[data-state='done'] { color: var(--l-success); }
.tctask__badge[data-state='failed'] { color: var(--l-danger); }
.tctask__bar {
  height: 6px;
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
  overflow: hidden;
}
.tctask__fill {
  height: 100%;
  border-radius: var(--radius-pill);
  background: var(--l-primary);
  transition: width var(--dur) var(--ease);
}
.tctask__fill--err { background: var(--l-danger); }
.tctask__fill--done { background: var(--l-success); }
/* 没有确定进度的本地任务(如「正在扫描」):细条低透明度,避免看起来卡在 0%。 */
.tctask__fill--indet { width: 35%; opacity: 0.55; }
/* 信息行 + 单条操作:参考图里操作是文字按钮,常显(手机上无法 hover) */
.tctask__foot {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  justify-content: space-between;
  min-width: 0;
}
.tctask__ops {
  flex: none;
  display: flex;
  gap: var(--sp-2);
}
.tctask__ops :deep(.ln-btn) {
  min-height: 22px;
  padding: 0 2px;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--l-text-dim);
  font-size: var(--fs-xs);
}
.tctask__ops :deep(.ln-btn:hover) {
  color: var(--l-primary);
  background: transparent;
}
@media (max-width: 720px) {
  .tctask__badge { display: none; }
}

.tc-enter-active, .tc-leave-active { transition: all var(--dur) var(--ease); }
.tc-enter-from, .tc-leave-to { opacity: 0; transform: translateY(12px); }

/* ==== 任务中心 v3:分段类型标签 / 筛选条 / 分组折叠 / 紧凑已完成行 ==== */
.tcpanel {
  overflow: hidden;
  border-radius: var(--radius-xl);
  box-shadow: var(--sh-ink-5);
}
.tcpanel--inline {
  border-radius: var(--radius-xl);
  box-shadow: var(--sh-ink-1);
}
/* 固定高度容器里只有任务列表负责滚动:头部/类型/搜索/状态条与每条任务都不能被 flex 压扁 */
.tcpanel > :not(.tcpanel__list) { flex: 0 0 auto; }
.tcpanel__list { flex: 1 1 auto; min-height: 0; }
.tcpanel__list > .tcgroup,
.tcpanel__list > .tctask,
.tcpanel__list > .tcskel,
.tcpanel__list > .tcpanel__empty { flex: 0 0 auto; }
.tcpanel__head { gap: 10px; padding: var(--sp-3) var(--sp-4) var(--sp-2); }
.tcpanel--inline .tcpanel__head { padding: 14px 16px 10px; }
.tcpanel__title { margin: 0; min-width: 0; gap: 8px; color: var(--l-text); font-weight: 700; font-size: var(--fs-md); }
.tcpanel__title-ic {
  display: inline-grid;
  place-items: center;
  width: 30px;
  height: 30px;
  border-radius: var(--radius-sm);
  background: var(--l-primary);
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 14%, transparent);
  color: var(--l-primary);
  flex: none;
}
.tcpanel__pct {
  padding: 2px 7px;
  border-radius: var(--radius-pill);
  background: var(--l-primary);
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 12%, transparent);
  color: var(--l-primary);
  font-size: var(--fs-xs);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}
.tcpanel__conn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  margin-left: 2px;
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
  font-size: var(--fs-xs);
  font-weight: 500;
  color: var(--l-text-dim);
  white-space: nowrap;
}
.tcpanel:not(.tcpanel--inline) .tcpanel__conn { padding: 0; background: transparent; }
.tcpanel__conn-dot { width: 6px; height: 6px; border-radius: var(--radius-pill); background: var(--l-text-dim); }
.tcpanel__conn--on { color: var(--l-success); background: var(--l-success); background: color-mix(in srgb, var(--l-success) 10%, var(--l-surface)); }
.tcpanel:not(.tcpanel--inline) .tcpanel__conn--on { background: transparent; }
.tcpanel__conn--on .tcpanel__conn-dot { background: var(--l-success); animation: tcPulse 2s ease-in-out infinite; }
.tcpanel__head-actions { align-items: center; gap: 4px; flex: none; }
.tcpanel__op {
  width: 34px;
  height: 34px;
  min-height: 0;
  padding: 0;
  border-radius: var(--radius-sm);
  color: var(--l-text-dim);
}
.tcpanel__op:hover:not(:disabled) { background: var(--l-surface-high); color: var(--l-primary); transform: none; box-shadow: none; }

/* 类型标签:分段控制器(外框 + 选中浮起卡片),宽屏自动等分,不再挤成小药丸 */
.tcpanel__tabs {
  display: flex;
  align-items: center;
  gap: 2px;
  margin: 0 16px 10px;
  padding: 4px;
  overflow-x: auto;
  scrollbar-width: none;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface-high);
  background: var(--l-surface-high);  background: color-mix(in srgb, var(--l-surface-high) 82%, var(--l-surface));
}
.tcpanel__tabs::-webkit-scrollbar { display: none; }
.tcpanel:not(.tcpanel--inline) .tcpanel__tabs { margin: 0 12px 8px; padding: 3px; }
.tcpanel__tab {
  flex: 1 1 0;
  min-width: 0;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  height: 32px;
  padding: 0 10px;
  border: 1px solid transparent;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--l-text-dim);
  font-size: var(--fs-xs);
  font-weight: 600;
  white-space: nowrap;
  cursor: pointer;
  transition: background var(--dur-fast) var(--ease), color var(--dur-fast) var(--ease), border-color var(--dur-fast) var(--ease), box-shadow var(--dur-fast) var(--ease);
}
.tcpanel:not(.tcpanel--inline) .tcpanel__tab { height: 30px; padding: 0 4px; gap: 3px; }
.tcpanel__tab:hover { color: var(--l-text); background: var(--l-surface); background: color-mix(in srgb, var(--l-surface) 60%, transparent); }
.tcpanel__tab--on {
  color: var(--l-primary);
  background: var(--l-surface);
  border-color: var(--l-outline);
  box-shadow: var(--sh-ink-1);
}
.tcpanel__tab--on:hover { color: var(--l-primary); background: var(--l-surface); }
.tcpanel__tab-n {
  font-style: normal;
  font-size: var(--fs-micro);
  line-height: 1.5;
  padding: 0 5px;
  border-radius: var(--radius-pill);
  background: var(--l-surface);
  background: var(--l-text);  background: color-mix(in srgb, var(--l-text) 8%, transparent);
  color: inherit;
  font-variant-numeric: tabular-nums;
}
.tcpanel:not(.tcpanel--inline) .tcpanel__tab-n { padding: 0 4px; }
.tcpanel__tab--on .tcpanel__tab-n { background: var(--l-primary); background: color-mix(in srgb, var(--l-primary) 13%, transparent); color: var(--l-primary); }

.tcpanel__tools {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 10px 16px 6px;
}
.tcpanel__search {
  flex: 1;
  min-width: 0;
  display: flex;
  align-items: center;
  gap: 8px;
  height: 40px;
  padding: 0 6px 0 12px;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface);
  transition: border-color var(--dur-fast) var(--ease), background var(--dur-fast) var(--ease);
}
.tcpanel__search:hover { border-color: var(--l-primary); border-color: color-mix(in srgb, var(--l-primary) 40%, var(--l-outline)); }
.tcpanel__search:focus-within { border-color: var(--l-primary); background: var(--l-surface); }
.tcpanel__search-ic { color: var(--l-text-dim); flex: none; }
.tcpanel__search-in {
  flex: 1;
  min-width: 0;
  height: 100%;
  border: 0;
  outline: 0;
  background: transparent;
  color: var(--l-text);
  font-size: var(--fs-sm);
}
.tcpanel__search-in::placeholder { color: var(--l-text-dim); }
.tcpanel__search-in::-webkit-search-cancel-button { display: none; }
.tcpanel__search-clear { width: 28px; height: 28px; min-height: 0; padding: 0; flex: none; }
.tcpanel__sort { flex: none; width: 140px; }
.tcpanel__sort :deep(.ln-select__btn) { height: 40px; min-height: 0; border-radius: var(--radius-md); }

.tcpanel__states {
  display: flex;
  align-items: center;
  flex-wrap: nowrap;
  gap: 6px;
  padding: 2px 16px 10px;
  overflow-x: auto;
  scrollbar-width: none;
}
.tcpanel:not(.tcpanel--inline) .tcpanel__states { padding: 2px 12px 8px; gap: 4px; }
.tcpanel__states::-webkit-scrollbar { display: none; }
.tcstate {
  flex: none;
  height: 30px;
  min-height: 0;
  padding: 0 10px;
  border: 1px solid var(--l-outline);
  border-radius: var(--radius-pill);
  background: var(--l-surface);
  color: var(--l-text-dim);
  font-size: var(--fs-xs);
  font-weight: 500;
  gap: 5px;
  white-space: nowrap;
  transition: border-color var(--dur-fast) var(--ease), background var(--dur-fast) var(--ease), color var(--dur-fast) var(--ease);
}
.tcpanel:not(.tcpanel--inline) .tcstate { height: 26px; padding: 0 7px; font-size: var(--fs-xs); }
.tcstate:hover:not(:disabled) { border-color: var(--l-primary); color: var(--l-primary); background: var(--l-surface); transform: none; box-shadow: none; filter: none; }
.tcstate--on { border-color: var(--l-primary); color: var(--l-primary); background: var(--l-primary); background: color-mix(in srgb, var(--l-primary) 10%, var(--l-surface)); font-weight: 600; }
.tcstate--on:hover:not(:disabled) { border-color: var(--l-primary); color: var(--l-primary); background: var(--l-primary); background: color-mix(in srgb, var(--l-primary) 12%, var(--l-surface)); }
.tcstate em {
  font-style: normal;
  font-size: var(--fs-micro);
  line-height: 1.5;
  padding: 0 5px;
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
  font-variant-numeric: tabular-nums;
}
.tcstate--on em { background: var(--l-primary); background: color-mix(in srgb, var(--l-primary) 16%, transparent); }
.tcstate-clear { flex: none; height: 30px; min-height: 0; padding: 0 8px; border-color: transparent; font-size: var(--fs-xs); }
.tcpanel:not(.tcpanel--inline) .tcstate-clear { height: 26px; }

.tcpanel__warn {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 0 16px 8px;
  padding: 7px 10px;
  border: var(--stroke) solid var(--l-danger);
  border-radius: var(--radius-md);
  background: var(--l-surface);
  background: var(--l-danger);  background: color-mix(in srgb, var(--l-danger) 8%, var(--l-surface));
  color: var(--l-danger);
  font-size: var(--fs-xs);
}
.tcpanel__warn span { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }

.tcpanel__list {
  gap: 8px;
  padding: 6px 12px 14px;
  scrollbar-width: thin;
  scrollbar-color: var(--l-outline) transparent;
}
.tcpanel--inline .tcpanel__list { padding: 8px 16px 18px; gap: 9px; }

.tcgroup {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 2px 2px;
  color: var(--l-text-dim);
  font-size: var(--fs-xs);
  font-weight: 600;
  letter-spacing: .02em;
}
.tcgroup:first-child { padding-top: 0; }
.tcgroup__toggle {
  flex: none;
  height: 26px;
  min-height: 0;
  padding: 0 6px 0 2px;
  gap: 4px;
  border: 0;
  border-radius: var(--radius-sm);
  background: transparent;
  color: inherit;
  font-size: var(--fs-xs);
  font-weight: 600;
}
.tcgroup__toggle :deep(.ln-btn__text) { display: inline-flex; align-items: center; gap: 6px; }
.tcgroup__toggle:hover:not(:disabled) {
  transform: none;
  box-shadow: none;
  filter: none;
  background: transparent;
  color: var(--l-text);
}
.tcgroup__label { line-height: 1.4; }
.tcgroup__count {
  padding: 0 6px;
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
  font-size: var(--fs-micro);
  font-weight: 600;
  line-height: 1.5;
  font-variant-numeric: tabular-nums;
}
.tcgroup--collapsed .tcgroup__count { background: var(--l-primary); background: color-mix(in srgb, var(--l-primary) 12%, transparent); color: var(--l-primary); }
.tcgroup__line { flex: 1; height: 1px; background: var(--l-outline); }
.tcgroup--local { color: var(--l-primary); }

/* 任务卡片:进行中/暂停/失败展开显示进度与信息,已完成收成单行减少视觉噪音 */
.tctask {
  gap: 8px;
  padding: 12px 14px 12px 12px;
  border: var(--stroke) solid var(--l-outline);
  border-left: 3px solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface);
  box-shadow: none;
  transition: border-color var(--dur-fast) var(--ease), background var(--dur-fast) var(--ease);
}
.tcpanel__list > .tctask:first-child { border-top: var(--stroke) solid var(--l-outline); padding: 12px 14px 12px 12px; }
.tctask:hover { border-color: var(--l-primary); background: var(--l-surface); }
.tctask--running { border-left-color: var(--l-primary); }
.tctask--paused { border-left-color: var(--l-amber); }
.tctask--failed { border-left-color: var(--l-danger); }
.tctask--done, .tctask--canceled { border-left-color: var(--l-outline); }
.tctask--local { border-style: dashed; border-left-style: solid; }

.tctask__top { align-items: center; gap: 9px; }
.tctask__ic { width: 32px; height: 32px; border-radius: var(--radius-sm); }
.tctask__name { font-size: var(--fs-sm); font-weight: 600; color: var(--l-text); }
.tctask__ic[data-kind='upload'] { background: var(--l-primary); background: color-mix(in srgb, var(--l-primary) 13%, transparent); color: var(--l-primary); }
.tctask__ic[data-kind='download'] { background: var(--l-success); background: color-mix(in srgb, var(--l-success) 13%, transparent); color: var(--l-success); }
.tctask__ic[data-kind='photo_backup'] { background: var(--l-amber); background: color-mix(in srgb, var(--l-amber) 20%, transparent); color: var(--l-text); color: color-mix(in srgb, var(--l-amber) 72%, var(--l-text)); }
.tctask__badge {
  flex: none;
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
  font-size: var(--fs-micro);
  font-weight: 600;
  line-height: 1.5;
}
.tctask__badge[data-state='running'] { color: var(--l-primary); background: var(--l-primary); background: color-mix(in srgb, var(--l-primary) 12%, transparent); }
.tctask__badge[data-state='pending'] { color: var(--l-text-dim); background: var(--l-surface-high); }
.tctask__badge[data-state='paused'] { color: var(--l-amber); color: color-mix(in srgb, var(--l-amber) 72%, var(--l-text)); background: var(--l-amber); background: color-mix(in srgb, var(--l-amber) 20%, transparent); }
.tctask__badge[data-state='done'] { color: var(--l-success); background: var(--l-success); background: color-mix(in srgb, var(--l-success) 12%, transparent); }
.tctask__badge[data-state='failed'] { color: var(--l-danger); background: var(--l-danger); background: color-mix(in srgb, var(--l-danger) 12%, transparent); }
.tctask__badge[data-state='canceled'] { color: var(--l-text-dim); background: var(--l-surface-high); }
.tctask__bar { height: 6px; border: 0; border-radius: var(--radius-pill); overflow: hidden; background: var(--l-surface-high); }
.tctask__fill { border-radius: var(--radius-pill); transition: width 320ms var(--ease-out-expo); }
.tctask--paused .tctask__fill { background: var(--l-amber); }

.tctask__foot { align-items: center; gap: 10px; }
.tctask__meta { font-size: var(--fs-xs); line-height: 1.5; gap: 5px; }
.tctask__pct { color: var(--l-primary); font-weight: 600; }
.tctask__speed { color: var(--l-text); font-weight: 500; }
.tctask--failed .tctask__bar { display: none; }
.tctask--failed .tctask__meta {
  flex: 1;
  align-items: flex-start;
  padding: 6px 9px;
  border-radius: var(--radius-sm);
  background: var(--l-surface);
  background: var(--l-danger);  background: color-mix(in srgb, var(--l-danger) 7%, var(--l-surface));
  color: var(--l-danger);
  white-space: normal;
  word-break: break-word;
  line-height: 1.45;
  overflow: visible;
}
.tctask__meta--wrap { white-space: normal; word-break: break-word; }

/* 已结束/已取消:单行紧凑布局,隐藏满格进度条(仍保留 DOM class 供测试与状态判断) */
.tctask--done, .tctask--canceled {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: center;
  gap: 2px 12px;
  padding: 9px 12px;
}
.tcpanel__list > .tctask--done:first-child, .tcpanel__list > .tctask--canceled:first-child { padding: 9px 12px; }
.tctask--done .tctask__top, .tctask--canceled .tctask__top { grid-column: 1; min-width: 0; gap: 8px; }
.tctask--done .tctask__ic, .tctask--canceled .tctask__ic { width: 28px; height: 28px; }
.tctask--done .tctask__name, .tctask--canceled .tctask__name { flex: 0 1 auto; font-weight: 500; font-size: var(--fs-sm); }
.tctask--done .tctask__bar, .tctask--canceled .tctask__bar { display: none; }
.tctask--done .tctask__foot, .tctask--canceled .tctask__foot {
  grid-column: 2;
  grid-row: 1;
  justify-content: flex-end;
  flex-wrap: nowrap;
  gap: 8px;
}
.tctask--done .tctask__meta, .tctask--canceled .tctask__meta {
  max-width: 220px;
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.tctask--local.tctask--done { display: flex; }

.tctask__ops { align-items: center; gap: 2px; }
.tctask__ops :deep(.ln-btn) {
  height: 26px;
  padding: 0 8px;
  border: 1px solid transparent;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--l-text-dim);
  font-size: var(--fs-xs);
}
.tctask__ops :deep(.ln-btn:hover:not(:disabled)) {
  transform: none;
  filter: none;
  box-shadow: none;
  border-color: var(--l-outline);
  background: var(--l-surface-high);
  color: var(--l-primary);
}
.tctask__ops :deep(.ln-btn--danger:hover:not(:disabled)) { color: var(--l-danger); border-color: var(--l-danger); }
.tctask--done .tctask__ops :deep(.ln-btn--danger), .tctask--canceled .tctask__ops :deep(.ln-btn--danger) { color: var(--l-text-dim); }
.tctask--done .tctask__ops :deep(.ln-btn--danger:hover:not(:disabled)), .tctask--canceled .tctask__ops :deep(.ln-btn--danger:hover:not(:disabled)) { color: var(--l-danger); }

.tcskel {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 13px 12px;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
}
.tcskel__ic { width: 32px; height: 32px; border-radius: var(--radius-sm); background: var(--l-surface-high); animation: tcPulse 1.4s ease-in-out infinite; }
.tcskel__lines { flex: 1; display: flex; flex-direction: column; gap: 8px; }
.tcskel__l1, .tcskel__l2 { display: block; height: 9px; border-radius: var(--radius-pill); background: var(--l-surface-high); animation: tcPulse 1.4s ease-in-out infinite; }
.tcskel__l1 { width: 56%; }
.tcskel__l2 { width: 32%; animation-delay: .2s; }
@keyframes tcPulse { 0%, 100% { opacity: .45; } 50% { opacity: 1; } }

.tcpanel__empty { padding: var(--sp-5) 0; }

@media (max-width: 720px) {
  .tcpanel__conn { display: none; }
  .tcpanel__head { padding: 10px 12px 8px; }
  .tcpanel--inline .tcpanel__head { padding: 12px 12px 8px; }
  .tcpanel__tabs { margin: 0 12px 8px; }
  .tcpanel__tools { flex-wrap: wrap; padding: 8px 12px 2px; }
  .tcpanel__sort { width: 120px; }
  .tcpanel__states { padding-left: 12px; padding-right: 12px; }
  .tcpanel--inline .tcpanel__list { padding: 8px 12px 14px; }
  .tctask__badge { display: inline-flex; }
  .tctask__foot { flex-wrap: wrap; }
  .tctask__ops { margin-left: auto; }
  .tctask--failed .tctask__meta { flex-basis: 100%; }
  .tctask--done, .tctask--canceled { grid-template-columns: minmax(0, 1fr); gap: 4px; padding: 9px 10px; }
  .tcpanel__list > .tctask--done:first-child, .tcpanel__list > .tctask--canceled:first-child { padding: 9px 10px; }
  .tctask--done .tctask__top, .tctask--canceled .tctask__top { grid-column: 1; }
  .tctask--done .tctask__foot, .tctask--canceled .tctask__foot {
    grid-column: 1;
    grid-row: auto;
    width: 100%;
    justify-content: space-between;
  }
  .tctask--done .tctask__meta, .tctask--canceled .tctask__meta { max-width: none; }
}
</style>
