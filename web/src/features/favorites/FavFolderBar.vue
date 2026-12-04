<script setup lang="ts">
// 收藏夹分组条:把「我的收藏」里的文件拖到文件夹上即可归入该夹。
// 卡片按「文件夹」的视觉呈现(底色方块图标 + 名称 + 计数),而不是一排纯文字。
import { ref } from 'vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import type { FavFolder } from '@/api/modules/favorites'

defineProps<{ folders: FavFolder[] }>()
const emit = defineEmits<{
  (e: 'open', f: FavFolder): void
  (e: 'drop', f: FavFolder, vpaths: string[]): void
}>()

const overId = ref('')

function onOver(f: FavFolder, ev: DragEvent) {
  ev.preventDefault()
  if (ev.dataTransfer) ev.dataTransfer.dropEffect = 'move'
  overId.value = f.id
}
function onLeave() {
  overId.value = ''
}
function onDrop(f: FavFolder, ev: DragEvent) {
  ev.preventDefault()
  overId.value = ''
  const raw = ev.dataTransfer?.getData('text/linnas-vpaths') || ev.dataTransfer?.getData('text/plain') || ''
  const vpaths = raw
    .split('\n')
    .map((s) => s.trim())
    .filter(Boolean)
  if (vpaths.length) emit('drop', f, vpaths)
}
</script>

<template>
  <div class="favbar" data-testid="favfolders-bar">
    <div class="favbar__head">
      <span class="favbar__label"><LnIcon name="star" :size="14" /> 收藏夹</span>
      <span class="favbar__count">{{ folders.length }} 个</span>
      <span class="favbar__hint">把收藏的文件拖到文件夹上即可归入</span>
    </div>
    <div v-if="folders.length" class="favbar__list">
      <button
        v-for="f in folders"
        :key="f.id"
        class="favtile"
        :class="{ 'favtile--over': overId === f.id }"
        type="button"
        :data-testid="`favfolder-${f.id}`"
        :title="`打开收藏夹「${f.name}」`"
        @click="emit('open', f)"
        @dragover="onOver(f, $event)"
        @dragleave="onLeave"
        @drop="onDrop(f, $event)"
      >
        <span class="favtile__ic"><LnIcon name="folder" :size="20" /></span>
        <span class="favtile__txt">
          <span class="favtile__nm">{{ f.name }}</span>
          <span class="favtile__ct">{{ f.entries.length }} 项</span>
        </span>
      </button>
    </div>
    <p v-else class="favbar__empty">
      还没有收藏夹。点右上角「新建收藏夹」建一个,再把收藏的文件拖进去归档。
    </p>
  </div>
</template>

<style scoped>
.favbar {
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
  background: var(--l-surface);
  padding: var(--sp-3);
  margin-bottom: var(--sp-3);
}
.favbar__head {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  min-width: 0;
}
.favbar__label {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: var(--fs-sm);
  font-weight: 600;
  color: var(--l-text);
}
.favbar__count {
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}
.favbar__hint {
  margin-left: auto;
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.favbar__list {
  display: flex;
  flex-wrap: wrap;
  gap: var(--sp-2);
  margin-top: var(--sp-2);
}
/* 文件夹样式的方块卡片:悬浮/拖入时主色描边 + 轻底 */
.favtile {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 168px;
  max-width: 240px;
  padding: 9px 12px 9px 10px;
  border: var(--stroke) solid var(--l-outline);
  border-radius: 12px;
  background: var(--l-surface);
  text-align: left;
  cursor: pointer;
  transition: border-color var(--dur-fast) var(--ease), background var(--dur-fast) var(--ease), box-shadow var(--dur-fast) var(--ease);
}
.favtile:hover {
  border-color: var(--l-primary);
  background: var(--l-surface-high);
}
.favtile--over {
  border-color: var(--l-primary);
  background: var(--l-surface-high);
  /* 旧 WebView 回退:不支持 color-mix 时用半透明主色环 */
  box-shadow: 0 0 0 2px rgb(var(--l-primary-rgb, 59 130 246) / 24%);
  box-shadow: 0 0 0 2px color-mix(in srgb, var(--l-primary) 24%, transparent);
}
.favtile__ic {
  flex: none;
  width: 38px;
  height: 34px;
  display: grid;
  place-items: center;
  border-radius: 9px;
  color: var(--l-primary);
  background: var(--l-surface-high);
}
.favtile__txt { display: flex; flex-direction: column; min-width: 0; }
.favtile__nm {
  font-size: var(--fs-sm);
  font-weight: 500;
  color: var(--l-text);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.favtile__ct { font-size: var(--fs-xs); color: var(--l-text-dim); }
.favbar__empty {
  margin: var(--sp-2) 0 0;
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}
@media (max-width: 720px) {
  .favbar__hint { display: none; }
  .favtile { min-width: 0; flex: 1 1 44%; }
}
</style>
