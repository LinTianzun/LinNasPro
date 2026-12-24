<script setup lang="ts">
// 「任务中心」页:把右下角任务中心的面板搬成全页入口(同一个组件、同一份状态)。
// 任务真源在服务端 (/api/tasks),这里只做布局、批量操作与说明,不复制任务逻辑。
import { computed, ref } from 'vue'
import TaskCenter from '@/components/taskcenter/TaskCenter.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnErrorState from '@/components/ui/LnErrorState.vue'
import { useTaskStore, type TaskStateFilter } from '@/stores/tasks'
import { useLocalTaskStore } from '@/stores/localTasks'
import { indexRefresh } from '@/api/modules/storage'
import { toast } from '@/stores/toast'
import { fmtInt } from '@/lib/format'
import { formatBytes, isPackVerifyFailed, packDetailsFrom } from './zipTask'

const tasks = useTaskStore()
const local = useLocalTaskStore()
const busy = ref('')

const pausedCount = computed(() => tasks.tasks.filter((t) => t.state === 'paused').length)
const runningCount = computed(
  () =>
    tasks.tasks.filter((t) => t.state === 'running' || t.state === 'pending').length +
    local.items.filter((t) => t.state === 'running').length,
)
/** 服务端进行中/暂停的任务数(包含本地运行中,用于动作卡说明)。 */
const activeTotal = computed(() => Math.max(tasks.activeCount, runningCount.value + pausedCount.value))
const finishedCount = computed(
  () =>
    tasks.tasks.filter((t) => t.state === 'done' || t.state === 'canceled' || t.state === 'failed').length +
    local.items.filter((t) => t.state !== 'running').length,
)

const stats = computed(() => {
  const all = tasks.tasks
  const localItems = local.items
  return [
    { key: 'active', label: '进行中', value: runningCount.value, icon: 'refresh', tone: 'pri', filter: 'running' as TaskStateFilter },
    {
      key: 'paused',
      label: '已暂停',
      value: pausedCount.value,
      icon: 'pause',
      tone: 'warn',
      filter: 'paused' as TaskStateFilter,
    },
    {
      key: 'done',
      label: '已完成',
      value: all.filter((t) => t.state === 'done').length + localItems.filter((t) => t.state === 'done').length,
      icon: 'check',
      tone: 'ok',
      filter: 'done' as TaskStateFilter,
    },
    {
      key: 'failed',
      label: '失败',
      value: tasks.errorCount + localItems.filter((t) => t.state === 'failed').length,
      icon: 'alert',
      tone: 'bad',
      filter: 'failed' as TaskStateFilter,
    },
  ]
})

/** 点击统计卡:联动任务列表的状态筛选(再点一次恢复全部);同时把列表滚进视野。 */
function setStatFilter(f: TaskStateFilter): void {
  tasks.setStateFilter(tasks.stateFilter === f ? 'all' : f)
  if (typeof document === 'undefined') return
  document.querySelector<HTMLElement>('.taskcenter .tcpanel__list, .tk__body .tcpanel__list')?.scrollIntoView({
    behavior: 'smooth',
    block: 'start',
  })
}

/**
 * 打包(download)任务:done 后 meta 带 sha256 / entries / bytes(解压后总字节) / size(zip 字节);
 * 校验失败任务的 error 含「打包校验失败」。只展示这两类,普通上传/备份任务不进这个区块。
 */
const packRows = computed(() =>
  tasks.tasks
    .filter(
      (t) =>
        t.kind === 'download' &&
        (t.meta?.kind === 'zip' || !!packDetailsFrom(t.meta) || isPackVerifyFailed(t.error)),
    )
    .map((t) => ({
      task: t,
      detail: packDetailsFrom(t.meta),
      verifyFailed: isPackVerifyFailed(t.error),
    })),
)

const copiedSha = ref('')

/** 悬浮动作按钮:仅有进行中任务时出现,点击回到任务列表(把首个进行中任务滚进视野)。 */
function focusActiveTask(): void {
  document.querySelector<HTMLElement>('.tk__body')?.scrollIntoView({ behavior: 'smooth', block: 'start' })
  const first = document.querySelector<HTMLElement>(
    '.tctask--running, .tctask--pending, .tctask--paused',
  )
  first?.scrollIntoView({ behavior: 'smooth', block: 'center' })
}

