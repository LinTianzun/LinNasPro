<script setup lang="ts">
// 存储页 · 磁盘健康:Windows 存储 WMI 读取的物理磁盘健康 / 使用率,可导出 CSV。
import { computed, onMounted, ref } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import { fmtTime } from '@/lib/format'
import { toCsv, downloadCsv } from '@/lib/csv'
import { toast } from '@/stores/toast'
import * as st from '@/api/modules/storage'
import { healthClass, toleranceText } from './storageShared'
import type { StorageTabApi } from './storageShared'

const props = defineProps<{ libFilter: string }>()
const emit = defineEmits<{ 'api-ready': [api: StorageTabApi] }>()

const health = ref<st.DiskHealthResp | null>(null)
const healthLoading = ref(false)
const healthError = ref('')
const healthStats = computed(() => {
  const disks = health.value?.disks ?? []
  const totalGB = disks.reduce((a, d) => a + (d.totalGB || 0), 0)
  const freeGB = disks.reduce((a, d) => a + (d.freeGB || 0), 0)
  const healthy = disks.filter((d) => d.healthStatus === 'Healthy').length
  return {
    count: disks.length,
    healthy,
    totalGB,
    freeGB,
    usedPct: totalGB > 0 ? Math.round(((totalGB - freeGB) / totalGB) * 100) : 0
  }
})
function diskUsedPct(d: { totalGB: number; freeGB: number }): number {
  if (d.totalGB <= 0) return 0
  return Math.min(100, Math.round(((d.totalGB - d.freeGB) / d.totalGB) * 100))
}

async function load() {
  healthLoading.value = true
  healthError.value = ''
  try {
    health.value = await st.disksHealth(props.libFilter || 'libs')
  } catch (e) {
    healthError.value = e instanceof Error ? e.message : '读取磁盘健康失败'
    toast(healthError.value, 'err')
  } finally {
    healthLoading.value = false
  }
}

function exportCsv(): boolean {
  const rows = (health.value?.disks ?? []).map((d) => [
    d.drive,
    d.model,
    d.mediaType,
    toleranceText(d.healthStatus),
    d.freeGB,
    d.totalGB
  ])
  downloadCsv('磁盘健康.csv', toCsv(['盘符', '型号', '类型', '健康', '可用(GB)', '总量(GB)'], rows))
  return true
}

onMounted(() => emit('api-ready', { load, exportCsv }))
</script>

