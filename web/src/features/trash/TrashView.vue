<script setup lang="ts">
// 回收站:列表/网格双视图(localStorage 持久化)+ 按库筛选 + 刷新 + 清空;
// 网格紧凑卡(hover 浮层操作),列表 160px 缩略图行;恢复 / 彻底删除二次确认。
import { computed, onMounted, ref } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnModal from '@/components/ui/LnModal.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import LnSelect from '@/components/ui/LnSelect.vue'
import { trashEmpty, trashList, trashRestore, trashDelete, trashThumbUrl, type TrashItem } from '@/api/modules/trash'
import { useAppStore } from '@/stores/app'
import { toast } from '@/stores/toast'
import { fmtSize, fmtTime, fileKind } from '@/lib/format'

const LS_VIEW = 'linnas_trash_view'
type ViewMode = 'list' | 'grid'
function loadView(): ViewMode {
  try {
    return localStorage.getItem(LS_VIEW) === 'grid' ? 'grid' : 'list'
  } catch {
    return 'list'
  }
}
function setView(v: ViewMode) {
  view.value = v
  try {
    localStorage.setItem(LS_VIEW, v)
  } catch {
    /* 忽略存储失败 */
  }
}

const app = useAppStore()
const lib = ref('')
const view = ref<ViewMode>(loadView())
const items = ref<TrashItem[]>([])
const loading = ref(false)
const thumbFailed = ref(new Set<string>())
const confirmOpen = ref<'' | 'delete' | 'empty'>('')
const confirmItem = ref<TrashItem | null>(null)

async function load() {
  loading.value = true
  try {
    items.value = await trashList(lib.value)
  } catch (e) {
    toast(e instanceof Error ? e.message : '读取回收站失败', 'err')
    items.value = []
  } finally {
    loading.value = false
  }
}
onMounted(() => void load())

const thumbable = (it: TrashItem) => !it.isDir && ['video', 'image'].includes(fileKind(it.name)) && !thumbFailed.value.has(it.id)

async function restore(it: TrashItem) {
  try {
    const r = await trashRestore(it.id, it.libId)
    toast(`已恢复到原位置:${r.restored.split('\\').pop() ?? r.restored}`, 'ok')
    await load()
  } catch (e) {
    toast(e instanceof Error ? e.message : '恢复失败', 'err')
  }
}

async function doDelete(it: TrashItem) {
  confirmOpen.value = ''
  try {
    await trashDelete(it.id, it.libId)
    toast('已彻底删除', 'ok')
    await load()
  } catch (e) {
    toast(e instanceof Error ? e.message : '删除失败', 'err')
  }
}

async function doEmpty() {
  confirmOpen.value = ''
  try {
    const r = await trashEmpty(lib.value)
    toast(`已清空 ${r.count} 项`, 'ok')
    await load()
  } catch (e) {
    toast(e instanceof Error ? e.message : '清空失败', 'err')
  }
}

const totalSize = computed(() => items.value.reduce((a, it) => a + it.size, 0))
const libOptions = computed(() => [
  { value: '', label: '全部存储库' },
  ...app.enabledLibs.map((l) => ({ value: l.id, label: l.name })),
])
</script>

