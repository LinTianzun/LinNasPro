<script setup lang="ts">
// 媒体合集:列表(创建 / 删除)与详情(解析条目为可观看媒体,整集播放;管理条目)。
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnChip from '@/components/ui/LnChip.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnField from '@/components/ui/LnField.vue'
import LnModal from '@/components/ui/LnModal.vue'
import LibraryPickModal from '@/features/browse/LibraryPickModal.vue'
import { useCollectionStore } from '@/stores/collection'
import { usePlayerStore, useImageViewerStore } from '@/stores/player'
import { thumbUrl } from '@/api/modules/files'
import type { CollectionEntry } from '@/api/modules/collection'
import type { IndexHit, MediaType } from '@/api/modules/media'
import { fileKind, fmtSize, fmtTime } from '@/lib/format'
import { toast } from '@/stores/toast'
import LnPageHead from '@/components/ui/LnPageHead.vue'
import { askConfirm } from '@/lib/confirm'

const store = useCollectionStore()
const route = useRoute()
const router = useRouter()
const player = usePlayerStore()
const viewer = useImageViewerStore()

const activeId = computed(() => (route.query.id as string) || '')
const active = computed(() => store.byId(activeId.value))

// 列表
const creating = ref(false)
const newName = ref('')
const busy = ref(false)
const listCoverFailed = ref(new Set<string>())

// 详情
const mediaType = ref<MediaType>('video')
const hits = ref<IndexHit[]>([])
const loading = ref(false)
const thumbFailed = ref(new Set<string>())
const showManage = ref(false)
const pickOpen = ref(false)
const renameOpen = ref(false)
const renameText = ref('')

const TYPES: { key: MediaType; label: string; icon: string }[] = [
  { key: 'video', label: '视频', icon: 'video' },
  { key: 'image', label: '图片', icon: 'image' },
  { key: 'audio', label: '音频', icon: 'music' },
]

onMounted(() => {
  if (!store.items.length) void store.load()
})

async function loadDetail() {
  if (!activeId.value) {
    hits.value = []
    return
  }
  loading.value = true
  try {
    hits.value = await store.media(activeId.value, mediaType.value, { limit: 500 })
  } catch (e) {
    toast(e instanceof Error ? e.message : '加载失败', 'err')
  } finally {
    loading.value = false
  }
}
watch([activeId, mediaType], () => void loadDetail(), { immediate: true })

function openDetail(id: string) {
  router.push({ path: '/collections', query: { id } })
}
function back() {
  router.push({ path: '/collections' })
}

async function createColl() {
  const name = newName.value.trim()
  if (!name || busy.value) return
  busy.value = true
  try {
    const c = await store.create(name)
    creating.value = false
    newName.value = ''
    openDetail(c.id)
  } catch (e) {
    toast(e instanceof Error ? e.message : '创建失败', 'err')
  } finally {
    busy.value = false
  }
}

function startRename() {
  renameText.value = active.value?.name ?? ''
  renameOpen.value = true
}
async function confirmRename() {
  if (!active.value) return
  try {
    await store.rename(active.value.id, renameText.value.trim())
    renameOpen.value = false
  } catch (e) {
    toast(e instanceof Error ? e.message : '重命名失败', 'err')
  }
}
async function confirmDelete() {
  if (!active.value) return
  if (!await askConfirm(`确定删除合集「${active.value.name}」?`)) return
  try {
    await store.remove(active.value.id)
    back()
  } catch (e) {
    toast(e instanceof Error ? e.message : '删除失败', 'err')
  }
}

function thumbFailedOnce(p: string) {
  thumbFailed.value.add(p)
}
function listCoverFailedOnce(id: string) {
  listCoverFailed.value.add(id)
}
const isThumbable = (h: IndexHit) => ['video', 'image'].includes(fileKind(h.name)) && !thumbFailed.value.has(h.path)

