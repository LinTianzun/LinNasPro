<script setup lang="ts">
// 置顶消息条：点击跳到原消息，右侧可取消置顶。
import LnIcon from '@/components/ui/LnIcon.vue'

defineProps<{ text: string }>()
const emit = defineEmits<{ jump: []; unpin: [] }>()
</script>

<template>
  <div class="pinbar" role="button" tabindex="0" title="跳转到置顶消息" @click="emit('jump')" @keydown.enter.stop.prevent="emit('jump')">
    <span class="pinbar__left">
      <LnIcon name="pin" :size="14" />
      <span class="pinbar__text">{{ text }}</span>
    </span>
    <span role="button" tabindex="0" class="pinbar__x" type="button" title="取消置顶" @click.stop="emit('unpin')"><LnIcon name="x" :size="14" /></span>
  </div>
</template>

<style scoped>
.pinbar { display: flex; align-items: center; justify-content: space-between; gap: 10px; padding: 7px 18px; background: var(--l-surface-high); border-bottom: 1px solid var(--l-outline); font-size: var(--fs-xs); color: var(--l-text); cursor: pointer; z-index: 11; }
.pinbar__left { display: flex; align-items: center; gap: 8px; min-width: 0; color: var(--l-amber); }
.pinbar__text { white-space: nowrap; overflow: hidden; text-overflow: ellipsis; font-weight: 500; color: var(--l-text); }
.pinbar__x { border: none; background: transparent; color: var(--l-text-dim); cursor: pointer; padding: 2px 6px; border-radius: var(--radius-sm); display: inline-flex; }
.pinbar__x:hover { background: var(--l-surface); color: var(--l-amber); }
</style>
