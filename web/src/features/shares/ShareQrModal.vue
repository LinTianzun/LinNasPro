<script setup lang="ts">
// 分享二维码弹窗:服务端按 id 出图(URL 不含分享码,不会把分享码写进访问日志)。
// 从 BrowseView 内联模板块拆出:补充完整链接展示 / 复制链接 / 新窗口打开分享页。
import { computed } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnModal from '@/components/ui/LnModal.vue'
import { toast } from '@/stores/toast'

const props = withDefaults(
  defineProps<{
    open: boolean
    /** 二维码图片 URL(来自 shareQrUrl(id)) */
    src: string
    /** 分享名称 */
    name?: string
    /** 分享链接路径,如 /s/abc123 */
    url?: string
  }>(),
  { name: '', url: '' },
)
const emit = defineEmits<{ 'update:open': [v: boolean] }>()

const fullUrl = computed(() => (props.url ? `${location.origin}${props.url}` : ''))

async function copyUrl(): Promise<void> {
  if (!fullUrl.value) return
  try {
    await navigator.clipboard.writeText(fullUrl.value)
    toast('链接已复制', 'ok')
  } catch {
    toast(`复制失败,请手动复制:${fullUrl.value}`, 'err')
  }
}
function openPage(): void {
  if (fullUrl.value) window.open(fullUrl.value, '_blank', 'noopener')
}
</script>

<template>
  <LnModal :model-value="open" title="分享二维码" width="360px" @update:model-value="emit('update:open', $event)">
    <div class="shareqr">
      <div class="shareqr__frame">
        <img v-if="src" class="shareqr__img" data-testid="share-qr-img" :src="src" alt="分享二维码" loading="lazy" decoding="async">
      </div>
      <p class="shareqr__hint">扫码直接打开分享链接 · {{ name || '' }}</p>
      <button v-if="fullUrl" class="shareqr__link" type="button" title="复制链接" @click="copyUrl">
        <LnIcon name="link" :size="13" />
        <span class="shareqr__url">{{ fullUrl }}</span>
        <LnIcon name="copy" :size="13" />
      </button>
    </div>
    <template #footer>
      <LnBtn v-if="fullUrl" size="sm" variant="tonal" icon="copy" @click="copyUrl">复制</LnBtn>
      <LnBtn v-if="fullUrl" size="sm" variant="tonal" icon="globe" @click="openPage">打开</LnBtn>
      <LnBtn size="sm" variant="ghost" @click="emit('update:open', false)">关闭</LnBtn>
    </template>
  </LnModal>
</template>

<style scoped>
.shareqr__frame {
  display: grid; place-items: center; padding: var(--sp-3);
  border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-lg);
  background: var(--l-surface);
}
.shareqr__frame .shareqr__img { border: 0; border-radius: var(--radius-sm); }
.shareqr__link {
  display: flex; align-items: center; gap: 6px; width: 100%; max-width: 100%; min-width: 0;
  height: 32px; padding: 0 10px; border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-pill); background: var(--l-surface-high);
  color: var(--l-text-dim); font-size: var(--fs-caption); cursor: pointer;
  transition: color var(--dur-fast) var(--ease), border-color var(--dur-fast) var(--ease);
}
.shareqr__link:hover { color: var(--l-primary); border-color: var(--l-primary); }
.shareqr__url {
  min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
  color: var(--l-text); font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
}
</style>