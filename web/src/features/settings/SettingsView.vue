<script setup lang="ts">
// 「系统设置」页:与弹窗版共用 SettingsPanel,只是从浮层搬到独立路由。
// 好处是能深链(/settings)、能在任务中心旁边并行查看,也便于窄屏下整页滚动。
import { useRoute, useRouter } from 'vue-router'
import { computed } from 'vue'
import LnCard from '@/components/ui/LnCard.vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import SettingsPanel from '@/components/settings/SettingsPanel.vue'

const route = useRoute()
const router = useRouter()

// ?tab=users 之类的外链直接落到设置页时保持兼容(面板内部按名称切换,这里只透传提示)
const from = computed(() => (typeof route.query.from === 'string' ? route.query.from : ''))
</script>

<template>
  <div class="settings-page">
    <div class="settings-page__head">
      <div>
        <h1 class="settings-page__title">系统设置</h1>
        <p class="settings-page__sub">
          服务器名称与安全策略、网络唤醒、对话空间配额、异地备份、维护与系统信息均在此维护。
        </p>
      </div>
      <LnBtn v-if="from" variant="ghost" @click="router.back()">
        <LnIcon name="prev" :size="16" /> 返回
      </LnBtn>
    </div>
    <LnCard>
      <SettingsPanel />
    </LnCard>
  </div>
</template>

<style scoped>
.settings-page { display: flex; flex-direction: column; gap: var(--sp-4); }
.settings-page__head { display: flex; align-items: flex-start; justify-content: space-between; gap: var(--sp-3); }
.settings-page__title { margin: 0; font-size: var(--fs-xl); font-weight: 650; }
.settings-page__sub { margin: 4px 0 0; color: var(--l-text-dim); font-size: var(--fs-caption); }
.settings-page :deep(.set__panel) { display: block; }
.settings-page :deep(.set__tabs) { margin-bottom: var(--sp-4); }
</style>
