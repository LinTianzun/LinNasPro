<script setup lang="ts">
// 侧栏导航:分组与旧版一致(总览 / 存储库 / 媒体 / 存储 / 设备与网络 / 分享与管理)。
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import LnIcon from '@/components/ui/LnIcon.vue'
import { useAppStore } from '@/stores/app'
import { useAuthStore } from '@/stores/auth'
import { toast } from '@/stores/toast'

const props = defineProps<{ mobile?: boolean }>()

const app = useAppStore()
const auth = useAuthStore()
const route = useRoute()

interface NavItem {
  to: string
  label: string
  icon: string
  show?: boolean
}

const groups = computed<{ key: string; label?: string; items: NavItem[] }[]>(() => [
  {
    key: 'lead',
    items: [{ to: '/overview', label: '总览', icon: 'home' }],
  },
  {
    key: 'libs',
    label: '存储库',
    items: app.enabledLibs.map((l) => ({ to: `/browse?lib=${l.id}`, label: l.name, icon: 'drive' })),
  },
  {
    key: 'media',
    label: '媒体',
    items: [
      { to: '/media', label: '媒体库', icon: 'film' },
      { to: '/music', label: '音乐', icon: 'music' },
    ],
  },
  {
    key: 'storage',
    label: '存储',
    items: [
      { to: '/storage', label: '存储空间', icon: 'drive' },
      { to: '/trash', label: '回收站', icon: 'trash' },
      { to: '/vault', label: '隐私保险箱', icon: 'lock' },
    ],
  },
  {
    key: 'network',
    label: '设备与网络',
    items: [
      { to: '/pair', label: '手机连接', icon: 'smartphone' },
      { to: '/remote', label: '远程访问', icon: 'globe' },
      { to: '/devices', label: '设备', icon: 'monitor' },
    ],
  },
  {
    key: 'admin',
    label: '分享与管理',
    items: [
      { to: '/shares', label: '分享链接', icon: 'link', show: !auth.isViewer },
      { to: '/audit', label: '操作日志', icon: 'list', show: auth.isAdmin },
    ],
  },
])

const showGroup = (items: NavItem[]) => items.filter((i) => i.show !== false)

function isActive(to: string): boolean {
  const [path, query] = to.split('?')
  if (route.path !== path) return false
  if (!query) return route.query.lib === undefined || route.query.lib === ''
  const [, q] = query.split('=')
  return route.query.lib === q
}

function onAddLib() {
  toast('添加存储库将在后续版本提供(施工中)', 'info')
}
</script>

<template>
  <nav class="sidenav" :class="{ 'sidenav--mobile': mobile }">
    <template v-for="g in groups" :key="g.key">
      <div v-if="g.label" class="sidenav__group">{{ g.label }}</div>
      <ul class="sidenav__list">
        <li v-for="item in showGroup(g.items)" :key="item.to">
          <RouterLink class="sidenav__item" :class="{ 'sidenav__item--active': isActive(item.to) }" :to="item.to">
            <LnIcon :name="item.icon" :size="17" />
            <span class="sidenav__nm">{{ item.label }}</span>
          </RouterLink>
        </li>
        <li v-if="g.key === 'libs'">
          <button class="sidenav__add" type="button" @click="onAddLib">
            <LnIcon name="plus" :size="15" />
            <span>添加目录</span>
          </button>
        </li>
      </ul>
    </template>
    <div class="sidenav__foot">
      <span v-if="app.version">linNas {{ app.version }}</span>
      <span v-else>linNas</span>
    </div>
  </nav>
</template>

<style scoped>
.sidenav {
  display: flex;
  flex-direction: column;
  height: 100%;
  overflow-y: auto;
  padding: var(--sp-3) var(--sp-2) var(--sp-2);
}
.sidenav__group {
  padding: var(--sp-3) var(--sp-2) var(--sp-1);
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
  letter-spacing: 0.05em;
}
.sidenav__list {
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.sidenav__item {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  min-height: 40px;
  padding: 0 var(--sp-3);
  border-radius: var(--radius-md);
  color: var(--l-text-dim);
  transition: background var(--dur-fast) var(--ease), color var(--dur-fast) var(--ease);
}
.sidenav__item:hover {
  background: var(--l-surface-high);
  color: var(--l-text);
}
/* 选中态:左侧竖条(Android 同款)+ 主题色文字 */
.sidenav__item--active {
  position: relative;
  background: var(--l-surface-high);
  color: var(--l-primary);
}
.sidenav__item--active::before {
  content: '';
  position: absolute;
  left: 0;
  top: 7px;
  bottom: 7px;
  width: 3px;
  border-radius: var(--radius-pill);
  background: var(--l-primary);
}
.sidenav__nm {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--fs-sm);
}
.sidenav__add {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  min-height: 36px;
  padding: 0 var(--sp-3);
  border-radius: var(--radius-md);
  color: var(--l-text-dim);
  font-size: var(--fs-sm);
  width: 100%;
}
.sidenav__add:hover { background: var(--l-surface-high); color: var(--l-text); }
.sidenav__foot {
  margin-top: auto;
  padding: var(--sp-3) var(--sp-2) var(--sp-1);
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}
</style>
