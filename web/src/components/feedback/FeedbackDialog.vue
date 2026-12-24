<script setup lang="ts">
// 顶栏「反馈与建议」弹窗:每次打开重新挂载以刷新通道状态。
import LnModal from '@/components/ui/LnModal.vue'
import FeedbackForm from './FeedbackForm.vue'

defineProps<{ open: boolean }>()
const emit = defineEmits<{ 'update:open': [v: boolean] }>()
</script>

<template>
  <LnModal :model-value="open" title="反馈与建议" width="560px" @update:model-value="emit('update:open', $event)">
    <FeedbackForm v-if="open" />
  </LnModal>
</template>