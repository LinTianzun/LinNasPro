<script setup lang="ts">
// 存储页 · 自动整理:按规则把命中文件移动到目标目录(只移动不删除,可整体撤销)。
import { computed, onActivated, onBeforeUnmount, onDeactivated, onMounted, ref } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnField from '@/components/ui/LnField.vue'
import LnSelect from '@/components/ui/LnSelect.vue'
import LnModal from '@/components/ui/LnModal.vue'
import LnPagination from '@/components/ui/LnPagination.vue'
import { fmtTime } from '@/lib/format'
import { askConfirm } from '@/lib/confirm'
import { useAppStore } from '@/stores/app'
import { useLocalTaskStore } from '@/stores/localTasks'
import { toast } from '@/stores/toast'
import * as st from '@/api/modules/storage'
import type {
  OrganizeJob,
  OrganizeRule,
  OrganizeMatch,
  OrganizeAction
} from '@/api/modules/storage'
import type { StorageTabApi } from './storageShared'

type RuleDraft = OrganizeRule & { match: Required<OrganizeMatch>; action: Required<OrganizeAction> }

const emit = defineEmits<{ 'api-ready': [api: StorageTabApi] }>()

const app = useAppStore()

const ruleLibOptions = computed(() => app.enabledLibs.map((l) => ({ value: l.id, label: l.name })))
const kindOptions = [
  { value: '', label: '不限' },
  { value: 'video', label: '视频' },
  { value: 'image', label: '图片' },
  { value: 'audio', label: '音频' },
  { value: 'doc', label: '文档' },
  { value: 'archive', label: '压缩包' }
]
const groupByOptions = [
  { value: '', label: '不分组' },
  { value: 'ext', label: '按扩展名' },
  { value: 'kind', label: '按类型' },
  { value: 'yearmonth', label: '按年月' }
]

const rules = ref<OrganizeRule[]>([])
const jobs = ref<OrganizeJob[]>([])
const orgStatus = ref<{ running: boolean; done?: number; total?: number; moved?: number } | null>(
  null
)
const orgLoading = ref(false)
const ruleEditorOpen = ref(false)
const ruleDraft = ref<RuleDraft | null>(null)
const previewOpen = ref(false)
const previewItems = ref<{ path: string; dest: string; conflict: boolean }[]>([])
const rulePreviews = ref<Record<string, number>>({})
const jobPage = ref(1)
const jobPageSize = ref(10)

// 自动整理是长任务,登记到任务中心做汇总展示(启停仍在本页)。
const localTasks = useLocalTaskStore()

function syncOrganizeTask(
  status: {
    running: boolean
    total?: number
    done?: number
    current?: string
    kind?: string
  } | null
): void {
  if (status?.running) {
    const pct =
      status.total && status.total > 0 ? ((status.done ?? 0) / status.total) * 100 : undefined
    localTasks.upsert({
      id: 'organize',
      kind: 'organize',
      title: '自动整理',
      detail: status.total
        ? `${status.done ?? 0}/${status.total} 项`
        : status.current || status.kind || '',
      percent: pct
    })
    return
  }
  localTasks.remove('organize')
}

// KeepAlive 下离开页签时等价于原来的「tab === '自动整理'」自轮询守卫
const active = ref(true)
let orgTimer: number | null = null
function clearOrgTimer() {
  if (orgTimer !== null) {
    window.clearTimeout(orgTimer)
    orgTimer = null
  }
}

