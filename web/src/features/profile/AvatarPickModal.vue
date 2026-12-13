<script setup lang="ts">
// 头像来源:从存储库里挑一张图片,居中裁剪成 1:1 后交给个人中心上传。
// 图库走 /api/files/by-kind?kind=image(按库筛选 + 翻页),缩略图复用 /api/thumb。
import { computed, ref, watch } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnModal from '@/components/ui/LnModal.vue'
import { filesByKind, rawUrl, thumbUrl, type KindHit } from '@/api/modules/files'
import { libs as fetchLibs, type Library } from '@/api/modules/system'
import { toast } from '@/stores/toast'

const props = defineProps<{ modelValue: boolean }>()
const emit = defineEmits<{
  'update:modelValue': [v: boolean]
  picked: [payload: { blob: Blob; name: string }]
}>()

const SIDE = 256
const libs = ref<Library[]>([])
const libId = ref('')
const keyword = ref('')
const items = ref<KindHit[]>([])
const total = ref(0)
const loading = ref(false)
const step = ref<'browse' | 'crop'>('browse')
const picked = ref<KindHit | null>(null)
const localName = ref('')
const zoom = ref(1)
const canvas = ref<HTMLCanvasElement | null>(null)
const fileInput = ref<HTMLInputElement | null>(null)
let source: HTMLImageElement | null = null
let localUrl = ''

const shown = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  return kw ? items.value.filter((it) => it.name.toLowerCase().includes(kw)) : items.value
})
const hasMore = computed(() => items.value.length < total.value)

function close() {
  if (localUrl) URL.revokeObjectURL(localUrl)
  localUrl = ''
  emit('update:modelValue', false)
}

/** 本地文件:与库内选图共用同一套居中裁剪,只是图片源换成 blob URL。 */
function onLocalFile(e: Event) {
  const input = e.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = '' // 允许重复选同一文件
  if (!file) return
  if (!file.type.startsWith('image/')) {
    toast('请选择图片文件', 'err')
    return
  }
  if (file.size > 5 * 1024 * 1024) {
    toast('图片不能超过 5 MB', 'err')
    return
  }
  if (localUrl) URL.revokeObjectURL(localUrl)
  localUrl = URL.createObjectURL(file)
  localName.value = file.name
  picked.value = null
  step.value = 'crop'
  zoom.value = 1
  const img = new Image()
  img.onload = () => {
    source = img
    draw()
  }
  img.onerror = () => {
    toast('图片读取失败,换一张试试', 'err')
    step.value = 'browse'
  }
  img.src = localUrl
}

async function load(reset: boolean) {
  if (loading.value) return
  loading.value = true
  try {
    const r = await filesByKind('image', {
      lib: libId.value || undefined,
      limit: 60,
      offset: reset ? 0 : items.value.length,
    })
    total.value = r.total
    if (reset) items.value = r.items
    else {
      const seen = new Set(items.value.map((it) => it.vpath))
      items.value = [...items.value, ...r.items.filter((it) => !seen.has(it.vpath))]
    }
  } catch (e) {
    toast(e instanceof Error ? e.message : '读取图片失败', 'err')
  } finally {
    loading.value = false
  }
}

watch(
  () => props.modelValue,
  (open) => {
    if (!open) return
    if (localUrl) URL.revokeObjectURL(localUrl)
    localUrl = ''
    step.value = 'browse'
    picked.value = null
    localName.value = ''
    keyword.value = ''
    items.value = []
    total.value = 0
    zoom.value = 1
    void (async () => {
      try {
        libs.value = await fetchLibs()
      } catch {
        libs.value = []
      }
      await load(true)
    })()
  },
)

watch(libId, () => {
  items.value = []
  total.value = 0
  void load(true)
})

function draw() {
  const el = canvas.value
  const img = source
  if (!el || !img || !img.naturalWidth) return
  const ctx = el.getContext('2d')
  if (!ctx) return
  const side = Math.min(img.naturalWidth, img.naturalHeight) / zoom.value
  const sx = (img.naturalWidth - side) / 2
  const sy = (img.naturalHeight - side) / 2
  ctx.clearRect(0, 0, SIDE, SIDE)
  ctx.drawImage(img, sx, sy, side, side, 0, 0, SIDE, SIDE)
}

function choose(it: KindHit) {
  picked.value = it
  step.value = 'crop'
  zoom.value = 1
  const img = new Image()
  img.onload = () => {
    source = img
    draw()
  }
  img.onerror = () => {
    toast('原图加载失败,换一张试试', 'err')
    step.value = 'browse'
  }
  img.src = rawUrl(it.vpath)
}

watch(zoom, () => draw())

function onImgError(e: Event) {
  ;(e.target as HTMLImageElement).style.visibility = 'hidden'
}

