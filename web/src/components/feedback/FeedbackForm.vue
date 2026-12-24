<script setup lang="ts">
// 反馈表单:Web 弹窗、系统设置页与管理员配置页共用。
// 提交后端代理到 GitHub Issues;Token 只存在服务端,这里只读通道状态。
import { computed, onMounted, ref, watch } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnField from '@/components/ui/LnField.vue'
import { ApiError } from '@/api/client'
import {
  FEEDBACK_CATEGORIES,
  buildWebDiagnostics,
  feedbackHistory,
  feedbackStatus,
  submitFeedback,
  type FeedbackCategory,
  type FeedbackHistoryItem,
  type FeedbackStatus,
  type FeedbackSubmitResult,
} from '@/api/modules/feedback'

const props = withDefaults(defineProps<{ showAdminHint?: boolean }>(), { showAdminHint: false })
const emit = defineEmits<{ submitted: [result: FeedbackSubmitResult] }>()

const TITLE_MIN = 2
const TITLE_MAX = 100
const CONTENT_MIN = 10
const CONTENT_MAX = 4000

const status = ref<FeedbackStatus | null>(null)
const statusLoading = ref(true)
const statusError = ref('')
const category = ref<FeedbackCategory>('bug')
const title = ref('')
const content = ref('')
const contact = ref('')
const includeDiag = ref(true)
const submitting = ref(false)
const error = ref('')
const result = ref<FeedbackSubmitResult | null>(null)
const history = ref<FeedbackHistoryItem[]>([])
const historyLoading = ref(false)

async function loadHistory() {
  historyLoading.value = true
  try {
    const res = await feedbackHistory()
    history.value = Array.isArray(res?.items) ? res.items : []
  } catch {
    // 旧版服务端没有 /api/feedback/history 时静默降级，不影响提交反馈。
  } finally {
    historyLoading.value = false
  }
}

function fmtHistoryTime(ts: number): string {
  if (!ts) return ''
  const d = new Date(ts)
  if (Number.isNaN(d.getTime())) return ''
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
}

const titleLen = computed(() => [...title.value.trim()].length)
const contentLen = computed(() => [...content.value.trim()].length)
// 通道已就绪且未在提交中时按钮始终可点，点击后再校验并给出明确提示；
// 之前把字数校验放在 disabled 上，用户填得不够时按钮灰掉又不知道原因。
const canSubmit = computed(() => !submitting.value && !!status.value?.configured)
const missingHint = computed(() => {
  if (!status.value?.configured || submitting.value) return ''
  if (titleLen.value < TITLE_MIN || titleLen.value > TITLE_MAX) return `标题需 ${TITLE_MIN}–${TITLE_MAX} 个字`
  if (contentLen.value < CONTENT_MIN || contentLen.value > CONTENT_MAX) return `描述需 ${CONTENT_MIN}–${CONTENT_MAX} 个字`
  return ''
})

async function loadStatus() {
  statusLoading.value = true
  statusError.value = ''
  try {
    status.value = await feedbackStatus()
  } catch (e) {
    status.value = null
    statusError.value = e instanceof Error ? e.message : '无法读取反馈通道状态'
  } finally {
    statusLoading.value = false
  }
}

function reset() {
  title.value = ''
  content.value = ''
  contact.value = ''
  includeDiag.value = true
  error.value = ''
  result.value = null
}

async function submit() {
  if (submitting.value) return
  error.value = ''
  if (!status.value?.configured) {
    error.value = '反馈通道尚未配置，请联系管理员在「系统设置 → 反馈与建议」中配置 GitHub 仓库与 Token'
    return
  }
  if (titleLen.value < TITLE_MIN || titleLen.value > TITLE_MAX) {
    error.value = `标题需为 ${TITLE_MIN}–${TITLE_MAX} 个字`
    return
  }
  if (contentLen.value < CONTENT_MIN || contentLen.value > CONTENT_MAX) {
    error.value = `描述需为 ${CONTENT_MIN}–${CONTENT_MAX} 个字，请写清楚复现步骤或你的建议`
    return
  }
  submitting.value = true
  try {
    const res = await submitFeedback({
      category: category.value,
      title: title.value.trim(),
      content: content.value.trim(),
      contact: contact.value.trim(),
      platform: 'web',
      clientVersion: typeof __WEB_VERSION__ === 'string' ? __WEB_VERSION__ : '',
      diagnostics: includeDiag.value ? buildWebDiagnostics() : '',
    })
    result.value = res
    emit('submitted', res)
    void loadHistory()
  } catch (e) {
    if (e instanceof ApiError) error.value = e.message
    else error.value = '反馈提交失败，请检查网络后重试'
  } finally {
    submitting.value = false
  }
}

