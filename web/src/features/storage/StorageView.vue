<script setup lang="ts">
// 存储空间分析:概览 / 趋势 / 磁盘健康 / 大文件 / 重复文件 / 巡检 / 自动整理。
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnCard from '@/components/ui/LnCard.vue'
import LnChip from '@/components/ui/LnChip.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnModal from '@/components/ui/LnModal.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnSelect from '@/components/ui/LnSelect.vue'
import { rawDownloadUrl } from '@/api/modules/files'
import { useAppStore } from '@/stores/app'
import { toast } from '@/stores/toast'
import { fmtSize, fmtTime } from '@/lib/format'
import { areaChart } from '@/lib/charts'
import * as st from '@/api/modules/storage'
import type { OrganizeJob, OrganizeRule, OrganizeMatch, OrganizeAction } from '@/api/modules/storage'

type RuleDraft = OrganizeRule & { match: Required<OrganizeMatch>; action: Required<OrganizeAction> }

const app = useAppStore()

const TABS = ['概览', '趋势', '磁盘健康', '大文件', '重复文件', '巡检', '自动整理'] as const
const tab = ref<(typeof TABS)[number]>('概览')
const libFilter = ref('')
const libOptions = computed(() => [
  { value: '', label: '全部存储库' },
  ...app.enabledLibs.map((l) => ({ value: l.id, label: l.name })),
])
const ruleLibOptions = computed(() => app.enabledLibs.map((l) => ({ value: l.id, label: l.name })))
const kindOptions = [
  { value: '', label: '不限' },
  { value: 'video', label: '视频' },
  { value: 'image', label: '图片' },
  { value: 'audio', label: '音频' },
  { value: 'doc', label: '文档' },
  { value: 'archive', label: '压缩包' },
]
const groupByOptions = [
  { value: '', label: '不分组' },
  { value: 'ext', label: '按扩展名' },
  { value: 'kind', label: '按类型' },
  { value: 'yearmonth', label: '按年月' },
]

// ---- 概览 ----
const summary = ref<st.StorageSummaryLib[] | null>(null)

// ---- 趋势 ----
const trendDays = ref(30)
const trendSvg = ref('')
const trendDelta = ref(0)

// ---- 磁盘健康 ----
const health = ref<st.DiskHealthResp | null>(null)

// ---- 大文件 ----
const large = ref<st.LargeItem[]>([])

// ---- 重复文件 ----
const dups = ref<st.DupStatus | null>(null)

// ---- 巡检 ----
const patrol = ref<st.PatrolStatus | null>(null)

// ---- 自动整理 ----
const rules = ref<OrganizeRule[]>([])
const jobs = ref<OrganizeJob[]>([])
const orgStatus = ref<{ running: boolean; done?: number; total?: number; moved?: number } | null>(null)
const ruleEditorOpen = ref(false)
const ruleDraft = ref<(OrganizeRule & { match: Required<OrganizeMatch>; action: Required<OrganizeAction> }) | null>(null)
const previewOpen = ref(false)
const previewItems = ref<{ path: string; dest: string; conflict: boolean }[]>([])

async function loadTab(t: (typeof TABS)[number]) {
  try {
    if (t === '概览' && !summary.value) summary.value = (await st.storageSummary()).libs
    if (t === '趋势') await loadTrend()
    if (t === '磁盘健康' && !health.value) health.value = await st.disksHealth(libFilter.value || 'added')
    if (t === '大文件') await loadLarge()
    if (t === '重复文件') {
      dups.value = await st.dupStatus()
      void pollDup()
    }
    if (t === '巡检') {
      patrol.value = await st.patrolStatus()
      void pollPatrol()
    }
    if (t === '自动整理') await loadOrg()
  } catch (e) {
    toast(e instanceof Error ? e.message : '加载失败', 'err')
  }
}

function switchTab(t: (typeof TABS)[number]) {
  tab.value = t
  void loadTab(t)
}

