<script setup lang="ts">
// 存储库路径选择器:先选存储库,再逐级浏览,可多选文件 / 文件夹。
// 用于「合集从存储库添加条目」与「分享链接选择单个文件或文件夹」。
import { computed, ref, watch } from 'vue'
import LnModal from '@/components/ui/LnModal.vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import { ls, thumbUrl, type LsEntry } from '@/api/modules/files'
import { useAppStore } from '@/stores/app'
import { sortByName } from '@/lib/naturalSort'

const props = withDefaults(
  defineProps<{
    open: boolean
    title?: string
    multiple?: boolean
    allowFiles?: boolean
    allowFolders?: boolean
    confirmText?: string
    /** 只看图片:目录照常可进,文件只列图片并显示缩略图网格(选封面 / 插图用)。 */
    imagesOnly?: boolean
  }>(),
  { title: '选择文件 / 文件夹', multiple: true, allowFiles: true, allowFolders: true, confirmText: '添加', imagesOnly: false },
)

const IMAGE_EXT = /\.(jpe?g|png|gif|webp|bmp|avif|heic|heif|jfif|apng)$/i
function isImageName(name: string): boolean {
  return IMAGE_EXT.test(name)
}
const emit = defineEmits<{ 'update:open': [v: boolean]; confirm: [vpaths: string[]] }>()

const app = useAppStore()
const libId = ref('')
const libName = ref('')
const path = ref('')
const entries = ref<LsEntry[]>([])
const selected = ref<string[]>([])
const loading = ref(false)

watch(
  () => props.open,
  (open) => {
    if (!open) return
    libId.value = ''
    libName.value = ''
    path.value = ''
    entries.value = []
    selected.value = []
  },
)

async function pickLib(id: string, name: string) {
  libId.value = id
  libName.value = name
  path.value = `/${id}`
  selected.value = []
  await load()
}

async function load() {
  loading.value = true
  try {
    const r = await ls(path.value)
    const files = r.entries.filter((e) => !e.isDir && (!props.imagesOnly || isImageName(e.name)))
    entries.value = [...sortByName(r.entries.filter((e) => e.isDir)), ...sortByName(files)]
  } catch {
    entries.value = []
  } finally {
    loading.value = false
  }
}

function enter(name: string) {
  path.value = `${path.value}/${name}`
  void load()
}

function up() {
  if (!path.value || path.value === `/${libId.value}`) return
  const i = path.value.lastIndexOf('/')
  path.value = i <= path.value.indexOf('/', 1) ? `/${libId.value}` : path.value.slice(0, i)
  void load()
}

function vpathOf(e: LsEntry): string {
  return `${path.value}/${e.name}`
}

function canSelect(e: LsEntry): boolean {
  if (e.isDir) return props.allowFolders
  return props.allowFiles && (!props.imagesOnly || isImageName(e.name))
}

function isSelected(vp: string): boolean {
  return selected.value.includes(vp)
}

function toggle(vp: string) {
  if (isSelected(vp)) {
    selected.value = selected.value.filter((x) => x !== vp)
    return
  }
  selected.value = props.multiple ? [...selected.value, vp] : [vp]
}

function toggleEntry(e: LsEntry) {
  if (!canSelect(e)) return
  toggle(vpathOf(e))
}

/** 把当前目录本身加入选择(合集里常需要整目录)。 */
function selectCurrentDir() {
  if (!props.allowFolders || !path.value) return
  toggle(path.value)
}

function confirm() {
  if (selected.value.length === 0) return
  emit('confirm', [...selected.value])
  emit('update:open', false)
}

const trail = computed(() => path.value.split('/').slice(2).join(' / '))
const currentSelected = computed(() => isSelected(path.value))
</script>

