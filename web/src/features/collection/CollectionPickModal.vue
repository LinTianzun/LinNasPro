<script setup lang="ts">
// 「加入合集」选择器:列出当前账号的合集,点击即把传入的 vpaths 加入;也可新建合集并加入。
import { ref, watch } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnField from '@/components/ui/LnField.vue'
import LnModal from '@/components/ui/LnModal.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import { useCollectionStore } from '@/stores/collection'
import { toast } from '@/stores/toast'

const props = defineProps<{ open: boolean; vpaths: string[] }>()
const emit = defineEmits<{ 'update:open': [v: boolean] }>()

const store = useCollectionStore()
const newName = ref('')
const busy = ref(false)

watch(
  () => props.open,
  (v) => {
    if (v && !store.items.length) void store.load()
  },
  { immediate: true },
)

function close() {
  emit('update:open', false)
}

async function pick(id: string) {
  if (busy.value || props.vpaths.length === 0) return
  busy.value = true
  try {
    await store.addEntries(id, props.vpaths)
    toast(`已加入 ${props.vpaths.length} 项`, 'ok')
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
    const c = await store.create(name)
    await store.addEntries(c.id, props.vpaths)
    toast(`已创建合集并加入 ${props.vpaths.length} 项`, 'ok')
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
  <LnModal :model-value="open" title="加入合集" width="400px" @update:model-value="emit('update:open', $event)">
    <div class="pick">
      <div class="pick__new">
        <LnField label="新建合集并加入">
          <div class="pick__row">
            <LnInput v-model="newName" placeholder="合集名称" @enter="createAndAdd" />
            <LnBtn variant="primary" :loading="busy" :disabled="!newName.trim()" @click="createAndAdd">创建</LnBtn>
          </div>
        </LnField>
      </div>
      <div class="pick__label">或选择已有合集</div>
      <div v-if="store.items.length === 0 && !store.loading" class="pick__empty">
        <LnEmptyState icon="folder" title="还没有合集" hint="在上方输入名称创建第一个" />
      </div>
      <button
        v-for="c in store.items"
        :key="c.id"
        class="pick__item"
        type="button"
        :disabled="busy"
        @click="pick(c.id)"
      >
        <span class="pick__ic"><LnIcon name="folder" :size="16" /></span>
        <span class="pick__name">{{ c.name }}</span>
        <span class="pick__count">{{ c.entries?.length ?? 0 }} 项</span>
      </button>
    </div>
  </LnModal>
</template>

<style scoped>
.pick { display: flex; flex-direction: column; gap: var(--sp-3); }
.pick__row { display: flex; gap: var(--sp-2); }
.pick__row :deep(.ln-input) { flex: 1; }
.pick__label { font-size: var(--fs-caption); color: var(--l-text-dim); }
.pick__empty { padding: var(--sp-4) 0; }
.pick__item { display: flex; align-items: center; gap: var(--sp-2); padding: var(--sp-2) var(--sp-3); border-radius: var(--radius-md); background: var(--l-surface-high); text-align: left; transition: background var(--dur-fast) var(--ease); }
.pick__item:hover:not(:disabled) { background: var(--l-surface); background: color-mix(in srgb, var(--l-primary) 12%, var(--l-surface)); }
.pick__item:disabled { opacity: 0.6; }
.pick__ic { color: var(--l-primary); display: inline-flex; }
.pick__name { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: var(--fs-sm); }
.pick__count { font-size: var(--fs-xs); color: var(--l-text-dim); flex: none; }
</style>
