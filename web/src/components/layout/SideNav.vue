<script setup lang="ts">
// 侧栏导航:分组与旧版一致(总览 / 存储库 / 媒体 / 存储 / 设备与网络 / 分享与管理)。
import { computed, ref, watch } from 'vue'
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
import { fmtSize } from '@/lib/format'
import { overview } from '@/api/modules/storage'
import { unreadBadge } from '@/lib/space'

const props = withDefaults(defineProps<{ mobile?: boolean; spaceUnread?: number; collapsed?: boolean }>(), { collapsed: false })
const spaceBadge = computed(() => unreadBadge(props.spaceUnread ?? 0))

const app = useAppStore()

// 侧栏底部：存储用量（v4 原型：双色条 + 已用/总量）
interface StorageFoot {
  libs: string
  usedText: string
  totalText: string
  usedPct: number
  freeText: string
  segs: { pct: number }[]
}
const storage = ref<StorageFoot | null>(null)

/** 折叠态悬浮提示:侧栏 overflow:hidden,用 Teleport 到 body 的固定定位气泡 */
const tip = ref<{ text: string; x: number; y: number } | null>(null)
function showTip(ev: MouseEvent | FocusEvent, text?: string) {
  if (!props.collapsed || !text) return
  const r = (ev.currentTarget as HTMLElement).getBoundingClientRect()
  tip.value = { text, x: r.right + 8, y: r.top + r.height / 2 }
}
function hideTip() {
  tip.value = null
}
// 展开 / 收起切换时立刻清掉残留的气泡,避免它停在旧坐标上。
watch(() => props.collapsed, hideTip)

async function loadStorage() {
  try {
    const o = await overview()
    const totalMB = o.totals?.totalMB ?? 0
    const freeMB = o.totals?.freeMB ?? 0
    if (!totalMB) return
    const total = totalMB * 1024 * 1024
    const used = Math.max(0, total - freeMB * 1024 * 1024)
    const libs = (o.libs ?? []).filter((l) => !l.offline)
    storage.value = {
      libs: libs.slice(0, 2).map((l) => l.name).join(' + ') || '存储库',
      usedText: fmtSize(used),
      totalText: fmtSize(total),
      usedPct: Math.round((used / total) * 100),
      freeText: fmtSize(freeMB * 1024 * 1024),
      // 每段 = 该库所在磁盘的已用容量占全部容量的比例（与原型 v4 的双色条同义）；
      // 不能用 l.bytes（那是索引到的字节数，远小于磁盘容量）。
      segs: libs.slice(0, 2).map((l) => ({
        pct: Math.max(0, Math.min(100, Math.round((((l.totalMB ?? 0) - (l.freeMB ?? 0)) / totalMB) * 100))),
      })),
    }
  } catch {
    storage.value = null
  }
}

