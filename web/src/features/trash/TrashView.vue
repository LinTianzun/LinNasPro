<script setup lang="ts">
// 回收站:按库查看、缩略图网格、恢复 / 彻底删除 / 清空。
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

const app = useAppStore()

const lib = ref('')
const items = ref<TrashItem[]>([])
const loading = ref(false)
const thumbFailed = ref(new Set<string>())
const confirmOpen = ref<'' | 'delete' | 'empty'>('')
const confirmItem = ref<TrashItem | null>(null)

async function load() {
  loading.value = true
  try {
    // 逐库拉取后合并(lib 为空时服务端返回全部?契约:listTrash(lib) 空=全部)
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
const libName = (id: string) => app.libs.find((l) => l.id === id)?.name ?? id
</script>

<template>
  <div class="trash">
    <div class="trash__head">
      <div class="trash__info">
        <span>{{ items.length }} 项 · {{ fmtSize(totalSize) }}</span>
        <span class="trash__dim">回收站按设置的保留天数自动清理;彻底删除不可恢复</span>
      </div>
      <div class="trash__tools">
        <LnSelect v-model="lib" class="trash__select" :options="libOptions" @change="load()" />
        <LnBtn variant="danger" size="sm" icon="trash" :disabled="items.length === 0" @click="confirmOpen = 'empty'; confirmItem = null">
          清空回收站
        </LnBtn>
      </div>
    </div>

    <LnSpinner v-if="loading" class="trash__loading" />
    <LnEmptyState v-else-if="items.length === 0" icon="trash" title="回收站是空的" hint="删除的文件会先进入所在存储库的回收站" />

    <div v-else class="trash__grid">
      <div v-for="it in items" :key="`${it.libId}/${it.id}`" class="tcard">
        <div class="tcard__thumb">
          <img v-if="thumbable(it)" :src="trashThumbUrl(it.id, it.libId)" loading="lazy" alt="" @error="thumbFailed.add(it.id)">
          <LnIcon v-else :name="it.isDir ? 'folder' : 'file'" :size="30" />
        </div>
        <div class="tcard__label">
          <span class="tcard__name" :title="it.origPath">{{ it.name }}</span>
          <span class="tcard__meta">{{ libName(it.libId) }} · {{ fmtSize(it.size) }} · {{ fmtTime(it.trashedAt) }}</span>
        </div>
        <div class="tcard__ops">
          <LnBtn variant="tonal" size="sm" icon="refresh" @click="restore(it)">恢复</LnBtn>
          <LnBtn variant="danger" size="sm" icon="trash" @click="confirmOpen = 'delete'; confirmItem = it">彻底删除</LnBtn>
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
.trash {
  display: flex;
  flex-direction: column;
  gap: var(--sp-3);
}
.trash__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-3);
  flex-wrap: wrap;
}
.trash__info {
  display: flex;
  flex-direction: column;
  gap: 2px;
  font-size: var(--fs-sm);
}
.trash__dim { font-size: var(--fs-caption); color: var(--l-text-dim); }
.trash__tools { display: flex; align-items: center; gap: var(--sp-2); }
.trash__select {
  min-height: 34px;
  padding: 0 var(--sp-2);
  background: var(--l-surface-high);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  color: var(--l-text);
  font-size: var(--fs-sm);
}
.trash__loading { align-self: center; margin: var(--sp-8) 0; }

.trash__grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(190px, 1fr));
  gap: var(--sp-3);
}
.tcard {
  display: flex;
  flex-direction: column;
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  overflow: hidden;
}
.tcard__thumb {
  aspect-ratio: 16 / 10;
  display: flex;
  align-items: center;
  justify-content: center;
  background: var(--l-surface-high);
  color: var(--l-text-dim);
}
.tcard__thumb img { width: 100%; height: 100%; object-fit: cover; }
.tcard__label {
  padding: var(--sp-2);
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.tcard__name {
  font-size: var(--fs-sm);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.tcard__meta {
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.tcard__ops {
  display: flex;
  gap: var(--sp-2);
  padding: 0 var(--sp-2) var(--sp-3);
}
.trash__confirm {
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
}
.trash__confirm b { color: var(--l-danger); }
</style>
