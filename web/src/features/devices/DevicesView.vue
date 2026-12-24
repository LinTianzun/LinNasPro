<script setup lang="ts">
// 设备管理:访问过本服务的设备列表 + 在线状态 / 自定义名称 / 禁止访问 / 踢下线。
// 显示名优先级:自定义别名 > 上报名(X-Device-Name)> UA 推导。
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnCard from '@/components/ui/LnCard.vue'
import LnChip from '@/components/ui/LnChip.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnErrorState from '@/components/ui/LnErrorState.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnModal from '@/components/ui/LnModal.vue'
import LnField from '@/components/ui/LnField.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import { devicesList, devicesClear, devicesUpdate, devicesKick, type DeviceItem } from '@/api/modules/admin'
import {
  deletePhotoBackupDevice,
  getPhotoBackupDevices,
  type PhotoBackupDevice,
} from '@/api/modules/backup'
import { toast } from '@/stores/toast'
import LnPageHead from '@/components/ui/LnPageHead.vue'
import { useAuthStore } from '@/stores/auth'
import { fmtTime } from '@/lib/format'
import { deviceName, isAppUa, osOf } from '@/lib/deviceName'
import { photoBackupHealth, photoBackupHealthLabel, photoBackupSummary } from '@/lib/photoBackup'
import { askConfirm } from '@/lib/confirm'
import { lsGet, lsSet } from '@/lib/safeStorage'

type Filter = 'all' | 'online' | 'app' | 'browser' | 'blocked'

const auth = useAuthStore()
const items = ref<DeviceItem[]>([])
/** 当前账号下各手机上报的照片备份状态。 */
const backupDevices = ref<PhotoBackupDevice[]>([])
const loading = ref(false)
/** 首屏 / 轮询读取失败:整块错误态(无数据时)或内联提示(已有数据时),不再只 toast。 */
const loadError = ref('')
const kw = ref('')
const filter = ref<Filter>('all')
/** 列表 / 网格两种呈现(网格用于快速扫一眼设备卡片);记住上次选择。 */
const view = ref<'list' | 'grid'>(lsGet('ln:devices-view') === 'grid' ? 'grid' : 'list')
watch(view, (v) => lsSet('ln:devices-view', v))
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

const counts = computed(() => ({
  all: items.value.length,
  online: stats.value.online,
  app: items.value.filter((d) => isAppUa(d.ua)).length,
  browser: items.value.filter((d) => !isAppUa(d.ua)).length,
  blocked: stats.value.blocked,
}))

const filtered = computed(() => {
  const q = kw.value.trim().toLowerCase()
  const list = items.value.filter((d) => {
    if (filter.value === 'online' && !d.online) return false
    if (filter.value === 'app' && !isAppUa(d.ua)) return false
    if (filter.value === 'browser' && isAppUa(d.ua)) return false
    if (filter.value === 'blocked' && !d.blocked) return false
    if (!q) return true
    return [displayName(d), d.ip, d.ua].some((x) => (x ?? '').toLowerCase().includes(q))
  })
  // 在线优先,其次按最近活动倒序:列表顶部永远是最需要关注的设备。
  return [...list].sort((a, b) => Number(!!b.online) - Number(!!a.online) || b.last - a.last)
})

const hasFilter = computed(() => !!kw.value.trim() || filter.value !== 'all')
function resetFilter() {
  kw.value = ''
  filter.value = 'all'
}

async function load(silent = false) {
  if (!silent) loading.value = true
  loadError.value = ''
  try {
    // 照片备份状态读取失败(旧版服务端)不应影响设备列表。
    const [list, backup] = await Promise.all([
      devicesList(),
      getPhotoBackupDevices().catch(() => ({ devices: [] as PhotoBackupDevice[] })),
    ])
    items.value = list
    backupDevices.value = backup.devices ?? []
  } catch (e) {
    // 轮询失败也要留痕(下一次成功会自动清掉),但静默轮询不打断现有内容。
    loadError.value = e instanceof Error ? e.message : '读取设备失败'
  } finally {
    loading.value = false
  }
}

const backupHealth = (d: PhotoBackupDevice) => photoBackupHealth(d, Math.floor(Date.now() / 1000))
const backupName = (d: PhotoBackupDevice) => d.alias || d.name || d.id.slice(0, 8)

async function copyText(text: string, okMsg = '已复制') {
  if (!text) return
  try {
    await navigator.clipboard.writeText(text)
    toast(okMsg, 'ok')
  } catch {
    toast('复制失败，请手动选择文本', 'err')
  }
}

