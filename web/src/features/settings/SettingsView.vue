<script setup lang="ts">
// 「系统设置」页 —— 方案 A 的骨架:左侧分组导航 + 顶部搜索 + 右侧分节表单 + 底部 sticky 保存条。
//
// 与弹窗版(SettingsModal)共用 SettingsPanel,差别只在:页面版隐藏横向页签,由左侧导航驱动
// 切页与页内滚到小节(panel.selectTab(tab, anchor))。
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnCard from '@/components/ui/LnCard.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import SettingsPanel from '@/components/settings/SettingsPanel.vue'
import SettingsNav from './SettingsNav.vue'
import { findSettingsNavItem, type SettingsNavItem } from './settingsNav'
import { useAuthStore } from '@/stores/auth'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()

const from = computed(() => (typeof route.query.from === 'string' ? route.query.from : ''))
const query = ref('')
const activeKey = ref('general')
const dirty = ref(false)
const saving = ref(false)
const panel = ref<{
  selectTab: (tab: string, anchor?: string) => void
  save: () => Promise<void>
} | null>(null)

function pick(item: SettingsNavItem) {
  activeKey.value = item.key
  panel.value?.selectTab(item.tab, item.anchor)
}

async function save() {
  await panel.value?.save()
}

/** 支持 /settings?section=transcode 直达某一组(任务中心、文档里的深链都走这里)。 */
function applySection(section: unknown) {
  if (typeof section !== 'string' || !section) return
  const item = findSettingsNavItem(section, auth.isAdmin)
  if (item) pick(item)
}

onMounted(() => applySection(route.query.section))
watch(
  () => route.query.section,
  (v) => applySection(v),
)
</script>

<template>
  <div class="settings-page">
    <div class="settings-page__head">
      <div>
        <h1 class="settings-page__title">系统设置</h1>
        <p class="settings-page__sub">
          服务器名称与安全策略、索引与清理、外观、网络唤醒、备份与维护、用户权限都在这里;左侧按主题分组。
        </p>
      </div>
      <LnBtn v-if="from" variant="ghost" @click="router.back()">
        <LnIcon name="prev" :size="16" /> 返回
      </LnBtn>
    </div>

    <div class="settings-page__body">
      <SettingsNav
        v-model:query="query"
        :is-admin="auth.isAdmin"
        :active="activeKey"
        class="settings-page__nav"
        @select="pick"
      />
      <LnCard class="settings-page__main">
        <SettingsPanel
          ref="panel"
          :show-tabs="false"
          @dirty="dirty = $event"
          @saving="saving = $event"
        />
      </LnCard>
    </div>

    <div v-if="dirty" class="settings-page__savebar" data-testid="settings-savebar" role="status">
      <span class="settings-page__savetext">有未保存的修改</span>
      <LnBtn variant="primary" size="sm" :loading="saving" data-testid="settings-save" @click="save()">
        保存
      </LnBtn>
    </div>
  </div>
</template>

<style scoped>
.settings-page {
  display: flex;
  flex-direction: column;
  gap: var(--sp-4);
  padding-bottom: 72px;
}
.settings-page__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--sp-3);
}
.settings-page__title {
  margin: 0;
  font-size: var(--fs-xl);
  font-weight: 650;
}
.settings-page__sub {
  margin: 4px 0 0;
  color: var(--l-text-dim);
  font-size: var(--fs-caption);
  max-width: 62ch;
}
.settings-page__body {
  display: grid;
  grid-template-columns: 236px minmax(0, 1fr);
  gap: var(--sp-3);
  align-items: start;
}
.settings-page__main { min-width: 0; }
.settings-page :deep(.set__panel) { display: block; }
.settings-page :deep(.set__tabs) { margin-bottom: var(--sp-4); }

.settings-page__savebar {
  position: sticky;
  bottom: var(--sp-3);
  z-index: 30;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-3);
  margin-top: calc(-1 * var(--sp-2));
  padding: var(--sp-2) var(--sp-3);
  border: var(--stroke) solid var(--l-primary);
  border-radius: var(--radius-md);
  background: var(--l-surface);
  box-shadow: 0 10px 30px -18px rgb(0 0 0 / 40%);
}
.settings-page__savetext { font-size: var(--fs-sm); color: var(--l-text); }

@media (max-width: 900px) {
  .settings-page__body { grid-template-columns: minmax(0, 1fr); }
  .settings-page__nav { position: static; }
}
</style>