/** 复制 SHA-256:navigator.clipboard 不可用(非安全上下文)时退回 textarea + execCommand。 */
async function copySha(id: string, sha: string) {
  if (!sha) return
  try {
    await writeClipboard(sha)
    copiedSha.value = id
    toast('已复制 SHA-256', 'ok')
    window.setTimeout(() => {
      if (copiedSha.value === id) copiedSha.value = ''
    }, 1600)
  } catch {
    toast('复制失败,请手动选中复制', 'err')
  }
}

async function writeClipboard(text: string): Promise<void> {
  if (typeof navigator !== 'undefined' && navigator.clipboard?.writeText) {
    await navigator.clipboard.writeText(text)
    return
  }
  const ta = document.createElement('textarea')
  ta.value = text
  ta.style.position = 'fixed'
  ta.style.top = '0'
  ta.style.opacity = '0'
  document.body.appendChild(ta)
  ta.select()
  const ok = document.execCommand('copy')
  document.body.removeChild(ta)
  if (!ok) throw new Error('copy failed')
}

/** 卡片按钮:都是对真任务源的操作,失败只 toast,不弹窗打断。 */
async function run(key: string) {
  if (busy.value) return
  busy.value = key
  try {
    if (key === 'index') {
      await indexRefresh()
      toast('已提交索引刷新,进度可在下方「其他」里查看', 'ok')
    } else if (key === 'pauseAll') {
      const n = tasks.activeCount
      await tasks.pauseAll()
      toast(`已暂停 ${n} 个进行中的任务`, 'ok')
    } else if (key === 'resumeAll') {
      const list = tasks.tasks.filter((t) => t.state === 'paused')
      await Promise.all(list.map((t) => tasks.resume(t.id)))
      toast(list.length ? `已继续 ${list.length} 个任务` : '没有暂停中的任务', 'ok')
    } else if (key === 'clear') {
      await tasks.clearFinished()
      local.clearFinished()
      toast('已清理已结束的任务记录', 'ok')
    }
  } catch (e) {
    toast(e instanceof Error ? e.message : '操作失败', 'err')
  } finally {
    busy.value = ''
  }
}
</script>