// ---------- 照片备份:移除设备记录 ----------
async function removeBackupDevice(d: PhotoBackupDevice) {
  if (!await askConfirm(`移除「${backupName(d)}」的照片备份记录?\n只清除这台设备的备份状态,已上传的照片不受影响。`)) return
  try {
    await deletePhotoBackupDevice(d.id)
    toast('已移除备份记录', 'ok')
    await load(true)
  } catch (e) {
    toast(e instanceof Error ? e.message : '移除失败', 'err')
  }
}

// 在线/离线由服务端按心跳时间窗推导，这里 5 秒静默轮询一次：页面开着就能看到上线、下线的实时变化；
// 切到后台就停掉轮询省流量，回来/窗口重新聚焦时立刻补一次。
function startPolling() {
  stopPolling()
  if (document.hidden) return
  timer = setInterval(() => void load(true), 5_000)
}
function stopPolling() {
  if (timer) {
    clearInterval(timer)
    timer = null
  }
}
function onVisibilityChange() {
  if (document.hidden) stopPolling()
  else {
    void load(true)
    startPolling()
  }
}
function onWindowFocus() {
  void load(true)
}

onMounted(() => {
  void load()
  startPolling()
  document.addEventListener('visibilitychange', onVisibilityChange)
  window.addEventListener('focus', onWindowFocus)
})
onBeforeUnmount(() => {
  stopPolling()
  document.removeEventListener('visibilitychange', onVisibilityChange)
  window.removeEventListener('focus', onWindowFocus)
})

// ---------- 设备详情 ----------
const detailOpen = ref(false)
const detailFor = ref<DeviceItem | null>(null)
/** 轮询拿到新数据后详情跟着刷新(而不是停在打开那一刻的快照)。 */
const detail = computed(() => {
  if (!detailFor.value) return null
  return items.value.find((x) => x.id === detailFor.value!.id) ?? detailFor.value
})

function openDetail(d: DeviceItem) {
  detailFor.value = d
  detailOpen.value = true
}

// ---------- 改名 ----------
const renameOpen = ref(false)
const renameFor = ref<DeviceItem | null>(null)
const renameText = ref('')
const renameBusy = ref(false)

function openRename(d: DeviceItem) {
  renameFor.value = d
  renameText.value = d.alias ?? ''
  renameOpen.value = true
}

async function doRename() {
  // 防重入:Enter 与「保存」连点会并发两次更新请求。
  if (renameBusy.value) return
  const d = renameFor.value
  if (!d) return
  renameBusy.value = true
  try {
    await devicesUpdate({ id: d.id, alias: renameText.value.trim(), blocked: !!d.blocked })
    renameOpen.value = false
    toast('已保存设备名称', 'ok')
    await load()
  } catch (e) {
    toast(e instanceof Error ? e.message : '保存失败', 'err')
  } finally {
    renameBusy.value = false
  }
}

// ---------- 禁止 / 解禁 ----------
async function toggleBlock(d: DeviceItem) {
  const next = !d.blocked
  const tip = next
    ? `禁止「${displayName(d)}」访问?\n该设备将无法登录 / 调用接口(可在本页解禁)。`
    : `解除对「${displayName(d)}」的访问限制?`
  if (!await askConfirm(tip)) return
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
  if (!await askConfirm(`将「${displayName(d)}」踢下线?\n该 IP 上的其它登录会话会立即失效。`)) return
  try {
    const r = await devicesKick(d.id)
    toast(r.revoked > 0 ? `已吊销 ${r.revoked} 个会话` : '没有可吊销的会话', 'ok')
  } catch (e) {
    toast(e instanceof Error ? e.message : '操作失败', 'err')
  }
}

