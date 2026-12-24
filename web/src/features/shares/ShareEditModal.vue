<script setup lang="ts">
// 编辑分享弹窗:与新建分享同一套策略项(公开访问 / 密码 / 有效期 / 下载权限 / 次数上限 / 单次链接),
// 同时可改分享码;保存走 POST /api/shares/update,服务端按最新策略重算过期与停用状态。
import { computed, ref, watch } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnCheck from '@/components/ui/LnCheck.vue'
import LnField from '@/components/ui/LnField.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnModal from '@/components/ui/LnModal.vue'
import LnSelect from '@/components/ui/LnSelect.vue'
import { sharesEdit, type ShareEditResult } from '@/api/modules/shares'
import type { AggShareMeta } from '@/features/browse/agg'
import { toast } from '@/stores/toast'

const props = defineProps<{
  open: boolean
  share: (AggShareMeta & { name?: string }) | null
}>()
const emit = defineEmits<{ 'update:open': [v: boolean]; saved: [r: ShareEditResult] }>()

const EXPIRES = [
  { value: 0, label: '永久有效' },
  { value: 1, label: '1 小时' },
  { value: 24, label: '24 小时' },
  { value: 168, label: '7 天' },
  { value: 720, label: '30 天' },
]

const code = ref('')
const expires = ref(0)
const publicAccess = ref(true)
const pw = ref('')
const allowDl = ref(true)
const maxDl = ref('0')
const oneTime = ref(false)
const busy = ref(false)

/** 按剩余有效期就近回填选项;已过期默认 24 小时(保存即重新生效)。 */
function hoursFrom(expiresAt: number): number {
  if (!expiresAt) return 0
  const remain = expiresAt - Date.now() / 1000
  if (remain <= 0) return 24
  if (remain <= 5400) return 1
  if (remain <= 129600) return 24
  if (remain <= 907200) return 168
  return 720
}

watch(
  () => [props.open, props.share?.id] as const,
  ([open]) => {
    if (!open || !props.share) return
    const s = props.share
    code.value = s.code || ''
    expires.value = hoursFrom(s.expiresAt)
    publicAccess.value = !s.hasPassword
    pw.value = ''
    allowDl.value = s.allowDownload
    maxDl.value = String(s.maxDownloads || 0)
    oneTime.value = s.oneTime
  },
  { immediate: true },
)
watch(allowDl, (v) => { if (!v) oneTime.value = false })
watch(oneTime, (v) => { if (v) maxDl.value = '0' })

const maxDlActive = computed(() => allowDl.value && !oneTime.value)
const maxDlTrim = computed(() => maxDl.value.trim())
const maxDlInvalid = computed(() => maxDlActive.value && maxDlTrim.value !== '' && !/^\d+$/.test(maxDlTrim.value))
const maxDlNumber = computed(() => {
  if (!maxDlActive.value || !maxDlTrim.value || !/^\d+$/.test(maxDlTrim.value)) return 0
  const n = Number(maxDlTrim.value)
  return Number.isFinite(n) && n > 0 ? Math.floor(n) : 0
})
// 非公开且原本没有密码时必须输入新密码,避免「以为加了锁实际仍公开」。
const pwMissing = computed(() => !publicAccess.value && !props.share?.hasPassword && !pw.value.trim())
const codeInvalid = computed(() => {
  const c = code.value.trim()
  return c !== '' && !/^[A-Za-z0-9_-]{4,32}$/.test(c)
})
const canSave = computed(() => !busy.value && !maxDlInvalid.value && !pwMissing.value && !codeInvalid.value)

