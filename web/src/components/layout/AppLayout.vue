<script setup lang="ts">
// 应用壳:顶栏 + 侧栏(桌面常驻 / ≤899px 抽屉)+ 主区路由出口 + 锁屏罩层。
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import TopBar from './TopBar.vue'
import SideNav from './SideNav.vue'
import LockOverlay from './LockOverlay.vue'
import CommandPalette from './CommandPalette.vue'
import TaskCenter from '@/components/taskcenter/TaskCenter.vue'
import { useTaskStore } from '@/stores/tasks'
import { useUpdateStore } from '@/stores/update'
import PlayerModal from '@/features/player/PlayerModal.vue'
import MiniPlayer from '@/components/player/MiniPlayer.vue'
import ImageViewer from '@/features/image/ImageViewer.vue'
import LnDrawer from '@/components/ui/LnDrawer.vue'
import { useRoute } from 'vue-router'
import LnToastHost from '@/components/ui/LnToastHost.vue'
import LnModal from '@/components/ui/LnModal.vue'
import LnConfirmHost from '@/components/ui/LnConfirmHost.vue'
import { useAppStore } from '@/stores/app'
import { useAuthStore } from '@/stores/auth'
import { useUiStore } from '@/stores/ui'
import { apiOffline, emitRecovered, setOnline } from '@/api/offline'
import { cacheAgeText } from '@/lib/offlineState'
import { health } from '@/api/modules/system'
import { useAudioController } from '@/lib/audioController'
import { useHotkeys } from '@/lib/hotkeys'

const MOBILE_MAX = 900

const app = useAppStore()
const auth = useAuthStore()
const ui = useUiStore()
const tasks = useTaskStore()
const updateStore = useUpdateStore()
const route = useRoute()
// /tasks 是整页任务中心、/space 底部是输入框,fab 在这两处会盖住操作
const hideTaskFab = computed(() => route.path === '/tasks' || route.path === '/space')
// 全局音频控制器:桥接 player store 与 audioEngine(音乐页内嵌卡 + 迷你播放器共用)。
useAudioController()

// Ctrl+K 唤起命令面板(文件 + 设置 + 动作一入口)
const paletteOpen = ref(false)
function onKeydown(e: KeyboardEvent) {
  if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'k') {
    e.preventDefault()
    paletteOpen.value = !paletteOpen.value
  }
}

const drawerOpen = ref(false)
const helpOpen = ref(false)
const isMobile = ref(window.innerWidth <= MOBILE_MAX)

// ? 打开键盘快捷键帮助(输入框内不拦截)
useHotkeys({ '?': () => (helpOpen.value = true) })

/** 快捷键说明分组:与各视图内实际注册的键位保持一致。 */
const HOTKEY_GROUPS = [
  { title: '全局', items: [['Ctrl + K', '命令面板（文件/设置/动作）'], ['?', '快捷键帮助'], ['Alt + ←', '返回上一级']] },
  { title: '文件浏览', items: [['↑ / ↓', '移动光标'], ['Home / End', '首项 / 末项'], ['PgUp / PgDn', '翻页'], ['Shift + 点击', '范围多选'], ['Ctrl + 点击', '单项多选'], ['空格', '预览'], ['u / n / r / v', '上一级 / 新建 / 重命名 / 查看']] },
  { title: '保险箱', items: [['↑ / ↓', '移动光标'], ['Enter / 空格', '打开 / 预览'], ['Delete / Backspace', '删除'], ['u / n / m / l / e / d', '上一级 / 新建 / 移动 / 上锁 / 导出 / 详情']] },
  { title: '播放器', items: [['j / l', '后退 / 前进 10 秒'], ['k / 空格', '播放 / 暂停'], ['f', '全屏'], ['p', '画中画'], ['n / b', '下一集 / 循环模式'], ['[ / ]', '减速 / 加速']] },
  { title: '对话框', items: [['Enter', '确认'], ['Esc', '取消']] },
]

function onResize() {
  const nowMobile = window.innerWidth <= MOBILE_MAX
  isMobile.value = nowMobile
  if (!nowMobile) drawerOpen.value = false
}

