<script setup lang="ts">
// 库内目录的网格视图:卡片式条目,图片/视频走服务端缩略图。
// 与 FileList 共用同一套事件契约,父级可无缝切换两种视图。
import FileEntry from './FileEntry.vue'
import type { LsEntry } from '@/api/modules/files'

const props = defineProps<{
  entries: LsEntry[]
  dirPath: string
  selected: Set<string>
  activeName?: string
  cursor: number
  isHidden: (vpath: string) => boolean
}>()

const emit = defineEmits<{
  open: [e: LsEntry, ev: MouseEvent]
  toggle: [vpath: string]
  menu: [e: LsEntry, ev: MouseEvent]
  dragStart: [e: LsEntry, ev: DragEvent]
  dropOn: [vpath: string, ev: DragEvent]
}>()

function vpOf(name: string): string {
  return `${props.dirPath.replace(/\/$/, '')}/${name}`
}
</script>

<template>
  <div class="fgrid" data-testid="file-grid">
    <FileEntry
      v-for="(e, i) in entries"
      :key="e.name"
      :entry="e"
      :vpath="vpOf(e.name)"
      mode="grid"
      :selected="selected.has(vpOf(e.name))"
      :active="activeName === e.name"
      :hidden="isHidden(vpOf(e.name))"
      :class="{ 'is-cursor': i === cursor && activeName !== e.name }"
      @open="(ev) => emit('open', e, ev)"
      @toggle-select="emit('toggle', vpOf(e.name))"
      @menu="(ev) => emit('menu', e, ev)"
      @drag-start="emit('dragStart', e, $event)"
      @drop-on="(ev) => emit('dropOn', vpOf(e.name), ev)"
    />
  </div>
</template>

<style scoped>
.fgrid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(160px, 1fr));
  gap: var(--sp-3);
}
</style>
