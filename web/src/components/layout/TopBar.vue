<script setup lang="ts">
// 顶栏:品牌 + 连接状态 + 搜索 + 主题菜单 + 用户菜单 + 设置。
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import SessionsModal from '@/components/settings/SessionsModal.vue'
import PasswordModal from '@/components/settings/PasswordModal.vue'
import NotificationBell from './NotificationBell.vue'
import FeedbackDialog from '@/components/feedback/FeedbackDialog.vue'
import { useAuthStore } from '@/stores/auth'
import { useUiStore, THEME_META } from '@/stores/ui'
import { useUpdateStore } from '@/stores/update'

const router = useRouter()
const route = useRoute()
const auth = useAuthStore()
const ui = useUiStore()
const updateStore = useUpdateStore()

function onUpdateBadge() {
  void router.push({ path: '/settings', query: { section: 'system' } })
}

const sessionsOpen = ref(false)
const pwOpen = ref(false)
const fbOpen = ref(false)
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
const emit = defineEmits<{ 'toggle-nav': []; 'toggle-nav-collapse': []; help: []; command: [] }>()

const userOpen = ref(false)
const userWrap = ref<HTMLElement | null>(null)

function closeMenus(e: MouseEvent) {
  if (userWrap.value && !userWrap.value.contains(e.target as Node)) userOpen.value = false
}
onMounted(() => document.addEventListener('click', closeMenus))
onBeforeUnmount(() => document.removeEventListener('click', closeMenus))

/* 主题选择:自绘弹层(原生 select 的下拉样式不可控,视觉上很朴素)。 */
const themeOpen = ref(false)
const themeBtn = ref<HTMLElement | null>(null)
const themePos = ref({ left: 0, top: 0 })
const themeCurrent = computed(() => THEME_META.find((t) => t.id === ui.resolved) ?? THEME_META[0])
const themeChoiceLabel = computed(() => (ui.choice === 'system' ? '跟随系统' : themeCurrent.value.label))

function placeTheme() {
  const el = themeBtn.value
  if (!el) return
  const r = el.getBoundingClientRect()
  const w = 316
  themePos.value = {
    left: Math.max(8, Math.min(window.innerWidth - w - 8, r.right - w)),
    top: r.bottom + 8,
  }
}
function toggleTheme() {
  themeOpen.value = !themeOpen.value
  if (themeOpen.value) placeTheme()
}
function pickTheme(id: (typeof THEME_META)[number]['id'] | 'system') {
  ui.setChoice(id)
  themeOpen.value = false
}
function closeTheme(e: Event) {
  if (!themeOpen.value) return
  const t = e.target as Node
  if (themeBtn.value?.contains(t)) return
  if ((t as HTMLElement).closest?.('.theme-pop')) return
  themeOpen.value = false
}
function escTheme(e: KeyboardEvent) {
  if (e.key === 'Escape' && themeOpen.value) themeOpen.value = false
}
onMounted(() => {
  document.addEventListener('pointerdown', closeTheme, true)
  document.addEventListener('keydown', escTheme)
  window.addEventListener('resize', placeTheme)
  window.addEventListener('scroll', placeTheme, true)
})
onBeforeUnmount(() => {
  document.removeEventListener('pointerdown', closeTheme, true)
  document.removeEventListener('keydown', escTheme)
  window.removeEventListener('resize', placeTheme)
  window.removeEventListener('scroll', placeTheme, true)
})

function goSearch() {
  emit('command')
}

async function onLogout() {
  userOpen.value = false
  await auth.doLogout()
  router.push('/login')
}