// 用户开始补填内容后清掉上一次点击校验留下的错误条。
watch([title, content], () => {
  if (error.value) error.value = ''
})

onMounted(() => {
  void loadStatus()
  if (!props.showAdminHint) void loadHistory()
})
</script>

<template>
  <div class="fbform">
    <!-- 提交成功 -->
    <div v-if="result" class="fbform__done" role="status">
      <span class="fbform__done-ic"><LnIcon name="check" :size="22" /></span>
      <h3 class="fbform__done-t">反馈已提交，感谢你帮 LinNasPro 变得更好</h3>
      <p class="fbform__done-d">
        已创建 GitHub Issue <b>#{{ result.number }}</b>，你可以在 GitHub 上查看处理进度与回复。
      </p>
      <div class="fbform__done-actions">
        <a v-if="result.url" class="fbform__link" :href="result.url" target="_blank" rel="noopener noreferrer">
          <LnIcon name="external" :size="15" /> 在 GitHub 查看 Issue #{{ result.number }}
        </a>
        <LnBtn variant="tonal" icon="chat" @click="reset">再写一条</LnBtn>
      </div>
    </div>

    <template v-else>
      <!-- 通道状态 -->
      <div v-if="statusLoading" class="fbform__banner fbform__banner--muted">
        <span class="fbform__spin" aria-hidden="true" /> 正在检查反馈通道…
      </div>
      <div v-else-if="statusError" class="fbform__banner fbform__banner--err" role="alert">
        <LnIcon name="alert" :size="16" />
        <span class="fbform__banner-tx">{{ statusError }}</span>
        <LnBtn variant="ghost" size="sm" icon="refresh" @click="loadStatus">重试</LnBtn>
      </div>
      <div v-else-if="!status?.configured" class="fbform__banner fbform__banner--warn" role="status">
        <LnIcon name="alert" :size="16" />
        <span class="fbform__banner-tx">
          反馈通道尚未配置，暂时无法提交。
          <template v-if="showAdminHint">请在下方配置 GitHub 仓库与 Token。</template>
          <template v-else>请联系管理员在「系统设置 → 反馈与建议」中配置 GitHub 仓库与 Token。</template>
        </span>
      </div>
      <div v-else class="fbform__banner fbform__banner--ok">
        <LnIcon name="check" :size="16" />
        <span class="fbform__banner-tx">
          提交后会创建公开的 GitHub Issue，你可以随时查看处理进度。
        </span>
        <a v-if="status.issuesUrl" class="fbform__link fbform__link--sm" :href="status.issuesUrl" target="_blank" rel="noopener noreferrer">
          查看已有反馈 <LnIcon name="external" :size="13" />
        </a>
      </div>

      <div class="fbform__field">
        <span class="fbform__lbl">反馈类型</span>
        <div class="fbform__cats" role="group" aria-label="反馈类型">
          <LnBtn
            v-for="c in FEEDBACK_CATEGORIES"
            :key="c.value"
            size="sm"
            :variant="category === c.value ? 'primary' : 'tonal'"
            :aria-pressed="category === c.value"
            :title="c.desc"
            @click="category = c.value"
          >
            {{ c.label }}
          </LnBtn>
        </div>
        <p class="fbform__tip">{{ FEEDBACK_CATEGORIES.find((c) => c.value === category)?.desc }}</p>
      </div>

      <LnField label="标题" :hint="`${TITLE_MIN}–${TITLE_MAX} 个字，一句话说清问题或建议`">
        <LnInput v-model="title" placeholder="例如：播放器全屏时控制条会遮挡字幕" :disabled="submitting" />
        <p class="fbform__count" :class="{ 'is-over': titleLen > TITLE_MAX }">{{ titleLen }} / {{ TITLE_MAX }}</p>
      </LnField>

      <LnField label="详细描述" :hint="`${CONTENT_MIN}–${CONTENT_MAX} 个字；描述缺陷时请尽量写清复现步骤、期望结果与实际结果`">
        <textarea
          v-model="content"
          class="fbform__area"
          rows="6"
          :disabled="submitting"
          placeholder="发生了什么？在哪个页面？你期望它怎样工作？"
        />
        <p class="fbform__count" :class="{ 'is-over': contentLen > CONTENT_MAX }">{{ contentLen }} / {{ CONTENT_MAX }}</p>
      </LnField>

      <LnField label="联系方式（可选）" hint="GitHub 账号、邮箱或其他联系方式，方便开发者追问细节；会随 Issue 公开">
        <LnInput v-model="contact" placeholder="例如：@your-github 或邮箱" :disabled="submitting" />
      </LnField>

      <div class="fbform__diag">
        <LnBtn
          size="sm"
          :variant="includeDiag ? 'primary' : 'tonal'"
          :icon="includeDiag ? 'check' : 'info'"
          :aria-pressed="includeDiag"
          @click="includeDiag = !includeDiag"
        >
          附带诊断信息
        </LnBtn>
        <span class="fbform__diag-tx">版本、浏览器、视口与当前页面；不包含账号密码或 Token</span>
      </div>

      <div v-if="error" class="fbform__banner fbform__banner--err" role="alert">
        <LnIcon name="alert" :size="16" />
        <span class="fbform__banner-tx">{{ error }}</span>
      </div>

      <div class="fbform__foot">
        <span class="fbform__foot-note">
          反馈将以你的账号名义公开提交到 GitHub
          <em v-if="missingHint" class="fbform__need">{{ missingHint }}</em>
        </span>
        <LnBtn variant="primary" icon="send" :loading="submitting" :disabled="!canSubmit" @click="submit">
          {{ submitting ? '正在提交…' : '提交反馈' }}
        </LnBtn>
      </div>
    </template>

    <!-- 我的反馈：只展示当前账号提交过的记录；旧版服务端无接口时不显示 -->
    <div v-if="!showAdminHint && history.length" class="fbform__hist" data-testid="feedback-history">
      <div class="fbform__hist-head">
        <span class="fbform__hist-title">我的反馈</span>
        <span class="fbform__hist-count">{{ history.length }} 条</span>
      </div>
      <ul class="fbform__hist-list">
        <li v-for="h in history" :key="h.id || `${h.number}-${h.createdAt}`" class="fbform__hist-item">
          <a v-if="h.url" class="fbform__hist-main" :href="h.url" target="_blank" rel="noopener noreferrer">
            <span class="fbform__hist-t">{{ h.title }}</span>
            <span class="fbform__hist-meta">
              #{{ h.number }} · {{ h.categoryLabel || h.category }}
              <template v-if="h.platform === 'android'"> · Android</template>
              · {{ fmtHistoryTime(h.createdAt) }}
            </span>
            <LnIcon name="external" :size="13" />
          </a>
          <div v-else class="fbform__hist-main">
            <span class="fbform__hist-t">{{ h.title }}</span>
            <span class="fbform__hist-meta">#{{ h.number }} · {{ h.categoryLabel || h.category }} · {{ fmtHistoryTime(h.createdAt) }}</span>
          </div>
        </li>
      </ul>
    </div>
    <div v-else-if="!showAdminHint && historyLoading && !history.length" class="fbform__hist-hint">正在同步我的反馈…</div>
  </div>
