<script setup lang="ts">
// 归档预览与安全解压:只读浏览归档内目录 / 文件,勾选条目后台解压到指定目录,
// 显示进度、可取消;危险条目(路径穿越 / 符号链接 / 加密 / 非常规压缩)禁止选择。
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import LnModal from '@/components/ui/LnModal.vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import LnSelect from '@/components/ui/LnSelect.vue'
import FolderPickModal from './FolderPickModal.vue'
import * as filesApi from '@/api/modules/files'
import { toast } from '@/stores/toast'
import { useLocalTaskStore } from '@/stores/localTasks'
import { fmtSize } from '@/lib/format'
import { askConfirm } from '@/lib/confirm'
import {
  canRetryExtract,
  isExtractFailed,
  maxRetriesOf,
  remainingRetries,
  retryLimitReached,
  retryProgressText,
  usedRetries,
} from '@/features/tasks/zipTask'
import { isZipSelected, toggleZipSelection, zipFolderName, zipParent } from '@/lib/zipPreview'

const props = defineProps<{ open: boolean; vpath: string; name: string }>()
const emit = defineEmits<{ 'update:open': [v: boolean]; done: [] }>()

const phase = ref<'browse' | 'running' | 'done'>('browse')
const loading = ref(false)
const listErr = ref('')
const data = ref<filesApi.ZipPreviewResult | null>(null)
const dir = ref('')
const selected = ref<Set<string>>(new Set())

const destOpen = ref(false)
const destPath = ref('')
const intoSubdir = ref(true)
const subdir = ref('')
const mode = ref<'rename' | 'skip' | 'overwrite'>('rename')
const starting = ref(false)

const jobId = ref('')
const job = ref<filesApi.ZipExtractStatus | null>(null)
const runMsg = ref('')
// 重试请求在飞时禁用按钮,避免重复提交(服务端对 running 任务会 409)。
const retrying = ref(false)
let timer: number | undefined
/** 解压进度轮询:600ms 起步、每次 ×1.5 退到 5s,长任务不再每秒打 100 次请求。 */
let pollDelay = 600
let polling = false

// 解压是长任务:登记到任务中心做汇总展示(控制仍在弹窗里,汇总面板不提供启停)。
const localTasks = useLocalTaskStore()
const LOCAL_TASK_ID = 'zip-extract'

function syncLocalTask(st: filesApi.ZipExtractStatus): void {
  if (st.state === 'running') {
    const pct = st.bytesTotal > 0 ? (st.bytesDone / st.bytesTotal) * 100 : st.total > 0 ? (st.done / st.total) * 100 : undefined
    localTasks.upsert({
      id: LOCAL_TASK_ID,
      kind: 'zip',
      title: '解压压缩包',
      detail: st.total > 0 ? `${st.done}/${st.total} 项` : st.current,
      percent: pct,
    })
    return
  }
  // 结束(成功/失败/取消)即从汇总里撤下:结果由本弹窗的提示与列表刷新表达。
  localTasks.remove(LOCAL_TASK_ID)
}

const MODES = [
  { value: 'rename', label: '同名文件自动改名' },
  { value: 'skip', label: '同名文件跳过' },
  { value: 'overwrite', label: '同名文件覆盖' },
]

const entries = computed(() => data.value?.entries ?? [])
const selectableEntries = computed(() => entries.value.filter(selectable))

const crumbs = computed(() => {
  const parts = dir.value ? dir.value.split('/') : []
  return parts.map((p, i) => ({ name: p, path: parts.slice(0, i + 1).join('/') }))
})

const allSelected = computed(
  () => selectableEntries.value.length > 0 && selectableEntries.value.every((e) => isZipSelected(e.name, selected.value)),
)

const progress = computed(() => {
  const j = job.value
  if (!j) return 0
  if (j.bytesTotal > 0) return Math.min(100, Math.round((j.bytesDone / j.bytesTotal) * 100))
  return j.total > 0 ? Math.min(100, Math.round((j.done / j.total) * 100)) : 0
})

const destTitle = computed(() => destPath.value || '尚未选择目标目录')

