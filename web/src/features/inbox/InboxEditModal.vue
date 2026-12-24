<script setup lang="ts">
// 收集箱创建 / 编辑弹窗:配置基础信息、目标目录、有效期、限制、密码、自动归档与启停。
import { computed, ref, watch } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnField from '@/components/ui/LnField.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnModal from '@/components/ui/LnModal.vue'
import LnSelect from '@/components/ui/LnSelect.vue'
import type { InboxItem, InboxUpdateInput } from '@/api/modules/inbox'

export interface InboxFormPayload {
  name: string
  description: string
  targetVpath: string
  expiresHours: number
  maxFiles: number
  maxFileMb: number
  allowedExts: string[]
  password: string
  clearPassword: boolean
  autoApprove: boolean
  disabled: boolean
}

const props = defineProps<{
  open: boolean
  mode: 'create' | 'edit'
  item?: InboxItem | null
  targetVpath: string
  targetLabel: string
  busy?: boolean
}>()
const emit = defineEmits<{
  'update:open': [v: boolean]
  'pick-target': []
  submit: [payload: InboxFormPayload]
}>()

const name = ref('')
const description = ref('')
const expiresHours = ref(72)
const maxFiles = ref(50)
const maxFileMb = ref(512)
const exts = ref('')
const password = ref('')
const clearPassword = ref(false)
const autoApprove = ref(false)
const disabled = ref(false)
const err = ref('')

const BASE_EXPIRES = [
  { value: 0, label: '永久有效' },
  { value: 24, label: '1 天' },
  { value: 72, label: '3 天' },
  { value: 168, label: '7 天' },
  { value: 720, label: '30 天' },
]

/** 剩余小时数(向上取整,至少 1;已过期按 1 小时处理方便尽快重设)。 */
function remainingHours(sec: number): number {
  if (!sec) return 0
  return Math.max(1, Math.round((sec - Date.now() / 1000) / 3600))
}

/** 下拉选项:基础档位 + 编辑时若剩余小时不在档位里,补一个精确项避免被悄悄改档。 */
const expireOptions = computed(() => {
  const cur = Number(expiresHours.value)
  if (BASE_EXPIRES.some((o) => o.value === cur)) return BASE_EXPIRES
  const label = cur === 0 ? '永久有效' : `保持当前剩余（${cur} 小时）`
  return [...BASE_EXPIRES, { value: cur, label }]
})

function reset(): void {
  err.value = ''
  const it = props.item
  if (props.mode === 'edit' && it) {
    name.value = it.name
    description.value = it.description ?? ''
    expiresHours.value = remainingHours(it.expiresAt)
    maxFiles.value = it.maxFiles || 50
    maxFileMb.value = it.maxFileMb || 512
    exts.value = (it.allowedExts ?? []).join(', ')
    password.value = ''
    clearPassword.value = false
    autoApprove.value = !!it.autoApprove
    disabled.value = !!it.disabled
  } else {
    name.value = ''
    description.value = ''
    expiresHours.value = 72
    maxFiles.value = 50
    maxFileMb.value = 512
    exts.value = ''
    password.value = ''
    clearPassword.value = false
    autoApprove.value = false
    disabled.value = false
  }
}
watch(() => props.open, (v) => { if (v) reset() })

const title = computed(() => (props.mode === 'edit' ? '编辑收集箱' : '新建收集箱'))
const saveText = computed(() => (props.mode === 'edit' ? '保存修改' : '创建收集箱'))

function onClearPwChange(): void {
  if (clearPassword.value) password.value = ''
}
function submit(): void {
  err.value = ''
  if (!props.targetVpath) {
    err.value = '请先选择归档目标目录'
    return
  }
  const n = Number(maxFiles.value)
  const mb = Number(maxFileMb.value)
  if (!Number.isFinite(n) || n < 1 || n > 200) {
    err.value = '最多文件数需在 1–200 之间'
    return
  }
  if (!Number.isFinite(mb) || mb < 1 || mb > 10240) {
    err.value = '单文件上限需在 1–10240 MB 之间'
    return
  }
  const list = exts.value.split(/[,;，\s]+/).map((s) => s.trim().replace(/^\./, '').toLowerCase()).filter(Boolean)
  emit('submit', {
    name: name.value.trim(),
    description: description.value.trim(),
    targetVpath: props.targetVpath,
    expiresHours: Number(expiresHours.value),
    maxFiles: Math.round(n),
    maxFileMb: Math.round(mb),
    allowedExts: Array.from(new Set(list)),
    password: password.value,
    clearPassword: clearPassword.value,
    autoApprove: autoApprove.value,
    disabled: disabled.value,
  })
}

