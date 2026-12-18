<script setup lang="ts">
// 设备管理:访问过本服务的设备列表 + 在线状态 / 自定义名称 / 禁止访问 / 踢下线。
// 显示名优先级:自定义别名 > 上报名(X-Device-Name)> UA 推导。
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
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
/** 列表 / 网格两种呈现(网格用于快速扫一眼设备卡片)。 */
const view = ref<'list' | 'grid'>('list')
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
  <div class="pg">
    <LnPageHead
      :crumb="[{ label: '设备与系统' }, { label: '设备' }]"
      title="设备"
      sub="登录过这台服务器的浏览器与 Android App;可查看最近活动、重命名或禁止某台设备继续访问"
    >
      <template #meta>
        <div class="dv__statline">
          <span>共 <b>{{ stats.total }}</b> 台</span>
          <span class="dv__statline-ok">在线 {{ stats.online }}</span>
          <span v-if="stats.blocked > 0" class="dv__statline-bad">已禁止 {{ stats.blocked }}</span>
        </div>
      </template>
    </LnPageHead>

    <!-- 统计 -->
    <div class="dv__stats">
      <div class="dv__stat"><b>{{ stats.total }}</b><span>设备总数</span></div>
      <div class="dv__stat"><b class="dv__ok">{{ stats.online }}</b><span>当前在线</span></div>
      <div class="dv__stat"><b>{{ stats.today }}</b><span>今日活跃</span></div>
      <div class="dv__stat"><b :class="{ dv__warn: stats.blocked > 0 }">{{ stats.blocked }}</b><span>已禁止</span></div>
    </div>

    <!-- 照片备份:各手机上报的最近一次相册备份状态 -->
    <section class="pb">
      <div class="pb__head">
        <span class="pb__title"><LnIcon name="smartphone" :size="16" /> 照片备份</span>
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
          <button
            class="drow__btn drow__btn--danger"
            type="button"
            title="移除备份记录"
            @click="removeBackupDevice(b)"
          >
            <LnIcon name="trash" :size="15" />
          </button>
        </div>
      </div>
    </section>

    <!-- 工具栏 + 列表:收进一张卡片 -->
    <div class="pgcard dv__panel">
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
        <div class="dv__vt">
          <button class="dv__vtbtn" :class="{ on: view === 'list' }" type="button" title="列表" @click="view = 'list'">
            <LnIcon name="list" :size="15" />
          </button>
          <button class="dv__vtbtn" :class="{ on: view === 'grid' }" type="button" title="网格" @click="view = 'grid'">
            <LnIcon name="grid" :size="15" />
          </button>
        </div>
        <LnBtn variant="tonal" size="sm" icon="refresh" :loading="loading" @click="load()">刷新</LnBtn>
        <LnBtn variant="danger" size="sm" icon="trash" :disabled="items.length === 0" @click="clearAll">清空记录</LnBtn>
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
    <LnEmptyState v-else-if="filtered.length === 0" icon="monitor" title="没有匹配的设备" hint="换个筛选条件,或让客户端连接后刷新" />

    <div v-else-if="view === 'grid'" class="dv__grid">
      <LnCard v-for="d in filtered" :key="d.id" class="dvcard" :class="{ 'dvcard--off': d.blocked }" :title="d.ua">
        <header class="dvcard__hd">
          <span class="dvcard__ic" :class="{ 'dvcard__ic--on': d.online }">
            <LnIcon :name="iconOf(d)" :size="18" />
            <i v-if="d.online" class="dvcard__dot" />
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
        <footer v-if="auth.isAdmin" class="dvcard__ft">
          <button class="drow__btn" type="button" title="重命名" @click="openRename(d)"><LnIcon name="edit" :size="15" /></button>
          <button class="drow__btn" type="button" :title="d.blocked ? '解除禁止' : '禁止访问'" @click="toggleBlock(d)">
            <LnIcon :name="d.blocked ? 'eye' : 'eye-off'" :size="15" />
          </button>
          <button class="drow__btn drow__btn--danger" type="button" title="踢下线" @click="kick(d)"><LnIcon name="logout" :size="15" /></button>
        </footer>
      </LnCard>
    </div>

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

    </div>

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
.dv__statline { display: flex; align-items: center; gap: var(--sp-3); margin-top: 8px; font-size: var(--fs-caption); color: var(--l-text-dim); }
.dv__statline b { color: var(--l-text); font-size: var(--fs-sm); }
.dv__statline-ok { color: var(--l-success); font-weight: 600; }
.dv__statline-bad { color: var(--l-danger); font-weight: 600; }
.dv__panel { padding: 0; }
.dv__vt { display: inline-flex; gap: 2px; padding: 2px; border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-md); background: var(--l-surface-high); }
.dv__vtbtn { display: grid; place-items: center; width: 28px; height: 24px; border-radius: var(--radius-sm); color: var(--l-text-dim); background: transparent; }
.dv__vtbtn.on { background: var(--l-surface); color: var(--l-primary); box-shadow: var(--sh-ink-1); }
.dv__vtbtn:hover { color: var(--l-text); }
.dv__grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(260px, 1fr)); gap: var(--sp-3); padding: var(--sp-3); }
.dvcard--off { opacity: 0.7; }
.dvcard__hd { display: flex; align-items: center; gap: 10px; min-width: 0; }
.dvcard__ic {
  position: relative; display: grid; place-items: center; flex: none;
  width: 38px; height: 38px; border-radius: var(--radius-md);
  background: var(--l-text-dim); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-text-dim) 12%, transparent); color: var(--l-text-dim);
}
.dvcard__ic--on { background: rgb(40 91 200 / 0.14); background: color-mix(in srgb, var(--l-primary) 14%, transparent); color: var(--l-primary); }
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
.dv__tools { padding: var(--sp-3) var(--sp-4); border-bottom: var(--stroke) solid var(--l-outline); }
.dv__stats { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: var(--sp-3); }
.dv__stat { display: flex; flex-direction: column; gap: 2px; padding: var(--sp-3) var(--sp-4); border-radius: var(--radius-md); background: var(--l-surface); border: var(--stroke) solid var(--l-outline); }
.dv__stat b { font-size: var(--fs-xl); font-weight: 700; }
.dv__stat span { font-size: var(--fs-caption); color: var(--l-text-dim); }
.dv__ok { color: var(--l-green, var(--l-primary)); }
.dv__warn { color: var(--l-danger, #e5484d); }
.pb { display: flex; flex-direction: column; gap: var(--sp-2); padding: var(--sp-3) var(--sp-4); border-radius: var(--radius-md); background: var(--l-surface); border: var(--stroke) solid var(--l-outline); }
.pb__head { display: flex; align-items: center; gap: var(--sp-2); }
.pb__title { display: inline-flex; align-items: center; gap: 6px; font-size: var(--fs-md); font-weight: 600; }
.pb__sub { font-size: var(--fs-caption); color: var(--l-text-dim); }
.pb__empty { font-size: var(--fs-caption); color: var(--l-text-dim); padding: var(--sp-2) 0; }
.pb__list { display: flex; flex-direction: column; gap: 2px; }
.pbrow { display: flex; align-items: center; gap: var(--sp-3); min-height: var(--touch-target); padding: var(--sp-1) 0; }
.pbrow__ic { width: 32px; height: 32px; display: inline-flex; align-items: center; justify-content: center; border-radius: 50%; background: var(--l-surface-high); color: var(--l-text-dim); flex: none; }
.pbrow__main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 2px; }
.pbrow__name { display: flex; align-items: center; gap: var(--sp-2); font-size: var(--fs-md); }
.pbrow__meta, .pbrow__result { font-size: var(--fs-caption); color: var(--l-text-dim); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.pbrow__counts { flex: none; font-size: var(--fs-caption); color: var(--l-text-dim); }
.pbrow__chip { font-size: var(--fs-xs); border-radius: var(--radius-pill); padding: 0 8px; background: var(--l-surface-high); color: var(--l-text-dim); flex: none; }
.pbrow__chip--ok { color: var(--l-green, #33c758); background: rgba(51, 199, 88, 0.14); }
.pbrow__chip--failed { color: var(--l-danger, #e5484d); background: rgba(229, 72, 77, 0.14); }
.pbrow__chip--stale { color: #f5a524; background: rgba(245, 165, 36, 0.16); }
.dv__tools { display: flex; align-items: center; gap: var(--sp-3); flex-wrap: wrap; }
.dv__search { width: 240px; }
.dv__filters { display: flex; align-items: center; gap: var(--sp-1); flex-wrap: wrap; }
.dv__acts { margin-left: auto; display: flex; gap: var(--sp-2); }
.dv__loading { align-self: center; margin: var(--sp-8) 0; }
.dv__list { display: flex; flex-direction: column; gap: 2px; }
.dv__inline-err {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  padding: var(--sp-2) var(--sp-3);
  border: var(--stroke) solid var(--l-danger);
  border-radius: var(--radius-md);
  color: var(--l-danger);
  font-size: var(--fs-caption);
}
.dv__inline-err span {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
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
/* 命中区扩展(不改视觉):伪元素把可点区撑到 ≥36 桌面 / ≥44 移动 */
.dv__vtbtn, .drow__btn, .pbrow { position: relative; }
.dv__vtbtn::after, .drow__btn::after, .pbrow::after { content: ''; position: absolute; inset: -7px; border-radius: inherit; }

@media (max-width: 900px) {
  .dv__stats { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .dv__search { width: 100%; }
  .drow__meta { display: none; }
  .pbrow__counts { display: none; }
}
</style>
