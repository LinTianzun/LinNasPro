<script setup lang="ts">
// 系统设置弹窗:仅做外壳,内容在 SettingsPanel(与 /settings 页共用同一份面板)。
import LnModal from '@/components/ui/LnModal.vue'
import SettingsPanel from './SettingsPanel.vue'

defineProps<{ open: boolean }>()
const emit = defineEmits<{ 'update:open': [v: boolean] }>()
</script>

<template>
  <LnModal :model-value="open" title="系统设置" width="600px" @update:model-value="emit('update:open', $event)">
    <SettingsPanel v-if="open" :open="open" />
  </LnModal>
</template>

<style scoped>
.set__panel { display: block; }
</style>
