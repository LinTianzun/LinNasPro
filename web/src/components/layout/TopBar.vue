<script setup lang="ts">
// 顶栏:品牌 + 连接状态 + 搜索 + 主题菜单 + 用户菜单 + 设置。
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import LnIcon from '@/components/ui/LnIcon.vue'
import SettingsModal from '@/components/settings/SettingsModal.vue'
import SessionsModal from '@/components/settings/SessionsModal.vue'
import PasswordModal from '@/components/settings/PasswordModal.vue'
import NotificationBell from './NotificationBell.vue'
import { useAppStore } from '@/stores/app'
import { useAuthStore } from '@/stores/auth'
import { useUiStore, THEME_META } from '@/stores/ui'

const router = useRouter()
const route = useRoute()
const app = useAppStore()
const auth = useAuthStore()
const ui = useUiStore()

const settingsOpen = ref(false)
const sessionsOpen = ref(false)
const pwOpen = ref(false)
const pwForced = computed(() => auth.mustChangePassword)

// 默认 admin/admin(或管理员重置密码)登录后强制弹出改密,避免一直使用弱密码。
// 首次设置向导页自带改密步骤,不在那里重复弹窗。
watch(
  [() => auth.mustChangePassword, () => route.path],
  ([need, path]) => {
    if (need && path !== '/setup') pwOpen.value = true
  },
  { immediate: true },
)

withDefaults(defineProps<{ showNavToggle?: boolean }>(), { showNavToggle: false })
const emit = defineEmits<{ 'toggle-nav': []; help: [] }>()

const themeOpen = ref(false)
const userOpen = ref(false)
const themeWrap = ref<HTMLElement | null>(null)
const userWrap = ref<HTMLElement | null>(null)

const connText = computed(() =>
  app.conn === 'ok' ? '已连接' : app.conn === 'down' ? '连接失败' : '连接中…',
)

function closeMenus(e: MouseEvent) {
  if (themeWrap.value && !themeWrap.value.contains(e.target as Node)) themeOpen.value = false
  if (userWrap.value && !userWrap.value.contains(e.target as Node)) userOpen.value = false
}
onMounted(() => document.addEventListener('click', closeMenus))
onBeforeUnmount(() => document.removeEventListener('click', closeMenus))

function setTheme(id: (typeof THEME_META)[number]['id']) {
  ui.setChoice(id)
  themeOpen.value = false
}

function goSearch() {
  router.push('/search')
}

async function onLogout() {
  userOpen.value = false
  await auth.doLogout()
  router.push('/login')
}

function onLock() {
  userOpen.value = false
  auth.lock()
}

function onPw() {
  userOpen.value = false
  pwOpen.value = true
}

function onSessions() {
  userOpen.value = false
  sessionsOpen.value = true
}

function onSettings() {
  settingsOpen.value = true
}
</script>

<template>
  <header class="topbar">
    <div class="topbar__left">
      <button v-if="showNavToggle" class="topbar__btn" type="button" title="菜单" @click="emit('toggle-nav')">
        <LnIcon name="list" :size="20" />
      </button>
      <button class="topbar__brand" type="button" title="回到总览" @click="router.push('/overview')">
        <span class="topbar__led" :class="`topbar__led--${app.conn}`" />
        <span class="topbar__name">{{ app.serverName }}</span>
      </button>
    </div>

    <div class="topbar__actions">
      <span class="topbar__conn" :title="`服务连接状态:${connText}`">
        <span class="topbar__conn-led" :class="`topbar__conn-led--${app.conn}`" />
        <span class="topbar__conn-text">{{ connText }}</span>
      </span>

      <NotificationBell />

      <button class="topbar__btn" type="button" title="搜索 (Ctrl+K)" @click="goSearch">
        <LnIcon name="search" :size="18" />
      </button>

      <div ref="themeWrap" class="topbar__menu-wrap">
        <button class="topbar__btn" type="button" title="主题" @click="themeOpen = !themeOpen">
          <LnIcon :name="ui.resolvedMeta?.dark ? 'moon' : 'sun'" :size="18" />
        </button>
        <Transition name="pop">
          <div v-if="themeOpen" class="topbar__pop">
            <button
              v-for="t in THEME_META"
              :key="t.id"
              class="topbar__pop-item"
              :class="{ 'topbar__pop-item--active': ui.choice === t.id }"
              type="button"
              @click="setTheme(t.id)"
            >
              <span class="topbar__theme-preview" :style="{ background: t.surface }" :class="{ 'topbar__theme-preview--light': !t.dark }">
                <span class="topbar__theme-preview-accent" :style="{ background: t.accent }" />
                <span class="topbar__theme-preview-line" />
                <span class="topbar__theme-preview-line topbar__theme-preview-line--short" />
              </span>
              <span>{{ t.label }}</span>
              <LnIcon v-if="ui.choice === t.id" name="check" :size="14" />
            </button>
            <button
              class="topbar__pop-item"
              :class="{ 'topbar__pop-item--active': ui.choice === 'system' }"
              type="button"
              @click="setTheme('system')"
            >
              <span class="topbar__theme-preview topbar__theme-preview--split">
                <span class="topbar__theme-preview-accent" />
                <span class="topbar__theme-preview-line" />
                <span class="topbar__theme-preview-line topbar__theme-preview-line--short" />
              </span>
              <span>跟随系统</span>
              <LnIcon v-if="ui.choice === 'system'" name="check" :size="14" />
            </button>
          </div>
        </Transition>
      </div>

      <div ref="userWrap" class="topbar__menu-wrap">
        <button class="topbar__btn" type="button" title="账号" @click="userOpen = !userOpen">
          <LnIcon name="user" :size="18" />
        </button>
        <Transition name="pop">
          <div v-if="userOpen" class="topbar__pop topbar__pop--right">
            <div class="topbar__um-head">
              <span class="topbar__um-name">{{ auth.username || '单用户模式' }}</span>
              <span class="topbar__um-role">{{ auth.role || 'admin' }}</span>
            </div>
            <button class="topbar__pop-item" type="button" @click="onPw"><LnIcon name="key" :size="15" />修改密码</button>
            <button class="topbar__pop-item" type="button" @click="onSessions"><LnIcon name="monitor" :size="15" />活跃会话</button>
            <button class="topbar__pop-item" type="button" @click="onLock"><LnIcon name="lock" :size="15" />锁定屏幕</button>
            <button class="topbar__pop-item topbar__pop-item--danger" type="button" @click="onLogout">
              <LnIcon name="logout" :size="15" />退出登录
            </button>
          </div>
        </Transition>
      </div>

      <button class="topbar__btn" type="button" title="键盘快捷键 (?)" @click="emit('help')">
        <LnIcon name="info" :size="18" />
      </button>

      <button class="topbar__btn" type="button" title="系统设置" @click="onSettings">
        <LnIcon name="settings" :size="18" />
      </button>
    </div>

    <SettingsModal :open="settingsOpen" @update:open="settingsOpen = $event" />
    <SessionsModal :open="sessionsOpen" @update:open="sessionsOpen = $event" />
    <PasswordModal v-model:open="pwOpen" :forced="pwForced" />
  </header>