function playAt(i: number) {
  const list = hits.value.map((h) => ({ path: h.path, name: h.name }))
  if (mediaType.value === 'image') viewer.show(list, i)
  else player.play(list, i, mediaType.value === 'audio' ? 'audio' : 'video')
}
function playAll() {
  if (hits.value.length) playAt(0)
}

async function removeEntry(vpath: string) {
  if (!active.value) return
  try {
    await store.removeEntries(active.value.id, [vpath])
    void loadDetail()
  } catch (e) {
    toast(e instanceof Error ? e.message : '移除失败', 'err')
  }
}

/** 从存储库直接挑选文件 / 文件夹加入当前合集。 */
async function onAddPicked(vpaths: string[]) {
  if (!active.value || vpaths.length === 0) return
  try {
    await store.addEntries(active.value.id, vpaths)
    toast(`已添加 ${vpaths.length} 项`, 'ok')
    await loadDetail()
  } catch (e) {
    toast(e instanceof Error ? e.message : '添加失败', 'err')
  }
}

function coverThumb(entries: CollectionEntry[] | null | undefined): string {
  const list = entries ?? []
  const e = list.find((x) => ['video', 'image'].includes(fileKind(x.name))) ?? list[0]
  return e ? thumbUrl(e.vpath, 320) : ''
}
</script>