function onFeedback() {
  userOpen.value = false
  fbOpen.value = true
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

function onProfile() {
  userOpen.value = false
  void router.push('/profile')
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
      <div class="topbar__group topbar__group--theme">
        <button
          ref="themeBtn"
          class="theme-btn"
          :class="{ 'theme-btn--on': themeOpen }"
          type="button"
          title="主题"
          :aria-label="`主题：${themeChoiceLabel}`"
          aria-haspopup="menu"
          :aria-expanded="themeOpen"
          data-testid="theme-btn"
          @click="toggleTheme"
        >
          <span class="theme-btn__dot" :class="`theme-btn__dot--${themeCurrent.id}`" aria-hidden="true" />
          <span class="theme-btn__label">{{ themeChoiceLabel }}</span>
          <LnIcon name="chevron-down" :size="14" class="theme-btn__caret" />
        </button>
        <Teleport to="body">
          <div
            v-if="themeOpen"
            class="theme-pop ln-pop"
            role="menu"
            data-testid="theme-menu"
            :style="{ left: `${themePos.left}px`, top: `${themePos.top}px` }"
          >
            <p class="theme-pop__head">界面主题</p>
            <div class="theme-pop__grid">
              <button
                v-for="t in THEME_META"
                :key="t.id"
                class="theme-opt"
                :class="{ 'is-on': ui.choice === t.id }"
                type="button"
                role="menuitemradio"
                :aria-checked="ui.choice === t.id"
                :data-testid="`theme-opt-${t.id}`"
                @click="pickTheme(t.id)"
              >
                <span class="theme-opt__preview" :class="`theme-opt__preview--${t.id}`" aria-hidden="true">
                  <i class="theme-opt__bar" />
                  <i class="theme-opt__bar theme-opt__bar--short" />
                </span>
                <span class="theme-opt__label">{{ t.label }}</span>
                <span v-if="ui.choice === t.id" class="theme-opt__check" aria-hidden="true">✓</span>
              </button>
            </div>
            <button
              class="ln-pop__item theme-pop__sys"
              :class="{ 'is-on': ui.choice === 'system' }"
              type="button"
              role="menuitemradio"
              :aria-checked="ui.choice === 'system'"
              data-testid="theme-opt-system"
              @click="pickTheme('system')"
            >
              <LnIcon name="monitor" :size="16" />
              <span class="ln-pop__label">跟随系统</span>
              <span class="ln-pop__hint">按系统深色/浅色自动切换</span>
            </button>
          </div>
        </Teleport>
      </div>

      <span class="topbar__divider" aria-hidden="true" />

      <div class="topbar__group topbar__group--icons">
        <button class="topbar__btn" type="button" title="键盘快捷键 (?)" @click="emit('help')">
          <LnIcon name="info" :size="18" />
        </button>

        <LnBtn
          class="topbar__btn topbar__fb-btn"
          variant="ghost"
          icon="chat"
          title="反馈与建议"
          aria-label="反馈与建议"
          data-testid="topbar-feedback"
          @click="onFeedback"
        />

        <NotificationBell />

        <LnBtn
          v-if="updateStore.hasUpdate.value"
          class="topbar__btn topbar__upd-btn"
          variant="ghost"
          icon="download"
          :title="`发现服务端新版本 v${updateStore.latestVersion.value}，点击前往检查更新`"
          :aria-label="`发现新版本 v${updateStore.latestVersion.value}`"
          data-testid="topbar-update"
          @click="onUpdateBadge"
        />

        <button class="topbar__btn" type="button" title="系统设置" @click="onSettings">
          <LnIcon name="settings" :size="18" />
        </button>
      </div>

      <span class="topbar__divider" aria-hidden="true" />

      <div ref="userWrap" class="topbar__menu-wrap">
        <button class="topbar__avatar" type="button" title="个人中心" data-testid="topbar-avatar" @click="userOpen = !userOpen">
          <img v-if="auth.avatarUrl" class="topbar__avatar-img" :src="auth.avatarUrl" alt="头像">
          <span v-else>{{ (auth.displayName || auth.username || 'U').slice(0, 1).toUpperCase() }}</span>
        </button>
        <Transition name="pop">
          <div v-if="userOpen" class="topbar__pop topbar__pop--right ln-pop">
            <div class="topbar__um-head">
              <span class="topbar__um-name">{{ auth.username || '单用户模式' }}</span>
              <span class="topbar__um-role">{{ auth.role || 'admin' }}</span>
            </div>
            <LnBtn class="topbar__pop-item ln-pop__item" variant="ghost" size="sm" icon="user" data-testid="topbar-profile" @click="onProfile">个人中心</LnBtn>
            <button class="topbar__pop-item ln-pop__item" type="button" @click="onPw"><LnIcon name="key" :size="15" class="ln-pop__icon" /><span class="ln-pop__label">修改密码</span></button>
            <LnBtn class="topbar__pop-item ln-pop__item" variant="ghost" size="sm" icon="chat" data-testid="topbar-feedback-menu" @click="onFeedback">反馈与建议</LnBtn>
            <button class="topbar__pop-item ln-pop__item" type="button" @click="onSessions"><LnIcon name="monitor" :size="15" class="ln-pop__icon" /><span class="ln-pop__label">活跃会话</span></button>
            <button class="topbar__pop-item ln-pop__item" type="button" @click="onLock"><LnIcon name="lock" :size="15" class="ln-pop__icon" /><span class="ln-pop__label">锁定屏幕</span></button>
            <button class="topbar__pop-item ln-pop__item ln-pop__item--danger" type="button" @click="onLogout">
              <LnIcon name="logout" :size="15" class="ln-pop__icon" /><span class="ln-pop__label">退出登录</span>
            </button>
          </div>
        </Transition>
      </div>
    </div>

    <FeedbackDialog v-model:open="fbOpen" />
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
  flex: 1 1 auto;
  min-width: 0;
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
  flex: none;
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
/* ① 主题:带文字的芯片,独立内边距 + 轻边框 */
.topbar__group {
  display: flex;
  align-items: center;
}
.topbar__group--theme { flex: none; }
/* ② 纯图标组:统一命中区 = --touch-target、18px 图标、10px 圆角 */
.topbar__group--icons { gap: 2px; }
.topbar__fb-btn { min-height: var(--icon-hit); height: var(--icon-hit); width: var(--icon-hit); padding: 0; border-radius: var(--radius-md); color: var(--l-text-dim); }
.topbar__fb-btn:hover { color: var(--l-primary); background: var(--l-surface-high); }
.topbar__upd-btn {
  position: relative;
  min-height: var(--icon-hit);
  height: var(--icon-hit);
  width: var(--icon-hit);
  padding: 0;
  border-radius: var(--radius-md);
  color: var(--l-primary);
}
.topbar__upd-btn:hover { background: var(--l-surface-high); }
.topbar__upd-btn::after {
  content: '';
  position: absolute;
  top: 7px;
  right: 7px;
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--l-primary);
  border: 2px solid var(--l-surface);
  pointer-events: none;
}
.topbar__btn {
  width: var(--touch-target);
  height: var(--touch-target);
  flex: none;
  padding: 0;
  display: grid;
  place-items: center;
  border-radius: var(--radius-md);
  color: var(--l-text-dim);
  transition: background-color var(--dur-fast) var(--ease), color var(--dur-fast) var(--ease),
    transform var(--dur-fast) var(--ease);
}
.topbar__btn:not(:disabled):active { transform: scale(0.94); }
.topbar__btn:hover { background: var(--l-surface-high); color: var(--l-text); }
/* 组间竖分隔:比单纯加大间距更有节奏感,又不抢视觉 */
.topbar__divider {
  flex: none;
  width: var(--stroke);
  height: 18px;
  margin: 0 1px;
  border-radius: var(--radius-pill);
  background: var(--l-outline);
}
/* ③ 用户菜单容器(浮层定位锚点) */
.topbar__menu-wrap {
  position: relative;
  display: flex;
  align-items: center;
  flex: none;
}

.theme-btn {
  display: inline-flex; align-items: center; gap: 8px; height: var(--touch-target); padding: 0 10px 0 9px;
  border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-sm);
  background: var(--l-surface-high); color: var(--l-text); font-size: var(--fs-caption); font-weight: 500;
  cursor: pointer; transition: border-color 0.15s ease, box-shadow 0.15s ease, background-color 0.15s ease;
  white-space: nowrap;
}
.theme-btn:hover { border-color: var(--l-primary); background: var(--l-surface-high); }
.theme-btn--on, .theme-btn:focus-visible {
  border-color: var(--l-primary);
  box-shadow: var(--sh-ring-primary);
  outline: none;
}
.theme-btn__dot { width: 16px; height: 16px; border-radius: 50%; flex: none; box-shadow: var(--sh-hl-ring); }
.theme-btn__dot--blue { background: linear-gradient(135deg, #0B0D11 50%, #6EA8FE 50%); }
.theme-btn__dot--green { background: linear-gradient(135deg, #06100C 50%, #59D3A6 50%); }
.theme-btn__dot--amber { background: linear-gradient(135deg, #100D08 50%, #E7B368 50%); }
.theme-btn__dot--rose { background: linear-gradient(135deg, #120B14 50%, #C08BD9 50%); }
.theme-btn__dot--teal { background: linear-gradient(135deg, #07131A 50%, #4FB8C9 50%); }
.theme-btn__dot--celadon { background: linear-gradient(135deg, #E8F1ED 50%, #286C5C 50%); }
.theme-btn__dot--cloud { background: linear-gradient(135deg, #F4F6FA 50%, #285BC8 50%); }
.theme-btn__dot--sand { background: linear-gradient(135deg, #FAF6F1 50%, #A0521B 50%); }
.theme-btn__dot--lilac { background: linear-gradient(135deg, #F5F4FA 50%, #6050E2 50%); }
.theme-btn__dot--blush { background: linear-gradient(135deg, #FAF1F3 50%, #A93D55 50%); }
.theme-btn__label { max-width: 64px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.theme-btn__caret { color: var(--l-text-dim); flex: none; }

.theme-pop {
  position: fixed; z-index: 1200; width: 316px; padding: 10px;
  border: var(--stroke) solid var(--l-outline); border-radius: var(--pop-radius);
  background: var(--l-surface); box-shadow: var(--pop-shadow);
}
.theme-pop__head { margin: 2px 6px 8px; color: var(--l-text-dim); font-size: var(--fs-caption); letter-spacing: 0.04em; }
.theme-pop__grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 4px; }
.theme-opt {
  display: flex; align-items: center; gap: 8px; height: var(--pop-item-h); padding: 0 8px;
  border: 0; border-radius: var(--pop-item-radius); background: transparent;
  color: var(--l-text); font-size: var(--fs-caption); cursor: pointer; text-align: left;
  transition: background-color 0.14s ease;
}
.theme-opt:hover { background: var(--l-surface-high); }
.theme-opt.is-on {
  background: var(--l-surface-high);
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 12%, transparent);
  color: var(--l-primary);
  font-weight: 600;
}
.theme-opt__preview {
  position: relative; display: flex; flex-direction: column; justify-content: flex-end; gap: 2px;
  width: 34px; height: 22px; padding: 4px; border-radius: var(--radius-sm); flex: none; overflow: hidden;
  box-shadow: var(--sh-ring-neutral);
}
.theme-opt__preview--blue { background: #0B0D11; }
.theme-opt__preview--green { background: #06100C; }
.theme-opt__preview--amber { background: #100D08; }
.theme-opt__preview--rose { background: #120B14; }
.theme-opt__preview--teal { background: #07131A; }
.theme-opt__preview--celadon { background: #E8F1ED; }
.theme-opt__preview--cloud { background: #F4F6FA; }
.theme-opt__preview--sand { background: #FAF6F1; }
.theme-opt__preview--lilac { background: #F5F4FA; }
.theme-opt__preview--blush { background: #FAF1F3; }
.theme-opt__bar { display: block; height: 3px; border-radius: 2px; background: currentColor; opacity: 0.55; }
.theme-opt__bar--short { width: 60%; }
.theme-opt__preview--blue { color: #6EA8FE; }
.theme-opt__preview--green { color: #59D3A6; }
.theme-opt__preview--amber { color: #E7B368; }
.theme-opt__preview--rose { color: #C08BD9; }
.theme-opt__preview--teal { color: #4FB8C9; }
.theme-opt__preview--celadon { color: #286C5C; }
.theme-opt__preview--cloud { color: #285BC8; }
.theme-opt__preview--sand { color: #A0521B; }
.theme-opt__preview--lilac { color: #6050E2; }
.theme-opt__preview--blush { color: #A93D55; }
.theme-opt__label { flex: 1 1 auto; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.theme-opt__check { flex: none; color: var(--l-primary); font-size: var(--fs-caption); }
.theme-pop__sys { width: 100%; margin-top: 6px; border-top: 1px solid var(--l-outline); border-radius: 0 0 var(--pop-item-radius) var(--pop-item-radius); }
.theme-pop__sys .ln-pop__hint { margin-left: auto; }

.pop-enter-active, .pop-leave-active { transition: opacity var(--dur-fast) var(--ease), transform var(--dur-fast) var(--ease); }
.pop-enter-from, .pop-leave-to { opacity: 0; transform: translateY(-4px); }

.topbar__collapse {
  width: var(--touch-target);
  height: var(--touch-target);
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: var(--radius-sm);
  background: var(--l-surface-high);
  color: var(--l-text-dim);
  transition: background var(--dur-fast) var(--ease), color var(--dur-fast) var(--ease);
}
.topbar__collapse:hover { background: var(--l-surface); background: color-mix(in srgb, var(--l-text-dim) 18%, var(--l-surface)); color: var(--l-text); }

.topbar__search {
  flex: 1 1 auto;
  min-width: 0;
  max-width: 440px;
  display: inline-flex;
  align-items: center;
  gap: var(--sp-2);
  height: var(--touch-target);
  margin-left: var(--sp-2);
  padding: 0 var(--sp-3);
  border-radius: var(--radius-sm);
  background: var(--l-surface-high);
  color: var(--l-text-dim);
  text-align: left;
  transition: background var(--dur-fast) var(--ease);
}
.topbar__search:hover { background: var(--l-surface); background: color-mix(in srgb, var(--l-text-dim) 14%, var(--l-surface)); }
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
  font-size: var(--fs-xs);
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
.topbar__seg button.on { background: var(--l-surface); color: var(--l-primary); box-shadow: var(--sh-ink-1); }

.topbar__avatar {
  width: var(--touch-target);
  height: var(--touch-target);
  flex: none;
  border-radius: 50%;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  background: var(--l-primary);
  color: var(--l-on-primary);
  font-size: var(--fs-sm);
  font-weight: 700;
  letter-spacing: 0.02em;
  transition: box-shadow var(--dur-fast) var(--ease), filter var(--dur-fast) var(--ease);
}
.topbar__avatar-img { width: 100%; height: 100%; border-radius: 50%; object-fit: cover; }
.topbar__avatar:hover {
  filter: brightness(1.06);
  box-shadow: 0 0 0 3px var(--l-outline);
  box-shadow: var(--sh-ring-primary);
}
/* 用户浮层:底色/描边/阴影沿用 ln-pop,这里只补定位与用户块头部 */
.topbar__pop {
  position: absolute;
  top: calc(100% + 12px);
  right: 0;
  width: 232px;
  z-index: 200;
}
.topbar__pop--right { right: 0; }
.topbar__um-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-2);
  padding: 2px 10px 10px;
  margin-bottom: var(--sp-1);
  border-bottom: var(--stroke) solid var(--l-outline);
}
/* 弹出菜单里的 LnBtn 要和其他 ln-pop__item 一样左对齐:
 * LnBtn 自身是 justify-content:center + 文字不撑开,单加 class 不够,用 :deep 压过其 scoped 样式。 */
.topbar__pop :deep(.topbar__pop-item.ln-btn) {
  justify-content: flex-start;
  min-height: var(--pop-item-h);
  padding: 0 10px;
  font-size: var(--fs-sm);
  font-weight: inherit;
}
.topbar__pop :deep(.topbar__pop-item.ln-btn .ln-btn__text) {
  flex: 1 1 auto;
  text-align: left;
}
.topbar__um-name {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--fs-sm);
  font-weight: 600;
}
.topbar__um-role {
  flex: none;
  padding: 1px 8px;
  border-radius: var(--radius-pill);
  background: var(--l-primary);
  color: var(--l-on-primary);
  font-size: var(--fs-xs);
}

/* 窄屏:顶栏只保留必要元素,主题按钮收成一个色点 */
@media (max-width: 900px) {
  .topbar { padding: 0 var(--sp-2); }
  .topbar__actions { gap: 4px; }
  .topbar__divider { display: none; }
  .topbar__search { margin-left: 0; }
  .topbar__kbd { display: none; }
  .theme-btn {
    width: var(--touch-target);
    height: var(--touch-target);
    padding: 0;
    justify-content: center;
    background: transparent;
    border-color: var(--l-outline);
    border-radius: 50%;
  }
  .theme-btn__label,
  .theme-btn__caret { display: none; }
}
</style>