/** 断网/不稳定时顶部提示条:恢复(online 事件 + 一次探测成功)后消失并静默刷新当前页。 */
function syncOnline() {
  const wasOnline = apiOffline.online
  const online = navigator.onLine
  setOnline(online)
  ui.setOnline(online)
  if (!online) return
  // 由离线/不稳定回到在线:探测一次,成功后才触发「已恢复」,避免浏览器假在线。
  if (!wasOnline || apiOffline.state !== 'online') void probeRecover()
}

let probing = false
async function probeRecover() {
  if (probing) return
  probing = true
  try {
    await health() // 走统一 api(),成功会自动清零连续失败计数
    setOnline(navigator.onLine)
    if (apiOffline.state === 'online') emitRecovered()
  } catch {
    /* 探测仍失败:保持 offline/degraded 状态,不触发刷新 */
  } finally {
    probing = false
  }
}

/** 顶部横幅文案:离线展示缓存(带数据新鲜度),不稳定提示可能过期。 */
const offlineText = computed(() => {
  if (apiOffline.state === 'offline') {
    const age = apiOffline.cacheAt ? cacheAgeText(apiOffline.cacheAt, Date.now()) : ''
    return age
      ? `当前离线,正在显示缓存内容(数据来自${age});恢复后自动刷新`
      : '当前离线,正在显示缓存内容;恢复后自动刷新'
  }
  if (apiOffline.state === 'degraded') return '连接不稳定,部分内容可能不是最新;恢复后会自动刷新'
  return ''
})

onMounted(() => {
  syncOnline()
  window.addEventListener('online', syncOnline)
  window.addEventListener('offline', syncOnline)
  window.addEventListener('resize', onResize)
  window.addEventListener('keydown', onKeydown)
  void app.refreshHealth()
  void app.refreshLibs()
  void app.refreshSpaceUnread()
  void app.refreshNotifications()
  app.startPolling()
  tasks.start()
  updateStore.start()
})
onBeforeUnmount(() => {
  window.removeEventListener('online', syncOnline)
  window.removeEventListener('offline', syncOnline)
  window.removeEventListener('resize', onResize)
  window.removeEventListener('keydown', onKeydown)
  app.stopPolling()
  tasks.stopStream()
  updateStore.stop()
})
</script>

<template>
  <div class="shell" :class="{ 'shell--nav-collapsed': ui.navCollapsed }">
    <aside v-if="!isMobile" class="shell__sidebar" aria-label="主导航">
      <SideNav :space-unread="app.spaceUnread" :collapsed="ui.navCollapsed" />
    </aside>

    <div class="shell__body">
      <TopBar
        :show-nav-toggle="isMobile"
        :collapsed="ui.navCollapsed"
        @toggle-nav="drawerOpen = true"
        @toggle-nav-collapse="ui.toggleNav()"
        @help="helpOpen = true"
        @command="paletteOpen = true"
      />

      <LnDrawer v-model="drawerOpen" side="left" title="导航">
        <SideNav :mobile="true" :space-unread="app.spaceUnread" />
      </LnDrawer>

      <div
        v-if="offlineText"
        class="offline-bar"
        :class="{ 'offline-bar--degraded': apiOffline.state === 'degraded' }"
        role="status"
        aria-live="polite"
      >
        {{ offlineText }}
      </div>
      <main class="shell__main">
        <RouterView v-slot="{ Component, route: r }">
          <!-- 不再用 mode="out-in" 过渡:快速连续切页时离场动画会阻塞新页面挂载,
               表现为空白/页面加载不出来;改为纯 CSS 入场动画,不阻塞挂载也不延迟响应。 -->
          <component :is="Component" v-if="Component" :key="r.path" />
        </RouterView>
      </main>
    </div>

    <LockOverlay v-if="auth.locked" />
    <CommandPalette v-model:open="paletteOpen" />
    <TaskCenter :hide-fab="hideTaskFab" />
    <PlayerModal />
    <MiniPlayer />
    <ImageViewer />

    <LnModal v-model="helpOpen" title="键盘快捷键" width="520px">
      <div v-for="g in HOTKEY_GROUPS" :key="g.title" class="hk">
        <h3 class="hk__title">{{ g.title }}</h3>
        <div v-for="[key, label] in g.items" :key="key + label" class="hk__row">
          <span class="hk__keys">
            <kbd v-for="part in key.split(' / ')" :key="part" class="hk__kbd">{{ part }}</kbd>
          </span>
          <span class="hk__label">{{ label }}</span>
        </div>
      </div>
    </LnModal>

    <LnToastHost />
  </div>
  <LnConfirmHost />
  </template>