<template>
  <LnModal :model-value="open" :title="title" width="560px" @update:model-value="emit('update:open', $event)">
    <!-- 选存储库 -->
    <div v-if="!libId" class="lp__libs">
      <p class="lp__hint">选择存储库</p>
      <button v-for="l in app.enabledLibs" :key="l.id" class="lp__lib" type="button" @click="pickLib(l.id, l.name)">
        <LnIcon name="drive" :size="17" />
        <span>{{ l.name }}</span>
        <span v-if="l.readOnly" class="lp__ro">只读</span>
      </button>
    </div>

    <!-- 浏览目录 -->
    <div v-else class="lp__body">
      <div class="lp__bar">
        <LnBtn variant="tonal" size="sm" icon="chevron-left" @click="up">上一级</LnBtn>
        <span class="lp__path" :title="path">{{ libName }}<template v-if="trail"> / {{ trail }}</template></span>
        <LnBtn v-if="allowFolders" variant="ghost" size="sm" :disabled="currentSelected" @click="selectCurrentDir">
          选择当前文件夹
        </LnBtn>
      </div>

      <LnSpinner v-if="loading" class="lp__loading" />
      <LnEmptyState v-else-if="entries.length === 0" icon="folder" title="空文件夹" hint="这里没有可选的文件或子文件夹" />
      <div v-else-if="imagesOnly" class="lp__grid">
        <div
          v-for="e in entries"
          :key="e.name"
          class="lp__cell"
          :class="{ 'lp__cell--on': isSelected(vpathOf(e)), 'lp__cell--off': !canSelect(e) }"
          :title="e.name"
          @click="e.isDir ? enter(e.name) : toggleEntry(e)"
        >
          <div class="lp__shot">
            <img v-if="!e.isDir" :src="thumbUrl(vpathOf(e), 240)" :alt="e.name" loading="lazy" decoding="async">
            <LnIcon v-else :name="'folder'" :size="30" />
            <span v-if="isSelected(vpathOf(e))" class="lp__tick"><LnIcon name="check" :size="13" /></span>
          </div>
          <span class="lp__cap">{{ e.name }}</span>
        </div>
      </div>
      <div v-else class="lp__list">
        <div
          v-for="e in entries"
          :key="e.name"
          class="lp__row"
          :class="{ 'lp__row--on': isSelected(vpathOf(e)), 'lp__row--off': !canSelect(e) }"
        >
          <button
            class="lp__check"
            type="button"
            :disabled="!canSelect(e)"
            :title="canSelect(e) ? (isSelected(vpathOf(e)) ? '取消选择' : '选择') : '不可选择'"
            @click.stop="toggleEntry(e)"
          >
            <LnIcon :name="isSelected(vpathOf(e)) ? 'check' : 'square'" :size="17" :class="isSelected(vpathOf(e)) ? 'lp__check-on' : 'lp__check-off'" />
          </button>
          <button class="lp__main" type="button" @click="e.isDir ? enter(e.name) : toggleEntry(e)">
            <span class="lp__ic" :class="e.isDir ? 'lp__ic--dir' : ''"><LnIcon :name="e.isDir ? 'folder' : 'file'" :size="16" /></span>
            <span class="lp__name" :title="e.name">{{ e.name }}</span>
            <LnIcon v-if="e.isDir" name="chevron-right" :size="14" />
          </button>
        </div>
      </div>
    </div>

    <template #footer>
      <span class="lp__count">已选 {{ selected.length }} 项</span>
      <LnBtn variant="ghost" @click="emit('update:open', false)">取消</LnBtn>
      <LnBtn variant="primary" :disabled="selected.length === 0" @click="confirm">{{ confirmText }}</LnBtn>
    </template>
  </LnModal>
</template>

<style scoped>
.lp__libs { display: flex; flex-direction: column; gap: var(--sp-2); }
.lp__hint { font-size: var(--fs-sm); color: var(--l-text-dim); }
.lp__lib { display: flex; align-items: center; gap: var(--sp-2); padding: var(--sp-3); border-radius: var(--radius-md); background: var(--l-surface-high); text-align: left; }
.lp__lib:hover { background: var(--l-outline); }
.lp__ro { margin-left: auto; font-size: var(--fs-xs); color: var(--l-text-dim); }
.lp__body { display: flex; flex-direction: column; gap: var(--sp-2); }
.lp__bar { display: flex; align-items: center; gap: var(--sp-2); }
.lp__path { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: var(--fs-sm); color: var(--l-text-dim); }
.lp__loading { align-self: center; margin: var(--sp-6) 0; }
.lp__list { display: flex; flex-direction: column; gap: 2px; max-height: 46vh; overflow: auto; }
.lp__row { display: flex; align-items: center; gap: var(--sp-1); border-radius: var(--radius-sm); padding-right: var(--sp-2); }
.lp__row:hover { background: var(--l-surface-high); }
.lp__row--on { background: rgb(40 91 200 / 0.14); background: color-mix(in srgb, var(--l-primary) 14%, transparent); }
.lp__row--off { opacity: 0.55; }
.lp__check { display: inline-flex; width: 30px; height: 34px; align-items: center; justify-content: center; color: var(--l-text-dim); opacity: 0; transition: opacity var(--dur-fast) var(--ease); }
.lp__row:hover .lp__check, .lp__row--on .lp__check { opacity: 1; }
.lp__check-on { color: var(--l-primary); }
.lp__check-off { color: var(--l-text-dim); }
@media (hover: none) { .lp__check { opacity: 1; } }
.lp__main { flex: 1; min-width: 0; display: flex; align-items: center; gap: var(--sp-2); height: 34px; text-align: left; color: var(--l-text-dim); }
.lp__ic--dir { color: var(--l-amber); }
.lp__name { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: var(--fs-sm); color: var(--l-text); }
.lp__grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(116px, 1fr)); gap: var(--sp-2); max-height: 46vh; overflow: auto; align-content: start; }
.lp__cell { display: flex; flex-direction: column; gap: 4px; padding: var(--sp-1); border-radius: var(--radius-md); border: var(--stroke) solid transparent; cursor: pointer; }
.lp__cell:hover { background: var(--l-surface-high); }
.lp__cell--on { border-color: var(--l-primary); background: rgb(40 91 200 / 0.1); background: color-mix(in srgb, var(--l-primary) 12%, transparent); }
.lp__cell--off { opacity: 0.55; cursor: default; }
.lp__shot { position: relative; display: grid; place-items: center; aspect-ratio: 1; border-radius: var(--radius-sm); overflow: hidden; background: var(--l-surface-high); color: var(--l-amber); }
.lp__shot img { width: 100%; height: 100%; object-fit: cover; }
.lp__tick { position: absolute; top: 5px; right: 5px; display: inline-flex; align-items: center; justify-content: center; width: 20px; height: 20px; border-radius: 50%; background: var(--l-primary); color: var(--l-on-primary, #fff); }
.lp__cap { font-size: var(--fs-xs); color: var(--l-text); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.lp__count { margin-right: auto; font-size: var(--fs-sm); color: var(--l-text-dim); }
</style>