</template>

<style scoped>
.topbar {
  height: var(--header-h);
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 var(--sp-4);
  background: var(--l-surface);
  border-bottom: var(--stroke) solid var(--l-outline);
  position: sticky;
  top: 0;
  z-index: 100;
}
.topbar__left {
  display: flex;
  align-items: center;
  gap: var(--sp-1);
}
.topbar__brand {
  display: inline-flex;
  align-items: center;
  gap: var(--sp-2);
  padding: var(--sp-1) var(--sp-2);
  border-radius: var(--radius-md);
}
.topbar__brand:hover { background: var(--l-surface-high); }
.topbar__led {
  width: 10px;
  height: 10px;
  border-radius: 50%;
  background: var(--l-primary);
}
.topbar__led--down { background: var(--l-danger); }
.topbar__led--checking { background: var(--l-text-dim); }
.topbar__name {
  font-size: var(--fs-lg);
  font-weight: 700;
  letter-spacing: 0.01em;
}

.topbar__actions {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
}
.topbar__conn {
  display: inline-flex;
  align-items: center;
  gap: var(--sp-1);
  padding: 4px var(--sp-2);
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.topbar__conn-led {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--l-text-dim);
}
.topbar__conn-led--ok { background: var(--l-success); }
.topbar__conn-led--down { background: var(--l-danger); }

.topbar__btn {
  width: 38px;
  height: 38px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: var(--radius-md);
  color: var(--l-text-dim);
  transition: background var(--dur-fast) var(--ease), color var(--dur-fast) var(--ease);
}
.topbar__btn:hover { background: var(--l-surface-high); color: var(--l-text); }

.topbar__menu-wrap { position: relative; }
.topbar__pop {
  position: absolute;
  top: calc(100% + 6px);
  right: 0;
  min-width: 186px;
  padding: var(--sp-1);
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  z-index: 200;
}
.topbar__pop--right { right: 0; }
.topbar__pop-item {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  width: 100%;
  min-height: 36px;
  padding: 0 var(--sp-3);
  border-radius: var(--radius-sm);
  font-size: var(--fs-sm);
  color: var(--l-text);
  text-align: left;
}
.topbar__pop-item:hover { background: var(--l-surface-high); }
.topbar__pop-item--active { color: var(--l-primary); }
.topbar__pop-item--danger { color: var(--l-danger); }
.topbar__pop-item--danger:hover { background: color-mix(in srgb, var(--l-danger) 12%, transparent); }

.topbar__um-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: var(--sp-2) var(--sp-3);
  border-bottom: var(--stroke) solid var(--l-outline);
  margin-bottom: var(--sp-1);
}
.topbar__um-name { font-size: var(--fs-sm); font-weight: 600; }
.topbar__um-role {
  font-size: var(--fs-xs);
  color: var(--l-on-primary);
  background: var(--l-primary);
  border-radius: var(--radius-pill);
  padding: 1px 8px;
}

/* 主题 mini 预览:背景色 + 强调色条 + 两行占位线,切换前即可感知配色效果 */
.topbar__theme-preview {
  position: relative;
  width: 30px;
  height: 22px;
  border-radius: var(--radius-sm);
  border: var(--stroke) solid var(--l-outline);
  flex: none;
  overflow: hidden;
  display: flex;
  flex-direction: column;
  justify-content: flex-end;
  gap: 2px;
  padding: 3px;
}
.topbar__theme-preview--light { border-color: var(--l-text-dim); }
.topbar__theme-preview--split {
  background: linear-gradient(135deg, #14181F 50%, #F4F6FA 50%);
}
.topbar__theme-preview-accent {
  position: absolute;
  top: 0;
  left: 0;
  right: 0;
  height: 4px;
}
.topbar__theme-preview--split .topbar__theme-preview-accent {
  background: linear-gradient(90deg, #6EA8FE 50%, #285BC8 50%);
}
.topbar__theme-preview-line {
  display: block;
  height: 2px;
  width: 100%;
  border-radius: 1px;
  background: currentColor;
  opacity: 0.35;
}
.topbar__theme-preview-line--short { width: 60%; }

.pop-enter-active, .pop-leave-active { transition: opacity var(--dur-fast) var(--ease), transform var(--dur-fast) var(--ease); }
.pop-enter-from, .pop-leave-to { opacity: 0; transform: translateY(-4px); }
</style>