/** 类型给外部拼 InboxUpdateInput 用(这里只发出表单值)。 */
defineExpose({})
export type { InboxUpdateInput }
</script>

<template>
  <LnModal :model-value="open" :title="title" width="560px" @update:model-value="emit('update:open', $event)">
    <div class="ibedit">
      <LnField label="标题">
        <LnInput v-model="name" placeholder="例如：活动照片征集 / 作业提交" />
      </LnField>

      <LnField label="说明（可选，显示给访客）">
        <LnInput v-model="description" placeholder="告诉对方这个收集箱的用途与要求" />
      </LnField>

      <LnField label="目标目录（归档到这里）">
        <div class="ibedit__target">
          <span class="ibedit__target-path" :title="targetVpath">
            <LnIcon name="folder" :size="14" />
            {{ targetLabel || '未选择' }}
          </span>
          <LnBtn size="sm" variant="tonal" icon="folder" @click="emit('pick-target')">更换目录</LnBtn>
        </div>
      </LnField>

      <div class="ibedit__grid">
        <div class="ibedit__field ibedit__exp">
          <label class="ibedit__lb">有效期 <i>保存后重新计算</i></label>
          <LnSelect v-model="expiresHours" :options="expireOptions" full aria-label="有效期" />
        </div>
        <LnField label="最多文件数">
          <LnInput v-model.number="maxFiles" type="text" placeholder="50" />
        </LnField>
        <LnField label="单文件上限（MB）">
          <LnInput v-model.number="maxFileMb" type="text" placeholder="512" />
        </LnField>
      </div>

      <LnField :label="mode === 'edit' ? '访问密码（留空表示不修改）' : '访问密码（可选）'">
        <LnInput v-model="password" type="password" :placeholder="item?.hasPassword ? '已设置密码，留空保持不变' : '不设置则免密码上传'" />
      </LnField>
      <label v-if="mode === 'edit' && item?.hasPassword" class="ibedit__check">
        <LnIcon :name="clearPassword ? 'check-square' : 'square'" :size="16" />
        <input v-model="clearPassword" type="checkbox" class="ibedit__check-input" @change="onClearPwChange">
        <span>清除现有访问密码（访客无需提取码即可上传）</span>
      </label>

      <LnField label="允许的扩展名（逗号分隔，留空不限）">
        <LnInput v-model="exts" placeholder="例如：jpg, png, pdf, mp4" />
      </LnField>

      <div class="ibedit__switch-row" role="switch" :aria-checked="autoApprove" tabindex="0" @click="autoApprove = !autoApprove" @keydown.space.prevent="autoApprove = !autoApprove" @keydown.enter.prevent="autoApprove = !autoApprove">
        <div class="ibedit__switch-tx">
          <b><LnIcon name="check" :size="14" />免审核自动归档</b>
          <span>开启后，访客提交的文件会直接归档到目标目录，不再进入待审核列表</span>
        </div>
        <span class="ibedit__switch" :class="{ on: autoApprove }"><i /></span>
      </div>

      <div v-if="mode === 'edit'" class="ibedit__switch-row" role="switch" :aria-checked="disabled" tabindex="0" @click="disabled = !disabled" @keydown.space.prevent="disabled = !disabled" @keydown.enter.prevent="disabled = !disabled">
        <div class="ibedit__switch-tx">
          <b><LnIcon name="pause" :size="14" />暂停收集</b>
          <span>停用后公开链接会提示已暂停，无法继续上传；已收到的文件不受影响</span>
        </div>
        <span class="ibedit__switch" :class="{ on: disabled }"><i /></span>
      </div>

      <p class="ibedit__note">
        <LnIcon name="info" :size="14" />
        <span>公开上传页只能上传到目标目录，不能浏览库内任何已有内容。保存修改后，有效期从现在重新计算。</span>
      </p>
      <p v-if="err" class="ibedit__err" role="alert">{{ err }}</p>
    </div>
    <template #footer>
      <LnBtn size="sm" variant="ghost" @click="emit('update:open', false)">取消</LnBtn>
      <LnBtn size="sm" variant="primary" icon="check" :loading="busy" @click="submit">{{ saveText }}</LnBtn>
    </template>
  </LnModal>
