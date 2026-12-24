<script setup lang="ts">
// 合集管理弹窗(详情里的「合集管理」入口):改名 / 换封面 / 增删内容 / 拖拽排序。
// 封面只存图片路径引用,绝不写进 entries —— 合集内容永远只由用户显式添加的条目组成。
import { computed, nextTick, ref, watch } from 'vue'
import { captureFlip, playFlip } from './flip'
import LnModal from '@/components/ui/LnModal.vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnField from '@/components/ui/LnField.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import { toast } from '@/stores/toast'
import { thumbUrl } from '@/api/modules/files'
import {
  collectionAddEntries,
  collectionRemoveEntries,
  collectionReorder,
  collectionUpdate,
  collectionsList,
  type Collection,
  type CollectionEntry,
} from '@/api/modules/collection'
import { moveItem } from './comboOrder'
import { uploadCoverImage } from './coverUpload'
import { fileIcon, fileKind } from '@/lib/format'
import LibraryPickModal from '@/features/browse/LibraryPickModal.vue'
import ComboAddModal from './ComboAddModal.vue'
import { useAppStore } from '@/stores/app'

const props = defineProps<{ modelValue: boolean; collectionId: string }>()
const emit = defineEmits<{
  'update:modelValue': [v: boolean]
  /** 保存后带回最新合集(名字 / 封面 / 条目顺序都可能变)。 */
  saved: [c: Collection]
  /** 增删条目后带回最新合集,让列表与详情同步。 */
  changed: [c: Collection]
}>()

const app = useAppStore()

const coll = ref<Collection | null>(null)
const loading = ref(false)
const name = ref('')
const cover = ref('')
const entries = ref<CollectionEntry[]>([])
const origName = ref('')
const origCover = ref('')
const origOrder = ref<string[]>([])
const busy = ref(false)
const uploading = ref(false)
const pickOpen = ref(false)
const addOpen = ref(false)
const fileInput = ref<HTMLInputElement | null>(null)

const open = computed({
  get: () => props.modelValue,
  set: (v: boolean) => emit('update:modelValue', v),
})

watch(
  () => [props.modelValue, props.collectionId] as const,
  async ([v, id]) => {
    if (!v || !id) return
    coll.value = null
    loading.value = true
    try {
      const r = await collectionsList()
      const found = (r.items || []).find((c) => c.id === id) ?? null
      if (!found) {
        toast('合集不存在或已被删除', 'err')
        open.value = false
        return
      }
      patchLocal(found)
    } catch (err) {
      toast((err as { message?: string })?.message || '读取合集失败', 'err')
    } finally {
      loading.value = false
    }
  },
  { immediate: true },
)

const coverSrc = computed(() => (cover.value ? thumbUrl(cover.value, 480) : ''))
const initial = computed(() => (name.value || '合').trim().slice(0, 1))
const existingPaths = computed(() => entries.value.map((e) => e.vpath))
const dirty = computed(
  () =>
    name.value.trim() !== origName.value ||
    cover.value !== origCover.value ||
    entries.value.map((e) => e.vpath).join('\n') !== origOrder.value.join('\n'),
)
/** 管理列表里的图片/视频给真实缩略图;目录 / 其它类型回退图标,失效项不发必然 404 的请求。 */
const dirCount = computed(() => entries.value.filter((e) => e.isDir).length)
function thumbOf(e: CollectionEntry): string {
  if (e.isDir || e.missing) return ''
  const k = fileKind(e.name)
  return k === 'image' || k === 'video' ? thumbUrl(e.vpath, 96) : ''
}
function hideBroken(e: Event): void {
  const el = e.target as HTMLImageElement | null
  if (el) el.style.display = 'none'
}

