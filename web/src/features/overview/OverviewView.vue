<script setup lang="ts">
// 总览仪表盘:KPI、容量概览、类型统计、近期活动、告警(可已读)、快捷入口。
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnCard from '@/components/ui/LnCard.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import { overview, type OverviewResp } from '@/api/modules/storage'
import { toast } from '@/stores/toast'
import { fmtSize, fmtTime } from '@/lib/format'

const router = useRouter()
const data = ref<OverviewResp | null>(null)
const loading = ref(false)

async function load() {
  loading.value = true
  try {
    data.value = await overview()
  } catch (e) {
    toast(e instanceof Error ? e.message : '读取总览失败', 'err')
  } finally {
    loading.value = false
  }
}
onMounted(() => void load())

const totalBytes = computed(() => (data.value ? fmtSize(data.value.totals.bytes) : '—'))
const freeBytes = computed(() => (data.value ? fmtSize(data.value.totals.freeMB * 1024 * 1024) : '—'))
const fileCount = computed(() => (data.value ? data.value.totals.files.toLocaleString() : '—'))

const QUICK = [
  { to: '/browse', label: '文件浏览', icon: 'folder' },
  { to: '/media', label: '媒体库', icon: 'film' },
  { to: '/storage', label: '存储空间', icon: 'drive' },
  { to: '/shares', label: '分享链接', icon: 'link' },
  { to: '/trash', label: '回收站', icon: 'trash' },
  { to: '/music', label: '音乐', icon: 'music' },
]

async function ackAll() {
  try {
    const { api } = await import('@/api/client')
    await api('/api/alerts/ack', { method: 'POST', body: { all: true } })
    toast('告警已全部标记已读', 'ok')
    await load()
  } catch (e) {
    toast(e instanceof Error ? e.message : '操作失败', 'err')
  }
}
</script>

<template>
  <div class="ov">
    <div class="ov__head">
      <h1 class="ov__title">总览</h1>
      <LnBtn variant="tonal" size="sm" icon="refresh" :loading="loading" @click="load">刷新</LnBtn>
    </div>

    <LnSpinner v-if="loading && !data" class="ov__loading" />
    <template v-else-if="data">
      <!-- 告警 -->
      <div v-if="data.alerts.length > 0" class="ov__alerts">
        <div v-for="a in data.alerts" :key="a.id ?? a.text" class="ov__alert" :class="`ov__alert--${a.level}`">
          <LnIcon name="info" :size="15" />
          <span>{{ a.text }}</span>
        </div>
        <button v-if="data.unreadAlerts > 0" class="ov__ack" type="button" @click="ackAll">全部已读({{ data.unreadAlerts }})</button>
      </div>

      <!-- KPI -->
      <div class="ov__kpis">
        <LnCard class="ov__kpi"><span class="ov__kpi-num">{{ totalBytes }}</span><span class="ov__kpi-label">已用容量</span></LnCard>
        <LnCard class="ov__kpi"><span class="ov__kpi-num">{{ freeBytes }}</span><span class="ov__kpi-label">可用容量</span></LnCard>
        <LnCard class="ov__kpi"><span class="ov__kpi-num">{{ fileCount }}</span><span class="ov__kpi-label">文件总数</span></LnCard>
        <LnCard class="ov__kpi"><span class="ov__kpi-num">{{ data.libs.length }}</span><span class="ov__kpi-label">存储库</span></LnCard>
        <LnCard class="ov__kpi"><span class="ov__kpi-num">{{ data.trash.count }}</span><span class="ov__kpi-label">回收站条目</span></LnCard>
        <LnCard class="ov__kpi"><span class="ov__kpi-num">{{ data.devices.count }}</span><span class="ov__kpi-label">活跃设备</span></LnCard>
      </div>

      <div class="ov__grid">
        <!-- 存储库容量 -->
        <LnCard class="ov__card">
          <h3 class="ov__card-title"><LnIcon name="drive" :size="15" />存储容量概览</h3>
          <div class="ov__libs">
            <div v-for="l in data.libs" :key="l.id" class="ov__lib">
              <div class="ov__lib-row">
                <span class="ov__lib-name">{{ l.name }}</span>
                <span class="ov__lib-meta">{{ fmtSize(l.bytes) }} / {{ fmtSize(l.totalMB * 1024 * 1024) }}</span>
              </div>
              <div class="ov__lib-bar">
                <div
                  class="ov__lib-fill"
                  :class="{ 'ov__lib-fill--warn': l.totalMB > 0 && l.bytes / (l.totalMB * 1024 * 1024) > 0.9 }"
                  :style="{ width: `${l.totalMB > 0 ? Math.min(100, Math.round((l.bytes / (l.totalMB * 1024 * 1024)) * 100)) : 0}%` }"
                />
              </div>
            </div>
            <p v-if="data.libs.length === 0" class="ov__empty">还没有存储库</p>
          </div>
        </LnCard>

        <!-- 类型统计 -->
        <LnCard class="ov__card">
          <h3 class="ov__card-title"><LnIcon name="film" :size="15" />媒体与内容统计</h3>
          <div class="ov__kinds">
            <button class="ov__kind" type="button" @click="router.push('/media')"><span class="ov__kind-num">{{ data.kinds.video }}</span><span>视频</span></button>
            <button class="ov__kind" type="button" @click="router.push('/media')"><span class="ov__kind-num">{{ data.kinds.image }}</span><span>图片</span></button>
            <button class="ov__kind" type="button" @click="router.push('/music')"><span class="ov__kind-num">{{ data.kinds.audio }}</span><span>音频</span></button>
            <div class="ov__kind"><span class="ov__kind-num">{{ data.kinds.other }}</span><span>其他文件</span></div>
            <div class="ov__kind"><span class="ov__kind-num">{{ data.kinds.dir }}</span><span>文件夹</span></div>
          </div>
          <p v-if="data.index" class="ov__index">索引:{{ data.index.fileCount.toLocaleString() }} 文件 · {{ data.index.scanning ? '扫描中…' : `上次扫描 ${fmtTime(data.index.lastScan)}` }}</p>
        </LnCard>

        <!-- 快捷入口 -->
        <LnCard class="ov__card">
          <h3 class="ov__card-title"><LnIcon name="grid" :size="15" />快捷入口</h3>
          <div class="ov__quick">
            <button v-for="q in QUICK" :key="q.to" class="ov__quick-item" type="button" @click="router.push(q.to)">
              <LnIcon :name="q.icon" :size="18" />
              <span>{{ q.label }}</span>
            </button>
          </div>
        </LnCard>

        <!-- 近期活动 -->
        <LnCard class="ov__card">
          <h3 class="ov__card-title"><LnIcon name="list" :size="15" />近期活动</h3>
          <div class="ov__recent">
            <div v-for="(r, i) in data.recent.slice(0, 10)" :key="i" class="ov__recent-row">
              <span class="ov__recent-time">{{ fmtTime(r.time) }}</span>
              <span class="ov__recent-text">{{ r.user || '—' }} {{ r.action }} {{ r.target }}</span>
              <span class="ov__recent-status" :class="{ 'ov__recent-status--bad': r.status >= 400 }">{{ r.status }}</span>
            </div>
            <p v-if="data.recent.length === 0" class="ov__empty">暂无活动记录</p>
          </div>
        </LnCard>
      </div>
    </template>
  </div>