function confirm() {
  const el = canvas.value
  if (!el || !source || !source.naturalWidth) return
  el.toBlob((blob) => {
    if (!blob) {
      toast('裁剪失败,请重试', 'err')
      return
    }
    emit('picked', { blob, name: 'avatar.jpg' })
    emit('update:modelValue', false)
  }, 'image/jpeg', 0.9)
}
</script>

<template>
  <LnModal
    :model-value="modelValue"
    :title="step === 'browse' ? '从存储库选择头像' : '裁剪头像'"
    width="640px"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <div v-if="step === 'browse'" class="pick">
      <div class="pick__filters">
        <select v-model="libId" class="pick__select" aria-label="存储库">
          <option value="">全部存储库</option>
          <option v-for="l in libs" :key="l.id" :value="l.id">{{ l.name }}</option>
        </select>
        <LnInput v-model="keyword" placeholder="筛选图片名" />
        <LnBtn size="sm" icon="upload" data-testid="avatar-local-pick" @click="fileInput?.click()">本地图片</LnBtn>
        <input ref="fileInput" type="file" accept="image/*" hidden data-testid="avatar-local-input" @change="onLocalFile">
      </div>
      <div class="pick__grid" data-testid="avatar-pick-grid">
        <LnBtn
          v-for="it in shown"
          :key="it.vpath"
          class="pick__cell"
          variant="ghost"
          :title="it.name"
          :data-testid="'avatar-pick-' + it.vpath"
          @click="choose(it)"
        >
          <img :src="thumbUrl(it.vpath, 160)" :alt="it.name" loading="lazy" @error="onImgError">
          <span class="pick__name">{{ it.name }}</span>
        </LnBtn>
      </div>
      <p v-if="!shown.length && !loading" class="pick__empty">这个范围内没有图片</p>
      <div class="pick__foot">
        <span class="pick__count">已显示 {{ items.length }} / {{ total }}</span>
        <LnBtn size="sm" :loading="loading" :disabled="!hasMore" data-testid="avatar-pick-more" @click="load(false)">继续加载</LnBtn>
      </div>
    </div>

    <div v-else class="crop">
      <canvas ref="canvas" class="crop__canvas" :width="SIDE" :height="SIDE" data-testid="avatar-crop-preview" />
      <div class="crop__side">
        <p class="crop__name">{{ picked?.name || localName || '本地图片' }}</p>
        <p class="crop__hint">居中取正方形,输出 256 × 256 的 JPG。拖动滑块可放大取景。</p>
        <label class="crop__zoom">
          缩放 {{ zoom.toFixed(1) }}×
          <input v-model.number="zoom" type="range" min="1" max="3" step="0.1" data-testid="avatar-crop-zoom">
        </label>
      </div>
    </div>

    <template #footer>
      <LnBtn variant="ghost" @click="close">取消</LnBtn>
      <LnBtn v-if="step === 'crop'" variant="primary" icon="check" data-testid="avatar-crop-confirm" @click="confirm">使用这张</LnBtn>
    </template>
  </LnModal>
</template>

<style scoped>
.pick { display: flex; flex-direction: column; gap: var(--sp-3); }
.pick__filters { display: flex; gap: var(--sp-2); }
.pick__select { min-height: var(--icon-hit-sm); padding: 0 var(--sp-2); border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-md); background: var(--l-surface); color: var(--l-text); }
.pick__grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(96px, 1fr)); gap: var(--sp-2); max-height: 360px; overflow-y: auto; }
.pick__cell { display: flex; min-height: auto; padding: 4px; border: var(--stroke) solid transparent; border-radius: var(--radius-md); background: var(--l-surface); color: var(--l-text); text-align: left; }
.pick__cell :deep(.ln-btn__text) { display: flex; flex-direction: column; gap: 4px; width: 100%; }
.pick__cell:hover, .pick__cell:focus-visible { border-color: var(--l-primary); outline: none; }
.pick__cell img { width: 100%; aspect-ratio: 1; object-fit: cover; background: var(--l-surface-high); }
.pick__name { overflow: hidden; white-space: nowrap; text-overflow: ellipsis; font-size: var(--fs-xs); }
.pick__empty { margin: 0; padding: var(--sp-5) 0; text-align: center; color: var(--l-text-dim); }
.pick__foot { display: flex; align-items: center; justify-content: space-between; }
.pick__count { font-size: var(--fs-xs); color: var(--l-text-dim); }
.crop { display: flex; gap: var(--sp-4); align-items: flex-start; }
.crop__canvas { width: 256px; height: 256px; background: var(--l-surface-high); border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-lg); }
.crop__side { flex: 1; display: flex; flex-direction: column; gap: var(--sp-3); }
.crop__name { margin: 0; font-weight: var(--fw-medium); overflow-wrap: anywhere; }
.crop__hint { margin: 0; font-size: var(--fs-sm); color: var(--l-text-dim); line-height: 1.6; }
.crop__zoom { display: flex; flex-direction: column; gap: var(--sp-2); font-size: var(--fs-sm); }
</style>
