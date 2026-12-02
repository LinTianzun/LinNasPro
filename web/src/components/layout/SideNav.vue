<script setup lang="ts">
// 侧栏导航:分组与旧版一致(总览 / 存储库 / 媒体 / 存储 / 设备与网络 / 分享与管理)。
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnModal from '@/components/ui/LnModal.vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnField from '@/components/ui/LnField.vue'
import LnInput from '@/components/ui/LnInput.vue'
import DirPickModal from '@/features/browse/DirPickModal.vue'
import { useAppStore } from '@/stores/app'
import { useAuthStore } from '@/stores/auth'
import { toast } from '@/stores/toast'
import { addLib } from '@/api/modules/system'
import { unreadBadge } from '@/lib/space'

const props = withDefaults(defineProps<{ mobile?: boolean; spaceUnread?: number; collapsed?: boolean }>(), { collapsed: false })
const spaceBadge = computed(() => unreadBadge(props.spaceUnread ?? 0))

const app = useAppStore()
const auth = useAuthStore()
const router = useRouter()

// 添加存储库(admin):先选服务器目录,再命名
const addOpen = ref(false)
const addPath = ref('')
const nameOpen = ref(false)
const addName = ref('')
const addBusy = ref(false)

function onPickedPath(p: string) {
  addPath.value = p
  addOpen.value = false
  addName.value = p.split(/[\\/]/).filter(Boolean).pop() ?? ''
  nameOpen.value = true
}

async function confirmAddLib() {
  const path = addPath.value.trim()
  if (!path || addBusy.value) return
  addBusy.value = true
  try {
    await addLib(addName.value.trim() || path.split(/[\\/]/).filter(Boolean).pop() || '新目录', path)
    addOpen.value = false
    nameOpen.value = false
    addPath.value = ''
    addName.value = ''
    toast('存储库已添加', 'ok')
    await app.refreshLibs()
  } catch (e) {
    toast(e instanceof Error ? e.message : '添加失败', 'err')
  } finally {
    addBusy.value = false
  }
}

interface NavItem {
  to: string
  label: string
  icon: string
  show?: boolean
}

const groups = computed<{ key: string; label?: string; items: NavItem[] }[]>(() => [
  {
    key: 'personal',
    label: '个人空间',
    items: [
      { to: '/overview', label: '总览', icon: 'home' },
      { to: '/space', label: '对话空间', icon: 'chat' },
    ],
  },
  {
    key: 'content',
    label: '内容',
    items: [
      // 我的文件:每个启用的存储库一个入口(与旧版「存储库」分组等价)
      ...app.enabledLibs.map((l) => ({ to: `/browse?lib=${l.id}`, label: l.name, icon: 'drive' as const })),
      { to: '/favorites', label: '我的收藏', icon: 'star' },
      { to: '/collections', label: '合集', icon: 'film' },
      { to: '/shares', label: '分享链接', icon: 'link', show: !auth.isViewer },
      { to: '/trash', label: '回收站', icon: 'trash' },
      { to: '/media', label: '媒体', icon: 'film' },
      { to: '/search', label: '全局搜索', icon: 'search' },
    ],
  },
  {
    key: 'tasks',
    label: '传输与任务',
    items: [{ to: '/tasks', label: '传输与任务', icon: 'refresh' }],
  },
  {
    key: 'secure',
    label: '安全',
    items: [
      { to: '/vault', label: '隐私保险箱', icon: 'lock' },
      { to: '/inbox', label: '上传收集箱', icon: 'upload', show: !auth.isViewer },
    ],
  },
  {
    key: 'storage',
    label: '存储',
    items: [{ to: '/storage', label: '存储空间', icon: 'drive' }],
  },
  {
    key: 'devices',
    label: '设备与系统',
    items: [
      { to: '/pair', label: '手机连接', icon: 'smartphone' },
      { to: '/remote', label: '远程访问', icon: 'globe' },
      { to: '/devices', label: '设备', icon: 'monitor' },
      { to: '/audit', label: '操作日志', icon: 'list', show: auth.isAdmin },
      { to: '/settings', label: '系统设置', icon: 'settings' },
    ],
  },
])