</template>

<style scoped>
.fbform { display: flex; flex-direction: column; gap: var(--sp-4); }
.fbform__banner {
  display: flex; align-items: center; gap: var(--sp-2); flex-wrap: wrap;
  padding: 10px 12px; border-radius: var(--radius-md);
  font-size: var(--fs-sm); line-height: 1.5;
  border: var(--stroke) solid var(--l-outline);
  background: var(--l-surface-high); color: var(--l-text-dim);
}
.fbform__banner-tx { flex: 1 1 220px; min-width: 0; }
.fbform__banner--ok { color: var(--l-text); border-color: var(--l-primary); background: var(--l-surface-high); }
.fbform__banner--ok :deep(svg) { color: var(--l-primary); }
.fbform__banner--warn { color: var(--l-text); border-color: var(--l-primary); background: var(--l-surface-high); }
.fbform__banner--err { color: var(--l-danger); border-color: var(--l-danger); background: var(--l-surface-high); }
.fbform__spin { width: 14px; height: 14px; border-radius: 50%; border: 2px solid var(--l-outline); border-top-color: var(--l-primary); animation: fbspin 0.8s linear infinite; }
@keyframes fbspin { to { transform: rotate(360deg); } }
.fbform__field { display: flex; flex-direction: column; gap: var(--sp-1); }
.fbform__lbl { font-size: var(--fs-sm); color: var(--l-text-dim); }
.fbform__cats { display: flex; flex-wrap: wrap; gap: var(--sp-2); }
.fbform__tip { margin: 8px 0 0; font-size: var(--fs-xs); color: var(--l-text-dim); }
.fbform__count { margin: 6px 0 0; text-align: right; font-size: var(--fs-xs); color: var(--l-text-dim); font-variant-numeric: tabular-nums; }
.fbform__count.is-over { color: var(--l-danger); font-weight: 600; }
.fbform__area {
  width: 100%; min-height: 132px; resize: vertical;
  padding: 10px 12px; border-radius: var(--radius-md);
  border: var(--stroke) solid var(--l-outline);
  background: var(--l-surface-high); color: var(--l-text);
  font: inherit; font-size: var(--fs-md); line-height: 1.6;
  transition: border-color var(--dur-fast) var(--ease), box-shadow var(--dur-fast) var(--ease);
}
.fbform__area::placeholder { color: var(--l-text-dim); }
.fbform__area:focus { outline: none; border-color: var(--l-primary); }
.fbform__area:disabled { opacity: 0.6; }
.fbform__diag { display: flex; align-items: center; gap: var(--sp-3); flex-wrap: wrap; }
.fbform__diag-tx { font-size: var(--fs-xs); color: var(--l-text-dim); line-height: 1.5; }
.fbform__foot { display: flex; align-items: center; justify-content: space-between; gap: var(--sp-3); flex-wrap: wrap; padding-top: 2px; }
.fbform__foot-note { display: flex; flex-direction: column; gap: 2px; font-size: var(--fs-xs); color: var(--l-text-dim); }
.fbform__need { font-style: normal; color: var(--l-primary); }
.fbform__link {
  display: inline-flex; align-items: center; gap: 6px;
  color: var(--l-primary); font-size: var(--fs-sm); font-weight: 600; text-decoration: none;
  padding: 6px 10px; border-radius: var(--radius-md);
  border: var(--stroke) solid var(--l-primary);
  transition: background var(--dur-fast) var(--ease);
}
.fbform__link:hover { background: var(--l-surface-high); }
.fbform__link--sm { padding: 2px 6px; font-size: var(--fs-xs); border-color: transparent; }
.fbform__done { display: flex; flex-direction: column; align-items: center; text-align: center; gap: var(--sp-3); padding: var(--sp-4) 0; }
.fbform__done-ic {
  width: 48px; height: 48px; border-radius: 50%; display: grid; place-items: center;
  color: var(--l-primary); background: var(--l-surface-high);
  border: var(--stroke) solid var(--l-primary);
}
.fbform__done-t { margin: 0; font-size: var(--fs-lg); }
.fbform__done-d { margin: 0; font-size: var(--fs-sm); color: var(--l-text-dim); line-height: 1.6; max-width: 420px; }
.fbform__done-actions { display: flex; align-items: center; gap: var(--sp-2); flex-wrap: wrap; justify-content: center; }
.fbform__hist {
  display: flex; flex-direction: column; gap: 8px; padding-top: var(--sp-3);
  border-top: var(--stroke) solid var(--l-outline);
}
.fbform__hist-head { display: flex; align-items: baseline; justify-content: space-between; gap: 8px; }
.fbform__hist-title { font-size: var(--fs-sm); font-weight: 600; color: var(--l-text); }
.fbform__hist-count { font-size: var(--fs-xs); color: var(--l-text-dim); font-variant-numeric: tabular-nums; }
.fbform__hist-list { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: 6px; max-height: 240px; overflow-y: auto; }
.fbform__hist-item { border-radius: var(--radius-md); border: var(--stroke) solid var(--l-outline); background: var(--l-surface-high); }
.fbform__hist-main {
  display: grid; grid-template-columns: 1fr auto; align-items: center; gap: 2px 10px;
  padding: 9px 11px; color: var(--l-text); text-decoration: none; border-radius: inherit;
  transition: border-color var(--dur-fast) var(--ease), background var(--dur-fast) var(--ease);
}
a.fbform__hist-main:hover { background: var(--l-surface-high); background: color-mix(in srgb, var(--l-primary) 10%, var(--l-surface-high)); }
a.fbform__hist-main:hover .fbform__hist-t { color: var(--l-primary); }
.fbform__hist-t { grid-column: 1; font-size: var(--fs-sm); font-weight: 500; line-height: 1.5; overflow-wrap: anywhere; }
.fbform__hist-meta { grid-column: 1; font-size: var(--fs-xs); color: var(--l-text-dim); line-height: 1.5; }
.fbform__hist-main :deep(svg) { grid-column: 2; grid-row: 1 / span 2; color: var(--l-text-dim); }
.fbform__hist-hint { font-size: var(--fs-xs); color: var(--l-text-dim); }
</style>