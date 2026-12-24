<script setup lang="ts">
// 首次启动向导:选库 → 设账号 → 连手机。全部复用既有接口,完成后标记 setup.json。
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnCard from '@/components/ui/LnCard.vue'
import LnField from '@/components/ui/LnField.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnInput from '@/components/ui/LnInput.vue'
import { addLib, setupStatus, type SetupStatus } from '@/api/modules/system'
import { pairInfo, type PairInfo } from '@/api/modules/admin'
import { useAppStore } from '@/stores/app'
import { useAuthStore } from '@/stores/auth'
import { toast } from '@/stores/toast'
import { useSetupSkip } from './useSetupSkip'

const router = useRouter()
const app = useAppStore()
const auth = useAuthStore()
// 「稍后再说」:成功才跳概览页,失败留在向导页并提示(接线在 useSetupSkip)。
const { skipping, skipErr, skip } = useSetupSkip()

const status = ref<SetupStatus | null>(null)
const loading = ref(true)
const finishing = ref(false)

// 选库
const libPath = ref('')
const libName = ref('')
const addingLib = ref(false)

// 设账号
const oldPw = ref('')
const newPw = ref('')
const confirmPw = ref('')
const savingPw = ref(false)
const pwErr = ref('')

// 连手机
const pair = ref<PairInfo | null>(null)

const libraryDone = computed(() => status.value?.steps.library.done ?? false)
const accountDone = computed(() => status.value?.steps.account.done ?? false)
const phoneDone = computed(() => status.value?.steps.phone.done ?? false)
// 带短时效配对码的二维码(需已登录;首启向导阶段服务端处于开放模式,可直接签发)。
const qrUrl = computed(() => (pair.value ? '/api/pair/qr/connect' : ''))

async function load() {
  loading.value = true
  try {
    status.value = await setupStatus()
  } catch (e) {
    toast(e instanceof Error ? e.message : '读取向导状态失败', 'err')
  } finally {
    loading.value = false
  }
}

onMounted(async () => {
  await load()
  try {
    pair.value = await pairInfo()
  } catch {
    /* 非管理员或服务异常时不影响其它步骤 */
  }
})

async function onAddLib() {
  const p = libPath.value.trim()
  if (!p) {
    toast('请填写存储库路径,例如 D:\\Media', 'err')
    return
  }
  addingLib.value = true
  try {
    await addLib(libName.value.trim() || '我的存储库', p)
    toast('存储库已添加', 'ok')
    libPath.value = ''
    libName.value = ''
    await app.refreshLibs()
    await load()
  } catch (e) {
    toast(e instanceof Error ? e.message : '添加失败', 'err')
  } finally {
    addingLib.value = false
  }
}

async function onChangePw() {
  pwErr.value = ''
  if (!oldPw.value) {
    pwErr.value = '请输入当前密码'
    return
  }
  if (newPw.value.length < 4) {
    pwErr.value = '新密码至少 4 位'
    return
  }
  if (newPw.value !== confirmPw.value) {
    pwErr.value = '两次输入的新密码不一致'
    return
  }
  savingPw.value = true
  try {
    await auth.changePassword(oldPw.value, newPw.value)
    toast('密码已修改', 'ok')
    oldPw.value = ''
    newPw.value = ''
    confirmPw.value = ''
    await load()
  } catch (e) {
    pwErr.value = e instanceof Error ? e.message : '修改失败'
  } finally {
    savingPw.value = false
  }
}

async function finish() {
  if (!libraryDone.value || !accountDone.value) {
    toast('请先完成前两步', 'err')
    return
  }
  finishing.value = true
  try {
    await auth.completeSetup()
    toast('设置完成,开始使用吧', 'ok')
    router.replace('/overview')
  } catch (e) {
    toast(e instanceof Error ? e.message : '保存失败', 'err')
  } finally {
    finishing.value = false
  }
}

</script>

