<script setup lang="ts">
// 分享链接创建弹窗:由文件浏览的行菜单直接打开,也用于「分享」页选定目标后创建。
// 选项与分享页一致:密码 / 有效期 / 是否允许下载 / 下载次数上限 / 单次链接。
// 校验:下载次数上限只接受非负整数(此前输入 "1.5" 会发浮点被服务端 int64 解码拒掉 400);
// 「仅预览(禁下载)」时上限与单次链接自动禁用;「单次链接」时上限自动禁用。
// 创建成功态:完整链接 + 二维码 + 复制 / 打开分享页 / 再建一个 / 完成。
import { computed, ref, watch } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnCheck from '@/components/ui/LnCheck.vue'
import LnField from '@/components/ui/LnField.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnModal from '@/components/ui/LnModal.vue'
import LnSelect from '@/components/ui/LnSelect.vue'
import { shareQrUrl, sharesCreate, type ShareCreateResult } from '@/api/modules/shares'
import { toast } from '@/stores/toast'

const props = defineProps<{ open: boolean; vpath: string; name?: string }>()
const emit = defineEmits<{ 'update:open': [v: boolean]; created: [r: ShareCreateResult] }>()

const EXPIRES = [
  { value: 0, label: '永久有效' },
  { value: 1, label: '1 小时' },
  { value: 24, label: '24 小时' },
  { value: 168, label: '7 天' },
  { value: 720, label: '30 天' },
]

const pw = ref('')
const expires = ref(0)
const allowDl = ref(true)
const maxDl = ref('0')
const oneTime = ref(false)
const brandOn = ref(false)
const brandTitle = ref('')
const brandTagline = ref('')
const brandCover = ref('')
const busy = ref(false)
const created = ref<ShareCreateResult | null>(null)
const createdUrl = ref('')
const qrFailed = ref(false)

const maxDlActive = computed(() => allowDl.value && !oneTime.value)
const maxDlTrim = computed(() => maxDl.value.trim())
/** 非空且含非数字 / 负数 / 小数点时为非法;留空按 0(不限)处理。 */
const maxDlInvalid = computed(() => maxDlActive.value && maxDlTrim.value !== '' && !/^\d+$/.test(maxDlTrim.value))
const maxDlNumber = computed(() => {
  if (!maxDlActive.value || !maxDlTrim.value || !/^\d+$/.test(maxDlTrim.value)) return 0
  const n = Number(maxDlTrim.value)
  return Number.isFinite(n) && n > 0 ? Math.floor(n) : 0
})
const canCreate = computed(() => !!props.vpath && !busy.value && !maxDlInvalid.value)
const createdQr = computed(() => (created.value ? shareQrUrl(created.value.id, 220) : ''))

watch(
  () => props.open,
  (open) => {
    if (!open) return
    pw.value = ''
    expires.value = 0
    allowDl.value = true
    maxDl.value = '0'
    oneTime.value = false
    brandOn.value = false
    brandTitle.value = ''
    brandTagline.value = ''
    brandCover.value = ''
    created.value = null
    createdUrl.value = ''
    qrFailed.value = false
  },
)
// 关闭下载时单次链接没有意义,自动取消;单次链接与下载上限互斥。
watch(allowDl, (v) => {
  if (!v) oneTime.value = false
})
watch(oneTime, (v) => {
  if (v) maxDl.value = '0'
})

function resetForAnother(): void {
  created.value = null
  createdUrl.value = ''
  qrFailed.value = false
  pw.value = ''
  expires.value = 0
  allowDl.value = true
  maxDl.value = '0'
  oneTime.value = false
  brandOn.value = false
  brandTitle.value = ''
  brandTagline.value = ''
  brandCover.value = ''
}

