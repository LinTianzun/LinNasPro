<script setup lang="ts">
// 登录页:多用户 = 账号+密码;单用户 = 访问口令。
// 支持 ?redirect= 登录后回跳、?reason=expired 会话过期提示。
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnField from '@/components/ui/LnField.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import { useAuthStore } from '@/stores/auth'
import { useAppStore } from '@/stores/app'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const app = useAppStore()

const username = ref('')
const password = ref('')
const busy = ref(false)

// spotlight:把鼠标位置写进 CSS 变量,纯 CSS 渲染(不触发布局)
function onSpot(e: MouseEvent) {
  const el = e.currentTarget as HTMLElement
  const r = el.getBoundingClientRect()
  el.style.setProperty('--mx', `${e.clientX - r.left}px`)
  el.style.setProperty('--my', `${e.clientY - r.top}px`)
}
function onSpotLeave(e: MouseEvent) {
  const el = e.currentTarget as HTMLElement
  el.style.removeProperty('--mx')
  el.style.removeProperty('--my')
}
const err = ref('')

const reason = computed(() => (route.query.reason as string) ?? '')
const expired = computed(() => reason.value === 'expired')
// 认知:multiUser 初始未知 → 默认展示账号输入,探测到单用户后隐藏
const multiUser = ref(true)
// 首次启动:仍在使用默认 admin/admin 时给出提示
const defaultAdmin = ref(false)
const setupNeeded = ref(false)

onMounted(async () => {
  void app.refreshHealth()
  try {
    const st = await import('@/api/modules/system').then((m) => m.authStatus())
    multiUser.value = st.multiUser
  } catch {
    // 服务不可达也允许尝试提交(给出网络错误提示)
  }
  try {
    const ss = await import('@/api/modules/system').then((m) => m.setupStatus())
    defaultAdmin.value = ss.defaultAdmin
    setupNeeded.value = ss.needsSetup
    if (ss.defaultAdmin) username.value = 'admin'
  } catch {
    // 忽略:旧服务端没有该接口
  }
})

async function submit() {
  if (busy.value) return
  err.value = ''
  busy.value = true
  try {
    await auth.doLogin(username.value.trim(), password.value)
    if (auth.setupNeeded && auth.isAdmin) {
      router.replace('/setup')
      return
    }
    const redirect = (route.query.redirect as string) ?? '/overview'
    router.replace(redirect)
  } catch (e) {
    err.value = e instanceof Error ? e.message : '登录失败'
    password.value = ''
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <div class="login mesh-bg">
    <div class="login__card spot" @mousemove="onSpot" @mouseleave="onSpotLeave">
      <div class="login__brand">
        <span class="login__led ln-breathe" />
        <span class="login__name">{{ app.serverName }}</span>
      </div>
      <p class="login__sub">局域网本地云盘 · LinNasPro Web</p>

      <p v-if="expired" class="login__notice">登录已过期,请重新登录</p>
      <p v-if="defaultAdmin" class="login__notice">
        首次使用:默认账号 <b>admin</b>,密码 <b>admin</b>。登录后请立即修改密码。
        <template v-if="setupNeeded"> 系统会带你完成「选库 → 设账号 → 连手机」三步设置。</template>
      </p>

      <form class="login__form" @submit.prevent="submit">
        <LnField v-if="multiUser" label="用户名">
          <LnInput v-model="username" placeholder="输入用户名" :auto-focus="true" @enter="submit" />
        </LnField>
        <LnField :label="multiUser ? '密码' : '访问口令'">
          <LnInput v-model="password" type="password" :placeholder="multiUser ? '输入密码' : '输入访问口令'" @enter="submit" />
        </LnField>

        <p v-if="err" class="login__err">
          <LnIcon name="info" :size="14" />
          {{ err }}
        </p>

        <LnBtn variant="primary" block :loading="busy" @click="submit">
          <span class="login__go">{{ multiUser ? '登录' : '进入' }}</span>
        </LnBtn>
      </form>

      <p class="login__meta">
        <template v-if="app.conn === 'ok'">已连接 {{ app.serverName }}<template v-if="app.version"> · v{{ app.version }}</template></template>
        <template v-else-if="app.conn === 'down'">服务不可达,请确认服务端已启动</template>
        <template v-else>正在连接服务…</template>
      </p>
    </div>
  </div>
</template>

<style scoped>
.login {
  min-height: 100vh;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: var(--sp-4);
  background: var(--l-ink);
}
.login__card {
  width: min(380px, 100%);
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-color: var(--l-outline);
  border-color: var(--l-primary);  border-color: color-mix(in srgb, var(--l-primary) 30%, var(--l-outline));
  border-radius: var(--radius-xl);
  padding: var(--sp-6);
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
  box-shadow: var(--sh-2);
}
.login__card > * { position: relative; z-index: 1; }
.login__brand {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
}
.login__led {
  width: 12px;
  height: 12px;
  border-radius: 50%;
  background: var(--l-primary);
}
.login__name {
  font-size: var(--fs-2xl);
  font-weight: 700;
}
.login__sub {
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
  margin-bottom: var(--sp-3);
}
.login__notice {
  font-size: var(--fs-sm);
  color: var(--l-amber);
  background: var(--l-amber); /* fallback: color-mix 不支持时 */
  background: var(--l-amber);  background: color-mix(in srgb, var(--l-amber) 12%, transparent);
  border: 1px solid var(--l-amber); /* fallback: color-mix 不支持时 */
  border: var(--stroke);  border: var(--stroke) solid color-mix(in srgb, var(--l-amber) 45%, transparent);
  border-radius: var(--radius-md);
  padding: var(--sp-2) var(--sp-3);
}
.login__form {
  display: flex;
  flex-direction: column;
  gap: var(--sp-3);
}
.login__err {
  display: inline-flex;
  align-items: center;
  gap: var(--sp-1);
  font-size: var(--fs-sm);
  color: var(--l-danger);
}
.login__meta {
  margin-top: var(--sp-3);
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
  text-align: center;
}
/* 中文两字按钮用字距做视觉平衡,而不是往文本里塞空格(读屏与 getByRole 都读不到空格) */
.login__go { letter-spacing: 0.32em; padding-left: 0.32em; }
</style>
