<script setup lang="ts">
// 设备管理:访问过本服务的设备列表 + 在线状态 / 自定义名称 / 禁止访问 / 踢下线。
// 显示名优先级:自定义别名 > 上报名(X-Device-Name)> UA 推导。
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnChip from '@/components/ui/LnChip.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnModal from '@/components/ui/LnModal.vue'
import LnField from '@/components/ui/LnField.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import { devicesList, devicesClear, devicesUpdate, devicesKick, type DeviceItem } from '@/api/modules/admin'
import { toast } from '@/stores/toast'
import { useAuthStore } from '@/stores/auth'
import { fmtTime } from '@/lib/format'
import { deviceName, isAppUa, osOf } from '@/lib/deviceName'

type Filter = 'all' | 'online' | 'app' | 'browser' | 'blocked'

const auth = useAuthStore()
const items = ref<DeviceItem[]>([])
const loading = ref(false)
const kw = ref('')
const filter = ref<Filter>('all')
let timer: ReturnType<typeof setInterval> | null = null

const displayName = (d: DeviceItem) => d.alias || deviceName(d.name, d.ua)

function iconOf(d: DeviceItem): string {
  if (isAppUa(d.ua)) return 'smartphone'
  const os = osOf(d.ua)
  return os === 'Android' || os === 'iOS' ? 'smartphone' : 'monitor'
}

const stats = computed(() => {
  const today = new Date()
  today.setHours(0, 0, 0, 0)
  const start = today.getTime() / 1000
  return {
    total: items.value.length,
    online: items.value.filter((d) => d.online).length,
    today: items.value.filter((d) => d.last >= start).length,
    blocked: items.value.filter((d) => d.blocked).length,
  }
})

const filtered = computed(() => {
  const q = kw.value.trim().toLowerCase()
  return items.value.filter((d) => {
    if (filter.value === 'online' && !d.online) return false
    if (filter.value === 'app' && !isAppUa(d.ua)) return false
    if (filter.value === 'browser' && isAppUa(d.ua)) return false
    if (filter.value === 'blocked' && !d.blocked) return false
    if (!q) return true
    return [displayName(d), d.ip, d.ua].some((x) => (x ?? '').toLowerCase().includes(q))
  })
})

async function load(silent = false) {
  if (!silent) loading.value = true
  try {
    items.value = await devicesList()
  } catch (e) {
    if (!silent) toast(e instanceof Error ? e.message : '读取设备失败', 'err')
  } finally {
    loading.value = false
  }
}

onMounted(() => {
  void load()
  // 在线状态每 30 秒静默刷新一次。
  timer = setInterval(() => void load(true), 30_000)
})
onBeforeUnmount(() => {
  if (timer) clearInterval(timer)
})

// ---------- 改名 ----------
const renameOpen = ref(false)
const renameFor = ref<DeviceItem | null>(null)
const renameText = ref('')

function openRename(d: DeviceItem) {
  renameFor.value = d
  renameText.value = d.alias ?? ''
  renameOpen.value = true
}

async function doRename() {
  const d = renameFor.value
  if (!d) return
  try {
    await devicesUpdate({ id: d.id, alias: renameText.value.trim(), blocked: !!d.blocked })
    renameOpen.value = false
    toast('已保存设备名称', 'ok')
    await load()
  } catch (e) {
    toast(e instanceof Error ? e.message : '保存失败', 'err')
  }
}

// ---------- 禁止 / 解禁 ----------
async function toggleBlock(d: DeviceItem) {
  const next = !d.blocked
  const tip = next
    ? `禁止「${displayName(d)}」访问?\n该设备将无法登录 / 调用接口(可在本页解禁)。`
    : `解除对「${displayName(d)}」的访问限制?`
  if (!confirm(tip)) return
  try {
    await devicesUpdate({ id: d.id, alias: d.alias ?? '', blocked: next })
    toast(next ? '已禁止该设备' : '已解除限制', 'ok')
    await load()
  } catch (e) {
    toast(e instanceof Error ? e.message : '操作失败', 'err')
  }
}