const auth = useAuthStore()
const router = useRouter()
// 登录完成后 token 才有值:侧栏用量块必须跟随 token 重新取数,否则刷新页面时会退化成版本号文案。
watch(
  () => auth.token,
  (t) => {
    if (t) void loadStorage()
  },
  { immediate: true },
)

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
  /** 二级项(缩进显示) */
  child?: boolean
  /** 与 /browse 的 scope 对应;'' 表示全部文件 */
  scope?: string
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
      // 我的文件:统一入口 + 四个二级视图
      { to: '/browse', label: '我的文件', icon: 'folder', scope: '' },
      { to: '/browse?scope=favorites', label: '我的收藏', icon: 'star', child: true, scope: 'favorites' },
      { to: '/browse?scope=collections', label: '我的合集', icon: 'film', child: true, scope: 'collections' },
      { to: '/browse?scope=shares', label: '文件分享', icon: 'link', child: true, scope: 'shares' },
      { to: '/browse?scope=trash', label: '回收站', icon: 'trash', child: true, scope: 'trash' },
      { to: '/media', label: '媒体库', icon: 'film' },
      { to: '/search', label: '全局搜索', icon: 'search' },
    ],
  },
  {
    key: 'tasks',
    label: '任务',
    items: [{ to: '/tasks', label: '任务中心', icon: 'refresh' }],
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

function isActiveItem(item: NavItem): boolean {
  if (item.scope !== undefined) {
    if (routePath() !== '/browse') return false
    const sc = String(routeQuery().scope || 'all')
    if (item.scope === '') return sc === 'all' || sc.startsWith('lib:') || sc.startsWith('type:')
    return sc === item.scope
  }
  return isActive(item.to)
}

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
    <RouterLink
      class="sidenav__brand"
      to="/overview"
      :aria-label="props.collapsed ? 'LinNasPro 总览' : undefined"
      @mouseenter="showTip($event, 'LinNasPro 总览')"
      @mouseleave="hideTip"
    >
      <span class="sidenav__logo">L</span>
      <span v-if="!props.collapsed" class="sidenav__bn">LinNasPro</span>
    </RouterLink>
    <div class="sidenav__scroll">
      <template v-for="g in groups" :key="g.key">
      <div v-if="g.label" class="sidenav__group">{{ g.label }}</div>
      <ul class="sidenav__list">
        <li v-for="item in showGroup(g.items)" :key="item.to">
          <RouterLink
            class="sidenav__item"
            :class="{ 'sidenav__item--active': isActiveItem(item), 'sidenav__item--child': item.child }"
            :to="item.to"
            :aria-label="props.collapsed ? item.label : undefined"
            @mouseenter="showTip($event, item.label)"
            @focus="showTip($event, item.label)"
            @mouseleave="hideTip"
            @blur="hideTip"
          >
            <LnIcon :name="item.icon" :size="item.child ? 15 : 17" />
            <span class="sidenav__nm">{{ item.label }}</span>
            <span v-if="item.to === '/space' && spaceBadge" class="sidenav__badge">{{ spaceBadge }}</span>
          </RouterLink>
        </li>
        <li v-if="g.key === 'libs'">
          <button
            class="sidenav__add"
            type="button"
            @mouseenter="showTip($event, '添加目录')"
            @mouseleave="hideTip"
            @focus="showTip($event, '添加目录')"
            @blur="hideTip"
            @click="onAddLib"
          >
            <LnIcon name="plus" :size="15" />
            <span>添加目录</span>
          </button>
        </li>
      </ul>
      </template>
    </div>

    <!-- 折叠态:仍然给出「存储占用」一眼可见的信息(点击进存储空间) -->
    <RouterLink
      v-if="props.collapsed"
      class="sidenav__mini"
      to="/storage"
      :aria-label="storage ? `存储空间,已用 ${storage.usedPct}%` : '存储空间'"
      @mouseenter="showTip($event, storage ? `存储库 ${storage.usedPct}% 已用 · 可用 ${storage.freeText}` : '存储空间')"
      @mouseleave="hideTip"
      @focus="showTip($event, storage ? `存储库 ${storage.usedPct}% 已用 · 可用 ${storage.freeText}` : '存储空间')"
      @blur="hideTip"
    >
      <svg class="sidenav__mini-ring" viewBox="0 0 36 36" aria-hidden="true">
        <circle class="sidenav__mini-bg" cx="18" cy="18" r="15.9155" />
        <circle
          class="sidenav__mini-fg"
          cx="18" cy="18" r="15.9155"
          :stroke-dasharray="`${storage ? storage.usedPct : 0} 100`"
        />
      </svg>
      <span class="sidenav__mini-pct tnum">{{ storage ? storage.usedPct : 0 }}%</span>
    </RouterLink>

    <div v-if="!props.collapsed" class="sidenav__foot">
      <template v-if="storage">
        <div class="sidenav__foot-top">
          <span class="sidenav__foot-lib">存储库</span>
          <span class="sidenav__foot-pct tnum">{{ storage.usedPct }}%</span>
        </div>
        <div class="sidenav__bar">
          <i v-for="(s, i) in storage.segs" :key="i" class="sidenav__bar-seg" :class="`sidenav__bar-seg--${i}`" :style="{ width: s.pct + '%' }" />
        </div>
        <div class="sidenav__foot-grid">
          <span class="sidenav__foot-used tnum">{{ storage.usedText }} 已用</span>
          <span class="sidenav__foot-free tnum">可用 {{ storage.freeText }}</span>
        </div>
      </template>
      <template v-else>LinNasPro {{ app.version }}</template>
    </div>

    <Teleport to="body">
      <div v-if="tip" class="sidenav__tip" :style="{ left: `${tip.x}px`, top: `${tip.y}px` }">{{ tip.text }}</div>
    </Teleport>

    <!-- 添加存储库 -->
    <DirPickModal :open="addOpen" @update:open="addOpen = $event" @confirm="onPickedPath" />
    <LnModal v-model="nameOpen" title="存储库名称" width="380px">
      <LnField label="显示名称" hint="留空则使用目录名">
        <LnInput v-model="addName" placeholder="例如：H盘 / 电影库" @enter="confirmAddLib" />
      </LnField>
      <template #footer>
        <LnBtn variant="ghost" @click="nameOpen = false">取消</LnBtn>
        <LnBtn variant="primary" :loading="addBusy" @click="confirmAddLib">添加</LnBtn>
      </template>
    </LnModal>
  </nav>
</template>

<style scoped>
.sidenav__brand {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  padding: var(--sp-1) var(--sp-2) var(--sp-3);
  color: var(--l-text);
}
.sidenav__logo {
  flex: none;
  width: 32px;
  height: 32px;
  border-radius: var(--radius-md);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  background: var(--l-primary);
  background: var(--l-primary);  background: linear-gradient(135deg, var(--l-primary), color-mix(in srgb, var(--l-primary) 68%, var(--l-ink)));
  color: var(--l-on-primary);
  box-shadow: var(--sh-hl-top);
  font-size: var(--fs-sm);
  font-weight: var(--fw-bold);
}
.sidenav__bn { font-size: var(--fs-md); font-weight: 700; letter-spacing: 0.01em; }
.sidenav--collapsed .sidenav__brand { justify-content: center; padding-left: 0; padding-right: 0; }
.sidenav {
  display: flex;
  flex-direction: column;
  height: 100%;
  min-height: 0;
  overflow: hidden;
  padding: var(--sp-3) var(--sp-2) 0;
}
.sidenav__scroll {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  overscroll-behavior: contain;
  display: flex;
  flex-direction: column;
  padding-bottom: var(--sp-2);
}
.sidenav__group {
  padding: var(--sp-3) var(--sp-2) var(--sp-2);
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
  letter-spacing: 0.05em;
  font-weight: var(--fw-medium);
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
/* 选中态:左侧 3px 主色指示条 + 主题色文字 */
.sidenav__item--active {
  position: relative;
  background: var(--l-surface-high); /* fallback: color-mix 不支持时 */
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 11%, var(--l-surface));
  color: var(--l-primary);
  font-weight: var(--fw-semibold);
}
.sidenav__item--active::before {
  content: '';
  position: absolute;
  left: 0;
  top: 50%;
  width: 3px;
  height: 20px;
  margin-top: -10px;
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
  font-size: var(--fs-xs);
  font-weight: var(--fw-bold);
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
.sidenav--collapsed .sidenav__add {
  justify-content: center;
  padding: 0;
  /* 收起后不再整条 76px 铺满:缩成居中的 44×40 圆角图标块,悬停只亮这一块。 */
  width: 44px;
  height: 40px;
  min-height: var(--icon-hit);
  margin: 0 auto;
  border-radius: var(--radius-md);
}
.sidenav--collapsed .sidenav__item:hover,
.sidenav--collapsed .sidenav__add:hover {
  background: var(--l-surface-high); /* fallback */
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 14%, transparent);
  color: var(--l-primary);
  transform: translateY(-1px);
}
.sidenav--collapsed .sidenav__item--active {
  background: var(--l-surface-high); /* fallback */
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 18%, transparent);
}
.sidenav--collapsed .sidenav__item--active::before { display: none; }
/* 折叠态:JS 驱动的即时悬浮提示(侧栏 overflow:hidden,不能靠 ::after 溢出)。
   字号对齐全局 --fs-sm(此前用 --fs-md 在收起态显得过大),配合更紧凑的内边距/行高,悬浮层更干净。 */
