<script setup lang="ts">
// 分享链接创建弹窗:由文件浏览的行菜单直接打开,也用于「分享」页选定目标后创建。
// 选项与分享页一致:密码 / 有效期 / 是否允许下载 / 下载次数上限 / 单次链接。
import { ref, watch } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnField from '@/components/ui/LnField.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnModal from '@/components/ui/LnModal.vue'
import LnSelect from '@/components/ui/LnSelect.vue'
import { sharesCreate, type ShareCreateResult } from '@/api/modules/shares'
import { toast } from '@/stores/toast'

const props = defineProps<{ open: boolean; vpath: string; name?: string }>()
const emit = defineEmits<{ 'update:open': [v: boolean]; created: [r: ShareCreateResult] }>()

const EXPIRES = [
  { value: 0, label: '永久有效' },
  { value: 24, label: '24 小时' },
  { value: 168, label: '7 天' },
  { value: 720, label: '30 天' },
]

const pw = ref('')
const expires = ref(0)
const allowDl = ref(true)
const maxDl = ref('0')
const oneTime = ref(false)
const busy = ref(false)
const createdUrl = ref('')

watch(
  () => props.open,
  (open) => {
    if (!open) return
    pw.value = ''
    expires.value = 0
    allowDl.value = true
    maxDl.value = '0'
    oneTime.value = false
    createdUrl.value = ''
  },
)

async function doCreate() {
  if (!props.vpath || busy.value) return
  busy.value = true
  try {
    const r = await sharesCreate({
      vpath: props.vpath,
      expiresHours: expires.value,
      password: pw.value,
      allowDownload: allowDl.value,
      maxDownloads: Number(maxDl.value) > 0 ? Number(maxDl.value) : 0,
      oneTime: oneTime.value,
    })
    createdUrl.value = `${location.origin}${r.url}`
    emit('created', r)
  } catch (e) {
    toast(e instanceof Error ? e.message : '创建失败', 'err')
  } finally {
    busy.value = false
  }
}

async function copyCreated() {
  try {
    await navigator.clipboard.writeText(createdUrl.value)
    toast('链接已复制', 'ok')
  } catch {
    toast(`复制失败,请手动复制:${createdUrl.value}`, 'err')
  }
}
</script>

<template>
  <LnModal :model-value="open" title="新建分享链接" width="440px" @update:model-value="emit('update:open', $event)">
    <p v-if="createdUrl" class="scm__created">
      已创建:<br>
      <code class="scm__url">{{ createdUrl }}</code>
    </p>
    <div v-else class="scm__form">
      <LnField label="目标">
        <span class="scm__target">{{ name || vpath }}</span>
      </LnField>
      <LnField label="访问密码" hint="留空则任何人可直接打开">
        <LnInput v-model="pw" type="password" placeholder="可选" />
      </LnField>
      <LnField label="有效期">
        <LnSelect v-model="expires" :options="EXPIRES" full />
      </LnField>
      <label class="scm__opt">
        <input v-model="allowDl" type="checkbox">
        允许下载(取消则只能在线预览)
      </label>
      <LnField label="下载次数上限" hint="0 = 不限;达到上限后链接自动失效">
        <LnInput v-model="maxDl" placeholder="0" />
      </LnField>
      <label class="scm__opt">
        <input v-model="oneTime" type="checkbox">
        单次链接(下载 1 次即失效)
      </label>
    </div>
    <template #footer>
      <template v-if="createdUrl">
        <LnBtn variant="tonal" icon="copy" @click="copyCreated">复制</LnBtn>
        <LnBtn variant="primary" @click="emit('update:open', false)">完成</LnBtn>
      </template>
      <template v-else>
        <LnBtn variant="ghost" @click="emit('update:open', false)">取消</LnBtn>
        <LnBtn variant="primary" :loading="busy" :disabled="!vpath" @click="doCreate">创建</LnBtn>
      </template>
    </template>
  </LnModal>
</template>

<style scoped>
.scm__form { display: flex; flex-direction: column; gap: var(--sp-3); }
.scm__target { font-size: var(--fs-sm); word-break: break-all; }
.scm__opt { display: flex; align-items: center; gap: var(--sp-2); font-size: var(--fs-sm); color: var(--l-text-dim); }
.scm__created { font-size: var(--fs-sm); line-height: 1.7; }
.scm__url { display: inline-block; margin-top: var(--sp-1); padding: var(--sp-2); border-radius: var(--radius-sm); background: var(--l-surface-high); word-break: break-all; }
</style>
