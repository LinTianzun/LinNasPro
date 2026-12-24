<script setup lang="ts">
// 锁屏罩层:手动「锁定屏幕」后全屏遮蔽,输入密码 / 访问口令解锁。
import { ref } from 'vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnField from '@/components/ui/LnField.vue'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const pw = ref('')
const busy = ref(false)
const err = ref('')

async function submit() {
  if (!pw.value || busy.value) return
  busy.value = true
  err.value = ''
  try {
    await auth.unlock(pw.value)
    pw.value = ''
  } catch (e) {
    err.value = e instanceof Error ? e.message : '解锁失败'
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <Teleport to="body">
    <div class="lock">
      <div class="lock__card">
        <div class="lock__ic"><LnIcon name="lock" :size="30" /></div>
        <h1 class="lock__title">已锁定</h1>
        <p class="lock__hint">{{ auth.multiUser ? `账号 ${auth.username} 已锁定,请输入密码解锁` : '请输入访问口令解锁' }}</p>
        <form class="lock__form" @submit.prevent="submit">
          <LnField :label="auth.multiUser ? '密码' : '访问口令'">
            <LnInput v-model="pw" type="password" :placeholder="auth.multiUser ? '输入密码' : '输入访问口令'" @enter="submit" />
          </LnField>
          <p v-if="err" class="lock__err">{{ err }}</p>
          <LnBtn variant="primary" block :loading="busy" @click="submit">解锁</LnBtn>
        </form>
      </div>
    </div>
  </Teleport>
</template>

<style scoped>
.lock {
  position: fixed;
  inset: 0;
  z-index: 1500;
  display: flex;
  align-items: center;
  justify-content: center;
  background: var(--l-ink); /* fallback: color-mix 不支持时 */
  background: var(--l-ink);  background: color-mix(in srgb, var(--l-ink) 88%, black);
  backdrop-filter: blur(6px);
  padding: var(--sp-4);
}
.lock__card {
  width: min(360px, 100%);
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-xl);
  padding: var(--sp-6);
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: var(--sp-2);
  text-align: center;
}
.lock__ic {
  width: 64px;
  height: 64px;
  display: flex;
  align-items: center;
  justify-content: center;
  border-radius: 50%;
  background: var(--l-surface-high);
  color: var(--l-primary);
  margin-bottom: var(--sp-1);
}
.lock__title { font-size: var(--fs-xl); }
.lock__hint {
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
  margin-bottom: var(--sp-2);
}
.lock__form {
  width: 100%;
  display: flex;
  flex-direction: column;
  gap: var(--sp-3);
  text-align: left;
}
.lock__err {
  font-size: var(--fs-sm);
  color: var(--l-danger);
}
</style>
