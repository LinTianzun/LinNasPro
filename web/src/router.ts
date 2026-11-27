// 路由:hash 模式(服务端零改动,旧版 #remote 深链兼容)。
// P0 阶段 14 个视图统一渲染 PlaceholderView(标题/图标来自 route.meta),
// 后续阶段逐个替换为真正的功能视图。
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
      { path: 'overview', component: () => import('@/features/placeholder/PlaceholderView.vue'), meta: { title: '总览', icon: 'home' } },
      { path: 'home', component: () => import('@/features/placeholder/PlaceholderView.vue'), meta: { title: '主页', icon: 'drive' } },
      { path: 'browse', component: () => import('@/features/placeholder/PlaceholderView.vue'), meta: { title: '文件浏览', icon: 'folder' } },
      { path: 'vault', component: () => import('@/features/placeholder/PlaceholderView.vue'), meta: { title: '隐私保险箱', icon: 'lock' } },
      { path: 'media', component: () => import('@/features/placeholder/PlaceholderView.vue'), meta: { title: '媒体库', icon: 'film' } },
      { path: 'music', component: () => import('@/features/placeholder/PlaceholderView.vue'), meta: { title: '音乐', icon: 'music' } },
      { path: 'search', component: () => import('@/features/placeholder/PlaceholderView.vue'), meta: { title: '搜索', icon: 'search' } },
      { path: 'devices', component: () => import('@/features/placeholder/PlaceholderView.vue'), meta: { title: '设备', icon: 'monitor' } },
      { path: 'trash', component: () => import('@/features/placeholder/PlaceholderView.vue'), meta: { title: '回收站', icon: 'trash' } },
      { path: 'storage', component: () => import('@/features/placeholder/PlaceholderView.vue'), meta: { title: '存储空间', icon: 'drive' } },
      { path: 'audit', component: () => import('@/features/placeholder/PlaceholderView.vue'), meta: { title: '操作日志', icon: 'list' } },
      { path: 'shares', component: () => import('@/features/placeholder/PlaceholderView.vue'), meta: { title: '分享链接', icon: 'link' } },
      { path: 'remote', component: () => import('@/features/placeholder/PlaceholderView.vue'), meta: { title: '远程访问', icon: 'globe' } },
      { path: 'pair', component: () => import('@/features/placeholder/PlaceholderView.vue'), meta: { title: '手机连接', icon: 'smartphone' } },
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
  return true
})

router.afterEach((to) => {
  const meta = to.meta as { title?: string }
  const base = document.title.split(' · ').pop() ?? 'linNas'
  document.title = meta.title ? `${meta.title} · ${base}` : base
})
