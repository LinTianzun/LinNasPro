<script setup lang="ts">
// 「任务中心」页:把右下角任务中心的面板搬成全页入口(同一个组件、同一份状态)。
// 任务真源在服务端 (/api/tasks),这里只做布局、批量操作与说明,不复制任务逻辑。
import { computed, ref } from 'vue'
import TaskCenter from '@/components/taskcenter/TaskCenter.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import { useTaskStore } from '@/stores/tasks'
import { indexRefresh } from '@/api/modules/storage'
import { toast } from '@/stores/toast'

const tasks = useTaskStore()
const busy = ref('')

const stats = computed(() => {
  const all = tasks.tasks
  return [
    { key: 'active', label: '进行中', value: tasks.activeCount, icon: 'refresh', tone: 'pri' },
    { key: 'paused', label: '已暂停', value: all.filter((t) => t.state === 'paused').length, icon: 'pause', tone: 'warn' },
    { key: 'done', label: '已完成', value: all.filter((t) => t.state === 'done').length, icon: 'check', tone: 'ok' },
    { key: 'failed', label: '失败', value: tasks.errorCount, icon: 'alert', tone: 'bad' },
  ]
})

const pausedCount = computed(() => tasks.tasks.filter((t) => t.state === 'paused').length)
const finishedCount = computed(() =>
  tasks.tasks.filter((t) => t.state === 'done' || t.state === 'canceled' || t.state === 'failed').length,
)

