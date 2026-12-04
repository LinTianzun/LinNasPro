<script setup lang="ts">
// 「加入收藏夹」选择器:列出当前账号的收藏夹,点击即把传入的 vpaths 加入;也可新建收藏夹并加入。
import { ref, watch } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnField from '@/components/ui/LnField.vue'
import LnModal from '@/components/ui/LnModal.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import { useFavFolderStore } from '@/stores/favfolder'
import { toast } from '@/stores/toast'

const props = defineProps<{ open: boolean; vpaths: string[] }>()
const emit = defineEmits<{ 'update:open': [v: boolean] }>()

const store = useFavFolderStore()
const newName = ref('')
const busy = ref(false)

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
  busy.value = true
  try {
    await store.addEntries(id, props.vpaths)
    toast(`已加入收藏夹(${props.vpaths.length} 项)`, 'ok')
    close()
  } catch (e) {
    toast(e instanceof Error ? e.message : '加入失败', 'err')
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
    await store.addEntries(f.id, props.vpaths)
    toast(`已创建收藏夹「${f.name}」并加入 ${props.vpaths.length} 项`, 'ok')
    newName.value = ''
    close()
  } catch (e) {
    toast(e instanceof Error ? e.message : '操作失败', 'err')
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <LnModal :model-value="open" title="加入收藏夹" width="420px" @update:model-value="(v: boolean) => emit('update:open', v)">
    <div class="fpick" data-testid="favfolder-pick">
      <p class="fpick__lead">已选 {{ vpaths.length }} 项,选择要放入的收藏夹:</p>
      <div class="fpick__new">
        <LnField label="新建收藏夹">
          <LnInput v-model="newName" data-testid="favfolder-new-name" :maxlength="100" placeholder="例如:旅行照片" @keyup.enter="createAndAdd" />
        </LnField>
        <LnBtn variant="primary" size="sm" :disabled="!newName.trim() || busy" data-testid="favfolder-new-ok" @click="createAndAdd">
          新建并加入
        </LnBtn>
      </div>
      <div class="fpick__list">
        <button
          v-for="f in store.items"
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
      <LnEmptyState v-if="!store.items.length" icon="star" title="还没有收藏夹" hint="在上方输入名称新建一个" />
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