// ---------- 踢下线 ----------
async function kick(d: DeviceItem) {
  if (!confirm(`将「${displayName(d)}」踢下线?\n该 IP 上的其它登录会话会立即失效。`)) return
  try {
    const r = await devicesKick(d.id)
    toast(r.revoked > 0 ? `已吊销 ${r.revoked} 个会话` : '没有可吊销的会话', 'ok')
  } catch (e) {
    toast(e instanceof Error ? e.message : '操作失败', 'err')
  }
}

async function clearAll() {
  if (!confirm('清空全部设备记录?(不影响已登录会话与黑名单)')) return
  try {
    await devicesClear()
    toast('已清空设备记录', 'ok')
    await load()
  } catch (e) {
    toast(e instanceof Error ? e.message : '操作失败', 'err')
  }
}
</script>

<template>
  <div class="dv">
    <!-- 统计 -->
    <div class="dv__stats">
      <div class="dv__stat"><b>{{ stats.total }}</b><span>设备总数</span></div>
      <div class="dv__stat"><b class="dv__ok">{{ stats.online }}</b><span>当前在线</span></div>
      <div class="dv__stat"><b>{{ stats.today }}</b><span>今日活跃</span></div>
      <div class="dv__stat"><b :class="{ dv__warn: stats.blocked > 0 }">{{ stats.blocked }}</b><span>已禁止</span></div>
    </div>

    <!-- 工具栏 -->
    <div class="dv__tools">
      <div class="dv__search"><LnInput v-model="kw" placeholder="搜索名称 / IP / UA" /></div>
      <div class="dv__filters">
        <LnChip :active="filter === 'all'" clickable @click="filter = 'all'">全部</LnChip>
        <LnChip :active="filter === 'online'" clickable @click="filter = 'online'">在线</LnChip>
        <LnChip :active="filter === 'app'" clickable @click="filter = 'app'">App</LnChip>
        <LnChip :active="filter === 'browser'" clickable @click="filter = 'browser'">浏览器</LnChip>
        <LnChip :active="filter === 'blocked'" clickable @click="filter = 'blocked'">已禁止</LnChip>
      </div>
      <div class="dv__acts">
        <LnBtn variant="tonal" size="sm" icon="refresh" :loading="loading" @click="load()">刷新</LnBtn>
        <LnBtn variant="danger" size="sm" icon="trash" :disabled="items.length === 0" @click="clearAll">清空记录</LnBtn>
      </div>
    </div>

    <LnSpinner v-if="loading && items.length === 0" class="dv__loading" />
    <LnEmptyState v-else-if="filtered.length === 0" icon="monitor" title="没有匹配的设备" hint="换个筛选条件,或让客户端连接后刷新" />

    <div v-else class="dv__list">
      <div v-for="d in filtered" :key="d.id" class="drow" :class="{ 'drow--off': d.blocked }" :title="d.ua">
        <span class="drow__ic" :class="{ 'drow__ic--on': d.online }">
          <LnIcon :name="iconOf(d)" :size="17" />
          <i v-if="d.online" class="drow__dot" />
        </span>
        <span class="drow__main">
          <span class="drow__name">
            {{ displayName(d) }}
            <span v-if="isAppUa(d.ua)" class="drow__tag">App</span>
            <span v-if="d.blocked" class="drow__tag drow__tag--ban">已禁止</span>
            <span v-if="d.online" class="drow__online">在线</span>
          </span>
          <span class="drow__ip">{{ d.ip }} · {{ osOf(d.ua) || '未知平台' }}</span>
        </span>
        <span class="drow__meta">首次 {{ fmtTime(d.first) }} · 最近 {{ fmtTime(d.last) }} · {{ d.count }} 次</span>
        <span v-if="auth.isAdmin" class="drow__acts">
          <button class="drow__btn" type="button" title="重命名" @click="openRename(d)"><LnIcon name="edit" :size="15" /></button>
          <button class="drow__btn" type="button" :title="d.blocked ? '解除禁止' : '禁止访问'" @click="toggleBlock(d)">
            <LnIcon :name="d.blocked ? 'eye' : 'eye-off'" :size="15" />
          </button>
          <button class="drow__btn drow__btn--danger" type="button" title="踢下线" @click="kick(d)"><LnIcon name="logout" :size="15" /></button>
        </span>
      </div>
    </div>

    <LnModal v-model="renameOpen" title="设备名称" width="380px">
      <LnField label="自定义名称" hint="留空则恢复为客户端上报名 / UA 推导名">
        <LnInput v-model="renameText" placeholder="例如:客厅电视" auto-focus @enter="doRename" />
      </LnField>
      <template #footer>
        <LnBtn variant="ghost" @click="renameOpen = false">取消</LnBtn>
        <LnBtn variant="primary" @click="doRename">保存</LnBtn>
      </template>
    </LnModal>
  </div>