<template>
  <div class="trash">
    <div class="trash__head">
      <div class="trash__info">
        <span>{{ items.length }} 项 · {{ fmtSize(totalSize) }}</span>
        <span class="trash__dim">回收站按设置的保留天数自动清理;彻底删除不可恢复</span>
      </div>
      <div class="trash__tools">
        <div class="trash__seg">
          <button class="trash__seg-btn" :class="{ 'trash__seg-btn--on': view === 'list' }" type="button" title="列表" @click="setView('list')"><LnIcon name="list" :size="15" /></button>
          <button class="trash__seg-btn" :class="{ 'trash__seg-btn--on': view === 'grid' }" type="button" title="网格" @click="setView('grid')"><LnIcon name="grid" :size="15" /></button>
        </div>
        <LnBtn variant="tonal" size="sm" icon="refresh" :loading="loading" @click="load">刷新</LnBtn>
        <LnSelect v-model="lib" class="trash__select" :options="libOptions" @change="load()" />
        <LnBtn variant="danger" size="sm" icon="trash" :disabled="items.length === 0" @click="confirmOpen = 'empty'; confirmItem = null">清空回收站</LnBtn>
      </div>
    </div>

    <LnSpinner v-if="loading" class="trash__loading" />
    <LnEmptyState v-else-if="items.length === 0" icon="trash" title="回收站是空的" hint="删除的文件会先进入所在存储库的回收站" />

    <!-- 列表视图 -->
    <div v-else-if="view === 'list'" class="trash__list">
      <div v-for="it in items" :key="`${it.libId}/${it.id}`" class="trow">
        <span v-if="thumbable(it)" class="trow__thumb"><img :src="trashThumbUrl(it.id, it.libId)" loading="lazy" alt="" @error="thumbFailed.add(it.id)"></span>
        <span v-else class="trow__ic"><LnIcon :name="it.isDir ? 'folder' : 'file'" :size="20" /></span>
        <span class="trow__main">
          <span class="trow__name">{{ it.name }}</span>
          <span class="trow__orig" :title="it.origPath">{{ it.origPath }}</span>
        </span>
        <span class="trow__meta">{{ fmtSize(it.size) }}</span>
        <span class="trow__meta trow__time">{{ fmtTime(it.trashedAt) }}</span>
        <div class="trow__ops">
          <button class="trow__op" type="button" title="恢复" @click="restore(it)"><LnIcon name="refresh" :size="16" /></button>
          <button class="trow__op trow__op--danger" type="button" title="彻底删除" @click="confirmOpen = 'delete'; confirmItem = it"><LnIcon name="trash" :size="16" /></button>
        </div>
      </div>
    </div>

    <!-- 网格视图 -->
    <div v-else class="trash__grid">
      <div v-for="it in items" :key="`${it.libId}/${it.id}`" class="tcard">
        <div class="tcard__thumb">
          <img v-if="thumbable(it)" :src="trashThumbUrl(it.id, it.libId)" loading="lazy" alt="" @error="thumbFailed.add(it.id)">
          <LnIcon v-else :name="it.isDir ? 'folder' : 'file'" :size="30" />
          <div class="tcard__ops">
            <button class="tcard__op" type="button" title="恢复" @click="restore(it)"><LnIcon name="refresh" :size="15" /></button>
            <button class="tcard__op tcard__op--danger" type="button" title="彻底删除" @click="confirmOpen = 'delete'; confirmItem = it"><LnIcon name="trash" :size="15" /></button>
          </div>
        </div>
        <div class="tcard__label">
          <span class="tcard__name" :title="it.origPath">{{ it.name }}</span>
          <span class="tcard__meta">{{ fmtSize(it.size) }} · {{ fmtTime(it.trashedAt) }}</span>
        </div>
      </div>
    </div>

    <!-- 确认弹窗 -->
    <LnModal :model-value="confirmOpen !== ''" :title="confirmOpen === 'empty' ? '清空回收站' : '彻底删除'" width="400px" @update:model-value="confirmOpen = ''">
      <p class="trash__confirm">
        <template v-if="confirmOpen === 'empty'">将<b>彻底删除</b>回收站中的全部 {{ items.length }} 项,不可恢复。确定继续?</template>
        <template v-else>将<b>彻底删除</b>「{{ confirmItem?.name }}」,不可恢复。确定继续?</template>
      </p>
      <template #footer>
        <LnBtn variant="ghost" @click="confirmOpen = ''">取消</LnBtn>
        <LnBtn variant="danger" @click="confirmOpen === 'empty' ? doEmpty() : confirmItem && doDelete(confirmItem)">
          确认{{ confirmOpen === 'empty' ? '清空' : '删除' }}
        </LnBtn>
      </template>
    </LnModal>
  </div>
</template>

