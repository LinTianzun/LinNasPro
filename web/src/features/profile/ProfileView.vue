<script setup lang="ts">
// 个人中心:头像、显示名、账号信息与自助操作。头像来自存储库选图 + 端上裁剪。
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnErrorState from '@/components/ui/LnErrorState.vue'
import LnField from '@/components/ui/LnField.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnInput from '@/components/ui/LnInput.vue'
import AvatarPickModal from './AvatarPickModal.vue'
import PasswordModal from '@/components/settings/PasswordModal.vue'
import SessionsModal from '@/components/settings/SessionsModal.vue'
import { useAuthStore } from '@/stores/auth'
import { toast } from '@/stores/toast'
import { askConfirm } from '@/lib/confirm'
import {
  profileGet,
  profileSetAvatar,
  profileSetDisplayName,
  profileResetAvatar,
  type Profile,
} from '@/api/modules/profile'

const router = useRouter()
const auth = useAuthStore()
const profile = ref<Profile | null>(null)
// N-19:首屏失败必须持久可见(不能只飘一条 toast),有数据后失败走内联错误条。
const loadError = ref('')
const loading = ref(false)
const pickerOpen = ref(false)
const editing = ref(false)
const draftName = ref('')
const busy = ref(false)
const pwOpen = ref(false)
const sessionsOpen = ref(false)

const shownName = computed(() => profile.value?.displayName || profile.value?.username || auth.displayName || auth.username || '未登录')
const initial = computed(() => shownName.value.slice(0, 1).toUpperCase())
const roleLabel = computed(() => (profile.value?.role === 'admin' ? '管理员' : profile.value?.role === 'viewer' ? '只读用户' : '普通用户'))

async function load() {
  loading.value = true
  try {
    profile.value = await profileGet()
    loadError.value = ''
  } catch (e) {
    loadError.value = e instanceof Error ? e.message : '读取个人资料失败'
  } finally {
    loading.value = false
  }
}
onMounted(() => void load())

function startEdit() {
  draftName.value = profile.value?.displayName || profile.value?.username || ''
  editing.value = true
}

async function saveName() {
  if (busy.value) return
  busy.value = true
  try {
    await profileSetDisplayName(draftName.value.trim())
    editing.value = false
    await auth.refreshProfile()
    await load()
    toast('显示名已更新', 'ok')
  } catch (e) {
    toast(e instanceof Error ? e.message : '保存失败', 'err')
  } finally {
    busy.value = false
  }
}

async function onPicked(payload: { blob: Blob; name: string }) {
  try {
    await profileSetAvatar(payload.blob, payload.name)
    await auth.refreshProfile()
    await load()
    toast('头像已更新', 'ok')
  } catch (e) {
    toast(e instanceof Error ? e.message : '头像上传失败', 'err')
  }
}

async function resetAvatar() {
  if (!profile.value?.hasAvatar) return
  if (!await askConfirm('恢复默认头像?当前头像会被删除。')) return
  try {
    await profileResetAvatar()
    await auth.refreshProfile()
    await load()
    toast('已恢复默认头像', 'ok')
  } catch (e) {
    toast(e instanceof Error ? e.message : '操作失败', 'err')
  }
}

function lock() {
  auth.lock()
  void router.push('/login')
}

async function logout() {
  await auth.doLogout()
  await router.push('/login')
}
</script>

