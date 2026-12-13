<script setup lang="ts">
// 活跃会话弹窗:查看与吊销(自己的会话标“当前”)。
import { watch, ref } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnModal from '@/components/ui/LnModal.vue'
import { sessionsList, sessionRevoke, type SessionItem } from '@/api/modules/admin'
import { toast } from '@/stores/toast'
import { fmtTime } from '@/lib/format'

const props = defineProps<{ open: boolean }>()
const emit = defineEmits<{ 'update:open': [v: boolean] }>()

const items = ref<SessionItem[]>([])

watch(
  () => props.open,
  async (open) => {
    if (!open) return
    await load()
  },
)

async function load() {
  try {
    items.value = (await sessionsList()).sessions
  } catch (e) {
    toast(e instanceof Error ? e.message : '读取会话失败', 'err')
  }
}

async function revoke(s: SessionItem) {
  try {
    await sessionRevoke(s.id)
    toast(`已吊销 ${s.username}@${s.ip} 的会话`, 'ok')
    await load()
  } catch (e) {
    toast(e instanceof Error ? e.message : '吊销失败', 'err')
  }
}
</script>

<template>
  <LnModal :model-value="open" title="活跃会话" width="520px" @update:model-value="emit('update:open', $event)">
    <div class="ss__list">
      <div v-for="s in items" :key="s.id" class="ss__row">
        <span class="ss__main">
          <span class="ss__name">{{ s.username }} <span class="ss__role">{{ s.role }}</span><span v-if="s.current" class="ss__cur">当前</span></span>
          <span class="ss__meta">{{ s.ip }} · 登录 {{ fmtTime(s.created) }} · 最近 {{ fmtTime(s.lastSeen) }} · {{ s.id }}</span>
        </span>
        <LnBtn v-if="!s.current" variant="danger" size="sm" @click="revoke(s)">吊销</LnBtn>
      </div>
      <p v-if="items.length === 0" class="ss__dim">没有活跃会话</p>
    </div>
    <template #footer>
      <LnBtn variant="tonal" size="sm" @click="load">刷新</LnBtn>
      <LnBtn variant="primary" size="sm" @click="emit('update:open', false)">关闭</LnBtn>
    </template>
  </LnModal>
</template>

<style scoped>
.ss__list { display: flex; flex-direction: column; gap: 2px; }
.ss__row {
  display: flex;
  align-items: center;
  gap: var(--sp-3);
  min-height: var(--touch-target);
  padding: var(--sp-1) var(--sp-2);
  border-radius: var(--radius-md);
}
.ss__row:hover { background: var(--l-surface-high); }
.ss__main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 2px; }
.ss__name { font-size: var(--fs-md); display: flex; align-items: center; gap: var(--sp-2); }
.ss__role {
  font-size: var(--fs-xs);
  color: var(--l-on-primary);
  background: var(--l-primary);
  border-radius: var(--radius-pill);
  padding: 0 8px;
}
.ss__cur {
  font-size: var(--fs-xs);
  color: var(--l-success);
  border: var(--stroke) solid var(--l-success);
  border-radius: var(--radius-pill);
  padding: 0 8px;
}
.ss__meta { font-size: var(--fs-caption); color: var(--l-text-dim); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.ss__dim { font-size: var(--fs-sm); color: var(--l-text-dim); padding: var(--sp-3); }
</style>
