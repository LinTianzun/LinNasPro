<script setup lang="ts">
// 「反馈与建议」设置页:
// - 管理员:配置 GitHub 仓库与 Token(环境变量优先)、查看当前通道状态;
// - 所有登录角色(含 viewer):提交反馈到 GitHub Issues。
import { computed, onMounted, ref, watch } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnField from '@/components/ui/LnField.vue'
import SettingsSection from '@/components/settings/SettingsSection.vue'
import FeedbackForm from '@/components/feedback/FeedbackForm.vue'
import { settingsInfo, settingsUpdate, type SettingsInfo } from '@/api/modules/admin'
import { ApiError } from '@/api/client'
import { toast } from '@/stores/toast'
import { useAuthStore } from '@/stores/auth'

const emit = defineEmits<{ dirty: [v: boolean]; saving: [v: boolean] }>()
const auth = useAuthStore()

const loading = ref(true)
const loadError = ref('')
const saving = ref(false)
const saveError = ref('')

const savedRepo = ref('')
const savedTokenSet = ref(false)
const savedTokenSource = ref<'env' | 'config' | ''>('')
const savedConfigured = ref(false)

const repo = ref('')
const token = ref('')
const clearToken = ref(false)
const formKey = ref(0)

// 仓库一旦配置即固定展示，避免被后续误操作改写；环境变量方式由服务端优先覆盖。
const repoLocked = computed(() => savedRepo.value.trim() !== '')
const tokenLocked = computed(() => savedTokenSource.value === 'env')
const dirty = computed(() => {
  const nextRepo = repo.value.trim()
  return (!repoLocked.value && nextRepo !== savedRepo.value) || token.value.trim() !== '' || clearToken.value
})
const repoHint = computed(() => {
  if (repoLocked.value) return '仓库已固定，不可在页面修改；如需更换请修改服务端环境变量 LINNAS_FEEDBACK_REPO 或 config.json 中的 feedbackRepo'
  return '格式 owner/repo，也支持直接粘贴仓库地址；仓库需启用 Issues'
})
watch(dirty, (v) => emit('dirty', v), { immediate: true })

const issuesUrl = computed(() => {
  const r = savedRepo.value.trim()
  if (!r) return ''
  const m = r.match(/^([A-Za-z0-9_.-]+)\/([A-Za-z0-9_.-]+)$/)
  return m ? `https://github.com/${m[1]}/${m[2]}/issues` : ''
})
const tokenPlaceholder = computed(() => {
  if (savedTokenSource.value === 'env') return '当前由环境变量 LINNAS_FEEDBACK_TOKEN 提供，此处留空即可'
  if (savedTokenSet.value) return '已配置，留空保持不变；输入新值可替换'
  return 'ghp_… / github_pat_…（需该仓库 Issues 写权限）'
})
const sourceLabel = computed(() => {
  if (savedTokenSource.value === 'env') return '环境变量'
  if (savedTokenSource.value === 'config') return '服务端配置'
  return '未配置'
})

async function load() {
  loading.value = true
  loadError.value = ''
  try {
    const info: SettingsInfo = await settingsInfo()
    savedRepo.value = info.feedbackRepo || ''
    savedTokenSet.value = !!info.feedbackTokenSet
    savedTokenSource.value = (info.feedbackTokenSource as 'env' | 'config' | '') || ''
    savedConfigured.value = !!info.feedbackConfigured
    repo.value = savedRepo.value
    token.value = ''
    clearToken.value = false
  } catch (e) {
    loadError.value = e instanceof Error ? e.message : '读取反馈通道配置失败'
  } finally {
    loading.value = false
  }
}

async function save() {
  if (saving.value || !dirty.value) return
  saveError.value = ''
  const patch: Record<string, unknown> = {}
  if (!repoLocked.value && repo.value.trim() !== savedRepo.value) patch.feedbackRepo = repo.value.trim()
  if (clearToken.value) patch.clearFeedbackToken = true
  else if (token.value.trim()) patch.feedbackToken = token.value.trim()
  if (Object.keys(patch).length === 0) {
    token.value = ''
    return
  }
  saving.value = true
  emit('saving', true)
  try {
    const res = (await settingsUpdate(patch)) as unknown as Partial<SettingsInfo>
    if (typeof res.feedbackRepo === 'string') savedRepo.value = res.feedbackRepo
    if (typeof res.feedbackTokenSet === 'boolean') savedTokenSet.value = res.feedbackTokenSet
    if (typeof res.feedbackTokenSource === 'string') savedTokenSource.value = res.feedbackTokenSource as 'env' | 'config' | ''
    if (typeof res.feedbackConfigured === 'boolean') savedConfigured.value = res.feedbackConfigured
    repo.value = savedRepo.value
    token.value = ''
    clearToken.value = false
    formKey.value++
    toast('反馈通道配置已保存')
  } catch (e) {
    saveError.value = e instanceof ApiError ? e.message : e instanceof Error ? e.message : '保存失败，请重试'
  } finally {
    saving.value = false
    emit('saving', false)
  }
}

