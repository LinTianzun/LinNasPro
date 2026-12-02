<script setup lang="ts">
// 顶栏:品牌 + 连接状态 + 搜索 + 主题菜单 + 用户菜单 + 设置。
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import LnIcon from '@/components/ui/LnIcon.vue'
import SessionsModal from '@/components/settings/SessionsModal.vue'
import PasswordModal from '@/components/settings/PasswordModal.vue'
import NotificationBell from './NotificationBell.vue'
import { useAuthStore } from '@/stores/auth'
import { useUiStore, THEME_META, SIZE_META } from '@/stores/ui'

const router = useRouter()
const route = useRoute()
const auth = useAuthStore()
const ui = useUiStore()

const sessionsOpen = ref(false)
const pwOpen = ref(false)
const pwForced = computed(() => auth.mustChangePassword)

// 默认 admin/admin(或管理员重置密码)登录后强制弹出改密,避免一直使用弱密码。
// 服务端在改密前只放行 /api/auth/me、退出与改密,因此设置向导页同样需要先改密。
watch(
  [() => auth.mustChangePassword, () => route.path],
  ([need]) => {
    if (need) pwOpen.value = true
  },
  { immediate: true },
)

withDefaults(defineProps<{ showNavToggle?: boolean; collapsed?: boolean }>(), { showNavToggle: false, collapsed: false })
const emit = defineEmits<{ 'toggle-nav': []; 'toggle-nav-collapse': []; help: [] }>()

const themeOpen = ref(false)
const userOpen = ref(false)
const themeWrap = ref<HTMLElement | null>(null)
const userWrap = ref<HTMLElement | null>(null)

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
  void router.push('/settings')
}
</script>

<template>
  <header class="topbar">
    <div class="topbar__left">
      <button v-if="showNavToggle" class="topbar__btn" type="button" title="菜单" @click="emit('toggle-nav')">
        <LnIcon name="list" :size="20" />
      </button>
      <button v-else class="topbar__collapse" type="button" :title="collapsed ? '展开侧栏' : '收起侧栏'" @click="emit('toggle-nav-collapse')">
        <LnIcon name="list" :size="17" />
      </button>
      <button class="topbar__search" type="button" title="搜索 (Ctrl+K)" @click="goSearch">
        <LnIcon name="search" :size="16" />
        <span class="topbar__search-ph">搜索文件、照片、消息…（支持正文索引）</span>
        <kbd class="topbar__kbd">Ctrl K</kbd>
      </button>
    </div>

    <div class="topbar__actions">
      <div class="topbar__seg" role="group" aria-label="界面尺寸">
        <button
          v-for="s in SIZE_META"
          :key="s.id"
          type="button"
          :class="{ on: ui.size === s.id }"
          :title="`界面尺寸：${s.label}`"
          @click="ui.setSize(s.id)"
        >{{ s.label }}</button>
      </div>

      <NotificationBell />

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
        <button class="topbar__avatar" type="button" title="账号" @click="userOpen = !userOpen">
          {{ (auth.username || 'U').slice(0, 1).toUpperCase() }}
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
  height: calc(var(--touch-target) - 6px);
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
  min-height: calc(var(--touch-target) - 8px);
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

.topbar__collapse {
  width: 32px;
  height: 32px;
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: 8px;
  background: var(--l-surface-high);
  color: var(--l-text-dim);
  transition: background var(--dur-fast) var(--ease), color var(--dur-fast) var(--ease);
}
.topbar__collapse:hover { background: color-mix(in srgb, var(--l-text-dim) 18%, var(--l-surface)); color: var(--l-text); }

.topbar__search {
  flex: 1;
  max-width: 440px;
  display: inline-flex;
  align-items: center;
  gap: var(--sp-2);
  height: 34px;
  margin-left: var(--sp-2);
  padding: 0 var(--sp-3);
  border-radius: 9px;
  background: var(--l-surface-high);
  color: var(--l-text-dim);
  text-align: left;
  transition: background var(--dur-fast) var(--ease);
}
.topbar__search:hover { background: color-mix(in srgb, var(--l-text-dim) 14%, var(--l-surface)); }
.topbar__search-ph {
  flex: 1;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
  font-size: var(--fs-caption);
}
.topbar__kbd {
  flex: none;
  padding: 1px 6px;
  border-radius: 5px;
  border: var(--stroke) solid var(--l-outline);
  background: var(--l-surface);
  font-size: 10.5px;
  color: var(--l-text-dim);
}

.topbar__seg {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  padding: 3px;
  border-radius: var(--radius-md);
  background: var(--l-surface-high);
}
.topbar__seg button {
  min-height: calc(var(--touch-target) - 26px);
  padding: 0 10px;
  border-radius: var(--radius-sm);
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
  transition: background var(--dur-fast) var(--ease), color var(--dur-fast) var(--ease);
}
.topbar__seg button:hover { color: var(--l-text); }
.topbar__seg button.on { background: var(--l-surface); color: var(--l-primary); box-shadow: 0 1px 2px rgb(15 23 42 / 8%); }

.topbar__avatar {
  width: 32px;
  height: 32px;
  border-radius: 50%;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  background: var(--l-primary);
  color: var(--l-on-primary);
  font-size: var(--fs-caption);
  font-weight: 700;
}
</style>