async function load() {
  orgLoading.value = true
  try {
    const [r1, r2, r3] = await Promise.all([
      st.organizeRules(),
      st.organizeJobs(),
      st.organizeStatus()
    ])
    rules.value = r1.rules ?? []
    jobs.value = r2.items ?? []
    orgStatus.value = r3
    syncOrganizeTask(r3)
    if ((jobPage.value - 1) * jobPageSize.value >= jobs.value.length) jobPage.value = 1
    if (r3.running) {
      if (orgTimer !== null) window.clearTimeout(orgTimer)
      orgTimer = window.setTimeout(() => active.value && void load(), 1500)
    }
  } catch (e) {
    toast(e instanceof Error ? e.message : '加载自动整理失败', 'err')
  } finally {
    orgLoading.value = false
  }
}
const allRulesEnabled = computed(
  () => rules.value.length > 0 && rules.value.every((r) => r.enabled)
)
const orgPct = computed(() => {
  const s = orgStatus.value
  if (!s?.running || !s.total || s.total <= 0) return 0
  return Math.min(100, Math.round(((s.done ?? 0) / s.total) * 100))
})
const previewConflicts = computed(() => previewItems.value.filter((i) => i.conflict).length)
async function toggleAllRules() {
  const next = !allRulesEnabled.value
  try {
    await Promise.all(rules.value.map((r) => st.organizeUpdateRule({ ...r, enabled: next })))
    toast(next ? '已启用全部规则' : '已停用全部规则', 'ok')
    await load()
  } catch (e) {
    toast(e instanceof Error ? e.message : '操作失败', 'err')
  }
}
const jobPageItems = computed(() =>
  jobs.value.slice((jobPage.value - 1) * jobPageSize.value, jobPage.value * jobPageSize.value)
)
function onJobPage(p: number) {
  jobPage.value = p
}
function onJobPageSize(n: number) {
  jobPageSize.value = n
  jobPage.value = 1
}

function normalizeDraft(r: OrganizeRule): RuleDraft {
  return {
    ...JSON.parse(JSON.stringify(r)),
    match: {
      pathPrefix: '',
      nameContains: '',
      exts: [],
      kind: '',
      minSizeMB: 0,
      maxSizeMB: 0,
      olderThanDays: 0,
      ...r.match
    },
    action: { groupBy: '', ...r.action }
  } as RuleDraft
}