.sidenav__tip {
  position: fixed;
  z-index: 90;
  transform: translateY(-50%);
  padding: 5px 10px;
  border-radius: var(--radius-sm);
  background: var(--l-surface-high);
  border: var(--stroke) solid var(--l-outline);
  color: var(--l-text);
  font-size: var(--fs-sm);
  font-weight: var(--fw-medium);
  line-height: 1.4;
  white-space: nowrap;
  box-shadow: var(--card-shadow);
  pointer-events: none;
  animation: sidenav-tip-in 140ms var(--ease-out-expo);
}
@keyframes sidenav-tip-in {
  from { opacity: 0; transform: translate(-4px, -50%); }
  to { opacity: 1; transform: translate(0, -50%); }
}
.sidenav__mini {
  flex: none;
  display: grid;
  place-items: center;
  padding: var(--sp-2) 0 var(--sp-3);
  border-top: var(--stroke) solid var(--l-outline);
  color: var(--l-text-dim);
  text-decoration: none;
  position: relative;
}
.sidenav__mini-ring { width: 34px; height: 34px; display: block; transform: rotate(-90deg); }
.sidenav__mini-bg,
.sidenav__mini-fg {
  fill: none;
  stroke-width: 3.2;
  stroke-linecap: round;
}
.sidenav__mini-bg { stroke: rgba(120, 128, 140, 0.28); stroke: color-mix(in srgb, var(--l-text-dim) 22%, transparent); }
.sidenav__mini-fg { stroke: var(--l-primary); }
.sidenav__mini-pct {
  position: absolute;
  bottom: var(--sp-5);
  font-size: var(--fs-micro);
  font-weight: 700;
  color: var(--l-primary);
}
.sidenav__foot {
  flex: none;
  padding: var(--sp-3) var(--sp-2) var(--sp-3);
  border-top: var(--stroke) solid var(--l-outline);
  display: flex;
  flex-direction: column;
  gap: 6px;
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
  background: var(--l-surface);
  padding-bottom: var(--sp-3);
}
.sidenav__foot-top {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: var(--sp-2);
}
.sidenav__foot-grid {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: baseline;
  column-gap: var(--sp-2);
}
.sidenav__foot-lib {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--l-text);
  font-weight: 600;
}
.sidenav__foot-pct { color: var(--l-primary); font-weight: 700; }
.sidenav__foot-used,
.sidenav__foot-free { font-size: var(--fs-xs); }
.sidenav__foot-row { display: flex; align-items: center; justify-content: space-between; gap: var(--sp-2); }
.sidenav__bar {
  display: flex;
  height: 8px;
  border-radius: var(--radius-xs);
  overflow: hidden;
  background: var(--l-text-dim); /* fallback: color-mix 不支持时 */
  background: var(--l-text-dim);  background: color-mix(in srgb, var(--l-text-dim) 18%, transparent);
}
.sidenav__bar-seg { display: block; height: 100%; background: var(--l-primary); }
.sidenav__bar-seg--1 {
  background: var(--l-primary);
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 55%, var(--l-ink));
}
</style>

<style scoped>
/* 二级项:缩进 + 图标略淡(参考图 m06648) */
.sidenav__item--child { padding-left: calc(var(--sp-3) + 16px); font-size: var(--fs-sm); }
.sidenav__item--child .ln-ic { opacity: .7; }
</style>
