<script setup lang="ts">
// 全局确认框宿主:挂在 AppLayout,由 askConfirm()/settleConfirm() 驱动。
import LnBtn from './LnBtn.vue'
import LnModal from './LnModal.vue'
import { confirmState, settleConfirm } from '@/lib/confirm'
</script>

<template>
  <LnModal :model-value="confirmState.open" :title="confirmState.title" width="420px" @update:model-value="(v) => { if (!v) settleConfirm(false) }">
    <p v-if="confirmState.text" class="cfm__text">{{ confirmState.text }}</p>
    <template #footer>
      <LnBtn variant="ghost" @click="settleConfirm(false)">{{ confirmState.cancelText }}</LnBtn>
      <LnBtn
        :variant="confirmState.danger ? 'danger' : 'primary'"
        data-testid="confirm-ok"
        @click="settleConfirm(true)"
      >
        {{ confirmState.confirmText }}
      </LnBtn>
    </template>
  </LnModal>
</template>

<style scoped>
.cfm__text {
  margin: 0;
  color: var(--l-text-dim);
  font-size: var(--fs-sm);
  line-height: 1.6;
  white-space: pre-line;
}
</style>