function toggleClear() {
  clearToken.value = !clearToken.value
  if (clearToken.value) token.value = ''
}

defineExpose({ save })

onMounted(() => {
  if (auth.isAdmin) void load()
  else loading.value = false
})
</script>

<template>
  <div class="fbset">
    <!-- 管理员:通道配置 -->
    <template v-if="auth.isAdmin">
      <SettingsSection
        id="set-feedback-channel"
        title="GitHub 反馈通道"
        desc="服务端代为调用 GitHub REST API 创建 Issue，Token 只保存在服务端且不会回显。环境变量 LINNAS_FEEDBACK_REPO / LINNAS_FEEDBACK_TOKEN 优先于此处配置。"
      >
        <div v-if="loading" class="fbset__loading"><span class="fbset__spin" aria-hidden="true" /> 正在读取配置…</div>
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
                仓库：{{ savedRepo || '未填写' }} · Token 来源：{{ sourceLabel }}
                <template v-if="!savedConfigured">（需要同时配置仓库与 Token）</template>
              </small>
            </span>
            <a v-if="issuesUrl" class="fbset__link" :href="issuesUrl" target="_blank" rel="noopener noreferrer">
              查看 Issues <LnIcon name="external" :size="13" />
            </a>
          </div>

          <LnField label="GitHub 仓库" :hint="repoHint">
            <LnInput v-model="repo" placeholder="例如：LinTianzun/LinNasPro" :disabled="saving || repoLocked" />
          </LnField>

          <LnField label="GitHub Token" :hint="`当前状态：${savedTokenSet ? '已设置' : '未设置'}（${sourceLabel}）。只需仓库 Issues 写权限（Fine-grained token 的 Issues: Read and write，或经典 token 的 repo 范围）。`">
            <LnInput v-model="token" type="password" :placeholder="tokenPlaceholder" :disabled="saving || clearToken || tokenLocked" />
          </LnField>

          <div class="fbset__token-actions">
            <LnBtn
              size="sm"
              :variant="clearToken ? 'danger' : 'tonal'"
              :icon="clearToken ? 'check' : 'trash'"
              :disabled="saving || tokenLocked || (!savedTokenSet && !clearToken)"
              @click="toggleClear"
            >
              {{ clearToken ? '已标记：保存后清除 Token' : '清除已保存的 Token' }}
            </LnBtn>
            <span v-if="savedTokenSource === 'env'" class="fbset__hint">
              当前生效的 Token 来自环境变量，修改此处不会覆盖它；如需切换请先移除环境变量。
            </span>
            <span v-else-if="clearToken" class="fbset__hint fbset__hint--warn">
              保存后将清除服务端保存的 Token，反馈通道会变为未配置状态。
            </span>
          </div>

          <div v-if="saveError" class="fbset__msg fbset__msg--err" role="alert">
            <LnIcon name="alert" :size="16" />
            <span>{{ saveError }}</span>
          </div>
          <div class="fbset__form-foot">
            <span class="fbset__hint">保存后立即生效，所有登录角色（含只读用户）都可以提交反馈。</span>
            <LnBtn variant="primary" icon="check" :loading="saving" :disabled="!dirty" @click="save">保存配置</LnBtn>
          </div>
        </div>
      </SettingsSection>

      <SettingsSection
        id="set-feedback-submit"
        title="提交反馈"
        desc="管理员也可以直接提交反馈或功能建议到已配置的仓库。"
      >
        <FeedbackForm :key="formKey" show-admin-hint />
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
.fbset__token-actions { display: flex; align-items: center; gap: var(--sp-3); flex-wrap: wrap; }
.fbset__hint { font-size: var(--fs-xs); color: var(--l-text-dim); line-height: 1.6; }
.fbset__hint--warn { color: var(--l-danger); }
.fbset__form-foot { display: flex; align-items: center; justify-content: space-between; gap: var(--sp-3); flex-wrap: wrap; padding-top: 2px; }
.fbset__msg {
  display: flex; align-items: center; gap: var(--sp-2); flex-wrap: wrap;
  padding: 10px 12px; border-radius: var(--radius-md); font-size: var(--fs-sm);
  border: var(--stroke) solid var(--l-outline); background: var(--l-surface-high);
}
.fbset__msg--err { color: var(--l-danger); border-color: var(--l-danger); background: var(--l-surface-high); }
</style>