/** 卡片按钮:都是对真任务源的操作,失败只 toast,不弹窗打断。 */
async function run(key: string) {
  if (busy.value) return
  busy.value = key
  try {
    if (key === 'index') {
      await indexRefresh()
      toast('已提交索引刷新,进度可在下方「其他」里查看', 'ok')
    } else if (key === 'pauseAll') {
      await tasks.pauseAll()
      toast('已暂停全部进行中的任务', 'ok')
    } else if (key === 'resumeAll') {
      const list = tasks.tasks.filter((t) => t.state === 'paused')
      await Promise.all(list.map((t) => tasks.resume(t.id)))
      toast(list.length ? `已继续 ${list.length} 个任务` : '没有暂停中的任务', 'ok')
    } else if (key === 'clear') {
      await tasks.clearFinished()
      toast('已清理已完成的任务记录', 'ok')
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
    <header class="tk__head">
      <div class="tk__titles">
        <h1 class="tk__h1">任务中心</h1>
        <p class="tk__sub">上传 / 下载 / 照片备份 / 后台作业统一在这里管理;关掉页面任务照常在服务端继续。</p>
      </div>
      <div class="tk__stats">
        <div v-for="s in stats" :key="s.key" class="tk__stat">
          <span class="tk__stat-ic" :class="`tk__stat-ic--${s.tone}`"><LnIcon :name="s.icon" :size="14" /></span>
          <span class="tk__stat-tx">
            <b>{{ s.value }}</b>
            <small>{{ s.label }}</small>
          </span>
        </div>
      </div>
    </header>

    <div class="tk__acts">
      <button class="tk__act" type="button" :disabled="busy === 'index'" @click="run('index')">
        <span class="tk__act-ic tk__act-ic--pri"><LnIcon name="refresh" :size="16" /></span>
        <span class="tk__act-tx"><b>立即刷新索引</b><small>增量扫描新增与变更的文件</small></span>
      </button>
      <button class="tk__act" type="button" :disabled="busy === 'pauseAll' || tasks.activeCount === 0" @click="run('pauseAll')">
        <span class="tk__act-ic tk__act-ic--warn"><LnIcon name="pause" :size="16" /></span>
        <span class="tk__act-tx"><b>暂停全部</b><small>当前 {{ tasks.activeCount }} 个进行中</small></span>
      </button>
      <button class="tk__act" type="button" :disabled="busy === 'resumeAll' || pausedCount === 0" @click="run('resumeAll')">
        <span class="tk__act-ic tk__act-ic--ok"><LnIcon name="play" :size="16" /></span>
        <span class="tk__act-tx"><b>继续全部</b><small>当前 {{ pausedCount }} 个已暂停</small></span>
      </button>
      <button class="tk__act" type="button" :disabled="busy === 'clear' || finishedCount === 0" @click="run('clear')">
        <span class="tk__act-ic"><LnIcon name="trash" :size="16" /></span>
        <span class="tk__act-tx"><b>清理已完成</b><small>可清理 {{ finishedCount }} 条记录</small></span>
      </button>
    </div>

    <div class="tk__body">
      <TaskCenter inline />
    </div>
  </div>
</template>

<style scoped>
.tk {
  display: flex;
  flex-direction: column;
  gap: var(--sp-4);
  min-height: 0;
}
.tk__head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: var(--sp-4);
  flex-wrap: wrap;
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
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
}
.tk__stats {
  display: grid;
  grid-template-columns: repeat(4, auto);
  gap: var(--sp-2);
}
.tk__stat {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 10px 14px;
  min-height: 48px;
  border: 1px solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface);
}
.tk__stat-ic {
  display: grid;
  place-items: center;
  width: 26px;
  height: 26px;
  border-radius: 8px;
  background: var(--l-text-dim); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-text-dim) 14%, transparent);
  color: var(--l-text-dim);
}
.tk__stat-ic--pri { background: rgb(40 91 200 / 0.14); background: color-mix(in srgb, var(--l-primary) 14%, transparent); color: var(--l-primary); }
.tk__stat-ic--ok { background: rgb(22 163 74 / 0.16); background: color-mix(in srgb, var(--l-success) 16%, transparent); color: var(--l-success); }
.tk__stat-ic--warn { background: rgb(242 200 121 / 0.20); background: rgb(242 200 121 / 0.20); background: color-mix(in srgb, var(--l-amber) 20%, transparent); color: var(--l-text); color: var(--l-text); color: color-mix(in srgb, var(--l-amber) 70%, var(--l-text)); }
.tk__stat-ic--bad { background: rgb(220 38 38 / 0.14); background: color-mix(in srgb, var(--l-danger) 14%, transparent); color: var(--l-danger); }
.tk__stat-tx {
  display: flex;
  flex-direction: row;
  align-items: baseline;
  gap: 5px;
  line-height: 1.2;
}
.tk__stat-tx b {
  font-size: var(--fs-md);
  line-height: 1.1;
  font-variant-numeric: tabular-nums;
}
.tk__stat-tx small {
  font-size: 10.5px;
  color: var(--l-text-dim);
}
.tk__acts {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: var(--sp-3);
}
.tk__act {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 12px 14px;
  text-align: left;
  border: 1px solid var(--l-outline);
  border-radius: var(--radius-lg);
  background: var(--l-surface);
  box-shadow: var(--card-shadow);
  cursor: pointer;
  transition: border-color var(--dur-fast) var(--ease), box-shadow var(--dur-fast) var(--ease);
}
.tk__act:hover:not(:disabled) {
  border-color: var(--l-outline); /* fallback: color-mix 不支持时 */
  border-color: color-mix(in srgb, var(--l-primary) 42%, var(--l-outline));
  box-shadow: 0 8px 20px rgb(15 23 42 / 10%);
}
.tk__act:disabled {
  opacity: 0.55;
  cursor: default;
}
.tk__act-ic {
  display: grid;
  place-items: center;
  width: 32px;
  height: 32px;
  flex: none;
  border-radius: 10px;
  background: var(--l-text-dim); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-text-dim) 12%, transparent);
  color: var(--l-text-dim);
}
.tk__act-ic--pri { background: rgb(40 91 200 / 0.14); background: color-mix(in srgb, var(--l-primary) 14%, transparent); color: var(--l-primary); }
.tk__act-ic--ok { background: rgb(22 163 74 / 0.16); background: color-mix(in srgb, var(--l-success) 16%, transparent); color: var(--l-success); }
.tk__act-ic--warn { background: rgb(242 200 121 / 0.20); background: rgb(242 200 121 / 0.20); background: color-mix(in srgb, var(--l-amber) 20%, transparent); color: var(--l-text); color: var(--l-text); color: color-mix(in srgb, var(--l-amber) 70%, var(--l-text)); }
.tk__act-tx {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.tk__act-tx b {
  font-size: var(--fs-sm);
  font-weight: 600;
  color: var(--l-text);
}
.tk__act-tx small {
  font-size: 11px;
  color: var(--l-text-dim);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
/* TaskCenter 自带卡片外壳与滚动区,这里只限制最大高度,避免长列表把页面撑爆。 */
.tk__body {
  max-height: calc(100vh - 300px);
  min-height: 320px;
  display: flex;
}
.tk__body > :deep(*) { flex: 1; min-height: 0; }
@media (max-width: 1180px) {
  .tk__acts { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .tk__stats { grid-template-columns: repeat(2, auto); }
}
@media (max-width: 720px) {
  .tk__acts { grid-template-columns: 1fr; }
}

/* 窄屏主标题降到 20px(与 LnPageHead / 我的文件一致,避免每页各写一套) */
@media (max-width: 720px) {
  .tk__h1 { font-size: var(--fs-xl); }
}
</style>