<script setup lang="ts">
// 存储页 · 巡检:快速(抽样哈希)/ 深度(全文件 SHA-256)一致性检查,只报告不修改。
import { computed, onActivated, onBeforeUnmount, onDeactivated, onMounted, ref } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnCard from '@/components/ui/LnCard.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import { fmtTime } from '@/lib/format'
import { toCsv, downloadCsv } from '@/lib/csv'
import { useLocalTaskStore } from '@/stores/localTasks'
import { toast } from '@/stores/toast'
import * as st from '@/api/modules/storage'
import { useStorageItems } from './storageShared'
import type { StorageTabApi } from './storageShared'

const props = defineProps<{ libFilter: string }>()
const emit = defineEmits<{ 'api-ready': [api: StorageTabApi] }>()

const { downloadItem, locateItem, libName } = useStorageItems()

const patrolLoading = ref(false)
const patrol = ref<st.PatrolStatus | null>(null)
const patrolHistory = ref<st.PatrolHistoryItem[]>([])

async function load() {
  patrolLoading.value = true
  try {
    const [s, h] = await Promise.all([st.patrolStatus(), st.patrolLast()])
    patrol.value = s
    patrolHistory.value = h.items
    if (s.running) void pollPatrol()
  } finally {
    patrolLoading.value = false
  }
}
const patrolGroups = computed(() => {
  const p = patrol.value
  if (!p) return [] as { title: string; items: st.PatrolItem[]; tone: string }[]
  return [
    { title: '内容已变化', items: p.changed, tone: 'warn' },
    { title: '文件缺失', items: p.missing, tone: 'bad' },
    { title: '读取失败', items: p.failed, tone: 'bad' }
  ].filter((g) => g.items.length > 0)
})
const patrolHasResult = computed(() => patrolGroups.value.length > 0)
const patrolIssueCount = computed(() =>
  patrolGroups.value.reduce((a, g) => a + g.items.length, 0)
)
async function copyPatrolList() {
  const text = patrolGroups.value
    .flatMap((g) => g.items.map((it) => `[${g.title}] ${it.path} — ${it.reason}`))
    .join('\n')
  if (!text) {
    toast('没有可复制的异常条目', 'info')
    return
  }
  try {
    if (typeof navigator !== 'undefined' && navigator.clipboard?.writeText) {
      await navigator.clipboard.writeText(text)
    } else {
      const ta = document.createElement('textarea')
      ta.value = text
      ta.style.position = 'fixed'
      ta.style.opacity = '0'
      document.body.appendChild(ta)
      ta.select()
      const ok = document.execCommand('copy')
      document.body.removeChild(ta)
      if (!ok) throw new Error('copy failed')
    }
    toast(`已复制 ${patrolIssueCount.value} 条异常清单`, 'ok')
  } catch {
    toast('复制失败，请改用「导出 CSV」', 'err')
  }
}
const patrolPct = computed(() => {
  const p = patrol.value
  if (!p || p.total <= 0) return 0
  return Math.min(100, Math.round((p.done / p.total) * 100))
})
const patrolClean = computed(() => {
  const p = patrol.value
  return !!p && !p.running && p.finishedAt > 0 && !patrolHasResult.value && !p.lastError
})

// 巡检是长任务,登记到任务中心做汇总展示(启停仍在本页)。
const localTasks = useLocalTaskStore()

function syncPatrolTask(
  status: {
    running: boolean
    mode?: string
    done?: number
    total?: number
    current?: string
  } | null
): void {
  if (status?.running) {
    const pct =
      status.total && status.total > 0 ? ((status.done ?? 0) / status.total) * 100 : undefined
    localTasks.upsert({
      id: 'patrol',
      kind: 'other',
      title: status.mode === 'deep' ? '深度校验巡检' : '快速巡检',
      detail: status.total ? `${status.done ?? 0}/${status.total} 项` : status.current || '',
      percent: pct
    })
    return
  }
  localTasks.remove('patrol')
}

// KeepAlive 下离开页签时等价于原来的「tab !== 巡检」轮询守卫
const active = ref(true)