/** 失败态的解压任务:错误文案 + 重试次数 + 是否还能重试。 */
const retryInfo = computed(() => {
  if (phase.value !== 'browse' || !isExtractFailed(job.value)) return null
  const j = job.value!
  return {
    error: j.error || runMsg.value || '解压失败',
    text: retryProgressText(j),
    used: usedRetries(j),
    max: maxRetriesOf(j),
    remaining: remainingRetries(j),
    canRetry: canRetryExtract(j),
    limit: retryLimitReached(j),
  }
})

function stopPoll() {
  if (timer !== undefined) {
    window.clearTimeout(timer)
    timer = undefined
  }
}

/** 虚拟路径的上级目录(保留前导斜杠;库根目录返回空串)。 */
function parentVPath(vpath: string): string {
  const clean = vpath.replace(/\/+$/, '')
  const i = clean.lastIndexOf('/')
  return i <= 0 ? '' : clean.slice(0, i)
}

function selectable(e: filesApi.ZipEntry): boolean {
  return !e.unsafe && !e.symlink && !e.encrypted && !e.unsupported
}

function coveredBySelection(name: string): boolean {
  return isZipSelected(name, selected.value) && !selected.value.has(name)
}

function entryChecked(e: filesApi.ZipEntry): boolean {
  return isZipSelected(e.name, selected.value)
}

function toggle(e: filesApi.ZipEntry) {
  if (!selectable(e) || coveredBySelection(e.name)) return
  selected.value = toggleZipSelection(selected.value, e.name)
}

function toggleAll() {
  const next = new Set(selected.value)
  if (allSelected.value) {
    for (const e of selectableEntries.value) next.delete(e.name)
    // 同时移除覆盖当前目录的上级选择,避免进入已选目录后无法取消。
    if (dir.value) {
      for (const sel of [...next]) {
        const base = sel.replace(/\/+$/, '')
        if (dir.value === base || dir.value.startsWith(base + '/')) next.delete(sel)
      }
    }
  } else {
    for (const e of selectableEntries.value) {
      if (!isZipSelected(e.name, next)) next.add(e.name)
    }
  }
  selected.value = next
}

async function load(target: string) {
  loading.value = true
  listErr.value = ''
  try {
    const r = await filesApi.zipList(props.vpath, target)
    data.value = r
    dir.value = r.dir
  } catch (e) {
    listErr.value = e instanceof Error ? e.message : '读取压缩包失败'
  } finally {
    loading.value = false
  }
}

function enter(e: filesApi.ZipEntry) {
  if (!e.isDir) return
  void load(e.name.replace(/\/+$/, ''))
}

function goUp() {
  if (!dir.value) return
  void load(zipParent(dir.value))
}

function goRoot() {
  if (dir.value) void load('')
}

function reset() {
  stopPoll()
  phase.value = 'browse'
  loading.value = false
  listErr.value = ''
  data.value = null
  dir.value = ''
  selected.value = new Set()
  destOpen.value = false
  destPath.value = parentVPath(props.vpath)
  intoSubdir.value = true
  subdir.value = zipFolderName(props.name || props.vpath.split('/').pop() || '')
  mode.value = 'rename'
  starting.value = false
  retrying.value = false
  jobId.value = ''
  job.value = null
  runMsg.value = ''
}

watch(
  () => props.open,
  (open) => {
    if (open) {
      reset()
      void load('')
    } else {
      stopPoll()
    }
  },
)

onBeforeUnmount(() => {
  stopPoll()
  // 弹窗关闭后没人再轮询,残留的登记会变成永远「进行中」的假任务。
  localTasks.remove(LOCAL_TASK_ID)
})

function onDestPick(vpath: string) {
  destPath.value = vpath
  destOpen.value = false
}

