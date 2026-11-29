<script setup lang="ts">
// 底部多选操作栏:移动 / 复制 / Zip 下载 / 删除 / 清空。
import LnBtn from '@/components/ui/LnBtn.vue'

defineProps<{ count: number; total: number; canWrite: boolean }>()
const emit = defineEmits<{
  move: []
  copy: []
  collect: []
  zip: []
  remove: []
  clear: []
}>()
</script>

<template>
  <div class="selbar">
    <span class="selbar__count">已选 {{ count }}/{{ total }}</span>
    <div class="selbar__actions">
      <LnBtn variant="tonal" size="sm" icon="move" :disabled="!canWrite" @click="emit('move')">移动</LnBtn>
      <LnBtn variant="tonal" size="sm" icon="copy" :disabled="!canWrite" @click="emit('copy')">复制</LnBtn>
      <LnBtn variant="tonal" size="sm" icon="film" @click="emit('collect')">加入合集</LnBtn>
      <LnBtn variant="tonal" size="sm" icon="download" @click="emit('zip')">打包下载</LnBtn>
      <LnBtn variant="danger" size="sm" icon="trash" :disabled="!canWrite" @click="emit('remove')">删除</LnBtn>
      <LnBtn variant="ghost" size="sm" icon="x" @click="emit('clear')">取消</LnBtn>
    </div>
  </div>
</template>

<style scoped>
.selbar {
  position: fixed;
  left: 50%;
  bottom: var(--sp-4);
  transform: translateX(-50%);
  z-index: 500;
  display: flex;
  align-items: center;
  gap: var(--sp-3);
  padding: var(--sp-2) var(--sp-4);
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
  box-shadow: 0 6px 24px color-mix(in srgb, var(--l-ink) 35%, transparent);
  max-width: min(92vw, 720px);
}
.selbar__count {
  font-size: var(--fs-sm);
  color: var(--l-primary);
  font-weight: 600;
  flex: none;
}
.selbar__actions {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  flex-wrap: wrap;
}
</style>