let patrolTimer: number | null = null
function clearPatrolTimer() {
  if (patrolTimer !== null) {
    window.clearTimeout(patrolTimer)
    patrolTimer = null
  }
}
/** 巡检进行中每 1.5 秒刷新进度;离开本页签(被 KeepAlive 停用)时停止。 */
async function pollPatrol() {
  if (patrolTimer !== null) window.clearTimeout(patrolTimer)
  patrolTimer = window.setTimeout(async () => {
    if (!active.value) return
    try {
      patrol.value = await st.patrolStatus()
      syncPatrolTask(patrol.value)
      if (patrol.value?.running) void pollPatrol()
      else patrolHistory.value = (await st.patrolLast()).items
    } catch {
      /* 忽略 */
    }
  }, 1500)
}
async function startPatrol(mode: 'quick' | 'deep') {
  try {
    await st.patrolStart(mode, props.libFilter)
    toast(`校验巡检已启动(${mode === 'quick' ? '快速' : '深度'})`, 'info')
    patrol.value = await st.patrolStatus()
    syncPatrolTask(patrol.value)
    void pollPatrol()
  } catch (e) {
    toast(e instanceof Error ? e.message : '启动巡检失败', 'err')
  }
}
async function cancelPatrol() {
  try {
    await st.patrolCancel()
    toast('已请求取消', 'info')
    patrol.value = await st.patrolStatus()
    void pollPatrol()
  } catch (e) {
    toast(e instanceof Error ? e.message : '取消失败', 'err')
  }
}

function fmtDuration(sec: number): string {
  if (!Number.isFinite(sec) || sec <= 0) return '0 秒'
  if (sec < 60) return `${sec} 秒`
  return `${Math.floor(sec / 60)} 分 ${sec % 60} 秒`
}

function exportCsv(): boolean {
  if (!patrolHasResult.value) return false
  const rows = patrolGroups.value.flatMap((g) =>
    g.items.map((it) => [g.title, it.path, it.reason, it.size, fmtTime(it.modTime)])
  )
  downloadCsv('巡检结果.csv', toCsv(['类型', '虚拟路径', '原因', '大小(字节)', '修改时间'], rows))
  return true
}

onDeactivated(() => {
  active.value = false
  clearPatrolTimer()
})
onActivated(() => {
  active.value = true
})
onBeforeUnmount(clearPatrolTimer)

onMounted(() => emit('api-ready', { load, exportCsv }))
</script>

