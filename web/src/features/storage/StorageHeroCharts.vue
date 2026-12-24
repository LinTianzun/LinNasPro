<script setup lang="ts">
// 存储概览 hero 的三张实时趋势卡(CPU / 内存 / 网络),从 StorageOverviewTab 拆出以控制主文件行数。
import { computed } from 'vue'
import { fmtSpeed as fmtSpeedText } from '@/lib/speedmeter'

const props = defineProps<{
  cpu: number[]
  mem: number[]
  up: number[]
  dn: number[]
  cpuPct: number
  memPct: number
  upBps: number
  downBps: number
  netMax: number
  ready: boolean
}>()

const viewBox = '0 0 100 40'

/** 折线 path — 把 0..max 映射到 0-40(Y 轴翻转,上方=高值) */
function sparkLine(arr: number[], max = 100): string {
  if (arr.length < 2) return ''
  const w = 100
  const h = 40
  const step = w / (arr.length - 1)
  const top = Math.max(1, max)
  return arr
    .map((v, i) => `${i === 0 ? 'M' : 'L'}${(i * step).toFixed(1)},${(h - (v / top) * h).toFixed(1)}`)
    .join(' ')
}

/** 面积 path — 折线 + 下底线闭合 */
function sparkArea(arr: number[], max = 100): string {
  if (arr.length < 2) return ''
  const d = sparkLine(arr, max)
  return `${d} L100,40 L0,40 Z`
}

const netMaxSafe = computed(() => Math.max(1, props.netMax))
</script>

<template>
  <div class="stv__hero-charts">
    <div class="stv__hero-spark">
      <div class="stv__hero-spark-title">
        <span>进程 CPU · 最近 {{ cpu.length }} 次采样</span>
        <span class="stv__chart-val"
          ><i class="stv__chart-dot" style="background: #3b82f6" />{{ cpuPct.toFixed(1) }}%</span
        >
      </div>
      <div v-if="!ready" class="stv__chart-wait" data-testid="chart-placeholder">
        <span class="stv__skeleton stv__chart-wait-bar" />
        <span class="stv__skeleton stv__chart-wait-bar stv__chart-wait-bar--short" />
        <span class="stv__chart-wait-tip">采样中，约 10 秒后出图</span>
      </div>
      <svg v-else :viewBox="viewBox" preserveAspectRatio="none" class="stv__hero-spark-svg">
        <defs>
          <linearGradient id="sparkCpu" x1="0" x2="0" y1="0" y2="1">
            <stop offset="0%" stop-color="#3b82f6" stop-opacity="0.35" />
            <stop offset="100%" stop-color="#3b82f6" stop-opacity="0" />
          </linearGradient>
        </defs>
        <path :d="sparkArea(cpu)" fill="url(#sparkCpu)" />
        <path
          :d="sparkLine(cpu)"
          fill="none"
          stroke="#3b82f6"
          stroke-width="1.8"
          stroke-linecap="round"
          stroke-linejoin="round"
        />
      </svg>
    </div>
    <div class="stv__hero-spark">
      <div class="stv__hero-spark-title">
        <span>进程堆占用 · 最近 {{ mem.length }} 次采样</span>
        <span class="stv__chart-val"
          ><i class="stv__chart-dot" style="background: #a78bfa" />{{ memPct.toFixed(1) }}%</span
        >
      </div>
      <div v-if="!ready" class="stv__chart-wait" data-testid="chart-placeholder">
        <span class="stv__skeleton stv__chart-wait-bar" />
        <span class="stv__skeleton stv__chart-wait-bar stv__chart-wait-bar--short" />
        <span class="stv__chart-wait-tip">采样中，约 10 秒后出图</span>
      </div>
      <svg v-else :viewBox="viewBox" preserveAspectRatio="none" class="stv__hero-spark-svg">
        <defs>
          <linearGradient id="sparkMem" x1="0" x2="0" y1="0" y2="1">
            <stop offset="0%" stop-color="#a78bfa" stop-opacity="0.35" />
            <stop offset="100%" stop-color="#a78bfa" stop-opacity="0" />
          </linearGradient>
        </defs>
        <path :d="sparkArea(mem)" fill="url(#sparkMem)" />
        <path
          :d="sparkLine(mem)"
          fill="none"
          stroke="#a78bfa"
          stroke-width="1.8"
          stroke-linecap="round"
          stroke-linejoin="round"
        />
      </svg>
    </div>
    <div class="stv__hero-spark">
      <div class="stv__hero-spark-title">
        <span>网络传输 · 最近 {{ up.length }} 次采样</span>
        <span class="stv__legend">
          <span><i style="background: #22c55e" />上 {{ fmtSpeedText(upBps) }}</span>
          <span><i style="background: #f97316" />下 {{ fmtSpeedText(downBps) }}</span>
        </span>
      </div>
      <div v-if="!ready" class="stv__chart-wait" data-testid="chart-placeholder">
        <span class="stv__skeleton stv__chart-wait-bar" />
        <span class="stv__skeleton stv__chart-wait-bar stv__chart-wait-bar--short" />
        <span class="stv__chart-wait-tip">采样中，约 10 秒后出图</span>
      </div>
      <svg v-else :viewBox="viewBox" preserveAspectRatio="none" class="stv__hero-spark-svg">
        <path :d="sparkArea(up, netMaxSafe)" fill="#22c55e" fill-opacity="0.18" />
        <path
          :d="sparkLine(up, netMaxSafe)"
          fill="none"
          stroke="#22c55e"
          stroke-width="1.6"
          stroke-linecap="round"
          stroke-linejoin="round"
        />
        <path :d="sparkArea(dn, netMaxSafe)" fill="#f97316" fill-opacity="0.18" />
        <path
          :d="sparkLine(dn, netMaxSafe)"
          fill="none"
          stroke="#f97316"
          stroke-width="1.6"
          stroke-linecap="round"
          stroke-linejoin="round"
        />
      </svg>
    </div>
  </div>
</template>

<style scoped src="./storageHeroCharts.css"></style>