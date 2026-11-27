<script setup lang="ts">
// 图标组件:渲染 lib/icons.ts 的内联 SVG(与旧版视觉一致)。
import { computed } from 'vue'
import { ICONS } from '@/lib/icons'

const props = withDefaults(defineProps<{ name: string; size?: number | string }>(), {
  size: 18,
})

const def = computed(() => ICONS[props.name])
</script>

<template>
  <svg
    v-if="def"
    class="ln-ic"
    :width="size"
    :height="size"
    viewBox="0 0 24 24"
    aria-hidden="true"
    :fill="def.fill ? 'currentColor' : 'none'"
    :stroke="def.fill ? 'none' : 'currentColor'"
    stroke-width="1.8"
    stroke-linecap="round"
    stroke-linejoin="round"
    v-html="def.d"
  />
</template>

<style scoped>
.ln-ic {
  flex: none;
  vertical-align: middle;
}
</style>