<template>
  <div class="stv__patrol-head">
    <LnBtn variant="primary" size="sm" :loading="patrol?.running" @click="startPatrol('quick')"
      >快速巡检</LnBtn
    >
    <LnBtn variant="tonal" size="sm" :loading="patrol?.running" @click="startPatrol('deep')"
      >深度巡检</LnBtn
    >
    <LnBtn v-if="patrol?.running" variant="danger" size="sm" @click="cancelPatrol">取消</LnBtn>
    <span class="stv__dim"
      >快速 = 大小 + 首尾 64KB 抽样哈希;深度 = 全文件 SHA-256(约 20MB/s),只报告不修改</span
    >
  </div>
  <div v-if="patrolLoading && !patrol" class="stv__skeleton-list">
    <span v-for="n in 5" :key="n" class="stv__skeleton stv__skeleton--row" />
  </div>
  <div v-if="patrol?.running" class="stv__patrol-progress">
    <p>
      {{ patrolPct }}% · {{ patrol.done }}/{{ patrol.total }}
      <span v-if="patrol.baseline"> · 已建立 {{ patrol.baseline }} 个签名基线</span>
      <span v-if="patrol.current" class="stv__dim"> · {{ patrol.current }}</span>
    </p>
    <div class="stv__patrol-bar">
      <div class="stv__patrol-fill" :style="{ width: `${patrolPct}%` }" />
    </div>
  </div>
  <template v-else-if="patrolHasResult">
    <div class="stv__patrol-actions">
      <LnIcon name="alert" :size="16" />
      <span class="stv__dim">
        共发现 <b>{{ patrolIssueCount }}</b> 个异常条目（{{ patrolGroups.length }} 类），仅为报告，不会自动修改文件
      </span>
      <span class="stv__spacer" />
      <LnBtn variant="ghost" size="sm" icon="copy" @click="copyPatrolList">复制清单</LnBtn>
    </div>
    <LnCard v-for="group in patrolGroups" :key="group.title" class="stv__card">
      <h3 class="stv__card-title">
        {{ group.title }}({{ group.items.length }})
        <span class="stv__pill" :class="`stv__pill--${group.tone}`">{{ group.items.length }}</span>
      </h3>
      <div v-for="it in group.items" :key="it.path" class="stv__patrolrow">
        <span class="stv__clip" :title="it.path">{{ it.path }}</span>
        <span class="stv__dim">{{ it.reason }}</span>
        <span class="stv__dim">{{ fmtTime(it.modTime) }}</span>
        <span class="stv__ops">
          <LnBtn variant="ghost" size="sm" icon="folder" title="在文件浏览中定位" @click="locateItem(it)" />
          <LnBtn variant="ghost" size="sm" icon="download" title="下载" @click="downloadItem(it.path)" />
        </span>
      </div>
    </LnCard>
  </template>
  <LnCard v-else-if="patrolClean" class="stv__card stv__patrol-ok">
    <LnIcon name="check" :size="26" />
    <div>
      <h3 class="stv__card-title">本次巡检未发现异常</h3>
      <p class="stv__dim">
        已检查 {{ patrol?.total ?? 0 }} 个文件
        <template v-if="patrol?.baseline"
          >,其中
          {{ patrol.baseline }} 个为首次建立签名基线(基线文件从下次巡检开始参与比对)</template
        >
        ,耗时
        {{
          fmtDuration(
            patrol?.finishedAt && patrol?.startedAt
              ? Math.round((patrol.finishedAt - patrol.startedAt) / 1000)
              : 0
          )
        }}
      </p>
    </div>
  </LnCard>
  <LnEmptyState
    v-else-if="!patrol?.running && !patrolLoading"
    icon="info"
    title="还没有巡检记录"
    hint="点击「快速巡检」或「深度巡检」开始;首次运行会先建立签名基线,不会修改任何文件"
  />

  <LnCard v-if="patrolHistory.length > 0" class="stv__card">
    <h3 class="stv__card-title">巡检历史(最近 {{ patrolHistory.length }} 次)</h3>
    <div class="stv__table stv__table--flat">
      <div class="stv__tr stv__tr--head stv__tr--hist">
        <span>时间</span><span>方式</span><span>存储库</span><span>变化 / 缺失 / 失败</span
        ><span>耗时</span>
      </div>
      <div
        v-for="(h, i) in patrolHistory"
        :key="`${h.startedAt}-${i}`"
        class="stv__tr stv__tr--hist"
      >
        <span class="stv__cell" data-label="时间">{{ fmtTime(h.startedAt) }}</span>
        <span class="stv__cell" data-label="方式">
          {{ h.mode === 'deep' ? '深度' : '快速' }}<template v-if="h.cancelled">(已取消)</template>
        </span>
        <span class="stv__cell" data-label="存储库">{{ libName(h.libId) }}</span>
        <span class="stv__cell" data-label="变化 / 缺失 / 失败">
          {{ h.changed }} / {{ h.missing }} / {{ h.failed }}
          <span class="stv__dim"
            >(共 {{ h.total }}<template v-if="h.baseline">,新基线 {{ h.baseline }}</template
            >)</span
          >
        </span>
        <span class="stv__cell" data-label="耗时">{{ fmtDuration(h.durationSec) }}</span>
      </div>
    </div>
  </LnCard>
</template>

<style scoped>
.stv__spacer {
  flex: 1;
}
.stv__patrol-actions {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  flex-wrap: wrap;
  padding: var(--sp-2) var(--sp-3);
  border-radius: var(--radius-md);
  border: var(--stroke);  border: var(--stroke) solid color-mix(in srgb, var(--l-amber) 45%, var(--l-outline));
  background: var(--l-amber);  background: color-mix(in srgb, var(--l-amber) 8%, var(--l-surface));
  color: var(--l-amber);
}
.stv__patrol-actions .stv__dim b {
  color: var(--l-text);
}
.stv__card {
  padding: var(--sp-3);
}
.stv__card-title {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: var(--fs-sm);
  font-weight: 600;
  letter-spacing: 0.01em;
  color: var(--l-text);
  margin-bottom: var(--sp-2);
}
/* 小标题前加一段主色短杠,和正文拉开层级 */
.stv__card-title::before {
  content: '';
  flex: none;
  width: 3px;
  height: 13px;
  border-radius: 2px;
  background: var(--l-primary);
}
.stv__hb-head .stv__card-title {
  margin-bottom: 0;
}
.stv__skeleton {
  display: block;
  border-radius: var(--radius-sm);
  background: var(--l-surface-high); /* fallback: color-mix 不支持时 */
  background: linear-gradient(
    90deg,
    var(--l-surface-high) 25%,
    color-mix(in srgb, var(--l-surface-high) 55%, var(--l-outline)) 50%,
    var(--l-surface-high) 75%
  );
  background-size: 200% 100%;
  animation: stvSkeleton 1.2s ease-in-out infinite;
}
.stv__skeleton-list {
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
  padding: var(--sp-3);
}
.stv__skeleton--row {
  height: 18px;
}
.stv__table {
  display: flex;
  flex-direction: column;
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
  overflow: hidden;
}
.stv__table--flat {
  border: none;
  background: transparent;
}
.stv__tr {
  display: grid;
  grid-template-columns: 2fr 1fr 1fr 1fr auto;
  gap: var(--sp-2);
  align-items: center;
  padding: var(--sp-2) var(--sp-3);
  font-size: var(--fs-sm);
  border-bottom: var(--stroke) solid var(--l-outline);
}
.stv__tr:not(.stv__tr--head):hover {
  background: var(--l-surface-high);
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 7%, transparent);
  box-shadow: inset 2px 0 0 var(--l-primary);
}

