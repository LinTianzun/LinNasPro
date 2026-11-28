<script setup lang="ts">
// 应用壳:顶栏 + 侧栏(桌面常驻 / ≤899px 抽屉)+ 主区路由出口 + 锁屏罩层。
import { onBeforeUnmount, onMounted, ref } from 'vue'
import TopBar from './TopBar.vue'
import SideNav from './SideNav.vue'
import LockOverlay from './LockOverlay.vue'
import UploadPanel from '@/components/upload/UploadPanel.vue'
import PlayerModal from '@/features/player/PlayerModal.vue'
import MiniPlayer from '@/components/player/MiniPlayer.vue'
import ImageViewer from '@/features/image/ImageViewer.vue'
import LnDrawer from '@/components/ui/LnDrawer.vue'
import { useRouter } from 'vue-router'
import LnToastHost from '@/components/ui/LnToastHost.vue'
import { useAppStore } from '@/stores/app'
import { useAuthStore } from '@/stores/auth'
import { useAudioController } from '@/lib/audioController'

const MOBILE_MAX = 899

const app = useAppStore()
const auth = useAuthStore()
const router = useRouter()
// 全局音频控制器:桥接 player store 与 audioEngine(音乐页内嵌卡 + 迷你播放器共用)。
useAudioController()

// Ctrl+K 全局搜索(旧版同款快捷键)
function onKeydown(e: KeyboardEvent) {
  if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'k') {
    e.preventDefault()
    void router.push('/search')
  }
}

const drawerOpen = ref(false)
const isMobile = ref(window.innerWidth <= MOBILE_MAX)

function onResize() {
  const nowMobile = window.innerWidth <= MOBILE_MAX
  isMobile.value = nowMobile
  if (!nowMobile) drawerOpen.value = false
}

onMounted(() => {
  window.addEventListener('resize', onResize)
  window.addEventListener('keydown', onKeydown)
  void app.refreshHealth()
  void app.refreshLibs()
  app.startPolling()
})
onBeforeUnmount(() => {
  window.removeEventListener('resize', onResize)
  window.removeEventListener('keydown', onKeydown)
  app.stopPolling()
})
</script>

<template>
  <div class="shell">
    <TopBar :show-nav-toggle="isMobile" @toggle-nav="drawerOpen = true" />

    <div class="shell__body">
      <aside v-if="!isMobile" class="shell__sidebar">
        <SideNav />
      </aside>

      <LnDrawer v-model="drawerOpen" side="left" title="导航">
        <SideNav :mobile="true" />
      </LnDrawer>

      <main class="shell__main">
        <RouterView />
      </main>
    </div>

    <LockOverlay v-if="auth.locked" />
    <UploadPanel />
    <PlayerModal />
    <MiniPlayer />
    <ImageViewer />
    <LnToastHost />
  </div>
</template>

<style scoped>
.shell {
  min-height: 100vh;
  display: flex;
  flex-direction: column;
  background: var(--l-ink);
}
.shell__body {
  flex: 1;
  display: flex;
  min-height: 0;
}
.shell__sidebar {
  width: var(--sidebar-w);
  flex: none;
  background: var(--l-surface);
  border-right: var(--stroke) solid var(--l-outline);
}
.shell__main {
  flex: 1;
  min-width: 0;
  padding: var(--sp-4) var(--sp-4) var(--sp-8);
  max-width: var(--page-max);
  margin: 0 auto;
  width: 100%;
}
@media (max-width: 899px) {
  .shell__main { padding: var(--sp-3); }
}
</style>
