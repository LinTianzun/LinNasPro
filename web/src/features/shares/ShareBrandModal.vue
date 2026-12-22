<script setup lang="ts">
// 分享页「品牌与封面」编辑弹窗:自定义公开分享页的品牌标题 / 副标题 / 顶部封面图。
// 封面图填存储库内图片的虚拟路径(如 /lib1/cover.jpg),服务端校验存在且为图片。
import { computed, ref, watch } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnField from '@/components/ui/LnField.vue'
import LnModal from '@/components/ui/LnModal.vue'
import { sharesUpdateBrand } from '@/api/modules/shares'
import { toast } from '@/stores/toast'

export interface ShareBrandTarget {
  id: string
  name: string
  brandTitle?: string
  brandTagline?: string
  coverVPath?: string
}

const props = withDefaults(defineProps<{ open: boolean; target: ShareBrandTarget | null }>(), { target: null })
const emit = defineEmits<{
  'update:open': [v: boolean]
  saved: [v: { id: string; brandTitle: string; brandTagline: string; coverVPath: string }]
}>()

const title = ref('')
const tagline = ref('')
const cover = ref('')
const busy = ref(false)
const err = ref('')

watch(
  () => [props.open, props.target] as const,
  ([open]) => {
    if (!open || !props.target) return
    title.value = props.target.brandTitle || ''
    tagline.value = props.target.brandTagline || ''
    cover.value = props.target.coverVPath || ''
    err.value = ''
  },
  { immediate: true },
)

const previewTitle = computed(() => title.value.trim() || 'LinNasPro 分享')
const previewTagline = computed(() => tagline.value.trim() || '本地云盘 · 安全分享')
const previewInitial = computed(() => (title.value.trim() || 'LinNasPro').charAt(0).toUpperCase())
const coverInvalid = computed(() => {
  const c = cover.value.trim()
  return !!c && !/^\/.+\.(jpe?g|png|gif|webp|bmp|avif)$/i.test(c)
})

async function save(): Promise<void> {
  if (!props.target || busy.value) return
  if (coverInvalid.value) { err.value = '封面路径需以 / 开头，并以 jpg / png / gif / webp / bmp / avif 结尾'; return }
  busy.value = true
  err.value = ''
  try {
    const r = await sharesUpdateBrand(props.target.id, {
      brandTitle: title.value.trim(),
      brandTagline: tagline.value.trim(),
      coverVPath: cover.value.trim(),
    })
    emit('saved', { id: r.id || props.target.id, brandTitle: r.brandTitle ?? title.value.trim(), brandTagline: r.brandTagline ?? tagline.value.trim(), coverVPath: r.coverVPath ?? cover.value.trim() })
    emit('update:open', false)
    toast(r.brandTitle ? '分享页品牌已保存' : '已恢复默认分享页品牌', 'ok')
  } catch (e) {
    err.value = e instanceof Error ? e.message : '保存失败'
    toast(err.value, 'err')
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <LnModal :model-value="open" title="品牌与封面" width="460px" @update:model-value="emit('update:open', $event)">
    <div class="sbm">
      <div class="sbm__preview" data-testid="share-brand-preview">
        <div class="sbm__cover" :class="{ 'has-img': !!cover.trim() && !coverInvalid }">
          <span class="sbm__covertext">{{ cover.trim() && !coverInvalid ? '封面图：' + cover.trim().split('/').pop() : '未设置封面图（使用主题渐变）' }}</span>
        </div>
        <div class="sbm__hero">
          <span class="sbm__logo">{{ previewInitial }}</span>
          <div class="sbm__meta">
            <b class="sbm__bt">{{ previewTitle }}</b>
            <span class="sbm__bs">{{ previewTagline }}</span>
          </div>
        </div>
        <span class="sbm__name">{{ target?.name || '分享内容' }}</span>
      </div>
      <LnField label="品牌标题（最多 40 字）">
        <input v-model="title" class="sbm__in" data-testid="share-brand-title" maxlength="40" placeholder="留空使用 LinNasPro 分享" @keydown.enter.prevent="save">
      </LnField>
      <LnField label="品牌副标题（最多 60 字）">
        <input v-model="tagline" class="sbm__in" data-testid="share-brand-tagline" maxlength="60" placeholder="留空使用 本地云盘 · 安全分享" @keydown.enter.prevent="save">
      </LnField>
      <LnField label="封面图路径（存储库内图片，可留空）">
        <input v-model="cover" class="sbm__in" :class="{ 'is-err': coverInvalid }" data-testid="share-brand-cover" placeholder="例如 /lib1/cover.jpg" spellcheck="false" @keydown.enter.prevent="save">
      </LnField>
      <p v-if="coverInvalid || err" class="sbm__err" role="alert">{{ err || '封面路径需以 / 开头，并以常见图片后缀结尾' }}</p>
      <p class="sbm__hint">品牌与封面只影响公开分享页 `/s/…`：顶栏显示品牌标题与首字标，封面图展示在页面顶部；清空即恢复默认。</p>
    </div>
    <template #footer>
      <LnBtn variant="ghost" @click="emit('update:open', false)">取消</LnBtn>
      <LnBtn variant="primary" :loading="busy" data-testid="share-brand-ok" @click="save">保存</LnBtn>
    </template>
  </LnModal>
</template>

<style scoped>
.sbm { display: flex; flex-direction: column; gap: var(--sp-2); }
.sbm__preview { position: relative; overflow: hidden; border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-md); background: var(--l-surface); }
.sbm__cover { display: flex; align-items: flex-end; height: 72px; padding: 8px 10px; background: var(--l-surface-high); }
.sbm__cover.has-img { background: linear-gradient(120deg, var(--l-primary), var(--l-surface-high)); }
.sbm__covertext { color: #fff; font-size: var(--fs-xs); opacity: 0.85; }
.sbm__hero { display: flex; align-items: center; gap: var(--sp-2); padding: 10px 12px 6px; }
.sbm__logo { display: inline-flex; align-items: center; justify-content: center; width: 32px; height: 32px; border-radius: var(--radius-sm); background: var(--l-primary); color: #fff; font-size: var(--fs-sm); font-weight: 700; }
.sbm__meta { display: flex; flex-direction: column; min-width: 0; }
.sbm__bt { font-size: var(--fs-sm); color: var(--l-text); }
.sbm__bs { font-size: var(--fs-caption); color: var(--l-text-dim); }
.sbm__name { display: block; padding: 0 12px 10px; font-size: var(--fs-caption); color: var(--l-text-dim); }
.sbm__err { margin: 0; color: var(--l-danger); font-size: var(--fs-caption); }
.sbm__hint { margin: 0; color: var(--l-text-dim); font-size: var(--fs-caption); line-height: 1.5; }
.sbm__in { width: 100%; min-height: var(--btn-h); padding: 0 var(--sp-3); border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-md); background: var(--l-surface-high); color: var(--l-text); font-size: var(--fs-sm); }
.sbm__in:focus { outline: none; border-color: var(--l-primary); }
.sbm__in.is-err { border-color: var(--l-danger); }
</style>