// 趋势
async function loadTrend() {
  const r = await st.storageTrend(trendDays.value)
  const total = r.libs.map((l) => l.points)
  const n = Math.max(...total.map((p) => p.length), 0)
  const merged: { t: number; bytes: number }[] = []
  for (let i = 0; i < n; i++) {
    let t = 0
    let sum = 0
    for (const p of total) {
      if (p[i]) {
        t = p[i].t
        sum += p[i].bytes
      }
    }
    if (t > 0) merged.push({ t, bytes: sum })
  }
  trendSvg.value = areaChart(merged, { w: 720, h: 200 })
  const deltas = r.libs.flatMap((l) => l.points.map((p) => p.delta))
  trendDelta.value = merged.length >= 2 ? merged[merged.length - 1].bytes - merged[0].bytes : 0
  void deltas
}

// 大文件
async function loadLarge() {
  const r = await st.storageLarge(libFilter.value, 30)
  large.value = Array.isArray(r) ? r : r.items ?? []
}

async function deleteLarge(item: st.LargeItem) {
  if (!confirm(`把「${item.name}」移入回收站?`)) return
  try {
    const { remove } = await import('@/api/modules/files')
    await remove(item.path)
    toast('已移入回收站', 'ok')
    await loadLarge()
  } catch (e) {
    toast(e instanceof Error ? e.message : '删除失败', 'err')
  }
}

// 重复文件轮询
let dupTimer: number | null = null
async function pollDup() {
  if (dupTimer !== null) window.clearTimeout(dupTimer)
  dupTimer = window.setTimeout(async () => {
    if (tab.value !== '重复文件') return
    try {
      dups.value = await st.dupStatus()
      if (dups.value?.scanning) void pollDup()
    } catch {
      /* 忽略 */
    }
  }, 2000)
}
async function startDupScan() {
  await st.dupScan()
  toast('重复文件扫描已开始(抽样哈希,需人工确认后才会删除)', 'info')
  dups.value = await st.dupStatus()
  void pollDup()
}

// 巡检轮询
let patrolTimer: number | null = null
async function pollPatrol() {
  if (patrolTimer !== null) window.clearTimeout(patrolTimer)
  patrolTimer = window.setTimeout(async () => {
    if (tab.value !== '巡检') return
    try {
      patrol.value = await st.patrolStatus()
      if (patrol.value?.running) void pollPatrol()
    } catch {
      /* 忽略 */
    }
  }, 1500)
}
async function startPatrol(mode: 'quick' | 'deep') {
  await st.patrolStart(mode, libFilter.value)
  toast(`校验巡检已启动(${mode === 'quick' ? '快速' : '深度'})`, 'info')
  patrol.value = await st.patrolStatus()
  void pollPatrol()
}

// 自动整理
async function loadOrg() {
  const [r1, r2, r3] = await Promise.all([st.organizeRules(), st.organizeJobs(), st.organizeStatus()])
  rules.value = r1.rules
  jobs.value = r2.jobs
  orgStatus.value = r3
  if (r3.running) setTimeout(() => tab.value === '自动整理' && loadOrg(), 1500)
}

function normalizeDraft(r: OrganizeRule): RuleDraft {
  return {
    ...JSON.parse(JSON.stringify(r)),
    match: { pathPrefix: '', nameContains: '', exts: [], kind: '', minSizeMB: 0, maxSizeMB: 0, olderThanDays: 0, ...r.match },
    action: { groupBy: '', ...r.action },
  } as RuleDraft
}

function newRule() {
  ruleDraft.value = normalizeDraft({
    id: '',
    name: '新规则',
    enabled: true,
    libId: app.enabledLibs[0]?.id ?? '',
    match: {},
    action: { moveTo: '' },
  })
  ruleEditorOpen.value = true
}
function editRule(r: OrganizeRule) {
  ruleDraft.value = normalizeDraft(r)
  ruleEditorOpen.value = true
}

async function previewRule() {
  if (!ruleDraft.value) return
  try {
    const r = await st.organizePreview(ruleDraft.value)
    previewItems.value = r.items ?? []
    previewOpen.value = true
  } catch (e) {
    toast(e instanceof Error ? e.message : '预览失败', 'err')
  }
}