<template>
  <div class="setup">
    <header class="setup__head">
      <h1 class="setup__h1">欢迎使用 LinNasPro</h1>
      <p class="setup__sub">三步完成初始化:选择存储库、设置管理员密码、连接手机。</p>
    </header>

    <p v-if="!auth.isAdmin" class="setup__warn">
      当前账号不是管理员,请使用管理员账号登录后完成初始化。
    </p>

    <div v-else class="setup__steps">
      <!-- 1. 选库 -->
      <LnCard class="setup__card" :class="{ 'setup__card--done': libraryDone }">
        <div class="setup__card-head">
          <span class="setup__num" :class="{ 'setup__num--done': libraryDone }">
            <LnIcon v-if="libraryDone" name="check" :size="14" />
            <template v-else>1</template>
          </span>
          <div>
            <h3 class="setup__title">选择存储库</h3>
            <p class="setup__desc">把要共享的硬盘或文件夹加入 LinNasPro。</p>
          </div>
        </div>

        <div v-if="app.libs.length > 0" class="setup__libs">
          <div v-for="l in app.libs" :key="l.id" class="setup__lib">
            <LnIcon name="drive" :size="15" />
            <span class="setup__lib-name">{{ l.name }}</span>
            <span class="setup__lib-path">{{ l.path }}</span>
          </div>
        </div>

        <div v-if="!libraryDone || app.libs.length === 0" class="setup__form">
          <LnField label="存储库路径">
            <LnInput v-model="libPath" placeholder="例如 D:\\Media 或 E:\\照片" @enter="onAddLib" />
          </LnField>
          <LnField label="名称(可选)">
            <LnInput v-model="libName" placeholder="我的存储库" @enter="onAddLib" />
          </LnField>
          <div class="setup__actions">
            <LnBtn variant="primary" size="sm" :loading="addingLib" @click="onAddLib">添加存储库</LnBtn>
          </div>
        </div>
      </LnCard>

      <!-- 2. 设账号 -->
      <LnCard class="setup__card" :class="{ 'setup__card--done': accountDone }">
        <div class="setup__card-head">
          <span class="setup__num" :class="{ 'setup__num--done': accountDone }">
            <LnIcon v-if="accountDone" name="check" :size="14" />
            <template v-else>2</template>
          </span>
          <div>
            <h3 class="setup__title">设置管理员密码</h3>
            <p class="setup__desc">默认账号 admin / admin,请立即修改以免被他人登录。</p>
          </div>
        </div>

        <p v-if="accountDone" class="setup__ok">密码已修改,继续下一步即可。</p>

        <div v-else class="setup__form">
          <LnField label="当前密码">
            <LnInput v-model="oldPw" type="password" placeholder="默认 admin" @enter="onChangePw" />
          </LnField>
          <LnField label="新密码">
            <LnInput v-model="newPw" type="password" placeholder="至少 4 位" @enter="onChangePw" />
          </LnField>
          <LnField label="确认新密码">
            <LnInput v-model="confirmPw" type="password" placeholder="再输入一次" @enter="onChangePw" />
          </LnField>
          <p v-if="pwErr" class="setup__err">{{ pwErr }}</p>
          <div class="setup__actions">
            <LnBtn variant="primary" size="sm" :loading="savingPw" @click="onChangePw">保存新密码</LnBtn>
          </div>
        </div>
      </LnCard>

      <!-- 3. 连手机 -->
      <LnCard class="setup__card" :class="{ 'setup__card--done': phoneDone }">
        <div class="setup__card-head">
          <span class="setup__num" :class="{ 'setup__num--done': phoneDone }">
            <LnIcon v-if="phoneDone" name="check" :size="14" />
            <template v-else>3</template>
          </span>
          <div>
            <h3 class="setup__title">连接手机</h3>
            <p class="setup__desc">手机与电脑连同一个 WiFi,用 App 扫码即可。</p>
          </div>
        </div>

        <div class="setup__phone">
          <div class="setup__qr">
            <img decoding="async" v-if="qrUrl" :src="qrUrl" alt="配对二维码" @error="($event.target as HTMLImageElement).style.display = 'none'">
          </div>
          <div class="setup__phone-side">
            <ol class="setup__tips">
              <li>安装 LinNasPro Android App</li>
              <li>打开 App 选择「扫一扫」</li>
              <li>对准左侧二维码完成配对</li>
            </ol>
            <div v-if="pair" class="setup__urls">
              <span v-for="u in pair.urls" :key="u" class="setup__url">{{ u }}</span>
            </div>
            <p v-if="phoneDone" class="setup__ok">已检测到手机连接。</p>
            <p v-else class="setup__desc">暂时没有手机也可以稍后在「手机连接」页完成。</p>
          </div>
        </div>
      </LnCard>
    </div>

    <div v-if="auth.isAdmin" class="setup__footer-wrap">
      <p v-if="skipErr" class="setup__err">{{ skipErr }}</p>
      <div class="setup__footer">
        <LnBtn variant="tonal" size="sm" :loading="skipping" @click="skip">稍后再说</LnBtn>
        <LnBtn variant="primary" size="sm" :loading="finishing" @click="finish">完成向导</LnBtn>
      </div>
    </div>
  </div>