<template>
  <div class="tk">
    <header class="tk__hero">
      <div class="tk__hero-top">
        <div class="tk__titles">
          <p class="tk__eyebrow"><LnIcon name="refresh" :size="13" /><span>后台作业</span></p>
          <h1 class="tk__h1">任务中心</h1>
          <p class="tk__sub">上传、下载、照片备份与后台作业统一在这里管理；关掉页面任务照常在服务端继续。</p>
        </div>
        <div class="tk__hero-side">
          <div v-if="activeTotal > 0" class="tk__progress">
            <div class="tk__progress-top">
              <span>进行中任务总进度</span>
              <b>{{ tasks.totalProgress }}%</b>
            </div>
            <div class="tk__progress-track" role="progressbar" :aria-valuenow="tasks.totalProgress" aria-valuemin="0" aria-valuemax="100">
              <i :style="{ width: `${tasks.totalProgress}%` }"></i>
            </div>
          </div>
          <LnBtn
            v-if="activeTotal > 0"
            class="tk__locate"
            variant="tonal"
            size="sm"
            icon="list"
            @click="focusActiveTask"
          >定位进行中任务</LnBtn>
        </div>
      </div>
      <div class="tk__stats" role="group" aria-label="按状态筛选任务">
        <LnBtn
          v-for="s in stats"
          :key="s.key"
          class="tk__stat"
          :class="[{ 'tk__stat--on': tasks.stateFilter === s.filter }, `tk__stat--${s.tone}`]"
          :variant="tasks.stateFilter === s.filter ? 'tonal' : 'ghost'"
          :data-testid="`tasks-stat-${s.key}`"
          :aria-pressed="tasks.stateFilter === s.filter"
          @click="setStatFilter(s.filter)"
        >
          <span class="tk__stat-ic" :class="`tk__stat-ic--${s.tone}`"><LnIcon :name="s.icon" :size="16" /></span>
          <span class="tk__stat-tx">
            <small>{{ s.label }}</small>
            <b>{{ s.value }}</b>
          </span>
        </LnBtn>
      </div>
    </header>

    <div class="tk__acts">
      <LnBtn class="tk__act" variant="ghost" :loading="busy === 'index'" :disabled="!!busy" data-testid="tasks-act-index" @click="run('index')">
        <span class="tk__act-ic tk__act-ic--pri"><LnIcon name="refresh" :size="17" /></span>
        <span class="tk__act-tx"><b>立即刷新索引</b><small>增量扫描新增与变更的文件</small></span>
        <LnIcon class="tk__act-arrow" name="chevron-right" :size="16" />
      </LnBtn>
      <LnBtn class="tk__act" variant="ghost" :loading="busy === 'pauseAll'" :disabled="!!busy || tasks.activeCount === 0" data-testid="tasks-act-pause" @click="run('pauseAll')">
        <span class="tk__act-ic tk__act-ic--warn"><LnIcon name="pause" :size="17" /></span>
        <span class="tk__act-tx"><b>暂停全部</b><small>当前 {{ tasks.activeCount }} 个可暂停</small></span>
        <LnIcon class="tk__act-arrow" name="chevron-right" :size="16" />
      </LnBtn>
      <LnBtn class="tk__act" variant="ghost" :loading="busy === 'resumeAll'" :disabled="!!busy || pausedCount === 0" data-testid="tasks-act-resume" @click="run('resumeAll')">
        <span class="tk__act-ic tk__act-ic--ok"><LnIcon name="play" :size="17" /></span>
        <span class="tk__act-tx"><b>继续全部</b><small>当前 {{ pausedCount }} 个已暂停</small></span>
        <LnIcon class="tk__act-arrow" name="chevron-right" :size="16" />
      </LnBtn>
      <LnBtn class="tk__act" variant="ghost" :loading="busy === 'clear'" :disabled="!!busy || finishedCount === 0" data-testid="tasks-act-clear" @click="run('clear')">
        <span class="tk__act-ic"><LnIcon name="trash" :size="17" /></span>
        <span class="tk__act-tx"><b>清理已结束</b><small>可清理 {{ finishedCount }} 条记录</small></span>
        <LnIcon class="tk__act-arrow" name="chevron-right" :size="16" />
      </LnBtn>
    </div>

    <div class="tk__body">
      <!-- 首屏加载失败(且没有任何已缓存任务):整块错误态 + 重试,不能把「没加载出来」伪装成「暂无任务」 -->
      <LnErrorState
        v-if="tasks.loadError && tasks.tasks.length === 0"
        title="任务列表没加载出来"
        :hint="tasks.loadError"
        :busy="tasks.loading"
        data-testid="tasks-error"
        @retry="tasks.load()"
      />
      <TaskCenter v-else inline />
    </div>

    <section v-if="packRows.length" class="tk__pack" aria-label="打包完整性详情">
      <div class="tk__pack-top">
        <h2 class="tk__pack-h"><span class="tk__pack-ic"><LnIcon name="archive" :size="15" /></span>打包完整性</h2>
        <span class="tk__pack-sub">{{ packRows.length }} 个 ZIP 打包任务 · 校验通过后可复制 SHA-256 核对文件</span>
      </div>
      <div class="tk__pack-list">
        <article
          v-for="row in packRows"
          :key="row.task.id"
          class="tk__pack-card"
          :class="{ 'tk__pack-card--bad': row.verifyFailed }"
          :data-testid="`pack-${row.task.id}`"
        >
          <div class="tk__pack-head">
            <span class="tk__pack-title" :title="row.task.title">{{ row.task.title }}</span>
            <span v-if="row.verifyFailed" class="tk__pack-badge tk__pack-badge--bad">打包校验失败</span>
            <span v-else-if="row.detail" class="tk__pack-badge tk__pack-badge--ok">已校验</span>
          </div>
          <p v-if="row.task.state === 'failed' && row.task.error" class="tk__pack-err">{{ row.task.error }}</p>
          <template v-if="row.detail">
            <div class="tk__pack-row">
              <span class="tk__pack-k">SHA-256</span>
              <code class="tk__pack-sha" :title="row.detail.sha256">{{ row.detail.sha256 }}</code>
              <LnBtn variant="tonal" size="sm" icon="copy" @click="copySha(row.task.id, row.detail.sha256)">
                {{ copiedSha === row.task.id ? '已复制' : '复制' }}
              </LnBtn>
            </div>
            <div class="tk__pack-facts">
              <span>条目数 <b>{{ fmtInt(row.detail.entries) }}</b></span>
              <span>解压后 <b>{{ formatBytes(row.detail.bytes) }}</b></span>
              <span>ZIP 大小 <b>{{ formatBytes(row.detail.size) }}</b></span>
            </div>
          </template>
        </article>
      </div>
    </section>

    <!-- 悬浮动作按钮:仅有进行中任务时出现,点击聚焦任务列表 -->
    <LnBtn
      v-if="tasks.activeCount > 0"
      class="tkfab"
      variant="primary"
      icon="list"
      data-testid="tasks-fab"
      aria-label="回到进行中的任务"
      @click="focusActiveTask"
    />
  </div>
