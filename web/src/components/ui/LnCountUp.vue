<script setup lang="ts">
// 数字滚动:从旧值缓动到新值,400ms ease-out;尊重 prefers-reduced-motion(直接显示终值)。
// 用于 KPI 与统计数字,让数据更新有"来路"而不是瞬间跳变。
import { onBeforeUnmount, ref, watch } from 'vue'
import { fmtInt } from '@/lib/format'

const props = withDefaults(defineProps<{ value: number; duration?: number }>(), { duration: 400 })

const display = ref(props.value)
let raf: number | null = null

function reduced(): boolean {
  return typeof window !== 'undefined' && window.matchMedia('(prefers-reduced-motion: reduce)').matches
}

function animate(to: number) {
  if (raf !== null) cancelAnimationFrame(raf)
  if (reduced() || props.duration <= 0) { display.value = to; return }
  const from = display.value
  if (from === to) return
  const start = performance.now()
  const tick = (now: number) => {
    const t = Math.min(1, (now - start) / props.duration)
    const eased = 1 - Math.pow(1 - t, 3)
    display.value = Math.round(from + (to - from) * eased)
    if (t < 1) raf = requestAnimationFrame(tick)
    else raf = null
  }
  raf = requestAnimationFrame(tick)
}

watch(() => props.value, animate)
onBeforeUnmount(() => { if (raf !== null) cancelAnimationFrame(raf) })
</script>

<template>
  <span class="ln-count">{{ fmtInt(display) }}</span>
</template>

<style scoped>
.ln-count { font-variant-numeric: tabular-nums; }
</style>
