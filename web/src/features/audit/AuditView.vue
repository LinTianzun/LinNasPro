<script setup lang="ts">
// 操作日志:一次拉满(limit 5000)后前端分页;按用户/动作过滤,筛选后重置页码。
import { computed, onMounted, ref, watch } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnChip from '@/components/ui/LnChip.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import LnPagination from '@/components/ui/LnPagination.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnErrorState from '@/components/ui/LnErrorState.vue'
import { auditList, type AuditEntry } from '@/api/modules/admin'
import LnPageHead from '@/components/ui/LnPageHead.vue'
import { fmtTime, fmtInt } from '@/lib/format'

const raw = ref<AuditEntry[]>([])
const loading = ref(false)
const filter = ref('')
const actionFilter = ref('')
const page = ref(1)
const pageSize = ref(50)
/** 首屏读取失败(整块错误态);审计是一次拉满,失败时 raw 必为空,所以只需要整块态、没有内联分支。 */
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

const actions = computed(() => Array.from(new Set(raw.value.map((e) => e.action).filter(Boolean))).slice(0, 12))

/** 顶部概览:总条数 / 今日 / 失败 / 涉及用户,都从一次拉取的 raw 里算,不再请求接口。 */
const stats = computed(() => {
  const start = new Date()
  start.setHours(0, 0, 0, 0)
  const startSec = start.getTime() / 1000
  const users = new Set(raw.value.map((e) => e.user).filter(Boolean))
  return [
    { key: 'total', label: '日志总条数', value: fmtInt(raw.value.length), icon: 'list', tone: 'pri' },
    { key: 'today', label: '今日操作', value: raw.value.filter((e) => e.time >= startSec).length, icon: 'refresh', tone: 'ok' },
    { key: 'fail', label: '失败 / 拒绝', value: raw.value.filter((e) => e.status >= 400).length, icon: 'alert', tone: 'bad' },
    { key: 'users', label: '涉及用户', value: String(users.size), icon: 'user', tone: '' },
  ]
})

const shown = computed(() => {
  let list = raw.value
  if (actionFilter.value) list = list.filter((e) => e.action === actionFilter.value)
  const kw = filter.value.trim().toLowerCase()
  if (kw) list = list.filter((e) => `${e.user} ${e.target} ${e.ip}`.toLowerCase().includes(kw))
  return list
})

// 筛选变化后回到第一页。
watch([filter, actionFilter], () => { page.value = 1 })

const paged = computed(() => {
  const start = (page.value - 1) * pageSize.value
  return shown.value.slice(start, start + pageSize.value)
})

const statusClass = (s: number) => (s >= 400 ? 'bad' : 'ok')
</script>

<template>
  <div class="pg">
    <LnPageHead
      :crumb="[{ label: '设备与系统' }, { label: '操作日志' }]"
      title="操作日志"
      sub="删除 / 上传 / 登录 / 分享 / 保险箱等写操作都会记录在这里;按用户、目标、IP 搜索,或按动作筛选"
    >
      <template #actions>
        <LnBtn variant="tonal" size="sm" icon="refresh" :loading="loading" @click="load">刷新</LnBtn>
      </template>
    </LnPageHead>

    <div class="au__stats">
      <div v-for="s in stats" :key="s.key" class="au__stat">
        <span class="au__stat-ic" :class="s.tone ? `au__stat-ic--${s.tone}` : ''"><LnIcon :name="s.icon" :size="15" /></span>
        <span class="au__stat-tx"><b>{{ s.value }}</b><small>{{ s.label }}</small></span>
      </div>
    </div>

    <div class="pgcard">
    <div class="au__bar">
      <LnInput v-model="filter" placeholder="搜索用户 / 目标 / IP…" class="au__search" />
    </div>
    <div class="au__filters">
      <LnChip :active="!actionFilter" clickable @click="actionFilter = ''">全部动作</LnChip>
      <LnChip v-for="a in actions" :key="a" :active="actionFilter === a" clickable @click="actionFilter = a">{{ a }}</LnChip>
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
    <LnEmptyState v-else-if="shown.length === 0" icon="list" title="没有日志" hint="删除 / 上传 / 登录等写操作都会记录在这里" />

    <template v-else>
      <div class="au__table">
        <div class="au__tr au__tr--head"><span>时间</span><span>用户</span><span>动作</span><span>目标</span><span>IP</span><span>状态</span></div>
        <div v-for="(e, i) in paged" :key="`${(page - 1) * pageSize + i}`" class="au__tr">
          <span class="au__time">{{ fmtTime(e.time) }}</span>
          <span>{{ e.user || '—' }}</span>
          <span>{{ e.action }}</span>
          <span class="au__target" :title="e.target || `${e.method} ${e.path}`">{{ e.target || '—' }}</span>
          <span>{{ e.ip }}</span>
          <span><span class="au__status" :class="`au__status--${statusClass(e.status)}`">{{ e.status }}</span></span>
        </div>
      </div>
      <div class="au__pager">
        <LnPagination v-model:page="page" v-model:page-size="pageSize" :total="shown.length" :sizes="[50, 100, 200]" />
      </div>
    </template>
    </div>
  </div>
