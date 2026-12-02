// 路由:hash 模式(服务端零改动,旧版 #remote 深链兼容)。
// 14 个功能视图全部懒加载,与旧版功能对齐(P5 已切换为内嵌 UI)。
import { createRouter, createWebHashHistory, type RouteRecordRaw } from 'vue-router'
import { useAuthStore } from '@/stores/auth'

export interface RouteMetaInfo {
  title: string
  icon: string
}

const routes: RouteRecordRaw[] = [
  {
    path: '/login',
    component: () => import('@/features/login/LoginView.vue'),
    meta: { public: true, title: '登录' },
  },
  {
    path: '/',
    component: () => import('@/components/layout/AppLayout.vue'),
    children: [
      { path: '', redirect: '/overview' },
      { path: 'overview', component: () => import('@/features/overview/OverviewView.vue'), meta: { title: '总览', icon: 'home' } },
      { path: 'setup', component: () => import('@/features/setup/SetupWizard.vue'), meta: { title: '首次设置', icon: 'check-square' } },
      { path: 'space', component: () => import('@/features/space/SpaceView.vue'), meta: { title: '对话空间', icon: 'chat' } },
      { path: 'home', redirect: '/browse' },
      { path: 'browse', component: () => import('@/features/browse/BrowseView.vue'), meta: { title: '文件浏览', icon: 'folder' } },
      { path: 'favorites', component: () => import('@/features/favorites/FavoritesView.vue'), meta: { title: '我的收藏', icon: 'star' } },
      { path: 'tasks', component: () => import('@/features/tasks/TasksView.vue'), meta: { title: '任务中心', icon: 'refresh' } },
      { path: 'settings', component: () => import('@/features/settings/SettingsView.vue'), meta: { title: '系统设置', icon: 'settings' } },
      { path: 'vault', component: () => import('@/features/vault/VaultView.vue'), meta: { title: '隐私保险箱', icon: 'lock' } },
      { path: 'media', component: () => import('@/features/media/MediaView.vue'), meta: { title: '媒体库', icon: 'film' } },
      { path: 'collections', component: () => import('@/features/collection/CollectionView.vue'), meta: { title: '合集', icon: 'film' } },
      { path: 'music', redirect: { path: '/media', query: { type: 'audio' } } },
      { path: 'search', component: () => import('@/features/search/SearchView.vue'), meta: { title: '搜索', icon: 'search' } },
      { path: 'devices', component: () => import('@/features/devices/DevicesView.vue'), meta: { title: '设备', icon: 'monitor' } },
      { path: 'trash', component: () => import('@/features/trash/TrashView.vue'), meta: { title: '回收站', icon: 'trash' } },
      { path: 'storage', component: () => import('@/features/storage/StorageView.vue'), meta: { title: '存储空间', icon: 'drive' } },
      { path: 'audit', component: () => import('@/features/audit/AuditView.vue'), meta: { title: '操作日志', icon: 'list' } },
      { path: 'shares', component: () => import('@/features/shares/SharesView.vue'), meta: { title: '分享链接', icon: 'link' } },
      { path: 'inbox', component: () => import('@/features/inbox/InboxView.vue'), meta: { title: '上传收集箱', icon: 'upload' } },
      { path: 'remote', component: () => import('@/features/remote/RemoteView.vue'), meta: { title: '远程访问', icon: 'globe' } },
      { path: 'pair', component: () => import('@/features/pair/PairView.vue'), meta: { title: '手机连接', icon: 'smartphone' } },
    ],
  },
  { path: '/:pathMatch(.*)*', redirect: '/overview' },
]

export const router = createRouter({
  history: createWebHashHistory(),
  routes,
})

router.beforeEach(async (to) => {
  const auth = useAuthStore()
  if (to.meta.public) return true
  await auth.ensureInit()
  if (!auth.authed) {
    return { path: '/login', query: { redirect: to.fullPath } }
  }
  // 新安装:管理员登录后先完成首次设置(选库/改默认密码)。
  if (auth.setupNeeded && auth.isAdmin && to.path !== '/setup') {
    return { path: '/setup' }
  }
  return true
})

router.afterEach((to) => {
  const meta = to.meta as { title?: string }
  const base = document.title.split(' · ').pop() ?? 'LinNasPro'
  document.title = meta.title ? `${meta.title} · ${base}` : base
})