<template>
  <div class="stv__patrol-head">
    <LnIcon name="shield" :size="16" />
    <span class="stv__dim">物理磁盘健康状态 · 仅覆盖 Windows 存储 WMI 可读磁盘</span>
    <span class="stv__spacer" />
    <span v-if="healthStats.count" class="stv__pill" :class="healthStats.healthy === healthStats.count ? 'stv__pill--ok' : 'stv__pill--warn'">
      健康 {{ healthStats.healthy }} / {{ healthStats.count }}
    </span>
    <LnBtn variant="ghost" size="sm" icon="refresh" :loading="healthLoading" @click="load"
      >重新读取</LnBtn
    >
  </div>
  <div v-if="healthError" class="stv__health-err" role="alert">
    <LnIcon name="alert" :size="14" />
    <span>{{ healthError }}</span>
    <LnBtn variant="ghost" size="sm" @click="load">重试</LnBtn>
  </div>
  <LnEmptyState
    v-if="health && !health.supported"
    icon="info"
    title="当前环境不支持磁盘健康查询"
    :hint="health.reason"
  />
  <template v-else-if="health">
    <div class="stv__stats">
      <div class="stv__stat">
        <span>磁盘数量</span><strong>{{ healthStats.count }}</strong>
      </div>
      <div class="stv__stat">
        <span>健康磁盘</span><strong>{{ healthStats.healthy }}</strong>
      </div>
      <div class="stv__stat">
        <span>总容量</span><strong>{{ healthStats.totalGB }} GB</strong>
      </div>
      <div class="stv__stat">
        <span>整体已用</span><strong>{{ healthStats.usedPct }}%</strong>
      </div>
    </div>
    <div class="stv__table">
      <div class="stv__tr stv__tr--head stv__tr--disk">
        <span>盘符</span><span>型号</span><span>类型</span><span>健康</span><span>使用率</span
        ><span>可用空间</span>
      </div>
      <div v-for="d in health.disks" :key="d.drive + d.model" class="stv__tr stv__tr--disk">
        <span class="stv__cell" data-label="盘符"
          ><b>{{ d.drive }}</b></span
        >
        <span class="stv__cell stv__clip" data-label="型号" :title="d.model">{{ d.model }}</span>
        <span class="stv__cell" data-label="类型">{{ d.mediaType || '—' }}</span>
        <span class="stv__cell" data-label="健康">
          <span class="stv__pill" :class="`stv__pill--${healthClass(d.healthStatus)}`">{{
            toleranceText(d.healthStatus)
          }}</span>
        </span>
        <span class="stv__cell" data-label="使用率">
          <span class="stv__diskuse">
            <span class="stv__diskbar"
              ><i
                :class="{ 'stv__libfill--warn': diskUsedPct(d) >= 90 }"
                :style="{ width: `${diskUsedPct(d)}%` }"
            /></span>
            <small>{{ diskUsedPct(d) }}%</small>
          </span>
        </span>
        <span class="stv__cell stv__free" data-label="可用空间"
          ><b>{{ d.freeGB }} GB</b><small>/ {{ d.totalGB }} GB</small></span
        >
      </div>
      <p v-if="health.disks.length === 0" class="stv__empty-hint">
        没有读取到磁盘信息,请确认服务端在 Windows 上运行且磁盘已挂载
      </p>
    </div>
    <p v-if="health.note" class="stv__note">{{ health.note }}</p>
  </template>
  <div v-else class="stv__skeleton-list">
    <span v-for="n in 4" :key="n" class="stv__skeleton stv__skeleton--row" />
  </div>
  <p class="stv__dim stv__indexline">
    <template v-if="health">读取于 {{ fmtTime(health.at) }} · </template>健康状态来自 Windows 存储
    WMI,仅覆盖物理磁盘
  </p>
</template>

<style scoped>
.stv__spacer {
  flex: 1;
}
.stv__health-err {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  padding: var(--sp-2) var(--sp-3);
  font-size: var(--fs-sm);
  color: var(--l-danger);
  border: var(--stroke);  border: var(--stroke) solid color-mix(in srgb, var(--l-danger) 45%, var(--l-outline));
  border-radius: var(--radius-md);
  background: var(--l-danger);  background: color-mix(in srgb, var(--l-danger) 8%, var(--l-surface));
}
.stv__health-err span {
  flex: 1;
  min-width: 0;
}
.stv__stats {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: var(--sp-3);
}
.stv__stat {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: var(--sp-3) var(--sp-4);
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
}
.stv__stat span {
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.stv__stat strong {
  font-size: var(--fs-lg);
  font-variant-numeric: tabular-nums;
}
.stv__libfill--warn {
  background: linear-gradient(90deg, var(--l-amber), var(--l-danger));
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

.stv__tr--disk {
  grid-template-columns: 62px minmax(0, 1.5fr) 92px 96px 110px 150px;
}
.stv__free {
  display: flex;
  align-items: baseline;
  gap: 4px;
  font-variant-numeric: tabular-nums;
}
.stv__free b {
  color: var(--l-success);
}
.stv__free small {
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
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
.stv__pill {
  display: inline-block;
  padding: 1px 8px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-xs);
  border: var(--stroke) solid var(--l-outline);
}
.stv__note {
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.stv__dim {
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.stv__indexline {
  margin-top: var(--sp-2);
}
.stv__kind-top .stv__clip {
  min-width: 0;
  flex: 1;
}
.stv__diskuse {
  display: inline-flex;
  align-items: center;
  gap: var(--sp-2);
}
.stv__diskbar {
  width: 64px;
  height: 6px;
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
  overflow: hidden;
  flex: none;
}
.stv__diskbar i {
  display: block;
  height: 100%;
  border-radius: var(--radius-pill);
  background: var(--l-primary);
}
.stv__diskbar i.stv__libfill--warn {
  background: var(--l-danger);
}
.stv__diskuse small {
  color: var(--l-text-dim);
  font-variant-numeric: tabular-nums;
}
@media (max-width: 720px) {
  .stv__stats {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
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