async function start() {
  if (!destPath.value || starting.value) return
  starting.value = true
  runMsg.value = ''
  try {
    const r = await filesApi.zipExtract({
      vpath: props.vpath,
      dest: destPath.value,
      subdir: intoSubdir.value ? subdir.value.trim() : '',
      entries: [...selected.value],
      mode: mode.value,
    })
    jobId.value = r.id
    job.value = {
      id: r.id,
      state: 'running',
      total: r.total,
      done: 0,
      bytesTotal: r.bytesTotal,
      bytesDone: 0,
      current: '',
      dest: r.dest,
      skipped: r.skipped,
    }
    phase.value = 'running'
    startPoll()
  } catch (e) {
    toast(e instanceof Error ? e.message : '启动解压失败', 'err')
  } finally {
    starting.value = false
  }
}

/**
 * 重试失败的解压任务:二次确认后调用重试接口(服务端复用同一任务 id),
 * 成功后继续用返回的 id 轮询进度;超限 / 4xx 直接把服务端文案 toast 出来。
 */
async function retryExtract() {
  const j = job.value
  if (!j || retrying.value || !canRetryExtract(j)) return
  const max = maxRetriesOf(j)
  const ok = await askConfirm({
    title: '重试解压',
    text: `将重新解压到「${j.dest || destTitle.value}」。已重试 ${usedRetries(j)}/${max} 次,剩余 ${remainingRetries(j)} 次。`,
    confirmText: '重试',
    cancelText: '取消',
    danger: false,
  })
  if (!ok) return
  retrying.value = true
  try {
    const r = await filesApi.zipExtract({ retryOf: j.id })
    jobId.value = r.id
    runMsg.value = ''
    pollDelay = 600
    job.value = {
      id: r.id,
      state: 'running',
      total: j.total,
      done: 0,
      bytesTotal: j.bytesTotal ?? 0,
      bytesDone: 0,
      current: '',
      dest: j.dest || destTitle.value,
      retries: typeof r.retries === 'number' ? r.retries : usedRetries(j) + 1,
      maxRetries: max,
    }
    phase.value = 'running'
    startPoll()
  } catch (e) {
    toast(e instanceof Error ? e.message : '重试失败', 'err')
  } finally {
    retrying.value = false
  }
}

function startPoll() {
  stopPoll()
  pollDelay = 600
  void poll()
}

function scheduleNext() {
  if (timer !== undefined) window.clearTimeout(timer)
  timer = window.setTimeout(() => void poll(), pollDelay)
}

async function poll() {
  if (!jobId.value || polling) return
  polling = true
  try {
    const st = await filesApi.zipExtractStatus(jobId.value)
    job.value = st
    syncLocalTask(st)
    if (st.state === 'running') {
      pollDelay = Math.min(5000, Math.round(pollDelay * 1.5))
      scheduleNext()
      return
    }
    stopPoll()
    if (st.state === 'done') {
      phase.value = 'done'
      toast('解压完成', 'ok')
      emit('done')
    } else if (st.state === 'canceled') {
      phase.value = 'browse'
      runMsg.value = '已取消解压'
      toast('已取消解压', 'ok')
    } else {
      phase.value = 'browse'
      runMsg.value = st.error || '解压失败'
      toast(runMsg.value, 'err')
    }
  } catch {
    stopPoll()
  } finally {
    polling = false
  }
}

async function cancelRun() {
  if (!jobId.value) return
  try {
    await filesApi.zipExtractCancel(jobId.value)
  } catch (e) {
    toast(e instanceof Error ? e.message : '取消失败', 'err')
  }
}

function close() {
  if (phase.value === 'running') toast('解压仍在后台进行,完成前请勿关闭服务端', 'ok')
  emit('update:open', false)
}
</script>

