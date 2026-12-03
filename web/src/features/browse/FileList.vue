<script setup lang="ts">
// 库内目录的列表视图:一行一个条目(勾选框/缩略图/名称/大小/时间/更多)。
// 纯展示 + 事件上抛:选中、详情光标、打开、行内菜单与拖拽都由父级决定。
import FileEntry from './FileEntry.vue'
import type { LsEntry } from '@/api/modules/files'

const props = defineProps<{
  entries: LsEntry[]
  /** 当前目录虚拟路径,用于拼每行的 vpath */
  dirPath: string
  /** 已勾选的 vpath 集合 */
  selected: Set<string>
  /** 右侧详情正在展示的条目名 */
  activeName?: string
  /** 键盘光标所在索引,-1 表示无 */
  cursor: number
  /** 是否为「不在媒体库展示」的条目(显示闭眼徽标) */
  isHidden: (vpath: string) => boolean
}>()

const emit = defineEmits<{
  open: [e: LsEntry, ev: MouseEvent]
  toggle: [vpath: string]
  menu: [e: LsEntry, ev: MouseEvent]
  dragStart: [e: LsEntry, ev: DragEvent]
  dropOn: [vpath: string, ev: DragEvent]
}>()

/** 目录 + 名称 → 虚拟路径(与 browse store 的 joinPath 一致)。 */
function vpOf(name: string): string {
  return `${props.dirPath.replace(/\/$/, '')}/${name}`
}
</script>

<template>
  <div class="flist" data-testid="file-list">
    <FileEntry
      v-for="(e, i) in entries"
      :key="e.name"
      :entry="e"
      :vpath="vpOf(e.name)"
      mode="list"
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
.flist {
  display: flex;
  flex-direction: column;
  gap: 2px;
}
</style>
