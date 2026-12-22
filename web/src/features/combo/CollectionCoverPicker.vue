<script setup lang="ts">
// 合集快速换封面:卡片 ⋯ 菜单直接打开图片选择器,选中即写回合集。
// 独立成小组件,避免 BrowseView 组件行数继续膨胀。
import { computed } from 'vue'
import LibraryPickModal from '@/features/browse/LibraryPickModal.vue'

const props = defineProps<{ open: boolean }>()
const emit = defineEmits<{ 'update:open': [v: boolean]; confirm: [vpaths: string[]] }>()
const inner = computed({
  get: () => props.open,
  set: (v: boolean) => emit('update:open', v),
})
</script>

<template>
  <LibraryPickModal
    v-model:open="inner"
    title="选择合集封面"
    :multiple="false"
    :allow-files="true"
    :allow-folders="false"
    images-only
    confirm-text="用作封面"
    @confirm="(vpaths) => emit('confirm', vpaths)"
  />
</template>