</template>

<style scoped>
.tk {
  display: flex;
  flex-direction: column;
  gap: var(--sp-4);
  min-height: 0;
}
.tk__hero {
  position: relative;
  flex: none;
  display: flex;
  flex-direction: column;
  gap: var(--sp-4);
  padding: var(--sp-5) var(--sp-5) var(--sp-4);
  overflow: hidden;
  border: 1px solid var(--l-outline);
  border-radius: var(--radius-xl);
  background: var(--l-surface);
  background: var(--l-primary);  background: linear-gradient(135deg, color-mix(in srgb, var(--l-primary) 9%, var(--l-surface)), var(--l-surface) 58%);
}
.tk__hero::after {
  content: '';
  position: absolute;
  right: -48px;
  top: -64px;
  width: 200px;
  height: 200px;
  border-radius: var(--radius-pill);
  background: var(--l-primary);
  background: var(--l-primary);  background: radial-gradient(circle, color-mix(in srgb, var(--l-primary) 26%, transparent), transparent 68%);
  pointer-events: none;
}
.tk__hero-top {
  position: relative;
  z-index: 1;
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--sp-4);
  flex-wrap: wrap;
}
.tk__titles { min-width: 0; flex: 1; }
.tk__eyebrow {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  margin: 0 0 6px;
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  background: var(--l-primary);
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 12%, transparent);
  color: var(--l-primary);
  font-size: var(--fs-xs);
  font-weight: 600;
  letter-spacing: .02em;
}
.tk__h1 {
  margin: 0;
  font-size: var(--fs-2xl);
  font-weight: 700;
  letter-spacing: -0.01em;
  color: var(--l-text);
}
.tk__sub {
  margin: 6px 0 0;
  max-width: 60ch;
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
}
.tk__hero-side {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 8px;
  flex: none;
}
.tk__progress {
  width: 260px;
  max-width: 100%;
  padding: 10px 12px;
  border: 1px solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface);
  background: var(--l-surface);  background: color-mix(in srgb, var(--l-surface) 80%, transparent);
}
.tk__progress-top {
  display: flex;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 6px;
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}
.tk__progress-top b {
  color: var(--l-primary);
  font-variant-numeric: tabular-nums;
}
.tk__progress-track {
  height: 6px;
  overflow: hidden;
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
}
.tk__progress-track i {
  display: block;
  height: 100%;
  border-radius: var(--radius-pill);
  background: var(--l-primary);
  transition: width 320ms var(--ease-out-expo);
}
.tk__locate { height: 30px; min-height: 0; }

.tk__stats {
  position: relative;
  z-index: 1;
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: var(--sp-2);
}
.tk__stat {
  display: flex;
  align-items: center;
  justify-content: flex-start;
  gap: 10px;
  height: auto;
  padding: 11px 14px;
  min-height: 48px;
  border: 1px solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface);
  background: var(--l-surface);  background: color-mix(in srgb, var(--l-surface) 86%, transparent);
  box-shadow: none;
  transition: border-color var(--dur-fast) var(--ease), background var(--dur-fast) var(--ease), transform var(--dur-fast) var(--ease);
}
.tk__stat:hover:not(:disabled) {
  border-color: var(--l-primary);
  background: var(--l-surface);
  transform: translateY(-1px);
  box-shadow: none;
}
.tk__stat--on {
  border-color: var(--l-primary);
  background: var(--l-primary);
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 10%, var(--l-surface));
  box-shadow: inset 0 0 0 1px var(--l-primary);
}
.tk__stat-ic {
  display: grid;
  place-items: center;
  width: 30px;
  height: 30px;
  flex: none;
  border-radius: var(--radius-sm);
  background: var(--l-text-dim); /* fallback: color-mix 不支持时 */
  background: var(--l-text-dim);  background: color-mix(in srgb, var(--l-text-dim) 14%, transparent);
  color: var(--l-text-dim);
}
.tk__stat-ic--pri { background: rgb(40 91 200 / 0.14); background: color-mix(in srgb, var(--l-primary) 14%, transparent); color: var(--l-primary); }
.tk__stat-ic--ok { background: rgb(22 163 74 / 0.16); background: color-mix(in srgb, var(--l-success) 16%, transparent); color: var(--l-success); }
.tk__stat-ic--warn { background: rgb(242 200 121 / 0.20); background: color-mix(in srgb, var(--l-amber) 20%, transparent); color: var(--l-amber); color: color-mix(in srgb, var(--l-amber) 70%, var(--l-text)); }
.tk__stat-ic--bad { background: rgb(220 38 38 / 0.14); background: color-mix(in srgb, var(--l-danger) 14%, transparent); color: var(--l-danger); }
.tk__stat-tx {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: row;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  line-height: 1.2;
  white-space: nowrap;
}
.tk__stat-tx b {
  font-size: var(--fs-xl);
  line-height: 1;
  color: var(--l-text);
  font-variant-numeric: tabular-nums;
}
.tk__stat-tx small {
  font-size: var(--fs-xs);
  font-weight: 600;
  color: var(--l-text-dim);
}
.tk__stat--on .tk__stat-tx b { color: var(--l-primary); }