async function clearAll() {
  if (!await askConfirm('清空全部设备记录?(不影响已登录会话与黑名单)')) return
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
  <div class="pg dv">
    <LnPageHead
      :crumb="[{ label: '设备与系统' }, { label: '设备' }]"
      title="设备"
      sub="登录过这台服务器的浏览器与 Android App;可查看最近活动、重命名或禁止某台设备继续访问"
    />

    <!-- 统计概览 -->
    <div class="dv__stats">
      <div class="dv__stat dv__stat--blue">
        <span class="dv__stat-ic"><LnIcon name="monitor" :size="18" /></span>
        <span class="dv__stat-tx"><b>{{ stats.total }}</b><span>设备总数</span></span>
      </div>
      <div class="dv__stat dv__stat--ok">
        <span class="dv__stat-ic"><LnIcon name="wifi" :size="18" /></span>
        <span class="dv__stat-tx"><b>{{ stats.online }}</b><span>当前在线</span></span>
      </div>
      <div class="dv__stat dv__stat--amber">
        <span class="dv__stat-ic"><LnIcon name="sun" :size="18" /></span>
        <span class="dv__stat-tx"><b>{{ stats.today }}</b><span>今日活跃</span></span>
      </div>
      <div class="dv__stat" :class="stats.blocked > 0 ? 'dv__stat--bad' : 'dv__stat--mute'">
        <span class="dv__stat-ic"><LnIcon name="shield" :size="18" /></span>
        <span class="dv__stat-tx"><b>{{ stats.blocked }}</b><span>已禁止访问</span></span>
      </div>
    </div>

    <!-- 照片备份:各手机上报的最近一次相册备份状态 -->
    <section class="pb">
      <div class="pb__head">
        <span class="pb__title"><span class="pb__title-ic"><LnIcon name="smartphone" :size="15" /></span>照片备份</span>
        <span class="pb__sub">{{ backupDevices.length }} 台设备上报</span>
      </div>
      <LnEmptyState
        v-if="backupDevices.length === 0"
        compact
        icon="smartphone"
        class="pb__empty"
        title="暂无设备上报"
        hint="在手机 App「设置 → 相册备份」开启后,这里会显示每台设备的最近备份时间与结果。"
      />
      <div v-else class="pb__list">
        <div v-for="b in backupDevices" :key="b.id" class="pbrow">
          <span class="pbrow__ic"><LnIcon name="smartphone" :size="16" /></span>
          <span class="pbrow__main">
            <span class="pbrow__name">
              {{ backupName(b) }}
              <span class="pbrow__chip" :class="`pbrow__chip--${backupHealth(b)}`">
                {{ photoBackupHealthLabel[backupHealth(b)] }}
              </span>
            </span>
            <span class="pbrow__meta">
              {{ b.dir || '未设置目录' }} · {{ b.wifiOnly ? '仅 Wi-Fi' : '任意网络' }} · 最近
              {{ b.ranAt ? fmtTime(b.ranAt) : '尚未运行' }}
            </span>
            <span class="pbrow__result" :title="b.result">{{ b.result || '暂无备份结果' }}</span>
          </span>
          <span class="pbrow__counts">{{ photoBackupSummary(b) }}</span>
          <LnBtn
            variant="ghost"
            size="sm"
            icon="trash"
            class="pbrow__del"
            title="移除备份记录"
            @click="removeBackupDevice(b)"
          />
        </div>
      </div>
    </section>

    <div v-if="!auth.isAdmin" class="dv__notice">
      <LnIcon name="info" :size="14" />
      <span>当前账号为只读/普通用户，仅可查看设备列表；重命名、禁止访问与踢下线需管理员操作。</span>
    </div>

    <!-- 工具栏 + 列表:收进一张卡片 -->
    <div class="pgcard dv__panel">
      <div class="dv__tools">
        <div class="dv__search">
          <LnIcon name="search" :size="14" class="dv__search-ic" />
          <LnInput v-model="kw" placeholder="搜索名称 / IP / UA" />
        </div>
        <div class="dv__filters">
          <LnChip :active="filter === 'all'" clickable @click="filter = 'all'">全部 <small>{{ counts.all }}</small></LnChip>
          <LnChip :active="filter === 'online'" clickable @click="filter = 'online'">在线 <small>{{ counts.online }}</small></LnChip>
          <LnChip :active="filter === 'app'" clickable @click="filter = 'app'">App <small>{{ counts.app }}</small></LnChip>
          <LnChip :active="filter === 'browser'" clickable @click="filter = 'browser'">浏览器 <small>{{ counts.browser }}</small></LnChip>
          <LnChip :active="filter === 'blocked'" clickable @click="filter = 'blocked'">已禁止 <small>{{ counts.blocked }}</small></LnChip>
        </div>
        <div class="dv__acts">
          <div class="dv__vt" role="group" aria-label="视图切换">
            <LnBtn
              variant="ghost"
              size="sm"
              icon="list"
              class="dv__vtbtn"
              :class="{ on: view === 'list' }"
              title="列表"
              @click="view = 'list'"
            />
            <LnBtn
              variant="ghost"
              size="sm"
              icon="grid"
              class="dv__vtbtn"
              :class="{ on: view === 'grid' }"
              title="网格"
              @click="view = 'grid'"
            />
          </div>
          <LnBtn variant="tonal" size="sm" icon="refresh" :loading="loading" @click="load()">刷新</LnBtn>
          <LnBtn v-if="auth.isAdmin" variant="danger" size="sm" icon="trash" :disabled="items.length === 0" @click="clearAll">清空记录</LnBtn>
        </div>
      </div>

      <LnSpinner v-if="loading && items.length === 0" class="dv__loading" />
      <!-- 首屏整块失败:错误态 + 重试;已有数据时保留列表只给内联提示 -->
      <LnErrorState
        v-else-if="loadError && items.length === 0"
        title="设备列表没加载出来"
        :hint="loadError"
        :busy="loading"
        data-testid="devices-error"
        @retry="load()"
      />
      <div v-else-if="loadError && items.length > 0" class="dv__inline-err" role="alert" data-testid="devices-inline-error">
        <LnIcon name="alert" :size="14" />
        <span>{{ loadError }}</span>
        <LnBtn size="sm" variant="ghost" @click="load()">重试</LnBtn>
      </div>
      <LnEmptyState v-else-if="filtered.length === 0 && items.length > 0 && hasFilter" icon="search" title="没有匹配的设备" hint="换个关键词或筛选条件试试">
        <LnBtn v-if="hasFilter" size="sm" variant="tonal" icon="refresh" @click="resetFilter">清除筛选</LnBtn>
      </LnEmptyState>
      <LnEmptyState v-else-if="filtered.length === 0" icon="monitor" title="还没有设备记录" hint="用手机 App 或浏览器连接一次后,这里会自动出现" />

      <div v-else-if="view === 'grid'" class="dv__grid">
        <LnCard
          v-for="d in filtered"
          :key="d.id"
          class="dvcard"
          :class="{ 'dvcard--off': d.blocked, 'dvcard--on': d.online && !d.blocked }"
          :title="d.ua"
          @click="openDetail(d)"
        >
          <header class="dvcard__hd">
            <span class="dvcard__ic" :class="{ 'dvcard__ic--on': d.online && !d.blocked, 'dvcard__ic--off': d.blocked }">
              <LnIcon :name="iconOf(d)" :size="18" />
              <i v-if="d.online && !d.blocked" class="dvcard__dot" />
            </span>
            <span class="dvcard__titles">
              <span class="dvcard__nm">{{ displayName(d) }}</span>
              <span class="dvcard__os">{{ osOf(d.ua) || '未知平台' }}<template v-if="isAppUa(d.ua)"> · App</template></span>
            </span>
            <span class="dvcard__state" :class="d.blocked ? 'dvcard__state--bad' : d.online ? 'dvcard__state--on' : ''">
              {{ d.blocked ? '已禁止' : d.online ? '在线' : '离线' }}
            </span>
          </header>
          <dl class="dvcard__rows">
            <div><dt>内网地址</dt><dd>{{ d.ip }}</dd></div>
            <div><dt>最近活动</dt><dd>{{ fmtTime(d.last) }}</dd></div>
            <div><dt>首次出现</dt><dd>{{ fmtTime(d.first) }}</dd></div>
            <div><dt>访问次数</dt><dd>{{ d.count }} 次</dd></div>
          </dl>
          <footer v-if="auth.isAdmin" class="dvcard__ft" @click.stop>
            <LnBtn variant="ghost" size="sm" icon="edit" class="drow__btn" title="重命名" @click="openRename(d)" />
            <LnBtn
              variant="ghost"
              size="sm"
              :icon="d.blocked ? 'eye' : 'eye-off'"
              class="drow__btn"
              :title="d.blocked ? '解除禁止' : '禁止访问'"
              @click="toggleBlock(d)"
            />
            <LnBtn variant="ghost" size="sm" icon="logout" class="drow__btn drow__btn--danger" title="踢下线" @click="kick(d)" />
          </footer>
        </LnCard>
      </div>

      <div v-else class="dv__list">
        <div
          v-for="d in filtered"
          :key="d.id"
          class="drow"
          :class="{ 'drow--off': d.blocked, 'drow--on': d.online && !d.blocked }"
          :title="d.ua"
          @click="openDetail(d)"
        >
          <span class="drow__ic" :class="{ 'drow__ic--on': d.online && !d.blocked, 'drow__ic--off': d.blocked }">
            <LnIcon :name="iconOf(d)" :size="17" />
            <i v-if="d.online && !d.blocked" class="drow__dot" />
          </span>
          <span class="drow__main">
            <span class="drow__name">
              <span class="drow__nm">{{ displayName(d) }}</span>
              <span v-if="isAppUa(d.ua)" class="drow__tag">App</span>
              <span v-if="d.blocked" class="drow__tag drow__tag--ban">已禁止</span>
              <span v-if="d.online && !d.blocked" class="drow__online">在线</span>
            </span>
            <span class="drow__ip">{{ d.ip }} · {{ osOf(d.ua) || '未知平台' }}</span>
          </span>
          <span class="drow__meta">
            <span class="drow__meta-item">首次 {{ fmtTime(d.first) }}</span>
            <span class="drow__meta-item">最近 {{ fmtTime(d.last) }}</span>
            <span class="drow__meta-item">{{ d.count }} 次访问</span>
          </span>
          <span v-if="auth.isAdmin" class="drow__acts" @click.stop>
            <LnBtn variant="ghost" size="sm" icon="edit" class="drow__btn" title="重命名" @click="openRename(d)" />
            <LnBtn
              variant="ghost"
              size="sm"
              :icon="d.blocked ? 'eye' : 'eye-off'"
              class="drow__btn"
              :title="d.blocked ? '解除禁止' : '禁止访问'"
              @click="toggleBlock(d)"
            />
            <LnBtn variant="ghost" size="sm" icon="logout" class="drow__btn drow__btn--danger" title="踢下线" @click="kick(d)" />
          </span>
        </div>
      </div>
    </div>

    <!-- 设备详情(置于重命名弹窗之前:重命名作为第二层弹窗盖在详情之上) -->
    <LnModal v-model="detailOpen" :title="detail ? displayName(detail) : '设备详情'" width="460px">
      <div v-if="detail" class="dvd">
        <div class="dvd__hero">
          <span class="dvd__ic" :class="{ 'dvd__ic--on': detail.online && !detail.blocked, 'dvd__ic--off': detail.blocked }">
            <LnIcon :name="iconOf(detail)" :size="22" />
          </span>
          <div class="dvd__who">
            <span class="dvd__name">{{ displayName(detail) }}</span>
            <span class="dvd__sub">{{ osOf(detail.ua) || '未知平台' }}<template v-if="isAppUa(detail.ua)"> · Android App</template></span>
          </div>
          <span class="dvd__state" :class="detail.blocked ? 'dvd__state--bad' : detail.online ? 'dvd__state--on' : ''">
            {{ detail.blocked ? '已禁止' : detail.online ? '在线' : '离线' }}
          </span>
        </div>
        <div class="dvd__grid">
          <div class="dvd__cell">
            <span>内网地址</span>
            <b>{{ detail.ip }}</b>
          </div>
          <div class="dvd__cell">
            <span>访问次数</span>
            <b>{{ detail.count }} 次</b>
          </div>
          <div class="dvd__cell">
            <span>首次出现</span>
            <b>{{ fmtTime(detail.first) }}</b>
          </div>
          <div class="dvd__cell">
            <span>最近活动</span>
            <b>{{ fmtTime(detail.last) }}</b>
          </div>
        </div>
        <div class="dvd__ua">
          <div class="dvd__ua-head">
            <span>User-Agent</span>
            <LnBtn variant="ghost" size="sm" icon="copy" @click="copyText(detail.ua, '已复制 UA')">复制</LnBtn>
          </div>
          <p>{{ detail.ua || '未上报 UA' }}</p>
        </div>
      </div>
      <template #footer>
        <LnBtn variant="ghost" @click="copyText(detail?.ip || '', '已复制内网地址')">复制 IP</LnBtn>
        <span class="dvd__spacer" />
        <template v-if="auth.isAdmin && detail">
          <LnBtn variant="tonal" icon="edit" @click="openRename(detail)">重命名</LnBtn>
          <LnBtn variant="tonal" :icon="detail.blocked ? 'eye' : 'eye-off'" @click="toggleBlock(detail)">
            {{ detail.blocked ? '解除禁止' : '禁止访问' }}
          </LnBtn>
          <LnBtn variant="danger" icon="logout" @click="kick(detail)">踢下线</LnBtn>
        </template>
      </template>
    </LnModal>

    <LnModal v-model="renameOpen" title="设备名称" width="380px">
      <LnField label="自定义名称" hint="留空则恢复为客户端上报名 / UA 推导名">
        <LnInput v-model="renameText" placeholder="例如:客厅电视" auto-focus @enter="doRename" />
      </LnField>
      <template #footer>
        <LnBtn variant="ghost" @click="renameOpen = false">取消</LnBtn>
        <LnBtn variant="primary" :disabled="renameBusy" :loading="renameBusy" @click="doRename">保存</LnBtn>
      </template>
    </LnModal>
  </div>
</template>

<style scoped>
.dv { display: flex; flex-direction: column; gap: var(--sp-4); }

/* 统计概览 */
.dv__stats { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: var(--sp-3); }
.dv__stat {
  display: flex; align-items: center; gap: var(--sp-3);
  padding: var(--sp-3) var(--sp-4); border-radius: var(--radius-lg);
  border: var(--stroke) solid var(--l-outline); background: var(--l-surface);
  transition: border-color var(--dur-fast) var(--ease), background var(--dur-fast) var(--ease);
}
.dv__stat:hover { border-color: var(--l-primary); }
.dv__stat-ic {
  width: 36px; height: 36px; flex: none; display: grid; place-items: center;
  border-radius: var(--radius-md); background: var(--l-surface-high); color: var(--l-text-dim);
}
.dv__stat--blue .dv__stat-ic { color: var(--l-primary); }
.dv__stat--ok .dv__stat-ic { color: var(--l-success); }
.dv__stat--amber .dv__stat-ic { color: var(--l-amber); }
.dv__stat--bad .dv__stat-ic { color: var(--l-danger); }
.dv__stat-tx { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.dv__stat-tx b { font-size: var(--fs-xl); font-weight: 700; line-height: 1.15; font-variant-numeric: tabular-nums; color: var(--l-text); }
.dv__stat-tx span { font-size: var(--fs-caption); color: var(--l-text-dim); }
.dv__stat--ok .dv__stat-tx b { color: var(--l-success); }
.dv__stat--bad .dv__stat-tx b { color: var(--l-danger); }

.dv__notice {
  display: flex; align-items: flex-start; gap: var(--sp-2); padding: var(--sp-2) var(--sp-3);
  border-radius: var(--radius-md); border: var(--stroke) solid var(--l-outline); background: var(--l-surface);
  font-size: var(--fs-caption); color: var(--l-text-dim); line-height: 1.5;
}
.dv__notice :deep(svg) { flex: none; margin-top: 2px; }

/* 照片备份 */
.pb { display: flex; flex-direction: column; gap: var(--sp-2); padding: var(--sp-3) var(--sp-4); border-radius: var(--radius-lg); background: var(--l-surface); border: var(--stroke) solid var(--l-outline); }
.pb__head { display: flex; align-items: center; gap: var(--sp-2); margin-bottom: var(--sp-1); }
.pb__title { display: inline-flex; align-items: center; gap: var(--sp-2); font-size: var(--fs-md); font-weight: 600; color: var(--l-text); }
.pb__title-ic { width: 26px; height: 26px; display: grid; place-items: center; border-radius: var(--radius-sm); background: var(--l-surface-high); color: var(--l-primary); flex: none; }
.pb__sub { font-size: var(--fs-caption); color: var(--l-text-dim); }
.pb__empty { font-size: var(--fs-caption); color: var(--l-text-dim); padding: var(--sp-2) 0; }
.pb__list { display: flex; flex-direction: column; gap: var(--sp-1); }
.pbrow { display: flex; align-items: center; gap: var(--sp-3); min-height: var(--touch-target); padding: var(--sp-2) var(--sp-1); border-radius: var(--radius-md); transition: background var(--dur-fast) var(--ease); }
.pbrow:hover { background: var(--l-surface-high); }
.pbrow__ic { width: 34px; height: 34px; display: inline-flex; align-items: center; justify-content: center; border-radius: var(--radius-md); background: var(--l-surface-high); color: var(--l-primary); flex: none; }
.pbrow:hover .pbrow__ic { background: var(--l-surface); }
.pbrow__main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 2px; }
.pbrow__name { display: flex; align-items: center; gap: var(--sp-2); font-size: var(--fs-md); color: var(--l-text); font-weight: 600; min-width: 0; }
.pbrow__meta, .pbrow__result { font-size: var(--fs-caption); color: var(--l-text-dim); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.pbrow__counts { flex: none; font-size: var(--fs-caption); color: var(--l-text-dim); font-variant-numeric: tabular-nums; }
.pbrow__chip { font-size: var(--fs-xs); border-radius: var(--radius-pill); padding: 1px 8px; background: var(--l-surface-high); color: var(--l-text-dim); flex: none; font-weight: 600; }
.pbrow__chip--ok { color: var(--l-success); background: var(--l-surface-high); }
.pbrow__chip--failed { color: var(--l-danger); background: var(--l-surface-high); }
.pbrow__chip--stale { color: var(--l-amber); background: var(--l-surface-high); }
.pbrow__del { flex: none; color: var(--l-text-dim); }
.pbrow__del:hover { color: var(--l-danger); }

/* 工具栏 / 面板 */
.dv__panel { padding: 0; overflow: hidden; }
.dv__tools { display: flex; align-items: center; gap: var(--sp-3); flex-wrap: wrap; padding: var(--sp-3) var(--sp-4); border-bottom: var(--stroke) solid var(--l-outline); }
.dv__search { position: relative; width: 240px; display: flex; align-items: center; }
.dv__search-ic { position: absolute; left: 10px; color: var(--l-text-dim); pointer-events: none; z-index: 1; }
.dv__search :deep(.ln-input) { width: 100%; }
.dv__search :deep(.ln-input__el) { padding-left: 30px; }
.dv__filters { display: flex; align-items: center; gap: var(--sp-1); flex-wrap: wrap; }
.dv__filters :deep(.ln-chip) { flex: none; white-space: nowrap; }
.dv__filters small { font-size: var(--fs-xs); opacity: 0.75; font-variant-numeric: tabular-nums; }
.dv__acts { margin-left: auto; display: flex; align-items: center; gap: var(--sp-2); }
.dv__vt { display: inline-flex; gap: 2px; padding: 2px; border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-md); background: var(--l-surface-high); }
.dv__vtbtn { min-height: var(--icon-hit-sm); width: var(--icon-hit-sm); padding: 0; border-radius: var(--radius-sm); color: var(--l-text-dim); }
.dv__vtbtn.on { background: var(--l-surface); color: var(--l-primary); box-shadow: var(--sh-ink-1); }
.dv__loading { align-self: center; margin: var(--sp-8) 0; }
.dv__inline-err {
  display: flex; align-items: center; gap: var(--sp-2); margin: var(--sp-3) var(--sp-4);
  padding: var(--sp-2) var(--sp-3); border: var(--stroke) solid var(--l-danger);
  border-radius: var(--radius-md); color: var(--l-danger); font-size: var(--fs-caption);
}
.dv__inline-err span { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }

/* 网格卡片 */
.dv__grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(268px, 1fr)); gap: var(--sp-3); padding: var(--sp-3); }
.dvcard { cursor: pointer; transition: border-color var(--dur-fast) var(--ease), background var(--dur-fast) var(--ease); }
.dvcard:hover { border-color: var(--l-primary); }
.dvcard--off { opacity: 0.68; }
.dvcard__hd { display: flex; align-items: center; gap: 10px; min-width: 0; }
.dvcard__ic {
  position: relative; display: grid; place-items: center; flex: none;
  width: 38px; height: 38px; border-radius: var(--radius-md);
  background: var(--l-text-dim); /* fallback: color-mix 不支持时 */
  background: var(--l-text-dim);  background: color-mix(in srgb, var(--l-text-dim) 12%, transparent); color: var(--l-text-dim);
}
.dvcard__ic--on { background: rgb(40 91 200 / 0.14); background: color-mix(in srgb, var(--l-primary) 14%, transparent); color: var(--l-primary); }
.dvcard__ic--off { background: rgb(220 38 38 / 0.14); background: color-mix(in srgb, var(--l-danger) 14%, transparent); color: var(--l-danger); }
.dvcard__dot { position: absolute; right: -2px; bottom: -2px; width: 9px; height: 9px; border-radius: 50%; background: var(--l-success); border: 2px solid var(--l-surface); }
.dvcard__titles { display: flex; flex-direction: column; gap: 2px; min-width: 0; flex: 1; }
.dvcard__nm { font-size: var(--fs-sm); font-weight: 600; color: var(--l-text); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.dvcard__os { font-size: var(--fs-xs); color: var(--l-text-dim); }
.dvcard__state { flex: none; padding: 2px 8px; border-radius: var(--radius-pill); font-size: var(--fs-xs); font-weight: 600; background: var(--l-surface-high); color: var(--l-text-dim); }
.dvcard__state--on { background: rgb(22 163 74 / 0.16); background: color-mix(in srgb, var(--l-success) 16%, transparent); color: var(--l-success); }
.dvcard__state--bad { background: rgb(220 38 38 / 0.14); background: color-mix(in srgb, var(--l-danger) 14%, transparent); color: var(--l-danger); }
.dvcard__rows { display: flex; flex-direction: column; gap: 6px; margin: 0; }
.dvcard__rows > div { display: flex; align-items: baseline; justify-content: space-between; gap: var(--sp-2); }
.dvcard__rows dt { font-size: var(--fs-xs); color: var(--l-text-dim); }
.dvcard__rows dd { margin: 0; font-size: var(--fs-caption); font-variant-numeric: tabular-nums; color: var(--l-text); }
.dvcard__ft { display: flex; justify-content: flex-end; gap: 4px; padding-top: var(--sp-2); border-top: var(--stroke) solid var(--l-outline); }

/* 列表行 */
.dv__list { display: flex; flex-direction: column; gap: 2px; padding: var(--sp-2); }
.drow {
  position: relative; display: flex; align-items: center; gap: var(--sp-3);
  min-height: 58px; padding: var(--sp-2) var(--sp-3); border-radius: var(--radius-md);
  cursor: pointer; transition: background var(--dur-fast) var(--ease);
}
.drow:hover { background: var(--l-surface-high); }
.drow--on { background: var(--l-surface); }
.drow--off { opacity: 0.62; }
.drow__ic { position: relative; width: 36px; height: 36px; display: inline-flex; align-items: center; justify-content: center; border-radius: var(--radius-md); background: var(--l-surface-high); color: var(--l-text-dim); flex: none; }
.drow__ic--on { color: var(--l-primary); }
.drow__ic--off { color: var(--l-danger); }
.drow__dot { position: absolute; right: -1px; bottom: -1px; width: 9px; height: 9px; border-radius: 50%; background: var(--l-success); box-shadow: 0 0 0 2px var(--l-surface); }
.drow__main { flex: 1 1 auto; min-width: 0; display: flex; flex-direction: column; gap: 2px; }
.drow__name { font-size: var(--fs-sm); display: flex; align-items: center; gap: var(--sp-2); min-width: 0; color: var(--l-text); }
.drow__nm { font-weight: 600; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.drow__tag { font-size: var(--fs-xs); color: var(--l-on-primary); background: var(--l-primary); border-radius: var(--radius-pill); padding: 0 7px; flex: none; font-weight: 600; line-height: 1.6; }
.drow__tag--ban { background: var(--l-danger); color: var(--l-on-primary); }
.drow__online { font-size: var(--fs-xs); color: var(--l-success); flex: none; font-weight: 600; display: inline-flex; align-items: center; gap: 4px; }
.drow__online::before { content: ''; width: 5px; height: 5px; border-radius: 50%; background: var(--l-success); }
.drow__ip { font-size: var(--fs-caption); color: var(--l-text-dim); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-variant-numeric: tabular-nums; }
.drow__meta { flex: none; display: flex; flex-direction: column; align-items: flex-end; gap: 1px; font-size: var(--fs-caption); color: var(--l-text-dim); font-variant-numeric: tabular-nums; }
.drow__meta-item { white-space: nowrap; line-height: 1.45; }
.drow__acts { flex: none; display: flex; gap: 2px; }
.drow__btn { min-height: var(--icon-hit-sm); width: var(--icon-hit-sm); padding: 0; border-radius: var(--radius-sm); color: var(--l-text-dim); }
.drow__btn:hover { background: var(--l-outline); color: var(--l-text); }
.drow__btn--danger:hover { color: var(--l-danger); }

/* 详情弹窗 */
.dvd { display: flex; flex-direction: column; gap: var(--sp-3); }
.dvd__hero { display: flex; align-items: center; gap: var(--sp-3); }
.dvd__ic { width: 44px; height: 44px; flex: none; display: grid; place-items: center; border-radius: var(--radius-md); background: var(--l-surface-high); color: var(--l-text-dim); }
.dvd__ic--on { color: var(--l-primary); }
.dvd__ic--off { color: var(--l-danger); }
.dvd__who { display: flex; flex-direction: column; gap: 2px; min-width: 0; flex: 1; }
.dvd__name { font-size: var(--fs-md); font-weight: 600; color: var(--l-text); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.dvd__sub { font-size: var(--fs-caption); color: var(--l-text-dim); }
.dvd__state { flex: none; padding: 2px 9px; border-radius: var(--radius-pill); font-size: var(--fs-xs); font-weight: 600; background: var(--l-surface-high); color: var(--l-text-dim); }
.dvd__state--on { color: var(--l-success); }
.dvd__state--bad { color: var(--l-danger); }
.dvd__grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: var(--sp-2); }
.dvd__cell { display: flex; flex-direction: column; gap: 3px; padding: var(--sp-2) var(--sp-3); border-radius: var(--radius-md); background: var(--l-surface-high); border: var(--stroke) solid var(--l-outline); min-width: 0; }
.dvd__cell span { font-size: var(--fs-xs); color: var(--l-text-dim); }
.dvd__cell b { font-size: var(--fs-caption); font-weight: 600; color: var(--l-text); font-variant-numeric: tabular-nums; overflow-wrap: anywhere; }
.dvd__ua { padding: var(--sp-2) var(--sp-3); border-radius: var(--radius-md); background: var(--l-surface-high); border: var(--stroke) solid var(--l-outline); }
.dvd__ua-head { display: flex; align-items: center; justify-content: space-between; gap: var(--sp-2); font-size: var(--fs-xs); color: var(--l-text-dim); }
.dvd__ua p { margin: 2px 0 0; font-size: var(--fs-caption); color: var(--l-text); line-height: 1.55; word-break: break-all; }
.dvd__spacer { flex: 1; }

@media (max-width: 1200px) {
  .drow__meta { display: none; }
}
@media (max-width: 900px) {
  .dv__stats { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .dv__search { width: 100%; }
  .dv__acts { margin-left: 0; flex-wrap: wrap; }
  .pbrow__counts { display: none; }
}
@media (max-width: 720px) {
  .dv__tools { gap: var(--sp-2); }
  .dv__filters { width: 100%; overflow-x: auto; flex-wrap: nowrap; padding-bottom: 2px; }
  .dv__grid { grid-template-columns: minmax(0, 1fr); padding: var(--sp-2); }
  .drow__ic { width: 34px; height: 34px; }
  .dvd__grid { grid-template-columns: minmax(0, 1fr); }
}
</style>