</template>

<style scoped>
.setup { display: flex; flex-direction: column; gap: var(--sp-4); max-width: 720px; margin: 0 auto; }
.setup__head { display: flex; flex-direction: column; gap: 4px; }
.setup__h1 { font-size: var(--fs-2xl); font-weight: 700; letter-spacing: -0.01em; }
.setup__sub { font-size: var(--fs-sm); color: var(--l-text-dim); }
.setup__warn {
  font-size: var(--fs-sm);
  color: var(--l-amber);
  background: var(--l-amber); /* fallback: color-mix 不支持时 */
  background: var(--l-amber);  background: color-mix(in srgb, var(--l-amber) 12%, transparent);
  border: 1px solid var(--l-amber); /* fallback: color-mix 不支持时 */
  border: var(--stroke);  border: var(--stroke) solid color-mix(in srgb, var(--l-amber) 40%, transparent);
  border-radius: var(--radius-md);
  padding: var(--sp-2) var(--sp-3);
}
.setup__steps { display: flex; flex-direction: column; gap: var(--sp-3); }
.setup__card { padding: var(--sp-4); display: flex; flex-direction: column; gap: var(--sp-3); }
.setup__card--done { border-color: var(--l-outline); border-color: color-mix(in srgb, var(--l-success) 45%, var(--l-outline)); }
.setup__card-head { display: flex; gap: var(--sp-3); align-items: flex-start; }
.setup__num {
  width: 26px;
  height: 26px;
  flex: none;
  display: grid;
  place-items: center;
  border-radius: 50%;
  background: var(--l-surface-high);
  color: var(--l-text-dim);
  font-size: var(--fs-sm);
  font-weight: 700;
}
.setup__num--done { background: rgb(22 163 74 / 0.20); background: color-mix(in srgb, var(--l-success) 20%, transparent); color: var(--l-success); }
.setup__title { font-size: var(--fs-md); font-weight: 650; }
.setup__desc { font-size: var(--fs-sm); color: var(--l-text-dim); }
.setup__form { display: flex; flex-direction: column; gap: var(--sp-2); padding-left: 38px; }
.setup__actions { display: flex; gap: var(--sp-2); margin-top: var(--sp-1); }
.setup__err { color: var(--l-danger); font-size: var(--fs-sm); }
.setup__footer-wrap { display: flex; flex-direction: column; gap: var(--sp-2); }
.setup__ok { color: var(--l-success); font-size: var(--fs-sm); }
.setup__libs { display: flex; flex-direction: column; gap: var(--sp-1); padding-left: 38px; }
.setup__lib {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  font-size: var(--fs-sm);
  padding: var(--sp-1) var(--sp-2);
  background: var(--l-surface-high);
  border-radius: var(--radius-sm);
}
.setup__lib-path { color: var(--l-text-dim); font-size: var(--fs-caption); word-break: break-all; }
.setup__phone { display: flex; gap: var(--sp-4); padding-left: 38px; flex-wrap: wrap; }
.setup__qr {
  padding: var(--sp-2);
  border-radius: var(--radius-md);
  background: #fff;
  flex: none;
}
.setup__qr img { width: 160px; height: 160px; display: block; }
.setup__phone-side { flex: 1; min-width: 200px; display: flex; flex-direction: column; gap: var(--sp-2); }
.setup__tips { display: flex; flex-direction: column; gap: 4px; padding-left: var(--sp-4); font-size: var(--fs-sm); color: var(--l-text-dim); }
.setup__urls { display: flex; flex-direction: column; gap: 4px; }
.setup__url { font-size: var(--fs-caption); color: var(--l-text); font-variant-numeric: tabular-nums; word-break: break-all; }
.setup__footer { display: flex; justify-content: flex-end; gap: var(--sp-2); }
</style>