<template>
  <LnModal :model-value="open" title="预览 / 解压" width="660px" @update:model-value="emit('update:open', $event)">
    <!-- 浏览归档内容 -->
    <div v-if="phase === 'browse'" class="zp">
      <div v-if="retryInfo" class="zp__retry" role="alert">
        <div class="zp__retry-head">
          <LnIcon name="alert" :size="16" />
          <span class="zp__retry-error">{{ retryInfo.error }}</span>
        </div>
        <div class="zp__retry-foot">
          <span class="zp__retry-count">{{ retryInfo.text }}</span>
          <LnBtn
            v-if="retryInfo.canRetry"
            variant="tonal"
            size="sm"
            icon="refresh"
            :loading="retrying"
            @click="retryExtract"
          >重试</LnBtn>
          <span v-else class="zp__retry-limit">已达重试上限,请重新发起解压</span>
        </div>
      </div>
      <p v-else-if="runMsg" class="zp__msg zp__msg--err">{{ runMsg }}</p>

      <div class="zp__summary">
        <LnIcon name="archive" :size="18" />
        <span class="zp__title" :title="name">{{ name }}</span>
        <span class="zp__meta">
          {{ data ? `${data.files} 个文件 · 解压后约 ${fmtSize(data.totalSize)}` : '' }}
        </span>
      </div>

      <div class="zp__crumbs">
        <LnBtn variant="ghost" size="sm" class="zp__crumb" @click="goRoot">根目录</LnBtn>
        <template v-for="c in crumbs" :key="c.path">
          <span class="zp__sep">/</span>
          <LnBtn variant="ghost" size="sm" class="zp__crumb" @click="load(c.path)">{{ c.name }}</LnBtn>
        </template>
        <span class="zp__spacer" />
        <LnBtn v-if="dir" variant="tonal" size="sm" icon="arrow-up" @click="goUp">上一级</LnBtn>
      </div>

      <div class="zp__bar">
        <label class="zp__check">
          <input type="checkbox" :checked="allSelected" :disabled="selectableEntries.length === 0" @change="toggleAll" />
          <span>全选本目录</span>
        </label>
        <span class="zp__hint">
          {{ selected.size > 0 ? `已选 ${selected.size} 项` : '未勾选时将解压全部内容' }}
        </span>
      </div>

      <LnSpinner v-if="loading" class="zp__loading" />
      <LnEmptyState v-else-if="listErr" icon="archive" title="无法读取压缩包" :hint="listErr">
        <LnBtn variant="tonal" @click="load(dir)">重试</LnBtn>
      </LnEmptyState>
      <LnEmptyState v-else-if="entries.length === 0" icon="archive" title="空目录" hint="该目录下没有可解压的条目" />
      <div v-else class="zp__list">
        <div v-for="e in entries" :key="e.name" class="zp__row" :class="{ 'zp__row--bad': !selectable(e) }">
          <input
            type="checkbox"
            :checked="entryChecked(e)"
            :disabled="!selectable(e) || coveredBySelection(e.name)"
            @change="toggle(e)"
          />
          <LnIcon :name="e.isDir ? 'folder' : 'file'" :size="16" class="zp__ic" />
          <button v-if="e.isDir" class="zp__name zp__name--dir" type="button" :title="e.name" @click="enter(e)">
            {{ e.rel }}
          </button>
          <span v-else class="zp__name" :title="e.name">{{ e.rel }}</span>
          <span v-if="e.unsafe" class="zp__badge">路径不安全</span>
          <span v-else-if="e.symlink" class="zp__badge">符号链接</span>
          <span v-else-if="e.encrypted" class="zp__badge">加密</span>
          <span v-else-if="e.unsupported" class="zp__badge">不支持的压缩</span>
          <span class="zp__size">{{ e.isDir ? '—' : fmtSize(e.size) }}</span>
        </div>
        <p v-if="data?.truncated" class="zp__hint zp__hint--warn">条目过多,仅显示前 {{ entries.length }} 项。</p>
      </div>

      <div class="zp__opts">
        <div class="zp__opt-row">
          <span class="zp__opt-label">解压到</span>
          <button class="zp__dest" type="button" :title="destTitle" @click="destOpen = true">{{ destTitle }}</button>
          <LnBtn variant="tonal" size="sm" icon="folder" @click="destOpen = true">选择目录</LnBtn>
        </div>
        <div class="zp__opt-row">
          <label class="zp__check">
            <input v-model="intoSubdir" type="checkbox" />
            <span>解压到子文件夹</span>
          </label>
          <input v-model="subdir" class="zp__subdir" :disabled="!intoSubdir" placeholder="子文件夹名称" maxlength="100" />
        </div>
        <div class="zp__opt-row">
          <span class="zp__opt-label">同名文件</span>
          <LnSelect v-model="mode" :options="MODES" />
        </div>
      </div>
    </div>

    <!-- 解压进度 -->
    <div v-else-if="phase === 'running'" class="zp zp--run">
      <div class="zp__running-head">
        <LnSpinner />
        <span>正在解压…</span>
      </div>
      <div class="zp__progress"><span class="zp__progress-bar" :style="{ width: `${progress}%` }" /></div>
      <div class="zp__run-stats">
        <span>{{ job?.done ?? 0 }} / {{ job?.total ?? 0 }} 个文件</span>
        <span>{{ fmtSize(job?.bytesDone ?? 0) }} / {{ fmtSize(job?.bytesTotal ?? 0) }}</span>
      </div>
      <p v-if="job?.current" class="zp__hint zp__hint--clip">当前:{{ job.current }}</p>
      <p v-if="(job?.retries ?? 0) > 0" class="zp__hint zp__hint--warn">
        重试进度:{{ job?.retries }}/{{ maxRetriesOf(job) }} 次
      </p>
      <p class="zp__hint">目标:{{ job?.dest || destTitle }}</p>
      <p v-if="job?.skipped?.length" class="zp__hint zp__hint--warn">
        已跳过 {{ job?.skipped?.length }} 个不安全 / 不支持的条目。
      </p>
    </div>

    <!-- 完成 -->
    <div v-else class="zp zp--done">
      <div class="zp__done-head">
        <LnIcon name="check" :size="22" />
        <span>解压完成</span>
      </div>
      <div class="zp__run-stats">
        <span>{{ job?.done ?? 0 }} 个文件</span>
        <span>{{ fmtSize(job?.bytesDone ?? 0) }}</span>
      </div>
      <p class="zp__hint">位置:{{ job?.dest || destTitle }}</p>
      <p v-if="job?.skipped?.length" class="zp__hint zp__hint--warn">已跳过 {{ job?.skipped?.length }} 个条目。</p>
      <ul v-if="job?.skipped?.length" class="zp__skipped">
        <li v-for="s in job?.skipped?.slice(0, 8)" :key="s">{{ s }}</li>
        <li v-if="(job?.skipped?.length ?? 0) > 8">…等 {{ job?.skipped?.length }} 项</li>
      </ul>
    </div>

    <template #footer>
      <template v-if="phase === 'browse'">
        <LnBtn variant="ghost" @click="close">取消</LnBtn>
        <LnBtn variant="primary" :disabled="!destPath || starting" :loading="starting" @click="start">开始解压</LnBtn>
      </template>
      <template v-else-if="phase === 'running'">
        <LnBtn variant="ghost" @click="close">后台运行</LnBtn>
        <LnBtn variant="danger" @click="cancelRun">取消解压</LnBtn>
      </template>
      <LnBtn v-else variant="primary" @click="close">完成</LnBtn>
    </template>
  </LnModal>

  <FolderPickModal :open="destOpen" @update:open="destOpen = $event" @confirm="onDestPick" />