</template>

<style scoped>
.ov { display: flex; flex-direction: column; gap: var(--sp-3); }
.ov__head { display: flex; align-items: center; justify-content: space-between; }
.ov__title { font-size: var(--fs-xl); }
.ov__loading { align-self: center; margin: var(--sp-8) 0; }

.ov__alerts {
  display: flex;
  flex-direction: column;
  gap: var(--sp-1);
  position: relative;
}
.ov__alert {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  padding: var(--sp-2) var(--sp-3);
  border-radius: var(--radius-md);
  font-size: var(--fs-sm);
}
.ov__alert--warn { background: color-mix(in srgb, var(--l-amber) 12%, transparent); color: var(--l-amber); }
.ov__alert--info { background: color-mix(in srgb, var(--l-primary) 10%, transparent); color: var(--l-primary); }
.ov__ack {
  align-self: flex-end;
  font-size: var(--fs-caption);
  color: var(--l-primary);
  padding: var(--sp-1) var(--sp-2);
}

.ov__kpis {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(150px, 1fr));
  gap: var(--sp-3);
}
.ov__kpi { display: flex; flex-direction: column; gap: var(--sp-1); }
.ov__kpi-num { font-size: var(--fs-2xl); font-weight: 700; font-variant-numeric: tabular-nums; }
.ov__kpi-label { font-size: var(--fs-caption); color: var(--l-text-dim); }

.ov__grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(320px, 1fr));
  gap: var(--sp-3);
}
.ov__card { display: flex; flex-direction: column; gap: var(--sp-3); }
.ov__card-title {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  font-size: var(--fs-md);
  color: var(--l-text-dim);
}
.ov__empty { font-size: var(--fs-sm); color: var(--l-text-dim); }

.ov__libs { display: flex; flex-direction: column; gap: var(--sp-3); }
.ov__lib-row { display: flex; justify-content: space-between; font-size: var(--fs-sm); margin-bottom: var(--sp-1); }
.ov__lib-meta { color: var(--l-text-dim); font-size: var(--fs-caption); }
.ov__lib-bar { height: 8px; border-radius: var(--radius-pill); background: var(--l-surface-high); overflow: hidden; }
.ov__lib-fill { height: 100%; border-radius: var(--radius-pill); background: var(--l-primary); transition: width var(--dur) var(--ease); }
.ov__lib-fill--warn { background: var(--l-amber); }

.ov__kinds { display: grid; grid-template-columns: repeat(auto-fit, minmax(90px, 1fr)); gap: var(--sp-2); }
.ov__kind {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 2px;
  padding: var(--sp-2);
  border-radius: var(--radius-md);
  background: var(--l-surface-high);
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.ov__kind-num { font-size: var(--fs-lg); font-weight: 700; color: var(--l-text); }

.ov__index { font-size: var(--fs-caption); color: var(--l-text-dim); }

.ov__quick { display: grid; grid-template-columns: repeat(auto-fit, minmax(100px, 1fr)); gap: var(--sp-2); }
.ov__quick-item {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: var(--sp-1);
  padding: var(--sp-3);
  border-radius: var(--radius-md);
  background: var(--l-surface-high);
  color: var(--l-text-dim);
  font-size: var(--fs-caption);
  transition: all var(--dur-fast) var(--ease);
}
.ov__quick-item:hover { color: var(--l-primary); }

.ov__recent { display: flex; flex-direction: column; gap: var(--sp-1); }
.ov__recent-row {
  display: flex;
  align-items: baseline;
  gap: var(--sp-2);
  font-size: var(--fs-caption);
}
.ov__recent-time { color: var(--l-text-dim); flex: none; min-width: 84px; }
.ov__recent-text { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; color: var(--l-text); }
.ov__recent-status { flex: none; color: var(--l-success); }
.ov__recent-status--bad { color: var(--l-danger); }
</style>