async function saveRule() {
  if (!ruleDraft.value) return
  try {
    const next = [...rules.value]
    const i = next.findIndex((x) => x.id === ruleDraft.value!.id)
    if (i >= 0) next[i] = ruleDraft.value
    else next.push(ruleDraft.value)
    await st.organizeSaveRules(next)
    toast('规则已保存', 'ok')
    ruleEditorOpen.value = false
    await loadOrg()
  } catch (e) {
    toast(e instanceof Error ? e.message : '保存失败', 'err')
  }
}

async function toggleRule(r: OrganizeRule) {
  try {
    await st.organizeSaveRules(rules.value.map((x) => (x.id === r.id ? { ...x, enabled: !x.enabled } : x)))
    await loadOrg()
  } catch (e) {
    toast(e instanceof Error ? e.message : '操作失败', 'err')
  }
}

async function runRule(r: OrganizeRule) {
  if (!confirm(`执行「${r.name}」?执行前会移动命中的文件(不删除),可用撤销回搬。`)) return
  try {
    await st.organizeRun(r)
    toast('整理任务已开始', 'info')
    await loadOrg()
  } catch (e) {
    toast(e instanceof Error ? e.message : '执行失败', 'err')
  }
}

async function undoJob(j: OrganizeJob) {
  if (!confirm(`撤销作业「${j.ruleName}」?将按日志倒序回搬。`)) return
  try {
    await st.organizeUndo(j.jobId)
    toast('撤销任务已开始', 'info')
    await loadOrg()
  } catch (e) {
    toast(e instanceof Error ? e.message : '撤销失败', 'err')
  }
}

function downloadItem(path: string) {
  location.href = rawDownloadUrl(path)
}

const healthClass = (s: string) => (s === 'Healthy' ? 'ok' : s === 'Warning' ? 'warn' : 'bad')
const dupTotalWaste = computed(() => (dups.value?.groups ?? []).reduce((a, g) => a + g.size * (g.count - 1), 0))

onMounted(() => void loadTab('概览'))
onBeforeUnmount(() => {
  if (dupTimer !== null) window.clearTimeout(dupTimer)
  if (patrolTimer !== null) window.clearTimeout(patrolTimer)
})
</script>

