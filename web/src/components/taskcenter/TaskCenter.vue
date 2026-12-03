<script setup lang="ts">
// 统一任务中心面板(右下角唯一入口):上传 / 下载 / 照片备份统一管理,
// 支持暂停 / 恢复 / 重试 / 取消 / 移除。状态真源在服务端,这里只渲染 tasks store
// 并转发控制操作;上传的执行协程在本地引擎里,由 tasks store 通过
// setLocalTaskDriver 桥接驱动(见 stores/upload.ts)。
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import { fmtSize } from '@/lib/format'
import { fmtSpeed } from '@/lib/speedmeter'
import { useTaskStore, type TaskFilter } from '@/stores/tasks'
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

const KIND_ICON: Record<string, string> = { upload: 'upload', download: 'download', photo_backup: 'image' }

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
  return t.state === 'running' || t.state === 'pending'
}
function canResume(t: Task): boolean {
  return t.state === 'paused' || t.state === 'failed'
}
function canCancel(t: Task): boolean {
  return !isTerminal(t.state)
}
function canRemove(t: Task): boolean {
  return isTerminal(t.state)
}

const visibleCount = computed(() => serverRows.value.length + localRows.value.length)

/** 「其他」标签只显示本地任务,服务端任务列表在该标签下为空。 */
const serverRows = computed(() => (store.filter === 'local' ? [] : store.filtered))
/** 本地任务在「全部」与「其他」两个标签下都显示。 */
const localRows = computed(() => (store.filter === 'all' || store.filter === 'local' ? local.ordered : []))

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
function clearAllFinished(): void {
  store.clearFinished()
  local.clearFinished()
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
            <LnIcon name="list" :size="16" />
            任务中心
            <span v-if="store.totalProgress > 0" class="tcpanel__pct">{{ store.totalProgress }}%</span>
            <span class="tcpanel__conn" :class="{ 'tcpanel__conn--on': store.connected }" :title="store.connected ? '实时连接正常' : '实时连接断开'">●</span>
          </h3>
          <div class="tcpanel__head-actions">
            <button v-if="store.activeCount > 0" class="tcpanel__op" type="button" title="全部暂停" @click="store.pauseAll()">
              <LnIcon name="pause" :size="15" />
            </button>
            <button class="tcpanel__op" type="button" title="清除已完成" @click="clearAllFinished()">
              <LnIcon name="archive" :size="15" />
            </button>
            <button v-if="!props.inline" class="tcpanel__op" type="button" title="收起" @click="store.togglePanel()">
              <LnIcon name="x" :size="15" />
            </button>
          </div>
        </header>

        <nav class="tcpanel__tabs">
          <button
            v-for="tab in TABS"
            :key="tab.key"
            class="tcpanel__tab"
            :class="{ 'tcpanel__tab--on': store.filter === tab.key }"
            type="button"
            @click="store.setFilter(tab.key)"
          >
            <LnIcon :name="tab.icon" :size="13" />
            {{ tab.label }}
          </button>
        </nav>

        <div class="tcpanel__list">
          <p v-if="visibleCount === 0" class="tcpanel__empty">暂无任务,把文件拖到页面里即可上传</p>
          <div v-for="t in serverRows" :key="t.id" class="tctask" :class="`tctask--${t.state}`" :data-testid="`task-${t.id}`">
            <div class="tctask__top">
              <span class="tctask__ic" :data-kind="t.kind">
                <LnIcon :name="KIND_ICON[t.kind] || 'list'" :size="17" />
              </span>
              <span class="tctask__txt">
                <span class="tctask__name" :title="t.title">{{ t.title }}</span>
                <span class="tctask__meta" :data-state="t.state" :title="t.error">
                  <!-- 进行中 / 已暂停:进度 · 大小 · 速度 · 剩余时间 -->
                  <template v-if="t.state === 'running' || t.state === 'paused'">
                    <span v-if="hasPct(t)" class="tctask__pct">{{ pct(t) }}%</span>
                    <span class="tctask__dot">·</span>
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
                  <!-- 失败:优先显示原因 -->
                  <span v-else-if="t.state === 'failed'" class="tctask__meta--failed">
                    {{ t.error || '任务失败' }}
                  </span>
                  <!-- 等待 / 完成 / 取消:显示大小 -->
                  <span v-else :class="`tctask__meta--${t.state}`">
                    {{ progressText(t) || fmtSize(t.doneBytes) }}
                  </span>
                </span>
              </span>
              <span class="tctask__badge" :data-state="t.state">{{ stateLabel(t.state) }}</span>
              <span class="tctask__ops">
                <button v-if="canPause(t)" class="tctask__op" type="button" title="暂停" @click="store.pause(t.id)"><LnIcon name="pause" :size="14" /></button>
                <button v-if="canResume(t)" class="tctask__op" type="button" :title="t.state === 'failed' ? '重试' : '继续'" @click="store.resume(t.id)"><LnIcon name="refresh" :size="14" /></button>
                <button v-if="canCancel(t)" class="tctask__op" type="button" title="取消" @click="store.cancel(t.id)"><LnIcon name="x" :size="14" /></button>
                <button v-if="canRemove(t)" class="tctask__op" type="button" title="移除" @click="store.remove(t.id)"><LnIcon name="trash" :size="14" /></button>
              </span>
            </div>
            <div class="tctask__bar">
              <div
                class="tctask__fill"
                :class="{
                  'tctask__fill--err': t.state === 'failed',
                  'tctask__fill--done': t.state === 'done',
                }"
                :style="{ width: `${pct(t)}%` }"
              />
            </div>
          </div>

          <!-- 本地长任务:由各页面登记(ZIP 打包 / 自动整理 / 存储备份 / 保险箱),
               这里只汇总展示,不提供启停——控制仍在原页面,避免两处都能操作导致状态打架。 -->
          <div v-for="t in localRows" :key="`local:${t.id}`" class="tctask tctask--local" :data-testid="`local-task-${t.id}`">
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
                  'tctask__fill--indet': localPct(t) === null && t.state === 'running',
                }"
                :style="localPct(t) === null ? undefined : { width: `${localPct(t)}%` }"
              />
            </div>
          </div>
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
.tcfab:hover { box-shadow: 0 8px 22px rgb(15 23 42 / 18%); }
.tcfab--drag { cursor: grabbing; box-shadow: 0 14px 30px rgb(15 23 42 / 26%); transition: none; }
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
.tcpanel__conn { font-size: 10px; color: var(--l-text-dim); margin-left: 2px; }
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
  gap: 8px;
  padding: var(--sp-3) 2px;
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
  border-radius: 9px;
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
/* 操作常显(手机上无法 hover);默认低对比,悬浮变实底 */
.tctask__ops {
  flex: none;
  display: flex;
  gap: 2px;
}
.tctask__op {
  width: 28px;
  height: 28px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: 8px;
  background: transparent;
  color: var(--l-text-dim);
}
.tctask__op:hover {
  background: var(--l-surface-high);
  color: var(--l-text);
}
@media (max-width: 520px) {
  .tctask__badge { display: none; }
}

.tc-enter-active, .tc-leave-active { transition: all var(--dur) var(--ease); }
.tc-enter-from, .tc-leave-to { opacity: 0; transform: translateY(12px); }
</style>