async function doCreate() {
  if (!canCreate.value) return
  busy.value = true
  try {
    const r = await sharesCreate({
      vpath: props.vpath,
      expiresHours: expires.value,
      password: pw.value,
      allowDownload: allowDl.value,
      maxDownloads: maxDlNumber.value,
      oneTime: allowDl.value && oneTime.value,
      ...(brandOn.value
        ? { brandTitle: brandTitle.value.trim(), brandTagline: brandTagline.value.trim(), coverVPath: brandCover.value.trim() }
        : {}),
    })
    created.value = r
    createdUrl.value = `${location.origin}${r.url}`
    qrFailed.value = false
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

function openCreated(): void {
  if (createdUrl.value) window.open(createdUrl.value, '_blank', 'noopener')
}

const createdTags = computed(() => {
  const c = created.value
  if (!c) return []
  const exp = EXPIRES.find((e) => e.value === expires.value)?.label || '长期有效'
  const bits = [exp, c.hasPassword ? '已设密码' : '无密码', allowDl.value ? '允许下载' : '仅在线预览']
  if (allowDl.value && oneTime.value) bits.push('单次链接')
  else if (allowDl.value && maxDlNumber.value > 0) bits.push(`限 ${maxDlNumber.value} 次下载`)
  return bits
})
</script>

<template>
  <LnModal :model-value="open" title="新建分享链接" width="440px" @update:model-value="emit('update:open', $event)">
    <div v-if="createdUrl" class="scm__done">
      <div class="scm__okhead">
        <span class="scm__okic"><LnIcon name="check" :size="18" /></span>
        <div class="scm__oktext">
          <b>分享链接已创建</b>
          <span class="scm__okname">{{ created?.name || name || vpath }}</span>
        </div>
      </div>
      <div class="scm__tags">
        <span v-for="t in createdTags" :key="t" class="scm__tag">{{ t }}</span>
      </div>
      <p class="scm__created">
        <code class="scm__url">{{ createdUrl }}</code>
      </p>
      <div v-if="createdQr && !qrFailed" class="scm__qrbox">
        <img class="scm__qr" :src="createdQr" alt="分享二维码" loading="lazy" decoding="async" @error="qrFailed = true">
        <span class="scm__qr-tip">扫码即可打开 · 也可复制链接发给对方</span>
      </div>
    </div>
    <div v-else class="scm__form">
      <div class="scm__targetbox">
        <span class="scm__targetic"><LnIcon :name="vpath ? 'link' : 'folder'" :size="16" /></span>
        <div class="scm__targettxt">
          <span class="scm__target">{{ name || vpath }}</span>
          <span v-if="name && vpath && name !== vpath" class="scm__targetpath" :title="vpath">{{ vpath }}</span>
        </div>
      </div>
      <LnField label="访问密码" hint="留空则任何人可直接打开">
        <LnInput v-model="pw" type="password" placeholder="可选" />
      </LnField>
      <LnField label="有效期">
        <LnSelect v-model="expires" :options="EXPIRES" full />
      </LnField>
      <LnCheck v-model="allowDl" class="scm__opt">
        允许下载(取消则只能在线预览)
      </LnCheck>
      <LnField label="下载次数上限" :hint="maxDlActive ? '0 = 不限;达到上限后链接自动失效' : (allowDl ? '单次链接已启用,无需再设上限' : '已关闭下载,无需设置上限')">
        <LnInput v-model="maxDl" placeholder="0" :disabled="!maxDlActive" />
      </LnField>
      <p v-if="maxDlInvalid" class="scm__err" role="alert">请输入非负整数(例如 0、5、20)</p>
      <LnCheck v-model="oneTime" class="scm__opt" :class="{ 'is-disabled': !allowDl }" :disabled="!allowDl">
        单次链接(下载 1 次即失效)
      </LnCheck>
      <LnCheck v-model="brandOn" class="scm__opt" data-testid="share-brand-toggle">
        自定义分享页品牌与封面(可选)
      </LnCheck>
      <template v-if="brandOn">
        <LnField label="品牌标题">
          <LnInput v-model="brandTitle" placeholder="留空使用 LinNasPro 分享" />
        </LnField>
        <LnField label="品牌副标题">
          <LnInput v-model="brandTagline" placeholder="留空使用 本地云盘 · 安全分享" />
        </LnField>
        <LnField label="封面图路径">
          <LnInput v-model="brandCover" placeholder="存储库内图片，例如 /lib1/cover.jpg" />
        </LnField>
      </template>
    </div>
    <template #footer>
      <template v-if="createdUrl">
        <LnBtn size="sm" variant="ghost" icon="refresh" @click="resetForAnother">再建一个</LnBtn>
        <LnBtn size="sm" variant="tonal" icon="copy" @click="copyCreated">复制</LnBtn>
        <LnBtn size="sm" variant="tonal" icon="globe" @click="openCreated">打开</LnBtn>
        <LnBtn size="sm" variant="primary" @click="emit('update:open', false)">完成</LnBtn>
      </template>
      <template v-else>
        <LnBtn variant="ghost" @click="emit('update:open', false)">取消</LnBtn>
        <LnBtn variant="primary" :loading="busy" :disabled="!canCreate" @click="doCreate">创建</LnBtn>
      </template>
    </template>
  </LnModal>
</template>

<style scoped>
.scm__form { display: flex; flex-direction: column; gap: var(--sp-3); }
.scm__targetbox {
  display: flex; align-items: center; gap: var(--sp-2); min-width: 0;
  padding: 8px 10px; border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md); background: var(--l-surface-high);
}
.scm__targetic {
  display: grid; place-items: center; flex: none; width: 28px; height: 28px;
  border-radius: var(--radius-sm); background: var(--l-surface); color: var(--l-primary);
  border: var(--stroke) solid var(--l-outline);
}
.scm__targettxt { display: flex; flex-direction: column; gap: 1px; min-width: 0; flex: 1; }
.scm__target { font-size: var(--fs-sm); font-weight: 600; color: var(--l-text); word-break: break-all; }
.scm__targetpath {
  overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
  color: var(--l-text-dim); font-size: var(--fs-caption);
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
}
.scm__opt { display: flex; align-items: center; gap: var(--sp-2); font-size: var(--fs-sm); color: var(--l-text-dim); }
.scm__err { margin: -4px 0 0; color: var(--l-danger); font-size: var(--fs-caption); line-height: 1.4; }

/* 创建成功态 */
.scm__done { display: flex; flex-direction: column; gap: var(--sp-3); }
.scm__okhead { display: flex; align-items: center; gap: var(--sp-2); min-width: 0; }
.scm__okic {
  display: grid; place-items: center; flex: none; width: 32px; height: 32px;
  border-radius: var(--radius-md); background: var(--l-mint); color: var(--l-ink);
  background: var(--l-mint);  background: color-mix(in srgb, var(--l-mint) 55%, var(--l-surface));
  color: var(--l-primary);
}
.scm__oktext { display: flex; flex-direction: column; gap: 1px; min-width: 0; }
.scm__oktext b { font-size: var(--fs-sm); font-weight: 600; color: var(--l-text); }
.scm__okname {
  overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
  color: var(--l-text-dim); font-size: var(--fs-caption);
}
.scm__tags { display: flex; flex-wrap: wrap; gap: 4px; }
.scm__tag {
  display: inline-flex; align-items: center; height: 22px; padding: 0 8px;
  border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-pill);
  background: var(--l-surface-high); color: var(--l-text-dim); font-size: var(--fs-caption);
}
.scm__created { margin: 0; font-size: var(--fs-sm); line-height: 1.7; }
.scm__url {
  display: block; padding: var(--sp-2) var(--sp-3);
  border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-md);
  background: var(--l-surface-high); color: var(--l-primary);
  font-size: var(--fs-caption); font-weight: 500; word-break: break-all;
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
}
.scm__qrbox {
  display: flex; flex-direction: column; align-items: center; gap: 6px;
  padding: var(--sp-3); border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg); background: var(--l-surface);
}
.scm__qr {
  display: block; width: 160px; height: 160px; image-rendering: pixelated;
  border-radius: var(--radius-sm); background: #fff;
}
.scm__qr-tip { color: var(--l-text-dim); font-size: var(--fs-caption); text-align: center; }
</style>