<template>
  <div class="stv">
    <div class="stv__tabs">
      <LnChip v-for="t in TABS" :key="t" :active="tab === t" clickable @click="switchTab(t)">{{ t }}</LnChip>
      <LnSelect v-model="libFilter" class="stv__select" :options="libOptions" title="按存储库过滤" @change="loadTab(tab)" />
    </div>

    <!-- 概览 -->
    <template v-if="tab === '概览'">
      <LnSpinner v-if="!summary" class="stv__loading" />
      <div v-else class="stv__summary">
        <LnCard v-for="l in summary" :key="l.id" class="stv__sumcard">
          <div class="stv__sumrow">
            <span class="stv__sumname">{{ l.name }}</span>
            <span class="stv__summeta">{{ l.files.toLocaleString() }} 文件 · {{ fmtSize(l.bytes) }}</span>
          </div>
          <p class="stv__sumpath">{{ l.path }}</p>
        </LnCard>
        <p v-if="summary.length === 0" class="stv__empty-hint">还没有存储库</p>
      </div>
    </template>

    <!-- 趋势 -->
    <template v-else-if="tab === '趋势'">
      <LnCard class="stv__card">
        <div class="stv__trend-head">
          <div class="stv__trend-delta" :class="{ 'stv__trend-delta--up': trendDelta > 0 }">
            {{ trendDelta > 0 ? `区间增长 ${fmtSize(trendDelta)}` : trendDelta < 0 ? `区间减少 ${fmtSize(-trendDelta)}` : '容量持平' }}
          </div>
          <div class="stv__trend-days">
            <LnChip v-for="d in [7, 30, 90]" :key="d" :active="trendDays === d" clickable @click="trendDays = d; loadTrend()">{{ d }} 天</LnChip>
          </div>
        </div>
        <!-- eslint-disable-next-line vue/no-v-html -->
        <div class="stv__chart" v-html="trendSvg" />
      </LnCard>
    </template>

    <!-- 磁盘健康 -->
    <template v-else-if="tab === '磁盘健康'">
      <LnEmptyState v-if="health && !health.supported" icon="info" title="当前环境不支持磁盘健康查询" :hint="health.reason" />
      <div v-else-if="health" class="stv__table">
        <div class="stv__tr stv__tr--head">
          <span>盘符</span><span>型号</span><span>类型</span><span>健康</span><span>卷容量</span><span>可用</span>
        </div>
        <div v-for="d in health.disks" :key="d.drive + d.model" class="stv__tr">
          <span>{{ d.drive }}</span>
          <span class="stv__clip">{{ d.model }}</span>
          <span>{{ d.mediaType }}</span>
          <span><span class="stv__pill" :class="`stv__pill--${healthClass(d.healthStatus)}`">{{ d.healthStatus }}</span></span>
          <span>{{ d.totalGB }} GB</span>
          <span>{{ d.freeGB }} GB</span>
        </div>
      </div>
      <p v-if="health?.note" class="stv__note">{{ health.note }}</p>
    </template>

    <!-- 大文件 -->
    <template v-else-if="tab === '大文件'">
      <div class="stv__table">
        <div class="stv__tr stv__tr--head"><span>文件</span><span>大小</span><span>修改时间</span><span></span></div>
        <div v-for="it in large" :key="it.path" class="stv__tr">
          <span class="stv__clip" :title="it.path">{{ it.name }}</span>
          <span>{{ fmtSize(it.size) }}</span>
          <span>{{ fmtTime(it.modTime) }}</span>
          <span class="stv__ops">
            <button class="stv__op" type="button" title="下载" @click="downloadItem(it.path)"><LnIcon name="download" :size="14" /></button>
            <button class="stv__op stv__op--danger" type="button" title="移入回收站" @click="deleteLarge(it)"><LnIcon name="trash" :size="14" /></button>
          </span>
        </div>
        <p v-if="large.length === 0" class="stv__empty-hint">暂无数据</p>
      </div>
    </template>

    <!-- 重复文件 -->
    <template v-else-if="tab === '重复文件'">
      <div class="stv__dup-head">
        <LnBtn variant="primary" size="sm" icon="search" :loading="dups?.scanning" @click="startDupScan">
          {{ dups?.scanning ? '扫描中…' : '开始扫描' }}
        </LnBtn>
        <span v-if="dups && !dups.scanning" class="stv__dim">
          {{ dups.groups.length }} 组疑似重复 · 疑似浪费 {{ fmtSize(dupTotalWaste) }}(删除前请人工确认)
        </span>
      </div>
      <div v-for="(g, i) in dups?.groups ?? []" :key="i" class="stv__dupgroup">
        <p class="stv__dupg-title">{{ g.count }} 个文件 · 每个 {{ fmtSize(g.size) }}</p>
        <div v-for="it in g.items" :key="it.path" class="stv__duprow">
          <span class="stv__clip" :title="it.path">{{ it.path }}</span>
          <span class="stv__ops">
            <button class="stv__op" type="button" title="下载" @click="downloadItem(it.path)"><LnIcon name="download" :size="13" /></button>
          </span>
        </div>
      </div>
    </template>

    <!-- 巡检 -->
    <template v-else-if="tab === '巡检'">
      <div class="stv__patrol-head">
        <LnBtn variant="primary" size="sm" :loading="patrol?.running" @click="startPatrol('quick')">快速巡检</LnBtn>
        <LnBtn variant="tonal" size="sm" :loading="patrol?.running" @click="startPatrol('deep')">深度巡检</LnBtn>
        <LnBtn v-if="patrol?.running" variant="danger" size="sm" @click="st.patrolCancel(); toast('已请求取消', 'info')">取消</LnBtn>
        <span class="stv__dim">快速 = 大小 + 首尾 64KB 抽样哈希;深度 = 全文件 SHA-256(约 20MB/s),只报告不修改</span>
      </div>
      <div v-if="patrol?.running" class="stv__patrol-progress">
        <p>{{ patrol.done }}/{{ patrol.total }} · {{ patrol.current }}</p>
        <div class="stv__patrol-bar"><div class="stv__patrol-fill" :style="{ width: `${patrol.total > 0 ? Math.round((patrol.done / patrol.total) * 100) : 0}%` }" /></div>
      </div>
      <template v-else-if="patrol && !patrol.running && (patrol.changed.length + patrol.missing.length + patrol.failed.length > 0)">
        <LnCard v-for="(group, key) in { 内容已变化: patrol.changed, 文件缺失: patrol.missing, 读取失败: patrol.failed }" :key="key" class="stv__card">
          <h3 class="stv__card-title">{{ key }}({{ group.length }})</h3>
          <div v-for="it in group" :key="it.path" class="stv__duprow">
            <span class="stv__clip">{{ it.path }}</span><span class="stv__dim">{{ it.reason }}</span>
          </div>
        </LnCard>
      </template>
      <p v-else class="stv__dim stv__patrol-done">暂无巡检结果</p>
    </template>

    <!-- 自动整理 -->
    <template v-else-if="tab === '自动整理'">
      <div class="stv__org-head">
        <LnBtn variant="primary" size="sm" icon="plus" @click="newRule">新建规则</LnBtn>
        <span v-if="orgStatus?.running" class="stv__dim">执行中 {{ orgStatus.done ?? 0 }}/{{ orgStatus.total ?? 0 }}(已移动 {{ orgStatus.moved ?? 0 }})</span>
        <span class="stv__dim">整理只移动文件,不删除;执行后可整体撤销</span>
      </div>
      <div class="stv__table">
        <div class="stv__tr stv__tr--head"><span>规则</span><span>匹配</span><span>动作</span><span>状态</span><span></span></div>
        <div v-for="r in rules" :key="r.id" class="stv__tr">
          <span>{{ r.name }}</span>
          <span class="stv__clip">
            {{ [r.match.pathPrefix, r.match.exts?.length ? `扩展名 ${r.match.exts.join('/')}` : '', r.match.nameContains, r.match.kind, r.match.olderThanDays ? `>${r.match.olderThanDays}天` : ''].filter(Boolean).join(' · ') || '全部' }}
          </span>
          <span class="stv__clip">移到 {{ r.action.moveTo }}{{ r.action.groupBy ? ` · 按${r.action.groupBy}分组` : '' }}</span>
          <span><span class="stv__pill" :class="r.enabled ? 'stv__pill--ok' : 'stv__pill--idle'">{{ r.enabled ? '启用' : '停用' }}</span></span>
          <span class="stv__ops">
            <button class="stv__op" type="button" title="编辑" @click="editRule(r)"><LnIcon name="edit" :size="14" /></button>
            <button class="stv__op" type="button" :title="r.enabled ? '停用' : '启用'" @click="toggleRule(r)"><LnIcon :name="r.enabled ? 'eye' : 'eye-off'" :size="14" /></button>
            <button class="stv__op" type="button" title="执行" @click="runRule(r)"><LnIcon name="play" :size="14" /></button>
          </span>
        </div>
        <p v-if="rules.length === 0" class="stv__empty-hint">还没有规则</p>
      </div>

      <h3 class="stv__jobs-title">最近作业</h3>
      <div class="stv__table">
        <div class="stv__tr stv__tr--head"><span>规则</span><span>类型</span><span>时间</span><span>结果</span><span></span></div>
        <div v-for="j in jobs" :key="j.jobId" class="stv__tr">
          <span>{{ j.ruleName }}</span>
          <span>{{ j.kind === 'run' ? '整理' : '撤销' }}</span>
          <span>{{ fmtTime(j.startedAt) }}</span>
          <span>移动 {{ j.moved }} · 跳过 {{ j.skipped }} · 失败 {{ j.failed }}</span>
          <span class="stv__ops">
            <button v-if="j.kind === 'run' && j.moved > 0" class="stv__op" type="button" title="撤销此作业" @click="undoJob(j)"><LnIcon name="refresh" :size="14" /></button>
          </span>
        </div>
        <p v-if="jobs.length === 0" class="stv__empty-hint">还没有作业</p>
      </div>

      <!-- 规则编辑器 -->
      <LnModal v-model="ruleEditorOpen" title="整理规则" width="520px">
        <div v-if="ruleDraft" class="stv__ruleform">
          <LnField label="规则名称"><LnInput v-model="ruleDraft.name" /></LnField>
          <LnField label="存储库">
            <LnSelect v-model="ruleDraft.libId" class="stv__select stv__select--full" :options="ruleLibOptions" full />
          </LnField>
          <LnField label="路径前缀" hint="库内子目录前缀,留空 = 整个库">
            <LnInput v-model="ruleDraft.match.pathPrefix" placeholder="如 photos/" />
          </LnField>
          <LnField label="扩展名" hint="逗号分隔,如 jpg, png">
            <LnInput :model-value="(ruleDraft.match.exts ?? []).join(', ')" placeholder="jpg, png" @update:model-value="ruleDraft!.match.exts = $event.split(',').map((s: string) => s.trim()).filter(Boolean)" />
          </LnField>
          <LnField label="文件类型">
            <LnSelect v-model="ruleDraft.match.kind" class="stv__select stv__select--full" :options="kindOptions" full />
          </LnField>
          <LnField label="超过天数" hint="只整理修改时间早于 N 天的文件,0 = 不限">
            <LnInput v-model.number="ruleDraft.match.olderThanDays" placeholder="0" />
          </LnField>
          <LnField label="目标目录" hint="库内相对路径,如 sorted/2024">
            <LnInput v-model="ruleDraft.action.moveTo" placeholder="sorted/" />
          </LnField>
          <LnField label="子分组">
            <LnSelect v-model="ruleDraft.action.groupBy" class="stv__select stv__select--full" :options="groupByOptions" full />
          </LnField>
        </div>
        <template #footer>
          <LnBtn variant="ghost" @click="ruleEditorOpen = false">取消</LnBtn>
          <LnBtn variant="tonal" @click="previewRule">预览</LnBtn>
          <LnBtn variant="primary" @click="saveRule">保存</LnBtn>
        </template>
      </LnModal>

      <!-- 预览结果 -->
      <LnModal v-model="previewOpen" title="预览(前 50 条)" width="640px">
        <div v-for="(it, i) in previewItems.slice(0, 50)" :key="i" class="stv__duprow">
          <span class="stv__clip">{{ it.path }}</span>
          <span class="stv__dim">→ {{ it.dest }}{{ it.conflict ? ' ⚠ 同名冲突' : '' }}</span>
        </div>
        <p v-if="previewItems.length === 0" class="stv__dim">没有命中的文件</p>
      </LnModal>
    </template>
  </div>