</template>

<style scoped>
.zp {
  display: flex;
  flex-direction: column;
  gap: var(--sp-3);
}
.zp__summary {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  min-width: 0;
}
.zp__summary svg {
  color: var(--l-primary);
  flex: none;
}
.zp__title {
  font-size: var(--fs-md);
  font-weight: 600;
  color: var(--l-text);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.zp__meta {
  margin-left: auto;
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
  flex: none;
}
.zp__crumbs {
  display: flex;
  align-items: center;
  gap: var(--sp-1);
  min-height: 26px;
  overflow-x: auto;
}
.zp__sep {
  color: var(--l-text-dim);
  font-size: var(--fs-sm);
}
.zp__spacer {
  flex: 1;
}
.zp__bar {
  display: flex;
  align-items: center;
  gap: var(--sp-3);
  padding: var(--sp-2) 0;
  border-bottom: var(--stroke) solid var(--l-outline);
}
.zp__check {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: var(--fs-sm);
  color: var(--l-text);
  cursor: pointer;
}
.zp__check input {
  accent-color: var(--l-primary);
}
.zp__hint {
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}
.zp__hint--warn {
  color: #c08a2e;
}
.zp__hint--clip {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.zp__msg--err {
  font-size: var(--fs-sm);
  color: var(--l-danger);
}
.zp__retry {
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
  padding: var(--sp-3) var(--sp-4);
  border: var(--stroke) solid var(--l-danger);
  border-radius: var(--radius-md);
  background: rgb(220 38 38 / 0.08);
  background: color-mix(in srgb, var(--l-danger) 8%, transparent);
}
.zp__retry-head {
  display: flex;
  align-items: flex-start;
  gap: var(--sp-2);
  color: var(--l-danger);
}
.zp__retry-head svg {
  flex: none;
  margin-top: 2px;
}
.zp__retry-error {
  font-size: var(--fs-sm);
  line-height: 1.45;
  word-break: break-word;
  color: var(--l-text);
}
.zp__retry-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-3);
  flex-wrap: wrap;
}
.zp__retry-count {
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
  font-variant-numeric: tabular-nums;
}
.zp__retry-limit {
  font-size: var(--fs-sm);
  color: var(--l-danger);
}
.zp__loading {
  align-self: center;
  margin: var(--sp-4) 0;
}
.zp__list {
  display: flex;
  flex-direction: column;
  gap: 2px;
  max-height: 300px;
  overflow-y: auto;
  padding-right: 4px;
}
.zp__row {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  min-height: 34px;
  padding: 0 6px;
  border-radius: var(--radius-sm);
}
.zp__row:hover {
  background: var(--l-surface-high);
}
.zp__row--bad {
  opacity: 0.65;
}
.zp__row input[type='checkbox'] {
  accent-color: var(--l-primary);
  flex: none;
}
.zp__ic {
  color: var(--l-text-dim);
  flex: none;
}
.zp__name {
  flex: 1;
  min-width: 0;
  border: none;
  background: none;
  text-align: left;
  font-size: var(--fs-sm);
  color: var(--l-text);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.zp__name--dir {
  cursor: pointer;
  color: var(--l-primary);
}
.zp__badge {
  flex: none;
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-pill);
  padding: 0 6px;
}
.zp__size {
  flex: none;
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
  min-width: 68px;
  text-align: right;
}
.zp__opts {
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
  padding-top: var(--sp-2);
  border-top: var(--stroke) solid var(--l-outline);
}
.zp__opt-row {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  min-width: 0;
}
.zp__opt-label {
  flex: none;
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
  min-width: 58px;
}
.zp__dest {
  flex: 1;
  min-width: 0;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface-high);
  color: var(--l-text);
  font-size: var(--fs-sm);
  min-height: 34px;
  padding: 0 var(--sp-2);
  text-align: left;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  cursor: pointer;
}
.zp__dest:hover {
  border-color: var(--l-primary);
}
.zp__subdir {
  flex: 1;
  min-width: 0;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface);
  color: var(--l-text);
  font-size: var(--fs-sm);
  min-height: 34px;
  padding: 0 var(--sp-2);
}
.zp__subdir:disabled {
  opacity: 0.5;
}
.zp--run,
.zp--done {
  gap: var(--sp-3);
  padding: var(--sp-2) 0;
}
.zp__running-head,
.zp__done-head {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  font-size: var(--fs-md);
  color: var(--l-text);
}
.zp__done-head svg {
  color: var(--l-primary);
}
.zp__progress {
  height: 8px;
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
  overflow: hidden;
}
.zp__progress-bar {
  display: block;
  height: 100%;
  background: var(--l-primary);
  transition: width var(--dur-fast) var(--ease);
}
.zp__run-stats {
  display: flex;
  justify-content: space-between;
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
}
.zp__skipped {
  margin: 0;
  padding-left: 18px;
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
  max-height: 120px;
  overflow-y: auto;
}
</style>