/** 拖拽:拖动中就让其它条目实时让位(手机桌面式),松手只负责收尾。 */
const dragFrom = ref(-1)
function onDragStart(i: number, e: DragEvent) {
  dragFrom.value = i
  if (e.dataTransfer) {
    e.dataTransfer.effectAllowed = 'move'
    e.dataTransfer.setData('text/plain', entries.value[i].vpath)
  }
}
function onDragOver(i: number, e: DragEvent) {
  e.preventDefault()
  if (dragFrom.value < 0 || dragFrom.value === i) return
  const before = captureFlip('.cm__list .cm__row')
  entries.value = moveItem(entries.value, dragFrom.value, i)
  dragFrom.value = i
  void nextTick(() => playFlip('.cm__list .cm__row', before))
}
function onDragEnd() {
  dragFrom.value = -1
}

function patchLocal(c: Collection) {
  coll.value = c
  name.value = c.name
  origName.value = c.name
  cover.value = c.cover ?? ''
  origCover.value = c.cover ?? ''
  entries.value = [...c.entries]
  origOrder.value = c.entries.map((e) => e.vpath)
}

async function removeEntry(e: CollectionEntry) {
  if (!coll.value || busy.value) return
  busy.value = true
  try {
    const c = await collectionRemoveEntries(coll.value.id, [e.vpath])
    patchLocal(c)
    emit('changed', c)
    toast(`已移除「${e.name}」`)
  } catch (err) {
    toast((err as { message?: string })?.message || '移除失败', 'err')
  } finally {
    busy.value = false
  }
}

async function onAdded(vpaths: string[]) {
  if (!coll.value || !vpaths.length) return
  busy.value = true
  try {
    const c = await collectionAddEntries(coll.value.id, vpaths)
    patchLocal(c)
    emit('changed', c)
    toast(`已添加 ${vpaths.length} 项`, 'ok')
  } catch (err) {
    toast((err as { message?: string })?.message || '添加失败', 'err')
  } finally {
    busy.value = false
  }
}

function onCoverPicked(vpaths: string[]) {
  if (!vpaths.length) return
  cover.value = vpaths[0]
}

async function onCoverFile(e: Event) {
  const input = e.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return
  const lib = app.enabledLibs[0]
  if (!lib) {
    toast('没有可用的存储库,请先在设置里启用一个', 'err')
    return
  }
  uploading.value = true
  try {
    cover.value = await uploadCoverImage(`/${lib.id}`, file)
  } catch (err) {
    toast((err as { message?: string })?.message || '封面上传失败', 'err')
  } finally {
    uploading.value = false
  }
}