</template>

<style scoped>
.stv { display: flex; flex-direction: column; gap: var(--sp-3); }
.stv__tabs { display: flex; align-items: center; gap: var(--sp-2); flex-wrap: wrap; }
.stv__select {
  min-height: 34px;
  padding: 0 var(--sp-2);
  background: var(--l-surface-high);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  color: var(--l-text);
  font-size: var(--fs-sm);
}
.stv__select--full { width: 100%; }
.stv__loading { align-self: center; margin: var(--sp-8) 0; }
.stv__card { padding: var(--sp-3); }
.stv__card-title { font-size: var(--fs-sm); color: var(--l-text-dim); margin-bottom: var(--sp-2); }

.stv__summary { display: grid; grid-template-columns: repeat(auto-fill, minmax(240px, 1fr)); gap: var(--sp-3); }
.stv__sumcard { display: flex; flex-direction: column; gap: var(--sp-1); }
.stv__sumrow { display: flex; justify-content: space-between; gap: var(--sp-2); }
.stv__sumname { font-size: var(--fs-md); font-weight: 600; }
.stv__summeta { font-size: var(--fs-caption); color: var(--l-text-dim); }
.stv__sumpath { font-size: var(--fs-xs); color: var(--l-text-dim); word-break: break-all; }
.stv__empty-hint { font-size: var(--fs-sm); color: var(--l-text-dim); padding: var(--sp-3); }