<template>
  <div class="coll">
    <!-- 列表视图 -->
    <template v-if="!activeId">
      <LnPageHead
        :crumb="[{ label: '内容', to: '/browse' }, { label: '合集' }]"
        title="合集"
        sub="把跨存储库的媒体归到一个专题里;在文件浏览里选中文件 / 文件夹,选「加入合集」即可创建"
      >
        <template #meta>
          <div class="coll__stat">共 <b>{{ store.items.length }}</b> 个合集</div>
        </template>
        <template #actions>
          <LnBtn variant="primary" size="sm" icon="plus" @click="creating = true">新建合集</LnBtn>
        </template>
      </LnPageHead>

      <LnEmptyState v-if="!store.loading && store.items.length === 0" icon="film" title="还没有合集" hint="在文件浏览里选中文件 / 文件夹,选择「加入合集」即可创建" />
      <LnSpinner v-else-if="store.loading && store.items.length === 0" class="coll__loading" />

      <div v-else class="coll__grid">
        <button v-for="c in store.items" :key="c.id" class="ccard" type="button" @click="openDetail(c.id)">
          <div class="ccard__cover">
            <img
              v-if="coverThumb(c.entries) && !listCoverFailed.has(c.id)"
              :src="coverThumb(c.entries)"
              loading="lazy"
              decoding="async"
              alt=""
              @error="listCoverFailedOnce(c.id)"
            >
            <LnIcon v-else name="film" :size="36" />
            <span class="ccard__play"><LnIcon name="play" :size="20" /></span>
          </div>
          <div class="ccard__label">
            <span class="ccard__name" :title="c.name">{{ c.name }}</span>
            <span class="ccard__meta">{{ c.entries?.length ?? 0 }} 项</span>
          </div>
        </button>
      </div>

      <LnModal v-model="creating" title="新建合集" width="380px">
        <LnField label="合集名称">
          <LnInput v-model="newName" placeholder="例如:周末电影" @enter="createColl" />
        </LnField>
        <template #footer>
          <LnBtn variant="ghost" @click="creating = false">取消</LnBtn>
          <LnBtn variant="primary" :loading="busy" @click="createColl">创建</LnBtn>
        </template>
      </LnModal>
    </template>

    <!-- 详情视图 -->
    <template v-else>
      <div class="coll__head">
        <div class="coll__titlebar">
          <button class="coll__back" type="button" title="返回" @click="back"><LnIcon name="chevron-left" :size="18" /></button>
          <h2 class="coll__title">{{ active?.name }}</h2>
          <button class="coll__iconbtn" type="button" title="重命名" @click="startRename"><LnIcon name="edit" :size="15" /></button>
          <button class="coll__iconbtn coll__iconbtn--danger" type="button" title="删除合集" @click="confirmDelete"><LnIcon name="trash" :size="15" /></button>
        </div>
        <div class="coll__tools">
          <span class="coll__count">{{ active?.entries?.length ?? 0 }} 项 · 解析出 {{ hits.length }} 个{{ mediaType === 'video' ? '视频' : mediaType === 'image' ? '图片' : '音频' }}</span>
          <LnBtn variant="tonal" size="sm" @click="pickOpen = true"><LnIcon name="plus" :size="14" /> 从存储库添加</LnBtn>
          <LnBtn variant="tonal" size="sm" :disabled="!hits.length" @click="playAll"><LnIcon name="play" :size="14" /> 播放全部</LnBtn>
          <LnBtn variant="ghost" size="sm" @click="showManage = !showManage">{{ showManage ? '完成管理' : '管理条目' }}</LnBtn>
        </div>
      </div>

      <div v-if="!showManage" class="coll__filters">
        <LnChip v-for="t in TYPES" :key="t.key" :active="mediaType === t.key" clickable @click="mediaType = t.key">{{ t.label }}</LnChip>
      </div>

      <LnSpinner v-if="loading" class="coll__loading" />
      <LnEmptyState v-else-if="hits.length === 0" icon="film" title="没有可观看的媒体" hint="向合集加入视频 / 图片 / 音频,或切换类型" />

      <!-- 解析出的媒体网格 -->
      <div v-else-if="!showManage" class="coll__grid">
        <div v-for="(h, i) in hits" :key="h.path" class="mcard" @click="playAt(i)">
          <div class="mcard__thumb">
            <img decoding="async" v-if="isThumbable(h)" :src="thumbUrl(h.path, 320)" loading="lazy" alt="" @error="thumbFailedOnce(h.path)">
            <LnIcon v-else :name="mediaType === 'audio' ? 'music' : fileKind(h.name) === 'video' ? 'video' : 'image'" :size="30" />
            <span v-if="mediaType !== 'image'" class="mcard__play"><LnIcon name="play" :size="22" /></span>
          </div>
          <div class="mcard__label">
            <span class="mcard__name" :title="h.name">{{ h.name }}</span>
            <span class="mcard__meta">{{ fmtSize(h.size) }} · {{ fmtTime(h.modTime) }}</span>
          </div>
        </div>
      </div>

      <!-- 条目管理 -->
      <div v-else class="coll__entries">
        <div v-for="e in active?.entries" :key="e.vpath" class="erow">
          <span class="erow__ic"><LnIcon :name="e.isDir ? 'folder' : 'file'" :size="16" /></span>
          <span class="erow__name" :title="e.vpath">{{ e.name }}</span>
          <button class="erow__rm" type="button" title="移出合集" @click="removeEntry(e.vpath)"><LnIcon name="trash" :size="14" /></button>
        </div>
        <LnEmptyState v-if="!active?.entries.length" icon="folder" title="合集为空" hint="在文件浏览里选中条目加入" />
      </div>

      <LnModal v-model="renameOpen" title="重命名合集" width="380px">
        <LnField label="合集名称">
          <LnInput v-model="renameText" @enter="confirmRename" />
        </LnField>
        <template #footer>
          <LnBtn variant="ghost" @click="renameOpen = false">取消</LnBtn>
          <LnBtn variant="primary" @click="confirmRename">保存</LnBtn>
        </template>
      </LnModal>

      <!-- 从存储库选择文件 / 文件夹加入合集 -->
      <LibraryPickModal v-model:open="pickOpen" title="添加到合集" confirm-text="添加" @confirm="onAddPicked" />
    </template>
  </div>
</template>