function newRule() {
  ruleDraft.value = normalizeDraft({
    id: '',
    name: '新规则',
    enabled: true,
    libId: app.enabledLibs[0]?.id ?? '',
    match: {},
    action: { moveTo: '' }
  })
  ruleEditorOpen.value = true
}
function editRule(r: OrganizeRule) {
  ruleDraft.value = normalizeDraft(r)
  ruleEditorOpen.value = true
}
function setDraftExts(v: string) {
  if (!ruleDraft.value) return
  ruleDraft.value.match.exts = v
    .split(',')
    .map((s) => s.trim())
    .filter(Boolean)
}
function setDraftOlder(v: string) {
  if (!ruleDraft.value) return
  ruleDraft.value.match.olderThanDays = Number(v) || 0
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

/** 试运行:只统计命中数,不打开详情弹窗(用于表格里的快速确认)。 */
async function previewRuleCount(r: OrganizeRule) {
  try {
    const res = await st.organizePreview(r)
    rulePreviews.value = { ...rulePreviews.value, [r.id]: res.total }
    toast(
      `「${r.name}」命中 ${res.total} 个文件${res.total > 0 ? '(执行前请再次确认)' : ''}`,
      'info'
    )
  } catch (e) {
    toast(e instanceof Error ? e.message : '试运行失败', 'err')
  }
}

async function saveRule() {
  if (!ruleDraft.value) return
  const draft = ruleDraft.value
  if (!draft.name.trim()) {
    toast('请填写规则名称', 'info')
    return
  }
  if (!draft.libId) {
    toast('请选择存储库', 'info')
    return
  }
  if (!draft.action.moveTo.trim()) {
    toast('请填写目标目录', 'info')
    return
  }
  try {
    if (draft.id) await st.organizeUpdateRule(draft)
    else await st.organizeCreateRule(draft)
    toast('规则已保存', 'ok')
    ruleEditorOpen.value = false
    await load()
  } catch (e) {
    toast(e instanceof Error ? e.message : '保存失败', 'err')
  }
}

async function toggleRule(r: OrganizeRule) {
  try {
    await st.organizeUpdateRule({ ...r, enabled: !r.enabled })
    await load()
  } catch (e) {
    toast(e instanceof Error ? e.message : '操作失败', 'err')
  }
}

async function deleteRule(r: OrganizeRule) {
  if (!(await askConfirm(`删除规则「${r.name}」?\n只删除规则,不会移动或删除任何文件。`))) return
  try {
    await st.organizeDeleteRule(r.id)
    toast('规则已删除', 'ok')
    await load()
  } catch (e) {
    toast(e instanceof Error ? e.message : '删除失败', 'err')
  }
}

async function runRule(r: OrganizeRule) {
  if (!(await askConfirm(`执行「${r.name}」?执行前会移动命中的文件(不删除),可用撤销回搬。`))) return
  try {
    await st.organizeRun(r.id)
    toast('整理任务已开始', 'info')
    await load()
  } catch (e) {
    toast(e instanceof Error ? e.message : '执行失败', 'err')
  }
}

async function undoJob(j: OrganizeJob) {
  if (
    !(await askConfirm(
      `撤销作业「${j.ruleName}」?\n将按日志倒序把文件搬回原位置;原位置被占用时会跳过。`
    ))
  )
    return
  try {
    await st.organizeUndo(j.jobId)
    toast('撤销任务已开始', 'info')
    await load()
  } catch (e) {
    toast(e instanceof Error ? e.message : '撤销失败', 'err')
  }
}

/** 规则匹配条件的可读摘要。 */
function matchingText(r: OrganizeRule): string {
  return (
    [
      r.match.pathPrefix,
      r.match.exts?.length ? `扩展名 ${r.match.exts.join('/')}` : '',
      r.match.nameContains,
      r.match.kind,
      r.match.olderThanDays ? `>${r.match.olderThanDays}天` : ''
    ]
      .filter(Boolean)
      .join(' · ') || '全部文件'
  )
}

onDeactivated(() => {
  active.value = false
  clearOrgTimer()
})
onActivated(() => {
  active.value = true
})
onBeforeUnmount(clearOrgTimer)

onMounted(() => emit('api-ready', { load }))
</script>

<template>
  <div class="stv__org-head">
    <LnBtn variant="primary" size="sm" icon="plus" @click="newRule">新建规则</LnBtn>
    <span class="stv__dim">整理只移动文件,不删除;执行后可整体撤销</span>
  </div>

  <div v-if="orgStatus?.running" class="stv__org-prog">
    <div class="stv__org-prog__top">
      <span
        >执行中 {{ orgStatus.done ?? 0 }}/{{ orgStatus.total ?? 0 }} · 已移动
        {{ orgStatus.moved ?? 0 }}</span
      >
      <b>{{ orgPct }}%</b>
    </div>
    <div
      class="stv__org-bar"
      role="progressbar"
      :aria-valuenow="orgPct"
      aria-valuemin="0"
      aria-valuemax="100"
    >
      <i :style="{ width: `${orgPct}%` }" />
    </div>
  </div>

  <div class="stv__switchrow stv__orgglobal">
    <div class="stv__switchtext">
      <strong>全部规则</strong>
      <span
        >{{ rules.length }} 条规则 · 已启用
        {{ rules.filter((r) => r.enabled).length }} 条;单条规则仍可单独开关</span
      >
    </div>
    <button
      type="button"
      class="stv__switch"
      :class="{ 'stv__switch--on': allRulesEnabled }"
      role="switch"
      :aria-checked="allRulesEnabled"
      :disabled="rules.length === 0"
      @click="toggleAllRules"
    >
      <span />
    </button>
  </div>

  <div class="stv__table">
    <div class="stv__tr stv__tr--head">
      <span>规则</span><span>匹配</span><span>动作</span><span>状态</span><span></span>
    </div>
    <div v-for="r in rules" :key="r.id" class="stv__tr">
      <span class="stv__cell" data-label="规则">
        {{ r.name }}
        <span v-if="rulePreviews[r.id] != null" class="stv__dim"
          >(命中 {{ rulePreviews[r.id] }})</span
        >
      </span>
      <span class="stv__cell stv__clip" data-label="匹配" :title="matchingText(r)">{{
        matchingText(r)
      }}</span>
      <span class="stv__cell stv__clip" data-label="动作">
        移到 {{ r.action.moveTo }}{{ r.action.groupBy ? ` · 按${r.action.groupBy}分组` : '' }}
      </span>
      <span class="stv__cell" data-label="状态">
        <span class="stv__pill" :class="r.enabled ? 'stv__pill--ok' : 'stv__pill--idle'">{{
          r.enabled ? '启用' : '停用'
        }}</span>
      </span>
      <span class="stv__cell stv__ops" data-label="操作">
        <button
          class="stv__op"
          type="button"
          title="试运行(只统计命中数)"
          @click="previewRuleCount(r)"
        >
          <LnIcon name="eye" :size="14" />
        </button>
        <button class="stv__op" type="button" title="编辑" @click="editRule(r)">
          <LnIcon name="edit" :size="14" />
        </button>
        <button
          class="stv__op"
          type="button"
          :title="r.enabled ? '停用' : '启用'"
          @click="toggleRule(r)"
        >
          <LnIcon :name="r.enabled ? 'eye-off' : 'eye'" :size="14" />
        </button>
        <button class="stv__op" type="button" title="执行" @click="runRule(r)">
          <LnIcon name="play" :size="14" />
        </button>
        <button
          class="stv__op stv__op--danger"
          type="button"
          title="删除规则"
          @click="deleteRule(r)"
        >
          <LnIcon name="trash" :size="14" />
        </button>
      </span>
    </div>
    <template v-if="orgLoading && rules.length === 0">
      <span v-for="n in 3" :key="n" class="stv__skeleton stv__skeleton--row" />
    </template>
    <LnEmptyState v-else-if="rules.length === 0" compact icon="settings" title="还没有规则" hint="新建一条整理规则,让重复/大文件自动归位。" />
  </div>

  <h3 class="stv__jobs-title">最近作业</h3>
  <div class="stv__table">
    <div class="stv__tr stv__tr--head">
      <span>规则</span><span>类型</span><span>时间</span><span>结果</span><span></span>
    </div>
    <div v-for="j in jobPageItems" :key="j.jobId" class="stv__tr">
      <span class="stv__cell" data-label="规则">{{ j.ruleName }}</span>
      <span class="stv__cell" data-label="类型">{{ j.kind === 'run' ? '整理' : '撤销' }}</span>
      <span class="stv__cell" data-label="时间">{{ fmtTime(j.startedAt) }}</span>
      <span class="stv__cell stv__jobres" data-label="结果">
        <span class="stv__pill stv__pill--ok">移动 {{ j.moved }}</span>
        <span class="stv__pill stv__pill--idle">跳过 {{ j.skipped }}</span>
        <span class="stv__pill" :class="j.failed ? 'stv__pill--bad' : 'stv__pill--idle'"
          >失败 {{ j.failed }}</span
        >
      </span>
      <span class="stv__cell stv__ops" data-label="操作">
        <button
          v-if="j.kind === 'run' && j.moved > 0"
          class="stv__op"
          type="button"
          title="撤销此作业"
          @click="undoJob(j)"
        >
          <LnIcon name="refresh" :size="14" />
        </button>
      </span>
    </div>
    <template v-if="orgLoading && jobs.length === 0">
      <span v-for="n in 3" :key="n" class="stv__skeleton stv__skeleton--row" />
    </template>
    <LnEmptyState v-else-if="jobs.length === 0" compact icon="list" title="还没有作业" hint="规则执行后会在这里留下记录。" />
  </div>
  <LnPagination
    v-if="jobs.length > 0"
    :page="jobPage"
    :page-size="jobPageSize"
    :total="jobs.length"
    :sizes="[10, 20, 50]"
    @update:page="onJobPage"
    @update:page-size="onJobPageSize"
  />

  <!-- 规则编辑器 -->
  <LnModal v-model="ruleEditorOpen" title="整理规则" width="520px">
    <div v-if="ruleDraft" class="stv__ruleform">
      <LnField label="规则名称"><LnInput v-model="ruleDraft.name" /></LnField>
      <LnField label="存储库">
        <LnSelect
          v-model="ruleDraft.libId"
          class="stv__select stv__select--full"
          :options="ruleLibOptions"
          full
        />
      </LnField>
      <LnField label="路径前缀" hint="库内子目录前缀,留空 = 整个库">
        <LnInput v-model="ruleDraft.match.pathPrefix" placeholder="如 photos/" />
      </LnField>
      <LnField label="扩展名" hint="逗号分隔,如 jpg, png">
        <LnInput
          :model-value="(ruleDraft.match.exts ?? []).join(', ')"
          placeholder="jpg, png"
          @update:model-value="setDraftExts"
        />
      </LnField>
      <LnField label="文件类型">
        <LnSelect
          v-model="ruleDraft.match.kind"
          class="stv__select stv__select--full"
          :options="kindOptions"
          full
        />
      </LnField>
      <LnField label="超过天数" hint="只整理修改时间早于 N 天的文件,0 = 不限">
        <LnInput
          :model-value="ruleDraft.match.olderThanDays ?? 0"
          placeholder="0"
          @update:model-value="setDraftOlder"
        />
      </LnField>
      <LnField label="目标目录" hint="库内相对路径,如 sorted/2024">
        <LnInput v-model="ruleDraft.action.moveTo" placeholder="sorted/" />
      </LnField>
      <LnField label="子分组">
        <LnSelect
          v-model="ruleDraft.action.groupBy"
          class="stv__select stv__select--full"
          :options="groupByOptions"
          full
        />
      </LnField>
    </div>
    <template #footer>
      <LnBtn variant="ghost" @click="ruleEditorOpen = false">取消</LnBtn>
      <LnBtn variant="tonal" @click="previewRule">预览详情</LnBtn>
      <LnBtn variant="primary" @click="saveRule">保存</LnBtn>
    </template>
  </LnModal>

  <!-- 预览结果 -->
  <LnModal v-model="previewOpen" title="预览(前 50 条)" width="640px">
    <div class="stv__preview-sum">
      <span>共命中 <b>{{ previewItems.length }}</b> 个文件</span>
      <span v-if="previewConflicts" class="stv__pill stv__pill--bad"
        >同名冲突 {{ previewConflicts }}</span
      >
      <span v-else-if="previewItems.length" class="stv__pill stv__pill--ok">无同名冲突</span>
    </div>
    <div
      v-for="(it, i) in previewItems.slice(0, 50)"
      :key="i"
      class="stv__preview-row"
      :class="{ 'stv__preview-row--conflict': it.conflict }"
    >
      <span class="stv__clip" :title="it.path">{{ it.path }}</span>
      <span class="stv__dim stv__clip" :title="it.dest">
        <LnIcon name="chevron-right" :size="12" /> {{ it.dest }}
      </span>
      <span v-if="it.conflict" class="stv__pill stv__pill--bad">同名冲突</span>
    </div>
    <p v-if="previewItems.length === 0" class="stv__dim">没有命中的文件</p>
    <p v-if="previewItems.length > 50" class="stv__dim stv__preview-more">
      仅展示前 50 条，其余 {{ previewItems.length - 50 }} 条将在执行时一并处理
    </p>
  </LnModal>
</template>

<style scoped>
.stv__org-prog {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: var(--sp-2) var(--sp-3);
  border-radius: var(--radius-md);
  border: var(--stroke);  border: var(--stroke) solid color-mix(in srgb, var(--l-primary) 40%, var(--l-outline));
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 7%, var(--l-surface));
  font-size: var(--fs-sm);
}
.stv__org-prog__top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-2);
  color: var(--l-text);
  font-variant-numeric: tabular-nums;
}
.stv__org-prog__top b {
  color: var(--l-primary);
}
.stv__org-bar {
  height: 7px;
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
  overflow: hidden;
}
.stv__org-bar i {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: linear-gradient(90deg, var(--l-primary), var(--l-success));
  transition: width var(--dur) var(--ease);
}
.stv__jobres {
  display: inline-flex;
  flex-wrap: wrap;
  gap: 4px;
}
.stv__preview-sum {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  flex-wrap: wrap;
  margin-bottom: var(--sp-2);
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
}
.stv__preview-sum b {
  color: var(--l-text);
}
.stv__preview-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr) auto;
  align-items: center;
  gap: var(--sp-2);
  padding: 6px var(--sp-2);
  font-size: var(--fs-xs);
  border-radius: var(--radius-sm);
  border-bottom: var(--stroke) solid var(--l-outline);
}
.stv__preview-row:hover {
  background: var(--l-surface-high);
}
.stv__preview-row--conflict {
  background: var(--l-danger);  background: color-mix(in srgb, var(--l-danger) 7%, transparent);
}
.stv__preview-row .stv__dim {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  min-width: 0;
}
.stv__preview-more {
  margin-top: var(--sp-2);
}
.stv__select {
  min-width: 148px;
}
.stv__select--full {
  width: 100%;
}
.stv__empty-hint {
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
  padding: var(--sp-3);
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
.stv__skeleton--row {
  height: 18px;
}
.stv__switchrow {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-3);
  margin-top: var(--sp-2);
  padding: var(--sp-2) 0;
}
.stv__orgglobal {
  margin: 0;
  padding: var(--sp-3);
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
}
.stv__switchtext {
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.stv__switchtext strong {
  font-size: var(--fs-sm);
}
.stv__switchtext span {
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.stv__switch {
  width: 44px;
  height: 26px;
  flex: none;
  display: flex;
  align-items: center;
  padding: 2px;
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
  border: var(--stroke) solid var(--l-outline);
  transition:
    background var(--dur-fast) var(--ease),
    border-color var(--dur-fast) var(--ease);
}
.stv__switch:disabled {
  opacity: 0.45;
}
.stv__switch span {
  width: 20px;
  height: 20px;
  border-radius: 50%;
  background: var(--l-text-dim);
  transition:
    transform var(--dur-fast) var(--ease),
    background var(--dur-fast) var(--ease);
}
.stv__switch--on {
  background: var(--l-primary);
  border-color: var(--l-primary);
}
.stv__switch--on span {
  transform: translateX(18px);
  background: var(--l-on-primary);
}
.stv__table {
  display: flex;
  flex-direction: column;
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
  overflow: hidden;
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
.stv__op {
  width: 26px;
  height: 26px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: var(--radius-sm);
  color: var(--l-text-dim);
}
.stv__op:hover {
  color: var(--l-text);
  background: var(--l-surface-high);
}
.stv__op--danger:hover {
  color: var(--l-danger);
}
.stv__pill {
  display: inline-block;
  padding: 1px 8px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-xs);
  border: var(--stroke) solid var(--l-outline);
}
.stv__pill--ok {
  color: var(--l-success);
  border-color: var(--l-success);
}
.stv__pill--idle {
  color: var(--l-text-dim);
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
.stv__duprow {
  display: grid;
  grid-template-columns: 24px auto minmax(0, 1fr) minmax(0, 190px) 60px;
  align-items: center;
  gap: var(--sp-2);
  font-size: var(--fs-xs);
  padding: 3px 0;
  border-top: var(--stroke) solid transparent;
}
.stv__duprow .stv__ops {
  justify-content: flex-end;
}
.stv__jobs-title {
  font-size: var(--fs-md);
  margin-top: var(--sp-2);
}
.stv__ruleform {
  display: flex;
  flex-direction: column;
  gap: var(--sp-3);
}
.stv__kind-top .stv__clip {
  min-width: 0;
  flex: 1;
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
  .stv__duprow {
    grid-template-columns: 24px auto minmax(0, 1fr);
  }
  .stv__duprow .stv__dupmeta {
    grid-column: 3;
  }
  .stv__duprow .stv__ops {
    grid-column: 3;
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