const showGroup = (items: NavItem[]) => items.filter((i) => i.show !== false)

function isActive(to: string): boolean {
  const [path, query] = to.split('?')
  if (routePath() !== path) return false
  if (!query) return routeQuery().lib === undefined || routeQuery().lib === ''
  const [, q] = query.split('=')
  return routeQuery().lib === q
}

// 避免在 <script setup> 顶层引入 useRoute 后的响应丢失,这里用 router.currentRoute
function routePath(): string {
  return router.currentRoute.value.path
}
function routeQuery(): Record<string, unknown> {
  return router.currentRoute.value.query as Record<string, unknown>
}

function onAddLib() {
  if (!auth.isAdmin) {
    toast('添加存储库仅管理员可用', 'err')
    return
  }
  addOpen.value = true
}
</script>

<template>
  <nav class="sidenav" :class="{ 'sidenav--mobile': mobile, 'sidenav--collapsed': props.collapsed }">
    <template v-for="g in groups" :key="g.key">
      <div v-if="g.label" class="sidenav__group">{{ g.label }}</div>
      <ul class="sidenav__list">
        <li v-for="item in showGroup(g.items)" :key="item.to">
          <RouterLink class="sidenav__item" :class="{ 'sidenav__item--active': isActive(item.to) }" :to="item.to" :title="props.collapsed ? item.label : undefined">
            <LnIcon :name="item.icon" :size="17" />
            <span class="sidenav__nm">{{ item.label }}</span>
            <span v-if="item.to === '/space' && spaceBadge" class="sidenav__badge">{{ spaceBadge }}</span>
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
      <span v-if="app.version">LinNasPro {{ app.version }}</span>
      <span v-else>LinNasPro</span>
    </div>

    <!-- 添加存储库 -->
    <DirPickModal :open="addOpen" @update:open="addOpen = $event" @confirm="onPickedPath" />
    <LnModal v-model="nameOpen" title="存储库名称" width="380px">
      <LnField label="显示名称" hint="留空则使用目录名">
        <LnInput v-model="addName" placeholder="例如:H盘 / 电影库" @enter="confirmAddLib" />
      </LnField>
      <template #footer>
        <LnBtn variant="ghost" @click="nameOpen = false">取消</LnBtn>
        <LnBtn variant="primary" :loading="addBusy" @click="confirmAddLib">添加</LnBtn>
      </template>
    </LnModal>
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
  margin-top: var(--sp-1);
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
  min-height: calc(var(--touch-target) - 4px);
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
.sidenav__badge {
  flex: none;
  min-width: 20px;
  height: 20px;
  margin-left: auto;
  padding: 0 6px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: var(--radius-pill);
  background: var(--l-danger);
  color: var(--l-on-primary);
  font-size: 11px;
  font-weight: 700;
  line-height: 1;
}
.sidenav__add {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  min-height: calc(var(--touch-target) - 8px);
  padding: 0 var(--sp-3);
  border-radius: var(--radius-md);
  color: var(--l-text-dim);
  font-size: var(--fs-sm);
  width: 100%;
}
.sidenav__add:hover { background: var(--l-surface-high); color: var(--l-text); }
/* 折叠态:只留图标 */
.sidenav--collapsed .sidenav__group,
.sidenav--collapsed .sidenav__nm,
.sidenav--collapsed .sidenav__badge,
.sidenav--collapsed .sidenav__add span { display: none; }
.sidenav--collapsed .sidenav__item,
.sidenav--collapsed .sidenav__add { justify-content: center; padding: 0; }
.sidenav--collapsed .sidenav__item--active::before { top: 9px; bottom: 9px; }
.sidenav__foot {
  margin-top: auto;
  padding: var(--sp-3) var(--sp-2) var(--sp-1);
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}
</style>