<style scoped>
.coll { display: flex; flex-direction: column; gap: var(--sp-3); }
.coll__stat { margin-top: 8px; font-size: var(--fs-caption); color: var(--l-text-dim); }
.coll__stat b { color: var(--l-text); font-size: var(--fs-sm); }
.coll__titlebar { display: flex; align-items: center; gap: var(--sp-2); min-width: 0; }
.coll__title { font-size: var(--fs-lg); margin: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.coll__tools { display: flex; align-items: center; gap: var(--sp-2); flex-wrap: wrap; }
.coll__count { font-size: var(--fs-sm); color: var(--l-text-dim); }
.coll__back { display: inline-flex; width: 32px; height: 32px; align-items: center; justify-content: center; border-radius: var(--radius-sm); color: var(--l-text-dim); }
.coll__back:hover { background: var(--l-surface-high); color: var(--l-text); }
.coll__iconbtn { display: inline-flex; width: 30px; height: 30px; align-items: center; justify-content: center; border-radius: var(--radius-sm); color: var(--l-text-dim); }
.coll__iconbtn:hover { background: var(--l-surface-high); color: var(--l-text); }
.coll__iconbtn--danger:hover { color: var(--l-danger); }
.coll__filters { display: flex; gap: var(--sp-2); flex-wrap: wrap; }
.coll__loading { align-self: center; margin: var(--sp-8) 0; }

.coll__grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(190px, 1fr)); gap: var(--sp-3); }
.ccard { display: flex; flex-direction: column; background: var(--l-surface); border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-md); overflow: hidden; cursor: pointer; text-align: left; transition: border-color var(--dur-fast) var(--ease), transform var(--dur-fast) var(--ease); }
.ccard:hover { border-color: var(--l-primary); transform: translateY(-2px); }
.ccard__cover { position: relative; aspect-ratio: 16 / 10; display: flex; align-items: center; justify-content: center; background: var(--l-surface-high); color: var(--l-text-dim); overflow: hidden; }
.ccard__cover img { position: absolute; inset: 0; width: 100%; height: 100%; object-fit: cover; }
.ccard__play { position: absolute; inset: 0; display: flex; align-items: center; justify-content: center; color: rgba(255,255,255,0.9); background: rgb(15 23 42 / 0.35); background: color-mix(in srgb, var(--l-ink) 35%, transparent); opacity: 0; transition: opacity var(--dur-fast) var(--ease); }
.ccard:hover .ccard__play { opacity: 1; }
.ccard__label { padding: var(--sp-2); display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.ccard__name { font-size: var(--fs-sm); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.ccard__meta { font-size: var(--fs-xs); color: var(--l-text-dim); }

.mcard { position: relative; display: flex; flex-direction: column; background: var(--l-surface); border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-md); overflow: hidden; cursor: pointer; transition: border-color var(--dur-fast) var(--ease); }
.mcard:hover { border-color: var(--l-primary); }
.mcard__thumb { position: relative; aspect-ratio: 1 / 1; display: flex; align-items: center; justify-content: center; background: var(--l-surface-high); color: var(--l-text-dim); overflow: hidden; }
.mcard__thumb img { position: absolute; inset: 0; width: 100%; height: 100%; object-fit: cover; }
.mcard__play { position: absolute; inset: 0; display: flex; align-items: center; justify-content: center; color: rgba(255,255,255,0.85); text-shadow: 0 2px 8px rgba(0,0,0,0.6); }
.mcard__label { padding: var(--sp-2); display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.mcard__name { font-size: var(--fs-sm); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.mcard__meta { font-size: var(--fs-xs); color: var(--l-text-dim); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }

.coll__entries { display: flex; flex-direction: column; gap: 2px; }
.erow { display: flex; align-items: center; gap: var(--sp-2); min-height: 44px; padding: 0 var(--sp-2); border-radius: var(--radius-sm); }
.erow:hover { background: var(--l-surface-high); }
.erow__ic { color: var(--l-text-dim); display: inline-flex; }
.erow__name { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: var(--fs-sm); }
.erow__rm { display: inline-flex; width: 30px; height: 30px; align-items: center; justify-content: center; border-radius: var(--radius-sm); color: var(--l-text-dim); }
.erow__rm:hover { color: var(--l-danger); background: var(--l-surface); }
</style>