.stv__trend-head { display: flex; justify-content: space-between; align-items: center; flex-wrap: wrap; gap: var(--sp-2); }
.stv__trend-delta { font-size: var(--fs-sm); color: var(--l-success); }
.stv__trend-delta--up { color: var(--l-amber); }
.stv__trend-days { display: flex; gap: var(--sp-2); }
.stv__chart :deep(svg) { width: 100%; height: auto; }
.stv__chart :deep(.chart-grid) { stroke: var(--l-outline); stroke-width: 1; }
.stv__chart :deep(.chart-tick) { fill: var(--l-text-dim); font-size: 10px; }
.stv__chart :deep(.chart-area) { fill: color-mix(in srgb, var(--l-primary) 18%, transparent); }
.stv__chart :deep(.chart-line) { stroke: var(--l-primary); stroke-width: 2; fill: none; }
.stv__chart :deep(.chart-dot) { fill: var(--l-primary); }
.stv__chart :deep(.chart-val) { fill: var(--l-text); font-size: 10px; }
.stv__chart :deep(.chart-empty) { fill: var(--l-text-dim); font-size: 13px; }

.stv__table { display: flex; flex-direction: column; background: var(--l-surface); border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-lg); overflow: hidden; }
.stv__tr {
  display: grid;
  grid-template-columns: 2fr 1fr 1fr 1fr auto;
  gap: var(--sp-2);
  align-items: center;
  padding: var(--sp-2) var(--sp-3);
  font-size: var(--fs-sm);
  border-bottom: var(--stroke) solid var(--l-outline);
}
.stv__tr:last-child { border-bottom: none; }
.stv__tr--head { color: var(--l-text-dim); font-size: var(--fs-caption); background: var(--l-surface-high); }
.stv__clip { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.stv__ops { display: inline-flex; gap: var(--sp-1); }
.stv__op {
  width: 26px;
  height: 26px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: var(--radius-sm);
  color: var(--l-text-dim);
}
.stv__op:hover { color: var(--l-text); background: var(--l-surface-high); }
.stv__op--danger:hover { color: var(--l-danger); }

.stv__pill {
  display: inline-block;
  padding: 1px 8px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-xs);
  border: var(--stroke) solid var(--l-outline);
}
.stv__pill--ok { color: var(--l-success); border-color: var(--l-success); }
.stv__pill--warn { color: var(--l-amber); border-color: var(--l-amber); }
.stv__pill--bad { color: var(--l-danger); border-color: var(--l-danger); }
.stv__pill--idle { color: var(--l-text-dim); }