<template>
  <div class="profile">
    <header class="profile__head">
      <h1 class="profile__title">个人中心</h1>
      <p class="profile__sub">头像与显示名会同步到手机端</p>
    </header>

    <!-- N-19:首屏失败 → 整块错误态(与「没有资料」区分);自助操作不依赖资料,保留 -->
    <LnErrorState
      v-if="loadError && !profile"
      title="个人资料没加载出来"
      :hint="loadError"
      :busy="loading"
      data-testid="profile-error"
      @retry="load"
    />
    <template v-else>
      <!-- 已有数据后失败:内联错误条,保留页面内容 -->
      <div v-if="loadError" class="profile__inline" role="alert" data-testid="profile-inline-error">
        <LnIcon name="alert" :size="14" />
        <span>{{ loadError }}</span>
        <LnBtn size="sm" variant="ghost" data-testid="profile-error-retry" @click="load">重试</LnBtn>
      </div>

      <section class="profile__card" data-testid="profile-card">
      <div class="profile__avatar-wrap">
        <img
          v-if="profile?.hasAvatar && profile.avatarUrl"
          class="profile__avatar"
          :src="profile.avatarUrl"
          alt="头像"
          data-testid="profile-avatar"
        >
        <span v-else class="profile__avatar profile__avatar--initial" data-testid="profile-avatar">{{ initial }}</span>
      </div>
      <div class="profile__who">
        <span class="profile__name" data-testid="profile-display-name">{{ shownName }}</span>
        <span class="profile__login" data-testid="profile-username">{{ profile?.username ? '@' + profile.username : '全局口令账号' }}</span>
        <span class="profile__role">{{ roleLabel }}<span v-if="profile?.mustChangePassword" class="profile__warn"> · 待改密</span></span>
        <div class="profile__acts">
          <LnBtn size="sm" icon="image" data-testid="profile-change-avatar" @click="pickerOpen = true">更换头像</LnBtn>
          <LnBtn v-if="profile?.hasAvatar" size="sm" variant="ghost" data-testid="profile-reset-avatar" @click="resetAvatar">恢复默认</LnBtn>
          <LnBtn size="sm" variant="ghost" data-testid="profile-edit-name" @click="startEdit">修改显示名</LnBtn>
        </div>
        <div v-if="editing" class="profile__edit">
          <LnField label="显示名" hint="1–32 个字符">
            <LnInput v-model="draftName" data-testid="profile-name-input" @enter="saveName" />
          </LnField>
          <div class="profile__edit-ops">
            <LnBtn size="sm" variant="ghost" @click="editing = false">取消</LnBtn>
            <LnBtn size="sm" variant="primary" :loading="busy" data-testid="profile-save-name" @click="saveName">保存</LnBtn>
          </div>
        </div>
      </div>
    </section>

    <section class="profile__section">
      <h2 class="profile__h2">账号信息</h2>
      <div class="profile__rows">
        <div class="profile__row"><span>登录名</span><span>{{ profile?.username || '全局口令账号' }}</span></div>
        <div class="profile__row"><span>角色</span><span>{{ roleLabel }}</span></div>
        <div class="profile__row"><span>头像</span><span>{{ profile?.hasAvatar ? '已设置 · 256 × 256' : '默认（首字母）' }}</span></div>
      </div>
    </section>
    </template>

    <!-- 自助操作不依赖资料接口,首屏失败也要留着(否则用户连退出登录都点不到) -->
    <section class="profile__section">
      <h2 class="profile__h2">自助操作</h2>
      <div class="profile__ops">
        <LnBtn variant="tonal" icon="key" data-testid="profile-password" @click="pwOpen = true">修改密码</LnBtn>
        <LnBtn variant="tonal" icon="monitor" data-testid="profile-sessions" @click="sessionsOpen = true">活跃会话</LnBtn>
        <LnBtn variant="tonal" icon="lock" data-testid="profile-lock" @click="lock">锁定屏幕</LnBtn>
        <LnBtn v-if="auth.isAdmin" variant="tonal" icon="users" data-testid="profile-users-link" @click="router.push('/settings?section=users')">用户与权限</LnBtn>
        <LnBtn variant="danger" icon="logout" data-testid="profile-logout" @click="logout">退出登录</LnBtn>
      </div>
    </section>

    <AvatarPickModal v-model="pickerOpen" @picked="onPicked" />
    <PasswordModal v-model:open="pwOpen" />
    <SessionsModal :open="sessionsOpen" @update:open="sessionsOpen = $event" />
  </div>
</template>

<style scoped>
.profile { max-width: 880px; padding: var(--sp-5); display: flex; flex-direction: column; gap: var(--sp-5); }
.profile__head { display: flex; flex-direction: column; gap: 2px; }
.profile__title { margin: 0; font-size: var(--fs-2xl); font-weight: 700; }
.profile__sub { margin: 0; font-size: var(--fs-sm); color: var(--l-text-dim); }
.profile__card { display: flex; gap: var(--sp-5); padding: var(--sp-5); border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-lg); background: var(--l-surface); }
.profile__avatar-wrap { flex: 0 0 auto; }
.profile__avatar { width: 104px; height: 104px; border-radius: var(--radius-lg); object-fit: cover; background: var(--l-surface-high); border: var(--stroke) solid var(--l-outline); }
.profile__avatar--initial { display: flex; align-items: center; justify-content: center; font-size: var(--fs-2xl); font-weight: 700; color: var(--l-primary); }
.profile__who { display: flex; flex-direction: column; gap: 4px; min-width: 0; }
.profile__name { font-size: var(--fs-xl); font-weight: 600; overflow-wrap: anywhere; }
.profile__login, .profile__role { font-size: var(--fs-sm); color: var(--l-text-dim); }
.profile__warn { color: var(--l-danger); }
/* 有数据后失败的内联错误条 */
.profile__inline {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  padding: var(--sp-2) var(--sp-3);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface);
  color: var(--l-text-dim);
  font-size: var(--fs-sm);
}
.profile__inline > span { flex: 1 1 auto; }
.profile__acts { display: flex; flex-wrap: wrap; gap: var(--sp-2); margin-top: var(--sp-3); }
.profile__edit { display: flex; flex-direction: column; gap: var(--sp-2); margin-top: var(--sp-3); max-width: 360px; }
.profile__edit-ops { display: flex; gap: var(--sp-2); }
.profile__section { display: flex; flex-direction: column; gap: var(--sp-3); }
.profile__h2 { margin: 0; font-size: var(--fs-md); font-weight: 600; }
.profile__rows { border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-lg); background: var(--l-surface); }
.profile__row { display: flex; justify-content: space-between; gap: var(--sp-4); padding: var(--sp-3) var(--sp-4); border-bottom: var(--stroke) solid var(--l-outline); font-size: var(--fs-sm); }
.profile__row:last-child { border-bottom: 0; }
.profile__row span:first-child { color: var(--l-text-dim); }
.profile__ops { display: flex; flex-wrap: wrap; gap: var(--sp-2); }
</style>