<style scoped>
.shell {
  height: 100vh;
  height: 100dvh;
  overflow: hidden;
  display: flex;
  flex-direction: row;
  background: var(--l-ink);
}
/* 侧栏优先:顶栏只占主区宽度,不再横跨整屏 */
.shell__body {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  min-height: 0;
  overflow: hidden;
}
.shell__sidebar {
  position: relative;
  width: var(--sidebar-w);
  flex: none;
  height: 100%;
  min-height: 0;
  overflow: hidden;
  background: var(--l-surface);
  border-right: var(--stroke) solid var(--l-outline);
  transition: width var(--dur) var(--ease);
}
.shell--nav-collapsed .shell__sidebar { width: 76px; }
.shell__collapse {
  position: absolute;
  right: -12px;
  top: 50%;
  width: 24px;
  height: 24px;
  margin-top: -12px;
  display: none;
  align-items: center;
  justify-content: center;
  border: var(--stroke) solid var(--l-outline);
  border-radius: 50%;
  background: var(--l-surface);
  color: var(--l-text-dim);
  z-index: 3;
}
.shell__sidebar:hover .shell__collapse,
.shell__collapse:focus-visible { display: inline-flex; }
.shell__collapse:hover { color: var(--l-primary); border-color: var(--l-primary); }
.shell__main {
  flex: 1;
  min-width: 0;
  /* 纵向 flex:页面可用 flex:1 撑满可视高度(文件浏览/保险箱),其余页面按内容高度滚动 */
  display: flex;
  flex-direction: column;
  overflow-y: auto;
  overscroll-behavior: contain;
  padding: var(--sp-4) clamp(var(--sp-4), 2.2vw, var(--sp-8)) var(--sp-8);
  width: 100%;
}
/* 内容宽度:随视口放宽(--page-max-fluid),只有超宽屏(>2560px)才留上限。
   之前的固定 1600px 上限会让 2K/4K 屏两边各空出两三百像素 —— 那正是
   「界面两边空出一大片」的来源;现在正文几乎铺满可用宽度,行宽由各页自身的
   栅格/换行控制。 */
.shell__main > :deep(*) {
  width: 100%;
  max-width: var(--page-max-fluid);
  margin-inline: auto;
}
/* 页面入场:淡入 + 6px 上移(仅 CSS 动画,不参与路由过渡状态机);与 reduced-motion 兼容 */
/* 不要用 both/forwards:动画结束后残留的 transform 会让 fixed 子元素(多选批量条等)
   改以页面容器为包含块,位置和底部留白全部偏掉。 */
.shell__main > :deep(*) { animation: pageIn var(--dur) var(--ease-out-expo); }
@keyframes pageIn { from { opacity: 0; transform: translateY(6px); } to { opacity: 1; transform: none; } }
@media (prefers-reduced-motion: reduce) { .shell__main > :deep(*) { animation: none; } }

.hk + .hk { margin-top: var(--sp-4); }
.hk__title {
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
  font-weight: 600;
  margin-bottom: var(--sp-2);
}
.hk__row {
  display: flex;
  align-items: center;
  gap: var(--sp-3);
  min-height: var(--icon-hit-sm);
  font-size: var(--fs-sm);
}
.hk__keys {
  display: inline-flex;
  gap: 4px;
  flex: none;
  width: 168px;
}
.hk__kbd {
  display: inline-block;
  padding: 2px 6px;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-sm);
  background: var(--l-surface-high);
  font-family: ui-monospace, monospace;
  font-size: var(--fs-xs);
  color: var(--l-text);
  line-height: 1.4;
}
.hk__label { color: var(--l-text-dim); }
@media (max-width: 900px) {
  .shell__main { padding: var(--sp-3); }
}
.offline-bar {
  flex: none;
  padding: 6px var(--sp-4);
  font-size: var(--fs-caption);
  text-align: center;
  color: var(--l-text);
  background: rgb(242 200 121 / 22%);
  background: var(--l-amber);  background: color-mix(in srgb, var(--l-amber) 22%, transparent);
  border-bottom: var(--stroke) solid var(--l-outline);
}
.offline-bar--degraded {
  background: rgb(239 68 68 / 16%);
  background: var(--l-danger);  background: color-mix(in srgb, var(--l-danger) 16%, transparent);
}
</style>