.stv__note { font-size: var(--fs-caption); color: var(--l-text-dim); }
.stv__dim { font-size: var(--fs-caption); color: var(--l-text-dim); }

.stv__dup-head, .stv__patrol-head, .stv__org-head {
  display: flex;
  align-items: center;
  gap: var(--sp-3);
  flex-wrap: wrap;
}
.stv__dupgroup { display: flex; flex-direction: column; gap: var(--sp-1); background: var(--l-surface); border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-md); padding: var(--sp-3); }
.stv__dupg-title { font-size: var(--fs-sm); font-weight: 600; margin-bottom: var(--sp-1); }
.stv__duprow { display: flex; align-items: center; justify-content: space-between; gap: var(--sp-2); font-size: var(--fs-xs); padding: 2px 0; }
.stv__patrol-progress { display: flex; flex-direction: column; gap: var(--sp-2); font-size: var(--fs-sm); }
.stv__patrol-bar { height: 6px; border-radius: var(--radius-pill); background: var(--l-surface-high); }
.stv__patrol-fill { height: 100%; border-radius: var(--radius-pill); background: var(--l-primary); transition: width var(--dur) var(--ease); }
.stv__patrol-done { padding: var(--sp-3); }
.stv__jobs-title { font-size: var(--fs-md); margin-top: var(--sp-2); }
.stv__ruleform { display: flex; flex-direction: column; gap: var(--sp-3); }
</style>