<style scoped>
.trash { display: flex; flex-direction: column; gap: var(--sp-3); }
.trash__head { display: flex; align-items: center; justify-content: space-between; gap: var(--sp-3); flex-wrap: wrap; }
.trash__info { display: flex; flex-direction: column; gap: 2px; font-size: var(--fs-sm); }
.trash__dim { font-size: var(--fs-caption); color: var(--l-text-dim); }
.trash__tools { display: flex; align-items: center; gap: var(--sp-2); flex-wrap: wrap; }
.trash__seg { display: inline-flex; background: var(--l-surface-high); border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-md); overflow: hidden; }
.trash__seg-btn { width: 34px; height: 32px; display: inline-flex; align-items: center; justify-content: center; color: var(--l-text-dim); }
.trash__seg-btn--on { background: var(--l-primary); color: var(--l-on-primary); }
.trash__select { width: 132px; }
.trash__loading { align-self: center; margin: var(--sp-8) 0; }

/* 列表 */
.trash__list { display: flex; flex-direction: column; gap: 2px; }
.trow { display: flex; align-items: center; gap: var(--sp-3); min-height: 58px; padding: var(--sp-1) var(--sp-2); border-radius: var(--radius-md); }
.trow:hover { background: var(--l-surface-high); }
.trow__thumb { width: 44px; height: 44px; flex: none; border-radius: var(--radius-sm); overflow: hidden; background: var(--l-surface-high); }
.trow__thumb img { width: 100%; height: 100%; object-fit: cover; }
.trow__ic { width: 34px; height: 34px; flex: none; display: inline-flex; align-items: center; justify-content: center; border-radius: var(--radius-md); background: var(--l-surface-high); color: var(--l-text-dim); }
.trow__main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 2px; }
.trow__name { font-size: var(--fs-sm); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.trow__orig { font-size: var(--fs-caption); color: var(--l-text-dim); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.trow__meta { flex: none; font-size: var(--fs-caption); color: var(--l-text-dim); }
.trow__time { width: 76px; text-align: right; }
.trow__ops { display: flex; gap: var(--sp-1); flex: none; }
.trow__op { width: 30px; height: 30px; display: inline-flex; align-items: center; justify-content: center; border-radius: var(--radius-sm); color: var(--l-text-dim); }
.trow__op:hover { color: var(--l-primary); background: var(--l-surface); }
.trow__op--danger:hover { color: var(--l-danger); }

/* 网格:方块卡片(正方形缩略图),不再用 16/10 长条 */
.trash__grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(150px, 1fr)); gap: var(--sp-3); }
.tcard { display: flex; flex-direction: column; background: var(--l-surface); border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-md); overflow: hidden; }
.tcard__thumb { position: relative; aspect-ratio: 1 / 1; display: flex; align-items: center; justify-content: center; background: var(--l-surface-high); color: var(--l-text-dim); overflow: hidden; }
.tcard__thumb img { position: absolute; inset: 0; width: 100%; height: 100%; object-fit: cover; }
.tcard__ops { position: absolute; inset: 0; display: flex; align-items: center; justify-content: center; gap: var(--sp-2); background: color-mix(in srgb, var(--l-ink) 55%, transparent); opacity: 0; transition: opacity var(--dur-fast) var(--ease); }
.tcard:hover .tcard__ops { opacity: 1; }
.tcard__op { width: 34px; height: 34px; display: inline-flex; align-items: center; justify-content: center; border-radius: 50%; background: var(--l-surface); color: var(--l-text); }
.tcard__op:hover { color: var(--l-primary); }
.tcard__op--danger:hover { color: var(--l-danger); }
.tcard__label { padding: var(--sp-2); display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.tcard__name { font-size: var(--fs-sm); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.tcard__meta { font-size: var(--fs-xs); color: var(--l-text-dim); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }

.trash__confirm { font-size: var(--fs-sm); color: var(--l-text-dim); }
.trash__confirm b { color: var(--l-danger); }
</style>
