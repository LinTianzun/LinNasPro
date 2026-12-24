<script setup lang="ts">
// 修改自己的密码。mustChangePassword 为 true 时(Wizard 之后/默认 admin)会由 AppLayout 自动打开。
import { ref, watch } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnModal from '@/components/ui/LnModal.vue'
import LnField from '@/components/ui/LnField.vue'
import LnInput from '@/components/ui/LnInput.vue'
import { useAuthStore } from '@/stores/auth'
import { toast } from '@/stores/toast'

const props = defineProps<{ open: boolean; forced?: boolean }>()
const emit = defineEmits<{ 'update:open': [v: boolean] }>()

const auth = useAuthStore()
const oldPw = ref('')
const newPw = ref('')
const confirmPw = ref('')
const busy = ref(false)
const err = ref('')

watch(
  () => props.open,
  (open) => {
    if (open) {
      oldPw.value = ''
      newPw.value = ''
      confirmPw.value = ''
      err.value = ''
    }
  },
)

async function submit() {
  if (busy.value) return
  err.value = ''
  if (!oldPw.value) {
    err.value = '请输入原密码'
    return
  }
  if (newPw.value.length < 4) {
    err.value = '新密码至少 4 位'
    return
  }
  if (newPw.value === oldPw.value) {
    err.value = '新密码不能与原密码相同'
    return
  }
  if (newPw.value !== confirmPw.value) {
    err.value = '两次输入的新密码不一致'
    return
  }
  busy.value = true
  try {
    await auth.changePassword(oldPw.value, newPw.value)
    toast('密码已修改', 'ok')
    emit('update:open', false)
  } catch (e) {
    err.value = e instanceof Error ? e.message : '修改失败'
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <LnModal :model-value="open" :title="forced ? '请修改默认密码' : '修改密码'" width="420px" @update:model-value="emit('update:open', $event)">
    <p v-if="forced" class="pw__hint">
      当前账号仍在使用默认密码，为保护数据安全，请立即设置一个新密码。
    </p>
    <div class="pw__form">
      <LnField label="原密码">
        <LnInput v-model="oldPw" type="password" placeholder="当前密码" @enter="submit" />
      </LnField>
      <LnField label="新密码">
        <LnInput v-model="newPw" type="password" placeholder="至少 4 位" @enter="submit" />
      </LnField>
      <LnField label="确认新密码">
        <LnInput v-model="confirmPw" type="password" placeholder="再输入一次" @enter="submit" />
      </LnField>
      <p v-if="err" class="pw__err">{{ err }}</p>
    </div>
    <template #footer>
      <LnBtn v-if="!forced" variant="tonal" size="sm" @click="emit('update:open', false)">取消</LnBtn>
      <LnBtn variant="primary" size="sm" :loading="busy" @click="submit">保存</LnBtn>
    </template>
  </LnModal>
</template>

<style scoped>
.pw__hint {
  font-size: var(--fs-sm);
  color: var(--l-amber);
  background: var(--l-amber); /* fallback: color-mix 不支持时 */
  background: var(--l-amber);  background: color-mix(in srgb, var(--l-amber) 12%, transparent);
  border: 1px solid var(--l-amber); /* fallback: color-mix 不支持时 */
  border: var(--stroke);  border: var(--stroke) solid color-mix(in srgb, var(--l-amber) 40%, transparent);
  border-radius: var(--radius-md);
  padding: var(--sp-2) var(--sp-3);
  margin-bottom: var(--sp-3);
}
.pw__form { display: flex; flex-direction: column; gap: var(--sp-3); }
.pw__err { color: var(--l-danger); font-size: var(--fs-sm); }
</style>