async function save() {
  if (!coll.value || busy.value) return
  const id = coll.value.id
  const nm = name.value.trim()
  if (!nm) {
    toast('合集名称不能为空', 'err')
    return
  }
  busy.value = true
  try {
    let latest: Collection = coll.value
    if (nm !== origName.value || cover.value !== origCover.value) {
      latest = await collectionUpdate(id, {
        ...(nm !== origName.value ? { name: nm } : {}),
        ...(cover.value !== origCover.value ? { cover: cover.value } : {}),
      })
    }
    const order = entries.value.map((e) => e.vpath)
    if (order.join('\n') !== origOrder.value.join('\n')) {
      latest = await collectionReorder(id, order)
    }
    patchLocal(latest)
    emit('saved', latest)
    toast('已保存', 'ok')
    open.value = false
  } catch (err) {
    toast((err as { message?: string })?.message || '保存失败', 'err')
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <LnModal v-model="open" :title="`合集管理 · ${origName || '合集'}`" width="660px">
    <div v-if="loading" class="cm__loading"><LnSpinner :size="22" /></div>
    <div v-else-if="coll" class="cm">
      <div class="cm__head">
        <div class="cm__cover">
          <img v-if="coverSrc" :src="coverSrc" :alt="`${name} 封面`" class="cm__cover-img" loading="lazy" decoding="async" />
          <div v-else class="cm__cover-empty" aria-hidden="true">{{ initial }}</div>
          <div v-if="uploading" class="cm__cover-busy"><LnSpinner :size="16" variant="dots" /></div>
        </div>
        <div class="cm__meta">
          <LnField label="合集名称">
            <LnInput v-model="name" :maxlength="100" data-testid="combo-manage-name" />
          </LnField>
          <div class="cm__cover-ops">
            <LnBtn size="sm" data-testid="combo-manage-cover-pick" @click="pickOpen = true">
              <LnIcon name="image" :size="14" /> 从存储库选择
            </LnBtn>
            <label class="cm__upload">
              <LnBtn size="sm" :disabled="uploading" @click="fileInput?.click()">
                <LnIcon name="upload" :size="14" /> 上传图片
              </LnBtn>
              <input ref="fileInput" type="file" accept="image/*" hidden @change="onCoverFile">
            </label>
            <LnBtn v-if="cover" size="sm" variant="ghost" @click="cover = ''">清除封面</LnBtn>
          </div>
          <p class="cm__hint">封面只记录图片引用,不会进入合集内容。</p>
        </div>
      </div>

      <div class="cm__section">
        <div class="cm__section-head">
          <span class="cm__section-title">
            合集内容 · {{ entries.length }} 项
            <small v-if="entries.length">{{ dirCount }} 个文件夹 · {{ entries.length - dirCount }} 个文件</small>
          </span>
          <LnBtn size="sm" variant="ghost" :disabled="busy" data-testid="combo-manage-add" @click="addOpen = true">
            <LnIcon name="plus" :size="14" /> 添加内容
          </LnBtn>
        </div>
        <p v-if="!entries.length" class="cm__hint cm__hint--pad">还没有内容,点「添加内容」从存储库挑选文件或文件夹。</p>
        <ul v-else class="cm__list">
          <li
            v-for="(e, i) in entries"
            :key="e.vpath"
            class="cm__row"
            :class="{ 'cm__row--drag': dragFrom === i }"
            :data-flip-key="e.vpath"
            draggable="true"
            @dragstart="onDragStart(i, $event)"
            @dragover="onDragOver(i, $event)"
            @dragend="onDragEnd"
            @drop.prevent="onDragEnd"
          >
            <LnIcon name="move" :size="14" class="cm__grip" />
            <span class="cm__thumb" :class="{ 'cm__thumb--dir': e.isDir }">
              <img v-if="thumbOf(e)" :src="thumbOf(e)" alt="" loading="lazy" decoding="async" @error="hideBroken">
              <LnIcon v-else :name="e.isDir ? 'folder' : fileIcon(e.name, false)" :size="16" />
            </span>
            <span class="cm__txt">
              <span class="cm__name" :title="e.vpath">{{ e.name }}</span>
              <span class="cm__sub" :title="e.vpath">{{ e.vpath }}</span>
            </span>
            <span v-if="e.isDir" class="cm__tag">文件夹</span>
            <span v-else-if="e.missing" class="cm__tag cm__tag--warn">已失效</span>
            <LnBtn
              class="cm__del"
              variant="ghost"
              size="sm"
              icon="x"
              :disabled="busy"
              :title="`移除 ${e.name}`"
              :aria-label="`移除 ${e.name}`"
              @click="removeEntry(e)"
            />
          </li>
        </ul>
      </div>
    </div>
    <template #footer>
      <LnBtn variant="ghost" @click="open = false">取消</LnBtn>
      <LnBtn variant="primary" :disabled="busy || uploading || loading || !dirty" data-testid="combo-manage-save" @click="save">
        保存
      </LnBtn>
    </template>

    <LibraryPickModal
      v-model:open="pickOpen"
      title="选择封面图片"
      :multiple="false"
      :allow-files="true"
      :allow-folders="false"
      images-only
      confirm-text="用作封面"
      @confirm="onCoverPicked"
    />
    <ComboAddModal v-model="addOpen" :existing="existingPaths" @add="onAdded" />
  </LnModal>
</template>

<style scoped>
.cm__loading {
  display: grid;
  place-items: center;
  padding: var(--sp-6) 0;
}
.cm {
  display: flex;
  flex-direction: column;
  gap: var(--sp-4);
}
.cm__head {
  display: flex;
  gap: var(--sp-4);
  align-items: flex-start;
}
.cm__cover {
  position: relative;
  width: 208px;
  aspect-ratio: 16 / 9;
  flex: none;
  border-radius: var(--radius-md);
  overflow: hidden;
  border: 1px solid var(--l-outline);
  background: var(--l-surface-high);
}
.cm__cover-img {
  width: 100%;
  height: 100%;
  object-fit: cover;
  display: block;
}
.cm__cover-empty {
  width: 100%;
  height: 100%;
  display: grid;
  place-items: center;
  font-size: var(--fs-display);
  font-weight: 600;
  color: var(--l-primary);
  background: linear-gradient(135deg, var(--l-surface-high), transparent);
}
.cm__cover-busy {
  position: absolute;
  inset: 0;
  display: grid;
  place-items: center;
  background: var(--l-surface-high); /* fallback: color-mix 不支持时 */
  background: var(--l-surface);  background: color-mix(in srgb, var(--l-surface) 70%, transparent);
}
.cm__meta {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
}
.cm__cover-ops {
  display: flex;
  flex-wrap: wrap;
  gap: var(--sp-2);
}
.cm__upload { display: inline-flex; }
.cm__hint {
  margin: 0;
  color: var(--l-text-dim);
  font-size: var(--fs-sm);
}
.cm__hint--pad { padding: var(--sp-2) 0; }
.cm__section {
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
  min-height: 0;
}
.cm__section-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.cm__section-title {
  display: inline-flex;
  align-items: baseline;
  gap: 8px;
  font-size: var(--fs-sm);
  font-weight: 600;
  color: var(--l-text-dim);
}
.cm__section-title small { font-size: var(--fs-xs); font-weight: 400; color: var(--l-text-dim); }
.cm__list {
  list-style: none;
  margin: 0;
  padding: 0;
  max-height: 300px;
  overflow: auto;
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.cm__row {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  padding: 7px 8px;
  border-radius: var(--radius-sm);
  border: 1px solid transparent;
  background: var(--l-surface-high);
  cursor: grab;
  transition: background .12s, border-color .12s;
}
.cm__row:hover { border-color: var(--l-outline); }
/* 被拖起的行:虚描边 + 轻微抬起(其它行的让位由 FLIP 动画负责)。 */
.cm__row--drag {
  border-color: var(--l-primary);
  border-color: var(--l-primary);  border-color: color-mix(in srgb, var(--l-primary) 70%, var(--l-outline));
  background: var(--l-surface-high);
  outline: 1px dashed var(--l-primary);
  outline-offset: -1px;
  transform: scale(1.01);
}
.cm__row { transition: background-color var(--dur-fast) var(--ease), border-color var(--dur-fast) var(--ease); }
.cm__grip { color: var(--l-text-dim); }
.cm__thumb {
  flex: none;
  width: 48px;
  height: 34px;
  display: grid;
  place-items: center;
  overflow: hidden;
  border-radius: var(--radius-sm);
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  color: var(--l-primary);
}
.cm__thumb img { width: 100%; height: 100%; object-fit: cover; display: block; }
.cm__thumb--dir { color: var(--l-primary); }
.cm__txt { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 1px; }
.cm__name {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--fs-sm);
  line-height: 1.35;
}
.cm__sub {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--fs-caption);
  line-height: 1.3;
  color: var(--l-text-dim);
}
.cm__tag {
  flex: none;
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
  border: 1px solid var(--l-outline);
  border-radius: var(--radius-pill);
  padding: 0 6px;
}
.cm__tag--warn { color: var(--l-danger); border-color: var(--l-danger); }
.cm__del { flex: none; color: var(--l-text-dim); }
.cm__del:hover { color: var(--l-danger); }
</style>