</template>

<style scoped>
.dv { display: flex; flex-direction: column; gap: var(--sp-3); }
.dv__stats { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: var(--sp-3); }
.dv__stat { display: flex; flex-direction: column; gap: 2px; padding: var(--sp-3) var(--sp-4); border-radius: var(--radius-md); background: var(--l-surface); border: var(--stroke) solid var(--l-outline); }
.dv__stat b { font-size: var(--fs-xl); font-weight: 700; }
.dv__stat span { font-size: var(--fs-caption); color: var(--l-text-dim); }
.dv__ok { color: var(--l-green, var(--l-primary)); }
.dv__warn { color: var(--l-danger, #e5484d); }
.dv__tools { display: flex; align-items: center; gap: var(--sp-3); flex-wrap: wrap; }
.dv__search { width: 240px; }
.dv__filters { display: flex; align-items: center; gap: var(--sp-1); flex-wrap: wrap; }
.dv__acts { margin-left: auto; display: flex; gap: var(--sp-2); }
.dv__loading { align-self: center; margin: var(--sp-8) 0; }
.dv__list { display: flex; flex-direction: column; gap: 2px; }
.drow { display: flex; align-items: center; gap: var(--sp-3); min-height: 54px; padding: var(--sp-1) var(--sp-3); border-radius: var(--radius-md); }
.drow:hover { background: var(--l-surface-high); }
.drow--off { opacity: 0.6; }
.drow__ic { position: relative; width: 34px; height: 34px; display: inline-flex; align-items: center; justify-content: center; border-radius: 50%; background: var(--l-surface-high); color: var(--l-text-dim); flex: none; }
.drow__ic--on { color: var(--l-primary); }
.drow__dot { position: absolute; right: 0; bottom: 0; width: 8px; height: 8px; border-radius: 50%; background: var(--l-green, #33c758); box-shadow: 0 0 0 2px var(--l-surface); }
.drow__main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 2px; }
.drow__name { font-size: var(--fs-md); display: flex; align-items: center; gap: var(--sp-2); min-width: 0; }
.drow__tag { font-size: var(--fs-xs); color: var(--l-on-primary); background: var(--l-primary); border-radius: var(--radius-pill); padding: 0 8px; flex: none; }
.drow__tag--ban { background: var(--l-danger, #e5484d); }
.drow__online { font-size: var(--fs-xs); color: var(--l-green, #33c758); flex: none; }
.drow__ip { font-size: var(--fs-caption); color: var(--l-text-dim); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.drow__meta { flex: none; font-size: var(--fs-caption); color: var(--l-text-dim); }
.drow__acts { flex: none; display: flex; gap: 2px; }
.drow__btn { width: 30px; height: 30px; display: inline-flex; align-items: center; justify-content: center; border-radius: var(--radius-sm); color: var(--l-text-dim); }
.drow__btn:hover { background: var(--l-outline); color: var(--l-text); }
.drow__btn--danger:hover { color: var(--l-danger, #e5484d); }
@media (max-width: 900px) {
  .dv__stats { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .dv__search { width: 100%; }
  .drow__meta { display: none; }
}
</style>