</template>

<style scoped>
.ibedit { display: flex; flex-direction: column; gap: var(--sp-3); }
.ibedit__grid { display: grid; grid-template-columns: 1.3fr 1fr 1fr; gap: var(--sp-3); align-items: start; }
@media (max-width: 720px) { .ibedit__grid { grid-template-columns: 1fr; } }
/* 有效期:标签单行(附小字说明),下拉触发器与输入框同高同底色同圆角 */
.ibedit__field { display: flex; flex-direction: column; gap: var(--sp-1); min-width: 0; }
.ibedit__lb { display: flex; align-items: baseline; gap: 4px; font-size: var(--fs-sm); color: var(--l-text-dim); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.ibedit__lb i { font-style: normal; font-size: var(--fs-xs); opacity: 0.75; }
.ibedit__exp :deep(.ln-select__btn) {
  min-height: var(--btn-h); height: var(--btn-h); padding: 0 var(--sp-2) 0 var(--sp-3);
  background: var(--l-surface-high); border-radius: var(--radius-md);
}
.ibedit__exp :deep(.ln-select__btn:hover:not(:disabled)) { background: var(--l-surface-high); border-color: var(--l-outline); background: var(--l-surface-high); border-color: var(--l-primary); }
.ibedit__exp :deep(.ln-select__label) { color: var(--l-text); }
.ibedit__target { display: flex; align-items: center; gap: var(--sp-2); min-width: 0; }
.ibedit__target-path {
  flex: 1; min-width: 0; display: inline-flex; align-items: center; gap: 6px;
  height: 36px; padding: 0 var(--sp-3); border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-md);
  background: var(--l-surface-high); color: var(--l-text); font-size: var(--fs-sm);
  overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
}
.ibedit__check { display: flex; align-items: center; gap: 6px; font-size: var(--fs-caption); color: var(--l-text-dim); cursor: pointer; position: relative; margin-top: -6px; }
.ibedit__check-input { position: absolute; inset: 0; opacity: 0; cursor: pointer; }
.ibedit__switch-row {
  display: flex; align-items: center; justify-content: space-between; gap: var(--sp-3);
  padding: var(--sp-3); border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-md);
  background: var(--l-surface-high); cursor: pointer;
}
.ibedit__switch-tx { display: flex; flex-direction: column; gap: 3px; min-width: 0; }
.ibedit__switch-tx b { display: inline-flex; align-items: center; gap: 5px; font-size: var(--fs-sm); color: var(--l-text); }
.ibedit__switch-tx span { font-size: var(--fs-caption); color: var(--l-text-dim); line-height: 1.5; }
.ibedit__switch { flex: none; position: relative; width: 38px; height: 22px; border-radius: var(--radius-pill); background: var(--l-outline); transition: background var(--dur-fast) var(--ease); }
.ibedit__switch i { position: absolute; top: 3px; left: 3px; width: 16px; height: 16px; border-radius: 50%; background: var(--l-surface); transition: transform var(--dur-fast) var(--ease); }
.ibedit__switch.on { background: var(--l-primary); }
.ibedit__switch.on i { transform: translateX(16px); }
.ibedit__note {
  display: flex; align-items: flex-start; gap: 8px; margin: 0; padding: 10px 12px;
  border-radius: var(--radius-md); background: var(--l-primary); background: color-mix(in srgb, var(--l-primary) 8%, transparent);
  color: var(--l-primary); font-size: var(--fs-caption); line-height: 1.6;
}
.ibedit__err { margin: 0; color: var(--l-danger); font-size: var(--fs-caption); }
</style>