async function save() {
  if (!canSave.value || !props.share) return
  busy.value = true
  try {
    const s = props.share
    const patch: Parameters<typeof sharesEdit>[1] = {
      expiresHours: expires.value,
      allowDownload: allowDl.value,
      maxDownloads: maxDlNumber.value,
      oneTime: allowDl.value && oneTime.value,
    }
    const nextCode = code.value.trim()
    if (nextCode !== (s.code || '')) patch.code = nextCode
    if (publicAccess.value) {
      if (s.hasPassword) patch.password = ''
    } else if (pw.value.trim()) {
      patch.password = pw.value.trim()
    }
    const r = await sharesEdit(s.id, patch)
    toast(r.disabled ? `设置已保存,当前仍为停用:${r.disabledReason || '策略限制'}` : '分享设置已保存', r.disabled ? 'info' : 'ok')
    emit('saved', r)
    emit('update:open', false)
  } catch (e) {
    toast(e instanceof Error ? e.message : '保存失败', 'err')
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <LnModal :model-value="open" title="编辑分享" width="460px" @update:model-value="emit('update:open', $event)">
    <div v-if="share" class="sem" data-testid="share-edit-modal">
      <div class="sem__head">
        <span class="sem__ic"><LnIcon name="link" :size="16" /></span>
        <div class="sem__htt">
          <b>{{ share.name || share.vpath || '分享链接' }}</b>
          <span>{{ share.url || '/s/' }}</span>
        </div>
      </div>
      <p v-if="share.expired || share.disabled" class="sem__warn" role="status">
        <LnIcon name="alert" :size="14" />
        <span>{{ share.expired ? '当前链接已过期' : '当前链接已停用' }};保存后按新策略重新判定是否恢复有效。</span>
      </p>
      <LnField label="自定义分享码" hint="4~32 位字母、数字、- 或 _;留空使用默认链接">
        <LnInput v-model="code" data-testid="share-edit-code" placeholder="留空使用默认分享码" />
      </LnField>
      <p v-if="codeInvalid" class="sem__err" role="alert">分享码格式不正确(4~32 位字母、数字、- 或 _)</p>
      <LnField label="有效期" :hint="share.expiresAt ? '按当前剩余时长就近回填,保存后从现在重新计算' : '永久有效'">
        <LnSelect v-model="expires" :options="EXPIRES" full />
      </LnField>
      <LnCheck v-model="publicAccess" data-testid="share-edit-public">公开访问(无需密码,拿到链接即可打开)</LnCheck>
      <LnField
        v-if="!publicAccess"
        label="访问密码"
        :hint="share.hasPassword ? '留空则保留原密码' : '设置密码后需凭密码访问'"
      >
        <LnInput v-model="pw" type="password" data-testid="share-edit-pw" placeholder="输入新密码" />
      </LnField>
      <p v-if="pwMissing" class="sem__err" role="alert">关闭公开访问后请设置一个访问密码</p>
      <LnCheck v-model="allowDl">允许下载(取消则只能在线预览)</LnCheck>
      <LnField
        label="下载次数上限"
        :hint="maxDlActive ? `0 = 不限;已下载 ${share.downloads} 次,达到上限后自动停用` : (allowDl ? '单次链接已启用,无需再设上限' : '已关闭下载,无需设置上限')"
      >
        <LnInput v-model="maxDl" placeholder="0" :disabled="!maxDlActive" />
      </LnField>
      <p v-if="maxDlInvalid" class="sem__err" role="alert">请输入非负整数(例如 0、5、20)</p>
      <LnCheck v-model="oneTime" :disabled="!allowDl">单次链接(下载 1 次即失效)</LnCheck>
    </div>
    <template #footer>
      <LnBtn variant="ghost" @click="emit('update:open', false)">取消</LnBtn>
      <LnBtn variant="primary" :loading="busy" :disabled="!canSave" data-testid="share-edit-save" @click="save">保存修改</LnBtn>
    </template>
  </LnModal>
</template>

<style scoped>
.sem { display: flex; flex-direction: column; gap: var(--sp-3); }
.sem__head {
  display: flex; align-items: center; gap: var(--sp-2); min-width: 0;
  padding: 8px 10px; border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md); background: var(--l-surface-high);
}
.sem__ic {
  display: grid; place-items: center; flex: none; width: 28px; height: 28px;
  border-radius: var(--radius-sm); background: var(--l-surface); color: var(--l-primary);
  border: var(--stroke) solid var(--l-outline);
}
.sem__htt { display: flex; flex-direction: column; gap: 1px; min-width: 0; }
.sem__htt b { font-size: var(--fs-sm); font-weight: 600; color: var(--l-text); word-break: break-all; }
.sem__htt span { font-size: var(--fs-caption); color: var(--l-text-dim); word-break: break-all; }
.sem__warn {
  display: flex; align-items: flex-start; gap: 6px; margin: 0; padding: 8px 10px;
  border-radius: var(--radius-md); border: var(--stroke) solid var(--l-outline);
  background: var(--l-surface-high); color: var(--l-text-dim); font-size: var(--fs-caption); line-height: 1.5;
}
.sem__warn :deep(.ln-ic) { flex: none; margin-top: 2px; color: var(--l-amber); }
.sem__err { margin: -4px 0 0; color: var(--l-danger); font-size: var(--fs-caption); line-height: 1.4; }
</style>