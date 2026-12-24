<script setup lang="ts">
// 个人中心:头像、显示名、账号信息与自助操作。头像来自存储库选图 + 端上裁剪。
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnErrorState from '@/components/ui/LnErrorState.vue'
import LnField from '@/components/ui/LnField.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnPageHead from '@/components/ui/LnPageHead.vue'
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
const roleKey = computed(() => (profile.value?.role === 'admin' ? 'admin' : profile.value?.role === 'viewer' ? 'viewer' : 'user'))
const roleLabel = computed(() => (roleKey.value === 'admin' ? '管理员' : roleKey.value === 'viewer' ? '只读用户' : '普通用户'))
const loginName = computed(() => (profile.value?.username ? '@' + profile.value.username : '全局口令账号'))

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

function cancelEdit() {
  editing.value = false
  draftName.value = profile.value?.displayName || profile.value?.username || ''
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

async function copyLogin() {
  const text = profile.value?.username
  if (!text) return
  try {
    await navigator.clipboard.writeText(text)
    toast('已复制登录名', 'ok')
  } catch {
    toast('复制失败，请手动选择文本', 'err')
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
    <LnPageHead
      title="个人中心"
      sub="头像与显示名会同步到手机端"
      :crumb="[{ label: '总览', to: '/overview' }, { label: '个人中心' }]"
    />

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

      <!-- 首屏加载骨架 -->
      <section v-if="loading && !profile" class="profile__hero profile__hero--skeleton" aria-busy="true">
        <div class="profile__sk-avatar" />
        <div class="profile__sk-lines">
          <div class="profile__sk-line profile__sk-line--lg" />
          <div class="profile__sk-line" />
          <div class="profile__sk-line profile__sk-line--sm" />
        </div>
      </section>

      <section v-else class="profile__hero" data-testid="profile-card">
        <div class="profile__banner" aria-hidden="true" />
        <div class="profile__hero-body">
          <div class="profile__avatar-wrap">
            <img
              v-if="profile?.hasAvatar && profile.avatarUrl"
              class="profile__avatar"
              :src="profile.avatarUrl"
              alt="头像"
              data-testid="profile-avatar"
            >
            <span v-else class="profile__avatar profile__avatar--initial" data-testid="profile-avatar">{{ initial }}</span>
            <span class="profile__presence" aria-hidden="true" />
          </div>
          <div class="profile__who">
            <div class="profile__name-row">
              <span class="profile__name" data-testid="profile-display-name">{{ shownName }}</span>
              <span class="profile__rolepill" :class="`profile__rolepill--${roleKey}`">{{ roleLabel }}</span>
              <span v-if="profile?.mustChangePassword" class="profile__warnpill">
                <LnIcon name="alert" :size="11" />待改密
              </span>
            </div>
            <div class="profile__subrow">
              <span class="profile__login" data-testid="profile-username">{{ loginName }}</span>
              <LnBtn
                v-if="profile?.username"
                variant="ghost"
                size="sm"
                icon="copy"
                class="profile__copy"
                title="复制登录名"
                @click="copyLogin"
              />
            </div>
            <p class="profile__hint">显示名与头像会同步到手机端、对话空间与公共分享页。</p>
            <div class="profile__acts">
              <LnBtn size="sm" icon="image" data-testid="profile-change-avatar" @click="pickerOpen = true">更换头像</LnBtn>
              <LnBtn v-if="profile?.hasAvatar" size="sm" variant="ghost" data-testid="profile-reset-avatar" @click="resetAvatar">恢复默认</LnBtn>
              <LnBtn size="sm" variant="ghost" icon="edit" data-testid="profile-edit-name" @click="editing ? cancelEdit() : startEdit()">
                {{ editing ? '收起编辑' : '修改显示名' }}
              </LnBtn>
            </div>
          </div>
        </div>

        <div v-if="editing" class="profile__edit">
          <div class="profile__edit-head">
            <span class="profile__edit-title"><LnIcon name="edit" :size="14" />修改显示名</span>
            <span class="profile__edit-tip">保存后立即在顶栏与手机端生效</span>
          </div>
          <LnField label="显示名" hint="1–32 个字符">
            <LnInput v-model="draftName" data-testid="profile-name-input" placeholder="输入你希望展示的名字" @enter="saveName" />
          </LnField>
          <div class="profile__edit-ops">
            <LnBtn size="sm" variant="ghost" @click="cancelEdit">取消</LnBtn>
            <LnBtn size="sm" variant="primary" :loading="busy" data-testid="profile-save-name" @click="saveName">保存</LnBtn>
          </div>
        </div>
      </section>

      <div class="profile__cols">
        <section class="profile__section">
          <div class="profile__sec-head">
            <h2 class="profile__h2">账号信息</h2>
            <span class="profile__sec-sub">只读信息</span>
          </div>
          <div class="profile__rows">
            <div class="profile__row">
              <span class="profile__row-l"><i class="profile__row-ic"><LnIcon name="user" :size="15" /></i>登录名</span>
              <span class="profile__row-v">{{ profile?.username || '全局口令账号' }}</span>
            </div>
            <div class="profile__row">
              <span class="profile__row-l"><i class="profile__row-ic"><LnIcon name="shield" :size="15" /></i>账号角色</span>
              <span class="profile__row-v">{{ roleLabel }}</span>
            </div>
            <div class="profile__row">
              <span class="profile__row-l"><i class="profile__row-ic"><LnIcon name="image" :size="15" /></i>头像</span>
              <span class="profile__row-v">{{ profile?.hasAvatar ? '已设置 · 256 × 256' : '默认（首字母）' }}</span>
            </div>
            <div class="profile__row">
              <span class="profile__row-l"><i class="profile__row-ic"><LnIcon name="key" :size="15" /></i>密码状态</span>
              <span class="profile__row-v" :class="{ 'profile__row-v--warn': profile?.mustChangePassword }">
                {{ profile?.mustChangePassword ? '需要修改初始密码' : '正常' }}
              </span>
            </div>
          </div>
        </section>

        <section class="profile__section">
          <div class="profile__sec-head">
            <h2 class="profile__h2">快捷入口</h2>
            <span class="profile__sec-sub">常用管理页</span>
          </div>
          <div class="profile__links">
            <LnBtn variant="tonal" class="profile__link" @click="router.push('/devices')">
              <span class="profile__link-ic"><LnIcon name="monitor" :size="16" /></span>
              <span class="profile__link-tx"><b>设备管理</b><small>在线状态与访问控制</small></span>
              <LnIcon name="chevron-right" :size="14" class="profile__link-arrow" />
            </LnBtn>
            <LnBtn variant="tonal" class="profile__link" @click="router.push('/audit')">
              <span class="profile__link-ic"><LnIcon name="list" :size="16" /></span>
              <span class="profile__link-tx"><b>操作日志</b><small>登录、上传与删除记录</small></span>
              <LnIcon name="chevron-right" :size="14" class="profile__link-arrow" />
            </LnBtn>
            <LnBtn variant="tonal" class="profile__link" @click="router.push('/settings')">
              <span class="profile__link-ic"><LnIcon name="settings" :size="16" /></span>
              <span class="profile__link-tx"><b>系统设置</b><small>存储、备份与界面偏好</small></span>
              <LnIcon name="chevron-right" :size="14" class="profile__link-arrow" />
            </LnBtn>
          </div>
        </section>
      </div>
    </template>

    <!-- 自助操作不依赖资料接口,首屏失败也要留着(否则用户连退出登录都点不到) -->
    <section class="profile__section">
      <div class="profile__sec-head">
        <h2 class="profile__h2">自助操作</h2>
        <span class="profile__sec-sub">账号与设备安全</span>
      </div>
      <div class="profile__ops">
        <LnBtn variant="tonal" class="profile__op" data-testid="profile-password" @click="pwOpen = true">
          <span class="profile__op-ic profile__op-ic--pri"><LnIcon name="key" :size="17" /></span>
          <span class="profile__op-tx"><b>修改密码</b><small>更新登录密码，建议定期更换</small></span>
        </LnBtn>
        <LnBtn variant="tonal" class="profile__op" data-testid="profile-sessions" @click="sessionsOpen = true">
          <span class="profile__op-ic profile__op-ic--ok"><LnIcon name="monitor" :size="17" /></span>
          <span class="profile__op-tx"><b>活跃会话</b><small>查看并下线已登录的设备</small></span>
        </LnBtn>
        <LnBtn variant="tonal" class="profile__op" data-testid="profile-lock" @click="lock">
          <span class="profile__op-ic profile__op-ic--amber"><LnIcon name="lock" :size="17" /></span>
          <span class="profile__op-tx"><b>锁定屏幕</b><small>离开电脑时临时锁定，保留登录态</small></span>
        </LnBtn>
        <LnBtn v-if="auth.isAdmin" variant="tonal" class="profile__op" data-testid="profile-users-link" @click="router.push('/settings?section=users')">
          <span class="profile__op-ic profile__op-ic--pri"><LnIcon name="users" :size="17" /></span>
          <span class="profile__op-tx"><b>用户与权限</b><small>管理成员与角色权限</small></span>
        </LnBtn>
        <LnBtn variant="danger" class="profile__op profile__op--danger" data-testid="profile-logout" @click="logout">
          <span class="profile__op-ic profile__op-ic--bad"><LnIcon name="logout" :size="17" /></span>
          <span class="profile__op-tx"><b>退出登录</b><small>清除本机登录状态</small></span>
        </LnBtn>
      </div>
    </section>

    <AvatarPickModal v-model="pickerOpen" @picked="onPicked" />
    <PasswordModal v-model:open="pwOpen" />
    <SessionsModal :open="sessionsOpen" @update:open="sessionsOpen = $event" />
  </div>
</template>

<style scoped>
.profile { max-width: 920px; padding: var(--sp-5); display: flex; flex-direction: column; gap: var(--sp-4); }

/* 顶部资料卡 */
.profile__hero {
  position: relative; overflow: hidden;
  border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-xl);
  background: var(--l-surface);
}
.profile__banner {
  position: relative; height: 82px;
  background: var(--l-surface-high);
  background: linear-gradient(115deg, color-mix(in srgb, var(--l-primary) 18%, var(--l-surface)) 0%, var(--l-surface) 72%);
  border-bottom: var(--stroke) solid var(--l-outline);
}
.profile__banner::after {
  content: ''; position: absolute; inset: 0; pointer-events: none;
  background: radial-gradient(circle at 88% 20%, var(--l-surface-high) 0, transparent 45%);
  opacity: 0.7;
}
.profile__hero-body {
  display: flex; align-items: flex-end; gap: var(--sp-4);
  padding: 0 var(--sp-5) var(--sp-4); margin-top: -34px; flex-wrap: wrap;
}
.profile__avatar-wrap { position: relative; flex: none; }
.profile__avatar {
  width: 96px; height: 96px; border-radius: var(--radius-lg); object-fit: cover;
  background: var(--l-surface-high); border: 3px solid var(--l-surface);
  box-shadow: var(--sh-ink-3); display: block;
}
.profile__avatar--initial {
  display: flex; align-items: center; justify-content: center;
  font-size: var(--fs-2xl); font-weight: 700; color: var(--l-primary);
  background: var(--l-surface-high);
  background: color-mix(in srgb, var(--l-primary) 14%, var(--l-surface-high));
}
.profile__presence {
  position: absolute; right: 4px; bottom: 4px; width: 14px; height: 14px; border-radius: 50%;
  background: var(--l-success); border: 2px solid var(--l-surface);
}
.profile__who { display: flex; flex-direction: column; gap: 4px; min-width: 0; flex: 1; padding-top: 36px; }
.profile__name-row { display: flex; align-items: center; gap: var(--sp-2); flex-wrap: wrap; }
.profile__name { font-size: var(--fs-xl); font-weight: 700; color: var(--l-text); overflow-wrap: anywhere; line-height: 1.25; }
.profile__rolepill {
  display: inline-flex; align-items: center; padding: 2px 9px; border-radius: var(--radius-pill);
  font-size: var(--fs-xs); font-weight: 600; border: var(--stroke) solid var(--l-outline);
  color: var(--l-text-dim); background: var(--l-surface-high);
}
.profile__rolepill--admin { color: var(--l-primary); border-color: var(--l-primary); }
.profile__rolepill--viewer { color: var(--l-amber); border-color: var(--l-amber); }
.profile__warnpill {
  display: inline-flex; align-items: center; gap: 3px; padding: 2px 8px; border-radius: var(--radius-pill);
  font-size: var(--fs-xs); font-weight: 600; color: var(--l-danger); border: var(--stroke) solid var(--l-danger);
}
.profile__subrow { display: flex; align-items: center; gap: var(--sp-1); min-height: var(--icon-hit-sm); }
.profile__login { font-size: var(--fs-sm); color: var(--l-text-dim); }
.profile__copy { min-height: 24px; width: 24px; padding: 0; color: var(--l-text-dim); }
.profile__hint { margin: 0; font-size: var(--fs-caption); color: var(--l-text-dim); line-height: 1.5; }
.profile__acts { display: flex; flex-wrap: wrap; gap: var(--sp-2); margin-top: var(--sp-2); }

/* 编辑显示名 */
.profile__edit {
  display: flex; flex-direction: column; gap: var(--sp-3);
  margin: 0 var(--sp-5) var(--sp-5); padding: var(--sp-4);
  border-radius: var(--radius-md); border: var(--stroke) solid var(--l-primary);
  background: var(--l-surface-high);
}
.profile__edit-head { display: flex; align-items: baseline; justify-content: space-between; gap: var(--sp-2); flex-wrap: wrap; }
.profile__edit-title { display: inline-flex; align-items: center; gap: 6px; font-size: var(--fs-sm); font-weight: 600; color: var(--l-text); }
.profile__edit-tip { font-size: var(--fs-caption); color: var(--l-text-dim); }
.profile__edit :deep(.ln-field) { max-width: 380px; }
.profile__edit-ops { display: flex; gap: var(--sp-2); justify-content: flex-end; }

/* 加载骨架 */
.profile__hero--skeleton { display: flex; align-items: center; gap: var(--sp-4); padding: var(--sp-5); }
.profile__sk-avatar { width: 96px; height: 96px; border-radius: var(--radius-lg); background: var(--l-surface-high); flex: none; animation: pf-pulse 1.4s ease-in-out infinite; }
.profile__sk-lines { flex: 1; display: flex; flex-direction: column; gap: var(--sp-2); }
.profile__sk-line { height: 12px; border-radius: var(--radius-pill); background: var(--l-surface-high); width: 60%; animation: pf-pulse 1.4s ease-in-out infinite; }
.profile__sk-line--lg { height: 20px; width: 40%; }
.profile__sk-line--sm { width: 30%; }
@keyframes pf-pulse { 0%, 100% { opacity: 1; } 50% { opacity: 0.5; } }

/* 内联错误 */
.profile__inline {
  display: flex; align-items: center; gap: var(--sp-2); padding: var(--sp-2) var(--sp-3);
  border: var(--stroke) solid var(--l-danger); border-radius: var(--radius-md);
  background: var(--l-surface); color: var(--l-danger); font-size: var(--fs-sm);
}
.profile__inline > span { flex: 1 1 auto; }

/* 两栏信息 */
.profile__cols { display: grid; grid-template-columns: minmax(0, 1.15fr) minmax(0, 1fr); gap: var(--sp-4); align-items: start; }
.profile__section { display: flex; flex-direction: column; gap: var(--sp-2); min-width: 0; }
.profile__sec-head { display: flex; align-items: baseline; justify-content: space-between; gap: var(--sp-2); padding: 0 2px; }
.profile__h2 { margin: 0; font-size: var(--fs-md); font-weight: 600; color: var(--l-text); }
.profile__sec-sub { font-size: var(--fs-caption); color: var(--l-text-dim); }
.profile__rows {
  border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-lg);
  background: var(--l-surface); overflow: hidden;
}
.profile__row {
  display: flex; align-items: center; justify-content: space-between; gap: var(--sp-4);
  min-height: var(--touch-target); padding: var(--sp-2) var(--sp-4);
  border-bottom: var(--stroke) solid var(--l-outline); font-size: var(--fs-sm);
  transition: background var(--dur-fast) var(--ease);
}
.profile__row:hover { background: var(--l-surface-high); }
.profile__row:last-child { border-bottom: 0; }
.profile__row-l { display: inline-flex; align-items: center; gap: var(--sp-2); color: var(--l-text-dim); }
.profile__row-ic { width: 26px; height: 26px; display: grid; place-items: center; border-radius: var(--radius-sm); background: var(--l-surface-high); color: var(--l-primary); font-style: normal; flex: none; }
.profile__row-v { color: var(--l-text); text-align: right; min-width: 0; overflow-wrap: anywhere; font-variant-numeric: tabular-nums; }
.profile__row-v--warn { color: var(--l-danger); font-weight: 600; }

/* 快捷入口(Link 形态按钮) */
.profile__links { display: flex; flex-direction: column; gap: var(--sp-2); }
.profile__links .profile__link {
  width: 100%; justify-content: flex-start; gap: var(--sp-3); padding: var(--sp-3) var(--sp-3);
  min-height: var(--touch-target); text-align: left; border-radius: var(--radius-md);
}
.profile__link :deep(.ln-btn__text) { flex: 1; min-width: 0; white-space: normal; text-align: left; display: flex; align-items: center; gap: var(--sp-3); }
.profile__link-ic { width: 30px; height: 30px; flex: none; display: grid; place-items: center; border-radius: var(--radius-sm); background: var(--l-surface); color: var(--l-primary); }
.profile__link-tx { display: flex; flex-direction: column; gap: 1px; min-width: 0; flex: 1; }
.profile__link-tx b { font-size: var(--fs-sm); font-weight: 600; color: var(--l-text); }
.profile__link-tx small { font-size: var(--fs-caption); font-weight: 400; color: var(--l-text-dim); }
.profile__link-arrow { flex: none; color: var(--l-text-dim); }

/* 自助操作卡片网格 */
.profile__ops { display: grid; grid-template-columns: repeat(auto-fill, minmax(230px, 1fr)); gap: var(--sp-2); }
.profile__ops .profile__op {
  justify-content: flex-start; gap: var(--sp-3); padding: var(--sp-3) var(--sp-3);
  min-height: 64px; text-align: left; border-radius: var(--radius-lg);
  background: var(--l-surface);
}
.profile__ops .profile__op:hover { border-color: var(--l-primary); }
.profile__op :deep(.ln-btn__text) { flex: 1; min-width: 0; white-space: normal; text-align: left; display: flex; align-items: center; gap: var(--sp-3); }
.profile__op-ic { width: 34px; height: 34px; flex: none; display: grid; place-items: center; border-radius: var(--radius-md); background: var(--l-surface-high); color: var(--l-text-dim); }
.profile__op-ic--pri { color: var(--l-primary); }
.profile__op-ic--ok { color: var(--l-success); }
.profile__op-ic--amber { color: var(--l-amber); }
.profile__op-ic--bad { color: var(--l-danger); }
.profile__op-tx { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.profile__op-tx b { font-size: var(--fs-sm); font-weight: 600; color: var(--l-text); }
.profile__op-tx small { font-size: var(--fs-caption); font-weight: 400; color: var(--l-text-dim); line-height: 1.4; }
.profile__ops .profile__op--danger { border-color: var(--l-outline); }
.profile__ops .profile__op--danger:hover { border-color: var(--l-danger); }
.profile__op--danger .profile__op-tx b { color: var(--l-danger); }

@media (max-width: 900px) {
  .profile { padding: var(--sp-3); }
  .profile__cols { grid-template-columns: minmax(0, 1fr); }
}
@media (max-width: 720px) {
  .profile { padding: var(--sp-2); }
  .profile__banner { height: 64px; }
  .profile__hero-body { padding: 0 var(--sp-3) var(--sp-3); gap: var(--sp-3); margin-top: -28px; }
  .profile__avatar { width: 76px; height: 76px; }
  .profile__who { padding-top: 30px; flex-basis: calc(100% - 92px); }
  .profile__edit { margin: 0 var(--sp-3) var(--sp-3); padding: var(--sp-3); }
  .profile__ops { grid-template-columns: minmax(0, 1fr); }
  .profile__link-tx small { display: none; }
}
@media (prefers-reduced-motion: reduce) {
  .profile__sk-avatar, .profile__sk-line { animation: none; }
}
</style>