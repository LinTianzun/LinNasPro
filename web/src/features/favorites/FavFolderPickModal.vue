<script setup lang="ts">
// 「加入收藏夹」选择器:列出当前账号的收藏夹,点击即把传入的 vpaths 加入;也可新建收藏夹并加入。
import { computed, ref, watch } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnField from '@/components/ui/LnField.vue'
import LnModal from '@/components/ui/LnModal.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import { useFavFolderStore } from '@/stores/favfolder'
import { toast } from '@/stores/toast'

const props = defineProps<{ open: boolean; vpaths: string[]; mode?: 'add' | 'move'; fromId?: string }>()
const emit = defineEmits<{ 'update:open': [v: boolean]; done: [] }>()

const store = useFavFolderStore()
const newName = ref('')
const busy = ref(false)
const isMove = computed(() => props.mode === 'move')
/** 移入模式下排除当前收藏夹(不能移进自己)。 */
const targets = computed(() => (isMove.value ? store.items.filter((f) => f.id !== props.fromId) : store.items))

watch(
  () => props.open,
  (v) => {
    if (v) void store.load()
  },
)

function close() {
  emit('update:open', false)
}

async function pick(id: string) {
  if (busy.value || props.vpaths.length === 0) return
  if (isMove.value && (!props.fromId || id === props.fromId)) return
  busy.value = true
  try {
    const n = props.vpaths.length
    if (isMove.value) {
      const targetName = store.items.find((f) => f.id === id)?.name || '目标收藏夹'
      await store.moveEntries(props.fromId!, id, props.vpaths)
      toast(`已移入「${targetName}」(${n} 项)`, 'ok')
    } else {
      await store.addEntries(id, props.vpaths)
      toast(`已加入收藏夹(${n} 项)`, 'ok')
    }
    emit('done')
    close()
  } catch (e) {
    toast(e instanceof Error ? e.message : isMove.value ? '移入失败' : '加入失败', 'err')
  } finally {
    busy.value = false
  }
}

async function createAndAdd() {
  const name = newName.value.trim()
  if (!name || busy.value || props.vpaths.length === 0) return
  busy.value = true
  try {
    const f = await store.create(name)
    const n = props.vpaths.length
    if (isMove.value) {
      if (!props.fromId) return
      try {
        await store.moveEntries(props.fromId, f.id, props.vpaths)
      } catch (e) {
        // 移动失败时把刚建的空收藏夹回滚,避免留下空壳。
        await store.remove(f.id).catch(() => {})
        throw e
      }
      toast(`已新建收藏夹「${f.name}」并移入 ${n} 项`, 'ok')
    } else {
      await store.addEntries(f.id, props.vpaths)
      toast(`已创建收藏夹「${f.name}」并加入 ${n} 项`, 'ok')
    }
    newName.value = ''
    emit('done')
    close()
  } catch (e) {
    toast(e instanceof Error ? e.message : '操作失败', 'err')
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <LnModal :model-value="open" :title="isMove ? '移入收藏夹' : '加入收藏夹'" width="420px" @update:model-value="(v: boolean) => emit('update:open', v)">
    <div class="fpick" data-testid="favfolder-pick">
      <p class="fpick__lead">{{ isMove ? `已选 ${vpaths.length} 项,选择要移入的收藏夹(会从当前收藏夹移除):` : `已选 ${vpaths.length} 项,选择要放入的收藏夹:` }}</p>
      <div class="fpick__new">
        <LnField label="新建收藏夹">
          <LnInput v-model="newName" data-testid="favfolder-new-name" :maxlength="100" placeholder="例如:旅行照片" @keyup.enter="createAndAdd" />
        </LnField>
        <LnBtn variant="primary" size="sm" :disabled="!newName.trim() || busy" data-testid="favfolder-new-ok" @click="createAndAdd">
          新建并{{ isMove ? '移入' : '加入' }}
        </LnBtn>
      </div>
      <div class="fpick__list">
        <button
          v-for="f in targets"
          :key="f.id"
          class="fpick__item"
          type="button"
          :data-testid="`favfolder-pick-${f.id}`"
          :disabled="busy"
          @click="pick(f.id)"
        >
          <LnIcon name="star" :size="15" />
          <span class="fpick__nm">{{ f.name }}</span>
          <span class="fpick__ct">{{ f.entries.length }} 项</span>
        </button>
      </div>
      <LnEmptyState v-if="!targets.length" icon="star" :title="isMove ? '没有其它收藏夹' : '还没有收藏夹'" :hint="isMove ? '可在上方新建一个收藏夹并移入' : '在上方输入名称新建一个'" />
    </div>
  </LnModal>
</template>

<style scoped>
.fpick { display: flex; flex-direction: column; gap: var(--sp-3); }
.fpick__lead { font-size: var(--fs-sm); color: var(--l-text-dim); }
.fpick__new { display: flex; align-items: flex-end; gap: var(--sp-2); }
.fpick__new :deep(.ln-field) { flex: 1 1 auto; }
.fpick__list { display: flex; flex-direction: column; gap: 2px; max-height: 260px; overflow: auto; }
.fpick__item {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  padding: 9px 10px;
  border-radius: var(--radius-sm);
  color: var(--l-text);
  text-align: left;
  transition: background-color var(--dur-fast) var(--ease);
}
.fpick__item:hover { background: var(--l-surface-high); }
.fpick__nm { flex: 1 1 auto; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.fpick__ct { font-size: var(--fs-caption); color: var(--l-text-dim); }
</style>