.stv__tr--hist {
  grid-template-columns: 150px 90px minmax(0, 1fr) 170px 90px;
}
.stv__tr:last-child {
  border-bottom: none;
}
.stv__tr--head {
  color: var(--l-text-dim);
  font-size: var(--fs-caption);
  background: var(--l-surface-high);
}
.stv__clip {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.stv__ops {
  display: inline-flex;
  gap: var(--sp-1);
}
.stv__ops :deep(.ln-btn) {
  position: relative;
  width: 26px;
  height: 26px;
  min-height: var(--icon-hit-sm);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  padding: 0;
  border-radius: var(--radius-sm);
  color: var(--l-text-dim);
  /* 命中区伪元素会超出按钮盒;LnBtn 默认 overflow:hidden 会裁掉它,这里放开 */
  overflow: visible;
}
/* 命中区:透明覆盖层,扩大可点击范围(审核 §三.6 桌面 ≥36 / 移动 ≥44),不改变视觉布局 */
.stv__ops :deep(.ln-btn::before) {
  content: '';
  position: absolute;
  inset: 50% auto auto 50%;
  transform: translate(-50%, -50%);
  width: 36px;
  height: 36px;
}
@media (max-width: 900px) {
  .stv__ops :deep(.ln-btn::before) {
    width: 44px;
    height: 44px;
  }
}
.stv__ops :deep(.ln-btn:hover) {
  color: var(--l-text);
  background: var(--l-surface-high);
}
.stv__pill {
  display: inline-block;
  padding: 1px 8px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-xs);
  border: var(--stroke) solid var(--l-outline);
}
.stv__dim {
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.stv__dup-head,
.stv__patrol-head,
.stv__org-head {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  flex-wrap: wrap;
}
.stv__duprow .stv__ops {
  justify-content: flex-end;
}
.stv__patrol-progress {
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
  font-size: var(--fs-sm);
}
.stv__patrol-bar {
  height: 6px;
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
}
.stv__patrol-fill {
  height: 100%;
  border-radius: var(--radius-pill);
  background: var(--l-primary);
  transition: width var(--dur) var(--ease);
}
.stv__patrolrow {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto 100px 60px;
  gap: var(--sp-2);
  align-items: center;
  font-size: var(--fs-xs);
  padding: 3px 0;
}
.stv__kind-top .stv__clip {
  min-width: 0;
  flex: 1;
}
.stv__patrol-ok {
  display: flex;
  align-items: flex-start;
  gap: var(--sp-3);
  color: var(--l-success);
}
.stv__patrol-ok .stv__card-title {
  margin-bottom: 4px;
  color: var(--l-text);
}
@media (max-width: 720px) {
  .stv__tr--head {
    display: none;
  }
  .stv__tr {
    grid-template-columns: 1fr !important;
    gap: 4px;
    padding: var(--sp-3);
    border-bottom: var(--stroke) solid var(--l-outline);
  }
  .stv__tr .stv__cell {
    display: flex;
    align-items: center;
    gap: var(--sp-2);
  }
  .stv__tr .stv__cell[data-label]:not([data-label=''])::before {
    content: attr(data-label);
    flex: none;
    min-width: 68px;
    color: var(--l-text-dim);
  }
  .stv__tr .stv__checkcell {
    justify-content: flex-end;
  }
  .stv__duprow .stv__ops {
    grid-column: 3;
  }
  .stv__patrolrow {
    grid-template-columns: 1fr;
  }
  .stv__patrolrow .stv__ops {
    justify-content: flex-end;
  }
}
@keyframes stvSkeleton {
  from {
    background-position: 200% 0;
  }
  to {
    background-position: -200% 0;
  }
}
</style>

<style scoped src="./storageTabs.css"></style>