</template>

<style scoped>

.au__stats { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: var(--sp-3); }
.au__stat {
  display: flex; align-items: center; gap: 10px;
  padding: 10px 14px;
  border: 1px solid var(--l-outline); border-radius: var(--radius-lg);
  background: var(--l-surface); box-shadow: var(--card-shadow);
}
.au__stat-ic {
  display: grid; place-items: center; flex: none;
  width: 30px; height: 30px; border-radius: var(--radius-sm);
  background: var(--l-text-dim); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-text-dim) 12%, transparent); color: var(--l-text-dim);
}
.au__stat-ic--pri { background: rgb(40 91 200 / 0.14); background: color-mix(in srgb, var(--l-primary) 14%, transparent); color: var(--l-primary); }
.au__stat-ic--ok { background: rgb(22 163 74 / 0.16); background: color-mix(in srgb, var(--l-success) 16%, transparent); color: var(--l-success); }
.au__stat-ic--bad { background: rgb(220 38 38 / 0.14); background: color-mix(in srgb, var(--l-danger) 14%, transparent); color: var(--l-danger); }
.au__stat-tx { display: flex; flex-direction: column; line-height: 1.25; min-width: 0; }
.au__stat-tx b { font-size: var(--fs-lg); font-weight: 700; font-variant-numeric: tabular-nums; }
.au__stat-tx small { font-size: var(--fs-xs); color: var(--l-text-dim); }
@media (max-width: 900px) { .au__stats { grid-template-columns: repeat(2, minmax(0, 1fr)); } }

.au__bar { display: flex; gap: var(--sp-2); align-items: center; padding: var(--sp-3) var(--sp-4); border-bottom: var(--stroke) solid var(--l-outline); }
.au__search { flex: 1; max-width: 360px; }
.au__filters { display: flex; gap: var(--sp-2); flex-wrap: wrap; padding: var(--sp-2) var(--sp-4); }
.au__loading { align-self: center; margin: var(--sp-8) 0; }

.au__table {
  display: flex;
  flex-direction: column;
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
  overflow: hidden;
  overflow-x: auto;
}
.au__tr {
  display: grid;
  grid-template-columns: 110px 90px 90px 1fr 120px 50px;
  gap: var(--sp-2);
  align-items: center;
  padding: var(--sp-2) var(--sp-3);
  font-size: var(--fs-caption);
  border-bottom: var(--stroke) solid var(--l-outline);
  min-width: 640px;
}
.au__tr:last-child { border-bottom: none; }
.au__tr--head { color: var(--l-text-dim); background: var(--l-surface-high); }
.au__time { color: var(--l-text-dim); }
.au__target { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.au__status { display: inline-block; padding: 0 6px; border-radius: var(--radius-pill); }
.au__status--ok { color: var(--l-success); }
.au__status--bad { color: var(--l-danger); }
/* 列表可读性 + 分页区 */
.au__tr {
  padding: 10px var(--sp-4);
  font-size: var(--fs-sm);
  line-height: 1.5;
  border-bottom: var(--stroke) solid var(--l-outline);
}
.au__tr--head {
  padding: 9px var(--sp-4);
  font-size: var(--fs-caption);
  font-weight: 600;
  letter-spacing: 0.02em;
}
.au__tr:not(.au__tr--head):hover { background: var(--l-surface-high); }
.au__time { font-size: var(--fs-caption); }
.au__target { font-size: var(--fs-caption); }
.au__status { display: inline-block; min-width: 44px; text-align: center; padding: 2px 8px; border-radius: var(--radius-pill); font-size: var(--fs-xs); font-weight: 600; }
.au__pager {
  display: flex;
  justify-content: center;
  padding: var(--sp-3) var(--sp-4) var(--sp-4);
  border-top: var(--stroke) solid var(--l-outline);
  margin-top: var(--sp-2);
}
</style>
