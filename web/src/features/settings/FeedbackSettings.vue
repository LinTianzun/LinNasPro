<script setup lang="ts">
// 「反馈与建议」设置页:
// - 管理员:只读查看当前反馈仓库与通道状态(发布包内置 / 环境变量 / config.json 固定,页面不再配置 Token);
// - 所有登录角色(含 viewer):直接提交反馈到 GitHub Issues,无需任何配置。
import { computed, onMounted, ref } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnField from '@/components/ui/LnField.vue'
import SettingsSection from '@/components/settings/SettingsSection.vue'
import FeedbackForm from '@/components/feedback/FeedbackForm.vue'
import { settingsInfo, type SettingsInfo } from '@/api/modules/admin'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()

const loading = ref(true)
const loadError = ref('')
const savedRepo = ref('')
const savedConfigured = ref(false)

const issuesUrl = computed(() => {
  const r = savedRepo.value.trim()
  if (!r) return ''
  const m = r.match(/^([A-Za-z0-9_.-]+)\/([A-Za-z0-9_.-]+)$/)
  return m ? `https://github.com/${m[1]}/${m[2]}/issues` : ''
})

async function load() {
  loading.value = true
  loadError.value = ''
  try {
    const info: SettingsInfo = await settingsInfo()
    savedRepo.value = info.feedbackRepo || ''
    savedConfigured.value = !!info.feedbackConfigured
  } catch (e) {
    loadError.value = e instanceof Error ? e.message : '读取反馈通道状态失败'
  } finally {
    loading.value = false
  }
}

defineExpose({ save: async () => {} })

onMounted(() => {
  if (auth.isAdmin) void load()
  else loading.value = false
})
</script>

<template>
  <div class="fbset">
    <!-- 管理员:只读查看反馈仓库 -->
    <template v-if="auth.isAdmin">
      <SettingsSection
        id="set-feedback-channel"
        title="GitHub 反馈通道"
        desc="反馈由服务端代理提交到项目 GitHub Issues，发布包已内置仓库与凭据，所有登录角色均可直接提交，无需在此配置 Token。"
      >
        <div v-if="loading" class="fbset__loading"><span class="fbset__spin" aria-hidden="true" /> 正在读取通道状态…</div>
        <div v-else-if="loadError" class="fbset__msg fbset__msg--err" role="alert">
          <LnIcon name="alert" :size="16" />
          <span>{{ loadError }}</span>
          <LnBtn variant="ghost" size="sm" icon="refresh" @click="load">重试</LnBtn>
        </div>
        <div v-else class="fbset__form">
          <div class="fbset__state" :class="{ 'is-ok': savedConfigured }">
            <span class="fbset__dot" aria-hidden="true" />
            <span class="fbset__state-tx">
              <b>{{ savedConfigured ? '反馈通道已就绪' : '反馈通道尚未就绪' }}</b>
              <small>
                仓库：{{ savedRepo || '未填写' }}
                <template v-if="!savedConfigured">（服务端尚未获得有效的反馈仓库与凭据）</template>
              </small>
            </span>
            <a v-if="issuesUrl" class="fbset__link" :href="issuesUrl" target="_blank" rel="noopener noreferrer">
              查看 Issues <LnIcon name="external" :size="13" />
            </a>
          </div>

          <LnField label="GitHub 仓库" hint="仓库由服务端固定（发布包内置 / 环境变量 / config.json），页面只读展示；如需更换请修改服务端配置后重新构建或重启。">
            <LnInput :model-value="savedRepo" placeholder="暂未配置" disabled />
          </LnField>
        </div>
      </SettingsSection>

      <SettingsSection
        id="set-feedback-submit"
        title="提交反馈"
        desc="管理员也可以直接提交反馈或功能建议到已配置的仓库。"
      >
        <FeedbackForm show-admin-hint />
      </SettingsSection>
    </template>

    <!-- 非管理员:只看到提交入口 -->
    <SettingsSection
      v-else
      id="set-feedback-submit"
      title="提交反馈"
      desc="反馈会由服务端代为创建到项目 GitHub Issues，你可以随时在 GitHub 上查看处理进度。"
    >
      <FeedbackForm />
    </SettingsSection>
  </div>
</template>

<style scoped>
.fbset { display: flex; flex-direction: column; gap: var(--sp-4); }
.fbset__form { display: flex; flex-direction: column; gap: var(--sp-4); }
.fbset__loading { display: flex; align-items: center; gap: var(--sp-2); font-size: var(--fs-sm); color: var(--l-text-dim); }
.fbset__spin { width: 14px; height: 14px; border-radius: 50%; border: 2px solid var(--l-outline); border-top-color: var(--l-primary); animation: fbspin 0.8s linear infinite; }
@keyframes fbspin { to { transform: rotate(360deg); } }
.fbset__state {
  display: flex; align-items: center; gap: var(--sp-3); flex-wrap: wrap;
  padding: 10px 12px; border-radius: var(--radius-md);
  border: var(--stroke) solid var(--l-outline); background: var(--l-surface-high);
}
.fbset__state.is-ok { border-color: var(--l-primary); background: var(--l-surface); }
.fbset__dot { width: 9px; height: 9px; border-radius: 50%; background: var(--l-text-dim); flex: none; }
.fbset__state.is-ok .fbset__dot { background: var(--l-primary); }
.fbset__state-tx { display: flex; flex-direction: column; gap: 2px; flex: 1 1 220px; min-width: 0; }
.fbset__state-tx b { font-size: var(--fs-sm); }
.fbset__state-tx small { font-size: var(--fs-xs); color: var(--l-text-dim); line-height: 1.5; overflow-wrap: anywhere; }
.fbset__link { display: inline-flex; align-items: center; gap: 4px; color: var(--l-primary); font-size: var(--fs-sm); font-weight: 600; text-decoration: none; }
.fbset__link:hover { text-decoration: underline; }
.fbset__msg {
  display: flex; align-items: center; gap: var(--sp-2); flex-wrap: wrap;
  padding: 10px 12px; border-radius: var(--radius-md); font-size: var(--fs-sm);
  border: var(--stroke) solid var(--l-outline); background: var(--l-surface-high);
}
.fbset__msg--err { color: var(--l-danger); border-color: var(--l-danger); background: var(--l-surface-high); }
</style>