.tk__acts {
  flex: none;
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: var(--sp-3);
}
.tk__act {
  position: relative;
  display: flex;
  align-items: stretch;
  justify-content: flex-start;
  gap: 8px;
  height: auto;
  padding: 13px 14px;
  text-align: left;
  font-weight: 400;
  border: 1px solid var(--l-outline);
  border-radius: var(--radius-lg);
  background: var(--l-surface);
  box-shadow: var(--card-shadow);
  cursor: pointer;
  transition: border-color var(--dur-fast) var(--ease), box-shadow var(--dur-fast) var(--ease), transform var(--dur-fast) var(--ease);
}
.tk__act :deep(.ln-btn__text) {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 8px;
  width: 100%;
  min-width: 0;
  white-space: normal;
  text-align: left;
}
.tk__act:hover:not(:disabled) {
  border-color: var(--l-primary);
  border-color: var(--l-primary);  border-color: color-mix(in srgb, var(--l-primary) 42%, var(--l-outline));
  box-shadow: var(--sh-ink-3);
  transform: translateY(-1px);
  filter: none;
}
.tk__act:disabled {
  opacity: 0.55;
  cursor: default;
}
.tk__act-ic {
  display: grid;
  place-items: center;
  width: 34px;
  height: 34px;
  flex: none;
  border-radius: var(--radius-sm);
  background: var(--l-text-dim); /* fallback: color-mix 不支持时 */
  background: var(--l-text-dim);  background: color-mix(in srgb, var(--l-text-dim) 12%, transparent);
  color: var(--l-text-dim);
}
.tk__act-ic--pri { background: rgb(40 91 200 / 0.14); background: color-mix(in srgb, var(--l-primary) 14%, transparent); color: var(--l-primary); }
.tk__act-ic--ok { background: rgb(22 163 74 / 0.16); background: color-mix(in srgb, var(--l-success) 16%, transparent); color: var(--l-success); }
.tk__act-ic--warn { background: rgb(242 200 121 / 0.20); background: color-mix(in srgb, var(--l-amber) 20%, transparent); color: var(--l-amber); color: color-mix(in srgb, var(--l-amber) 70%, var(--l-text)); }
.tk__act-tx {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 2px;
  min-width: 0;
}
.tk__act-arrow {
  position: absolute;
  top: 15px;
  right: 14px;
  flex: none;
  color: var(--l-text-dim);
  opacity: .65;
  transition: transform var(--dur-fast) var(--ease), color var(--dur-fast) var(--ease), opacity var(--dur-fast) var(--ease);
}
.tk__act:hover:not(:disabled) .tk__act-arrow {
  color: var(--l-primary);
  opacity: 1;
  transform: translateX(2px);
}
.tk__act-tx b {
  font-size: var(--fs-sm);
  font-weight: 600;
  color: var(--l-text);
}
.tk__act-tx small {
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
/* TaskCenter 自带卡片外壳与滚动区,这里只限制最大高度,避免长列表把页面撑爆。 */
.tk__body {
  max-height: calc(100vh - 300px);
  flex: 1 1 auto;
  min-height: 320px;
  display: flex;
}
.tk__body > :deep(*) { flex: 1; min-height: 0; }
.tk__pack {
  flex: none;
  display: flex;
  flex-direction: column;
  gap: var(--sp-3);
}
.tk__pack-top {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.tk__pack-h {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 0;
  font-size: var(--fs-md);
  font-weight: 700;
  color: var(--l-text);
}
.tk__pack-ic {
  display: inline-grid;
  place-items: center;
  width: 26px;
  height: 26px;
  border-radius: var(--radius-sm);
  background: var(--l-primary);
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 12%, transparent);
  color: var(--l-primary);
}
.tk__pack-sub { font-size: var(--fs-xs); color: var(--l-text-dim); }
.tk__pack-list {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(320px, 1fr));
  gap: var(--sp-3);
}
.tk__pack-card {
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
  min-width: 0;
  padding: var(--sp-3) var(--sp-4);
  border: 1px solid var(--l-outline);
  border-radius: var(--radius-lg);
  background: var(--l-surface);
  box-shadow: var(--sh-1);
  transition: border-color var(--dur-fast) var(--ease), box-shadow var(--dur-fast) var(--ease);
}
.tk__pack-card:hover { border-color: var(--l-primary); box-shadow: var(--sh-ink-3); }
.tk__pack-card--bad {
  border-color: var(--l-danger);
  background: rgb(220 38 38 / 0.06);
  background: var(--l-danger);  background: color-mix(in srgb, var(--l-danger) 6%, var(--l-surface));
}
.tk__pack-head {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  min-width: 0;
}
.tk__pack-title {
  flex: 1;
  min-width: 0;
  font-size: var(--fs-sm);
  font-weight: 600;
  color: var(--l-text);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.tk__pack-badge {
  flex: none;
  padding: 1px 8px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-xs);
  font-weight: 600;
}
.tk__pack-badge--ok {
  color: var(--l-success);
  background: rgb(22 163 74 / 0.14);
  background: var(--l-success);  background: color-mix(in srgb, var(--l-success) 14%, transparent);
}
.tk__pack-badge--bad {
  color: var(--l-danger);
  background: rgb(220 38 38 / 0.14);
  background: var(--l-danger);  background: color-mix(in srgb, var(--l-danger) 14%, transparent);
}
.tk__pack-err {
  margin: 0;
  font-size: var(--fs-sm);
  color: var(--l-danger);
  word-break: break-word;
}
.tk__pack-row {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  min-width: 0;
}
.tk__pack-k {
  flex: none;
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
  letter-spacing: 0.04em;
}
.tk__pack-sha {
  flex: 1;
  min-width: 0;
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.tk__pack-facts {
  display: flex;
  flex-wrap: wrap;
  gap: var(--sp-3);
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
}
.tk__pack-facts b {
  color: var(--l-text);
  font-variant-numeric: tabular-nums;
}
@media (max-width: 1200px) {
  .tk__acts { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .tk__stats { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .tk__hero-side { align-items: flex-start; }
}
@media (max-width: 720px) {
  .tk { gap: 12px; }
  .tk__hero { padding: var(--sp-4) 14px; }
  .tk__hero-top { flex-direction: column; gap: 12px; }
  .tk__hero-side { width: 100%; align-items: stretch; }
  .tk__progress { width: 100%; }
  .tk__locate { align-self: flex-start; }
  .tk__stats { gap: 8px; }
  .tk__stat { padding: 9px 10px; gap: 8px; }
  .tk__stat-tx { gap: 4px; }
  .tk__stat-tx b { font-size: var(--fs-lg); }
  .tk__stat-tx small { font-size: var(--fs-micro); }
  .tk__acts { grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px; }
  .tk__act { gap: 8px; padding: 10px; align-items: flex-start; }
  .tk__act-ic { width: 30px; height: 30px; }
  .tk__act-arrow { display: none; }
  .tk__act-tx b { font-size: var(--fs-xs); }
  .tk__act-tx small { font-size: var(--fs-micro); }
  .tk__body { max-height: none; min-height: 0; }
}

/* 悬浮动作按钮:仅在有进行中任务时出现(见模板 v-if),圆角主色按钮。 */
.tkfab {
  position: fixed;
  right: var(--sp-4);
  bottom: var(--sp-4);
  z-index: 600;
  width: 52px;
  height: 52px;
  min-height: 52px;
  padding: 0;
  border-radius: 50%;
  box-shadow: var(--sh-ink-3);
}
/* 窄屏主标题降到 20px(与 LnPageHead / 我的文件一致,避免每页各写一套) */
@media (max-width: 720px) {
  .tk__h1 { font-size: var(--fs-xl); }
}
</style>
