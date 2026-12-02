<script setup lang="ts">
// 面包屑:库名 + 各级目录;支持把拖拽条目放到某一级完成移动。
import { computed } from 'vue'
import LnIcon from '@/components/ui/LnIcon.vue'

const props = defineProps<{ path: string; libName: string }>()
const emit = defineEmits<{ navigate: [vpath: string]; dropOn: [e: DragEvent, vpath: string] }>()

interface Crumb {
  label: string
  vpath: string
}

const crumbs = computed<Crumb[]>(() => {
  const libId = props.path.split('/')[1] ?? ''
  const out: Crumb[] = [{ label: props.libName || libId, vpath: `/${libId}` }]
  const segs = props.path.split('/').slice(2).filter(Boolean)
  let acc = `/${libId}`
  for (const s of segs) {
    acc += `/${s}`
    out.push({ label: s, vpath: acc })
  }
  return out
})

function allowDrop(e: DragEvent) {
  e.preventDefault()
}
function onDrop(e: DragEvent, vpath: string) {
  e.preventDefault()
  emit('dropOn', e, vpath)
}
</script>

<template>
  <nav class="crumbs" data-testid="breadcrumb" aria-label="路径">
    <template v-for="(c, i) in crumbs" :key="c.vpath">
      <span v-if="i > 0" class="crumbs__sep"><LnIcon name="chevron-right" :size="14" /></span>
      <button
        class="crumbs__item"
        :class="{ 'crumbs__item--current': i === crumbs.length - 1 }"
        type="button"
        @click="emit('navigate', c.vpath)"
        @dragover="allowDrop"
        @drop="onDrop($event, c.vpath)"
      >
        {{ c.label }}
      </button>
    </template>
  </nav>
</template>

<style scoped>
.crumbs {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 2px;
  min-width: 0;
}
.crumbs__sep { color: var(--l-text-dim); display: inline-flex; }
.crumbs__item {
  padding: 3px var(--sp-2);
  border-radius: var(--radius-pill);
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
  max-width: 180px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  transition: background var(--dur-fast) var(--ease), color var(--dur-fast) var(--ease);
}
.crumbs__item:hover { background: var(--l-surface-high); color: var(--l-text); }
.crumbs__item--current { color: var(--l-text); font-weight: 600; }
</style>
