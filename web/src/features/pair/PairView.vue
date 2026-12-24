<script setup lang="ts">
// 手机连接:配对二维码 + 地址列表 + 已连接设备 + Windows 移动热点卡(仅管理员/单机)。
// 热点三态:不支持(原因文案 + 打开系统设置)/ 运行中(Wi-Fi 二维码 + SSID + 密码 + 已连 + 关闭)/ 未开(名称密码表单)。
import { computed, onMounted, onUnmounted, ref } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnCard from '@/components/ui/LnCard.vue'
import LnErrorState from '@/components/ui/LnErrorState.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import { devicesKick, devicesList, pairInfo, type DeviceItem, type PairInfo } from '@/api/modules/admin'
import {
  hotspotStatus, hotspotAction, openSystemSettings, wifiQrUrl, type HotspotStatus,
} from '@/api/modules/system'
import { askConfirm } from '@/lib/confirm'
import { deviceName, isAppUa, osOf } from '@/lib/deviceName'
import { fmtTime } from '@/lib/format'
import { toast } from '@/stores/toast'
import LnPageHead from '@/components/ui/LnPageHead.vue'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const info = ref<PairInfo | null>(null)
const loading = ref(false)
// N-19:首屏失败必须持久可见(不能只飘一条 toast),有数据后失败走内联错误条。
// 热点状态是独立请求,它的失败不污染这里的首屏错误态。
const loadError = ref('')

async function load() {
  loading.value = true
  try {
    info.value = await pairInfo()
    loadError.value = ''
  } catch (e) {
    loadError.value = e instanceof Error ? e.message : '读取配对信息失败'
  } finally {
    loading.value = false
  }
}

function reloadAll() {
  void load()
  void loadHotspot()
  void loadDevices()
}

onMounted(() => {
  void load()
  void loadHotspot()
  void loadDevices()
  timer = window.setInterval(() => { nowTick.value = Date.now() }, 1000)
})
onUnmounted(() => { if (timer) window.clearInterval(timer) })
let timer = 0
const nowTick = ref(Date.now())

// 二维码里带的是「短时效配对码」(2 分钟有效、单次使用),不再是全局访问令牌。
// 过期后点「刷新二维码」重新签发——nonce 变化才会让浏览器重新请求这张图。
const qrNonce = ref(Date.now())
const qrIssuedAt = ref(Date.now())
const qrFailed = ref(false)
const qrUrl = () => (info.value ? `/api/pair/qr/connect?t=${qrNonce.value}` : '')
const QR_TTL_SEC = 120
const qrLeftSec = computed(() => Math.max(0, QR_TTL_SEC - Math.floor((nowTick.value - qrIssuedAt.value) / 1000)))
const qrExpired = computed(() => qrLeftSec.value <= 0)
const qrCountdown = computed(() => {
  const s = qrLeftSec.value
  return `${String(Math.floor(s / 60)).padStart(2, '0')}:${String(s % 60).padStart(2, '0')}`
})
const qrPct = computed(() => Math.round((qrLeftSec.value / QR_TTL_SEC) * 100))
function refreshQr() {
  qrNonce.value = Date.now()
  qrIssuedAt.value = qrNonce.value
  qrFailed.value = false
  toast('二维码已刷新，2 分钟内有效', 'ok')
}

async function copy(text: string, okMsg = '已复制') {
  try {
    await navigator.clipboard.writeText(text)
    toast(okMsg, 'ok')
  } catch {
    toast('复制失败', 'err')
  }
}
function copyAllUrls() {
  const list = info.value?.urls ?? []
  if (!list.length) return
  void copy(list.join('\n'), `已复制 ${list.length} 个地址`)
}

// ---- 已连接 / 配对过的设备 ----
const devices = ref<DeviceItem[]>([])
const devicesLoading = ref(false)
const devicesError = ref('')
const deviceSort = computed(() =>
  [...devices.value].sort((a, b) => Number(!!b.online) - Number(!!a.online) || b.last - a.last),
)
const onlineCount = computed(() => devices.value.filter((d) => d.online).length)
const shownDevices = computed(() => deviceSort.value.slice(0, 6))
const devName = (d: DeviceItem) => d.alias || deviceName(d.name, d.ua)
function devIcon(d: DeviceItem): string {
  if (isAppUa(d.ua)) return 'smartphone'
  const os = osOf(d.ua)
  return os === 'Android' || os === 'iOS' ? 'smartphone' : 'monitor'
}
async function loadDevices() {
  devicesLoading.value = true
  try {
    devices.value = await devicesList()
    devicesError.value = ''
  } catch (e) {
    devicesError.value = e instanceof Error ? e.message : '读取设备列表失败'
  } finally {
    devicesLoading.value = false
  }
}
async function kickDevice(d: DeviceItem) {
  if (!await askConfirm({ title: '断开设备', text: `断开「${devName(d)}」？该设备需要重新扫码或登录才能再次访问。`, confirmText: '断开设备' })) return
  try {
    const r = await devicesKick(d.id)
    toast(r.revoked > 0 ? `已断开 ${devName(d)}` : '设备当前没有活跃会话', 'ok')
    await loadDevices()
  } catch (e) {
    toast(e instanceof Error ? e.message : '断开失败', 'err')
  }
}

// ---- 热点 ----
const hs = ref<HotspotStatus | null>(null)
const hsLoading = ref(false)
const ssid = ref('')
const password = ref('')
const HS_REASONS: Record<string, string> = {
  disabled: '无线网卡已禁用,请在 Windows 设置中启用「移动热点」或无线网卡。',
  'no-internet': '当前电脑未连接可共享的网络(需要一条有网的连接才能共享热点)。',
  'wifi-off': 'Wi-Fi 开关未打开,请先打开电脑的无线开关。',
  'band-unavailable': '当前频段不可用,请尝试其它频段或在系统设置中手开启热点。',
  unknown: '无法识别本机是否支持移动热点,请在系统设置中查看。',
  error: '读取热点状态失败,请稍后重试或到系统设置中开启。',
}
const hsReasonText = computed(() => {
  const r = hs.value?.reason ?? ''
  return HS_REASONS[r] ?? (hs.value?.error ? `热点不可用:${hs.value.error}` : '本机不支持 Windows 移动热点。')
})
const hsBadge = computed(() => {
  const s = hs.value
  if (!s) return { text: '读取中', cls: 'wait' }
  if (!s.supported) return { text: '不支持', cls: 'off' }
  return s.running ? { text: '运行中', cls: 'on' } : { text: '未开启', cls: 'idle' }
})

async function loadHotspot() {
  hsLoading.value = true
  try {
    hs.value = await hotspotStatus()
    if (hs.value?.ssid) ssid.value = hs.value.ssid
  } catch (e) {
    hs.value = { supported: false, running: false, reason: 'error', error: e instanceof Error ? e.message : '未知错误' }
  } finally {
    hsLoading.value = false
  }
}

async function startHotspot() {
  if (password.value && password.value.length < 8) {
    toast('热点密码至少 8 位', 'err')
    return
  }
  hsLoading.value = true
  try {
    hs.value = await hotspotAction('start', ssid.value.trim() || undefined, password.value || undefined)
    if (hs.value.running) toast('热点已开启', 'ok')
    else toast(hs.value.error || hs.value.configure || '热点未能开启,请到系统设置中手动开启', 'info')
  } catch (e) {
    toast(e instanceof Error ? e.message : '开启失败', 'err')
  } finally {
    hsLoading.value = false
  }
}

async function stopHotspot() {
  hsLoading.value = true
  try {
    hs.value = await hotspotAction('stop')
    toast('热点已关闭', 'ok')
  } catch (e) {
    toast(e instanceof Error ? e.message : '关闭失败', 'err')
  } finally {
    hsLoading.value = false
  }
}

async function openSettings() {
  try {
    await openSystemSettings('mobilehotspot')
    toast('已打开 Windows 移动热点设置', 'ok')
  } catch (e) {
    toast(e instanceof Error ? e.message : '打开设置失败', 'err')
  }
}

/** WIFI 扫码文本:WPA 用密码,nopass 用于开放网络。 */
const wifiText = computed(() => {
  const s = hs.value
  if (!s?.running || !s.ssid) return ''
  const auth = s.password ? 'WPA' : 'nopass'
  return `WIFI:T:${auth};S:${s.ssid};${s.password ? `P:${s.password};` : ''};`
})
const wifiQrImg = computed(() => (wifiText.value ? wifiQrUrl(wifiText.value) : ''))
const urlCount = computed(() => info.value?.urls?.length ?? 0)
</script>

<template>
  <div class="pair">
    <LnPageHead
      :crumb="[{ label: '设备与系统' }, { label: '手机连接' }]"
      title="手机连接"
      subtitle="在同一 WiFi 或本机热点下，用手机 App 扫码即可连接这台 NAS；也可以手动输入地址。"
    >
      <template #actions>
        <span v-if="info" class="pair__chip" :class="urlCount ? 'pair__chip--ok' : 'pair__chip--warn'">
          <LnIcon :name="urlCount ? 'wifi' : 'alert'" :size="13" />{{ urlCount ? `${urlCount} 个可用地址` : '暂无可用地址' }}
        </span>
        <LnBtn variant="tonal" size="sm" icon="refresh" :loading="loading || hsLoading || devicesLoading" @click="reloadAll">刷新状态</LnBtn>
      </template>
    </LnPageHead>

    <LnSpinner v-if="loading && !info" class="pair__loading" />
    <template v-else>
      <!-- 已有数据后失败:内联错误条,保留页面内容 -->
      <div v-if="loadError && info" class="pair__inline" role="alert" data-testid="pair-inline-error">
        <LnIcon name="alert" :size="14" />
        <span>{{ loadError }}</span>
        <LnBtn size="sm" variant="ghost" data-testid="pair-error-retry" @click="load">重试</LnBtn>
      </div>
      <!-- 首屏失败:整块错误态(与「没有地址」区分) -->
      <LnErrorState
        v-if="loadError && !info"
        title="配对信息没加载出来"
        :hint="loadError"
        :busy="loading"
        data-testid="pair-error"
        @retry="load"
      />
      <div v-else-if="info" class="pair__layout">
        <div class="pair__grid">
          <!-- 左列:扫码配对 + 手动输入 -->
          <div class="pair__col">
            <LnCard class="pair__card pair__card--qr">
              <div class="pair__head">
                <h3 class="pair__title"><span class="pair__ic pair__ic--primary"><LnIcon name="qr" :size="16" /></span>扫码配对</h3>
                <span class="pair__timer" :class="{ 'pair__timer--dead': qrExpired, 'pair__timer--low': !qrExpired && qrLeftSec <= 30 }">
                  <LnIcon name="history" :size="12" />{{ qrExpired ? '配对码已过期' : `有效期 ${qrCountdown}` }}
                </span>
              </div>
              <div class="pair__qr" :class="{ 'pair__qr--dead': qrExpired || !urlCount }">
                <template v-if="urlCount">
                  <img decoding="async" :src="qrUrl()" alt="配对二维码" @error="qrFailed = true">
                  <div v-if="qrFailed" class="pair__qr-empty" data-testid="pair-qr-empty">
                    <LnIcon name="smartphone" :size="28" />
                    <span>二维码生成中…加载失败，请点「刷新二维码」重试。</span>
                  </div>
                  <div v-else-if="qrExpired" class="pair__qr-mask">
                    <LnIcon name="refresh" :size="22" />
                    <span>已过期，点下方按钮刷新</span>
                  </div>
                </template>
                <div v-else class="pair__qr-empty" data-testid="pair-qr-empty">
                  <LnIcon name="smartphone" :size="28" />
                  <span>暂无可用地址，请先在「远程访问」或系统设置中启用。</span>
                </div>
              </div>
              <div class="pair__countdown" aria-hidden="true"><i :style="{ width: `${qrPct}%` }" /></div>
              <LnBtn variant="primary" size="sm" icon="refresh" @click="refreshQr">刷新二维码</LnBtn>
              <ol class="pair__steps">
                <li><b>打开</b><span>在手机打开 LinNasPro App</span></li>
                <li><b>扫一扫</b><span>用 App 内的「扫一扫」对准上方二维码</span></li>
                <li><b>确认连接</b><span>自动填入地址与凭据，确认即完成配对</span></li>
              </ol>
              <p class="pair__hint">
                二维码含一次性配对码，<strong>2 分钟内有效</strong>；过期或已扫过一次，请点上方「刷新二维码」重新生成。
              </p>
            </LnCard>

            <LnCard class="pair__card">
              <div class="pair__head">
                <h3 class="pair__title"><span class="pair__ic pair__ic--success"><LnIcon name="link" :size="16" /></span>手动输入</h3>
                <LnBtn v-if="urlCount > 1" variant="ghost" size="sm" icon="copy" @click="copyAllUrls">复制全部</LnBtn>
              </div>
              <div v-if="urlCount" class="pair__urls">
                <div v-for="(u, i) in info.urls" :key="u" class="pair__url">
                  <span class="pair__url-idx">{{ i + 1 }}</span>
                  <span class="pair__url-text">{{ u }}</span>
                  <LnBtn variant="ghost" size="sm" icon="copy" title="复制" @click="copy(u)" />
                </div>
              </div>
              <p v-else class="pair__meta">暂无局域网地址：请确认电脑已连接 WiFi / 有线网络，或在「远程访问」中启用 Tailscale。</p>
              <p class="pair__meta">App 在同一 WiFi 下也可通过「局域网发现」自动找到本服务器（mDNS / UDP 52781）。</p>
            </LnCard>
          </div>

          <!-- 右列:已连接设备 + 移动热点 + 连接提示 -->
          <div class="pair__col">
            <LnCard class="pair__card pair__devices">
              <div class="pair__head">
                <h3 class="pair__title">
                  <span class="pair__ic pair__ic--info"><LnIcon name="smartphone" :size="16" /></span>已连接设备
                  <span v-if="onlineCount > 0" class="pair__pill pair__pill--on">{{ onlineCount }} 台在线</span>
                </h3>
                <div class="pair__head-ops">
                  <LnBtn variant="ghost" size="sm" icon="refresh" :loading="devicesLoading" title="刷新设备" @click="loadDevices" />
                  <router-link to="/devices" class="pair__link">全部设备<LnIcon name="chevron-right" :size="13" /></router-link>
                </div>
              </div>
              <p v-if="devicesError" class="pair__meta pair__meta--err"><LnIcon name="alert" :size="13" />{{ devicesError }}</p>
              <p v-else-if="!devices.length && !devicesLoading" class="pair__meta">还没有设备连接过。手机扫码配对后会出现在这里，可随时查看或断开。</p>
              <div v-else class="pair__devlist">
                <div v-for="d in shownDevices" :key="d.id" class="pair__dev" :class="{ 'pair__dev--blocked': d.blocked }">
                  <span class="pair__dev-ic"><LnIcon :name="devIcon(d)" :size="17" /></span>
                  <div class="pair__dev-tx">
                    <b>{{ devName(d) }}<span v-if="d.blocked" class="pair__pill pair__pill--off">已禁止</span></b>
                    <span>{{ d.online ? '在线' : '最近 ' + fmtTime(d.last) }} · {{ d.ip }} · {{ d.count }} 次访问</span>
                  </div>
                  <span class="pair__dot" :class="{ 'pair__dot--on': d.online }" :title="d.online ? '在线' : '离线'" />
                  <LnBtn v-if="auth.isAdmin" variant="ghost" size="sm" icon="logout" title="断开该设备" @click="kickDevice(d)" />
                </div>
                <p v-if="devices.length > shownDevices.length" class="pair__meta">还有 {{ devices.length - shownDevices.length }} 台设备，前往「全部设备」查看。</p>
              </div>
            </LnCard>

            <LnCard v-if="auth.isAdmin" class="pair__card pair__hotspot">
              <div class="pair__head">
                <h3 class="pair__title">
                  <span class="pair__ic pair__ic--amber"><LnIcon name="wifi" :size="16" /></span>Windows 移动热点
                  <span class="pair__pill" :class="`pair__pill--${hsBadge.cls}`">{{ hsBadge.text }}</span>
                </h3>
                <LnBtn variant="ghost" size="sm" icon="refresh" :loading="hsLoading" @click="loadHotspot">刷新</LnBtn>
              </div>
              <p class="pair__meta">电脑开一个 Wi-Fi 热点，手机连上后即可与本服务器同网配对，适合没有路由器或出差场景。</p>

              <LnSpinner v-if="hsLoading && !hs" class="pair__loading" />

              <!-- 不支持 -->
              <template v-else-if="hs && !hs.supported">
                <div class="pair__hs-state pair__hs-state--off">
                  <LnIcon name="wifi" :size="28" />
                  <p class="pair__hs-reason">{{ hsReasonText }}</p>
                </div>
                <LnBtn variant="tonal" size="sm" @click="openSettings">打开 Windows 移动热点设置</LnBtn>
              </template>

              <!-- 运行中 -->
              <template v-else-if="hs && hs.running">
                <div class="pair__hs-running">
                  <div class="pair__hs-qr">
                    <img decoding="async" v-if="wifiQrImg" :src="wifiQrImg" alt="Wi-Fi 二维码" @error="($event.target as HTMLImageElement).style.display = 'none'">
                    <span class="pair__hs-qr-cap">手机扫码加入热点</span>
                  </div>
                  <div class="pair__hs-detail">
                    <div class="pair__hs-row">
                      <span>网络名称</span><b>{{ hs.ssid || '—' }}</b>
                      <LnBtn v-if="hs.ssid" variant="ghost" size="sm" icon="copy" title="复制网络名称" @click="copy(hs.ssid || '', '已复制热点名称')" />
                    </div>
                    <div class="pair__hs-row">
                      <span>密码</span>
                      <b>{{ hs.password || '（无密码）' }}</b>
                      <LnBtn v-if="hs.password" variant="ghost" size="sm" icon="copy" title="复制密码" @click="copy(hs.password || '', '已复制热点密码')" />
                    </div>
                    <div class="pair__hs-row"><span>已连接</span><b>{{ hs.clients ?? 0 }} / {{ hs.maxClients ?? '—' }} 台</b></div>
                    <p class="pair__hs-hint">用手机扫左侧二维码加入热点，再回到本页扫上方「扫码配对」二维码。</p>
                    <div class="pair__hs-actions">
                      <LnBtn variant="danger" size="sm" :loading="hsLoading" @click="stopHotspot">关闭热点</LnBtn>
                    </div>
                  </div>
                </div>
              </template>

              <!-- 未开启 -->
              <template v-else-if="hs">
                <div class="pair__hs-form">
                  <label class="pair__hs-field"><span>热点名称</span><LnInput v-model="ssid" placeholder="LinNasPro" /></label>
                  <label class="pair__hs-field"><span>密码（至少 8 位）</span><LnInput v-model="password" type="password" placeholder="至少 8 位；留空则开放网络" /></label>
                </div>
                <div class="pair__hs-actions">
                  <LnBtn variant="primary" size="sm" icon="wifi" :loading="hsLoading" @click="startHotspot">开启热点</LnBtn>
                  <LnBtn variant="tonal" size="sm" @click="openSettings">系统设置</LnBtn>
                </div>
              </template>
            </LnCard>

            <LnCard class="pair__card pair__tips">
              <div class="pair__head">
                <h3 class="pair__title"><span class="pair__ic pair__ic--info"><LnIcon name="info" :size="16" /></span>连接提示</h3>
                <router-link to="/remote" class="pair__link">远程访问<LnIcon name="chevron-right" :size="13" /></router-link>
              </div>
              <ul class="pair__tips-list">
                <li><LnIcon name="wifi" :size="14" /><span>手机与电脑需连接同一个 WiFi，或手机连上本机热点</span></li>
                <li><LnIcon name="qr" :size="14" /><span>扫码无反应时，可在 App 中手动输入上方地址（含端口）</span></li>
                <li><LnIcon name="shield" :size="14" /><span>Windows 防火墙需放行本服务端口（当前 {{ info.port || 52780 }}）</span></li>
                <li><LnIcon name="globe" :size="14" /><span>不在同一网络时，可用 Tailscale 远程访问，无需公网 IP</span></li>
              </ul>
            </LnCard>
          </div>
        </div>
      </div>
    </template>
  </div>
</template>

<style scoped>
.pair { display: flex; flex-direction: column; gap: var(--sp-4); }
.pair__loading { align-self: center; margin: var(--sp-8) 0; }
.pair__chip {
  display: inline-flex; align-items: center; gap: 5px; padding: 4px 10px;
  border-radius: var(--radius-pill); font-size: var(--fs-caption); font-weight: 600;
  border: var(--stroke) solid var(--l-outline); color: var(--l-text-dim);
}
.pair__chip--ok { color: var(--l-success); border-color: var(--l-success); }
.pair__chip--warn { color: var(--l-amber); border-color: var(--l-amber); }
/* 有数据后失败的内联错误条 */
.pair__inline {
  display: flex; align-items: center; gap: var(--sp-2); padding: var(--sp-2) var(--sp-3);
  border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-md);
  background: var(--l-surface); color: var(--l-text-dim); font-size: var(--fs-sm);
}
.pair__inline > span { flex: 1 1 auto; }
.pair__layout { display: flex; flex-direction: column; gap: var(--sp-4); }
.pair__grid { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, 1.08fr); gap: var(--sp-4); align-items: start; }
.pair__col { display: flex; flex-direction: column; gap: var(--sp-4); min-width: 0; }
.pair__card { display: flex; flex-direction: column; gap: var(--sp-3); padding: var(--sp-5); transition: border-color var(--dur-fast) var(--ease); }
.pair__card:hover { border-color: var(--l-primary); }
.pair__head { display: flex; align-items: center; justify-content: space-between; gap: var(--sp-2); flex-wrap: wrap; }
.pair__head-ops { display: inline-flex; align-items: center; gap: var(--sp-1); }
.pair__title { display: flex; align-items: center; gap: var(--sp-2); font-size: var(--fs-md); font-weight: 600; color: var(--l-text); min-width: 0; }
.pair__ic { width: 28px; height: 28px; display: grid; place-items: center; border-radius: var(--radius-sm); flex: none; background: var(--l-primary); }
.pair__ic--primary { color: var(--l-primary); background: var(--l-surface-high); }
.pair__ic--success { color: var(--l-success); background: var(--l-surface-high); }
.pair__ic--info { color: var(--l-text-dim); background: var(--l-surface-high); }
.pair__ic--amber { color: var(--l-amber); background: var(--l-surface-high); }

/* 扫码配对 */
.pair__card--qr { align-items: center; text-align: center; background: var(--l-surface); }
.pair__card--qr .pair__head { width: 100%; }
.pair__timer {
  display: inline-flex; align-items: center; gap: 4px; padding: 3px 9px;
  border-radius: var(--radius-pill); font-size: var(--fs-caption); font-variant-numeric: tabular-nums;
  color: var(--l-text-dim); background: var(--l-surface-high); border: var(--stroke) solid var(--l-outline);
}
.pair__timer--low { color: var(--l-amber); border-color: var(--l-amber); }
.pair__timer--dead { color: var(--l-danger); border-color: var(--l-danger); }
.pair__qr {
  position: relative; padding: var(--sp-4); border-radius: var(--radius-xl);
  background: #fff; border: var(--stroke) solid var(--l-outline);
  box-shadow: var(--sh-1); transition: opacity var(--dur) var(--ease);
}
.pair__qr--dead img { opacity: 0.25; filter: blur(1px); }
.pair__qr img { width: 216px; height: 216px; display: block; border-radius: var(--radius-sm); }
.pair__qr-empty {
  display: flex; flex-direction: column; align-items: center; justify-content: center; gap: var(--sp-2);
  width: 216px; height: 216px; border-radius: var(--radius-sm); background: var(--l-surface-high);
  color: var(--l-text-dim); font-size: var(--fs-caption); text-align: center; padding: var(--sp-3); box-sizing: border-box;
}
.pair__qr-mask {
  position: absolute; inset: var(--sp-4); display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 6px;
  border-radius: var(--radius-sm); background: var(--l-surface); color: var(--l-text-dim);
  font-size: var(--fs-caption); font-weight: 600; padding: var(--sp-3); box-sizing: border-box;
}
.pair__qr-mask { background: var(--l-surface); background: var(--l-surface); opacity: 0.92; }
.pair__countdown { width: 240px; max-width: 100%; height: 4px; border-radius: var(--radius-pill); background: var(--l-surface-high); overflow: hidden; }
.pair__countdown i { display: block; height: 100%; border-radius: var(--radius-pill); background: var(--l-primary); transition: width 1s linear; }
.pair__steps { display: flex; flex-direction: column; gap: var(--sp-2); list-style: none; text-align: left; width: 100%; margin: var(--sp-1) 0 0; padding: var(--sp-3); background: var(--l-surface-high); border-radius: var(--radius-md); counter-reset: step; }
.pair__steps li { display: flex; align-items: center; gap: var(--sp-2); font-size: var(--fs-sm); color: var(--l-text-dim); counter-increment: step; }
.pair__steps li b { display: inline-flex; align-items: center; gap: 6px; color: var(--l-text); font-weight: 600; flex: none; }
.pair__steps li b::before {
  content: counter(step); width: 18px; height: 18px; flex: none; display: grid; place-items: center; border-radius: 50%;
  background: var(--l-primary); /* fallback: color-mix 不支持时 */
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 16%, transparent);
  color: var(--l-primary); font-size: var(--fs-xs); font-weight: 700;
}
.pair__hint { font-size: var(--fs-caption); color: var(--l-text-dim); text-align: left; line-height: 1.7; margin: 0; }
.pair__hint strong { color: var(--l-text); font-weight: 600; }

/* 地址列表 */
.pair__urls { display: flex; flex-direction: column; gap: var(--sp-2); }
.pair__url {
  display: flex; align-items: center; gap: var(--sp-2); width: 100%; padding: var(--sp-2) var(--sp-2) var(--sp-2) var(--sp-3);
  background: var(--l-surface-high); border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-md);
  font-size: var(--fs-sm); transition: border-color var(--dur-fast) var(--ease);
}
.pair__url:hover { border-color: var(--l-primary); }
.pair__url-idx {
  width: 20px; height: 20px; flex: none; display: grid; place-items: center; border-radius: 50%;
  background: var(--l-surface); color: var(--l-text-dim); font-size: var(--fs-xs); font-weight: 700;
}
.pair__url-text { flex: 1; min-width: 0; word-break: break-all; user-select: all; font-variant-numeric: tabular-nums; }
.pair__meta { font-size: var(--fs-caption); color: var(--l-text-dim); line-height: 1.6; margin: 0; display: flex; align-items: center; gap: 5px; }
.pair__meta--err { color: var(--l-danger); }
.pair__link { display: inline-flex; align-items: center; gap: 2px; color: var(--l-primary); font-size: var(--fs-caption); font-weight: 500; text-decoration: none; padding: 4px 6px; border-radius: var(--radius-sm); }
.pair__link:hover { background: var(--l-surface-high); }

/* 已连接设备 */
.pair__devlist { display: flex; flex-direction: column; gap: var(--sp-2); }
.pair__dev {
  display: flex; align-items: center; gap: var(--sp-2); padding: var(--sp-2) var(--sp-3);
  border-radius: var(--radius-md); border: var(--stroke) solid var(--l-outline); background: var(--l-surface-high);
  transition: border-color var(--dur-fast) var(--ease);
}
.pair__dev:hover { border-color: var(--l-primary); }
.pair__dev--blocked { opacity: 0.72; }
.pair__dev-ic { width: 32px; height: 32px; flex: none; display: grid; place-items: center; border-radius: var(--radius-sm); background: var(--l-surface); color: var(--l-primary); }
.pair__dev-tx { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 2px; }
.pair__dev-tx b { display: flex; align-items: center; gap: 6px; font-size: var(--fs-sm); color: var(--l-text); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.pair__dev-tx > span { font-size: var(--fs-caption); color: var(--l-text-dim); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.pair__dot { width: 8px; height: 8px; border-radius: 50%; background: var(--l-outline); flex: none; }
.pair__dot--on { background: var(--l-success); box-shadow: 0 0 0 3px var(--l-surface); }
.pair__pill { display: inline-flex; align-items: center; padding: 1px 7px; border-radius: var(--radius-pill); font-size: var(--fs-xs); font-weight: 600; border: var(--stroke) solid var(--l-outline); color: var(--l-text-dim); white-space: nowrap; }
.pair__pill--on { color: var(--l-success); border-color: var(--l-success); }
.pair__pill--idle, .pair__pill--wait { color: var(--l-amber); border-color: var(--l-amber); }
.pair__pill--off { color: var(--l-danger); border-color: var(--l-danger); }

/* 热点 */
.pair__hotspot { align-items: stretch; }
.pair__hs-state { display: flex; flex-direction: column; align-items: center; gap: var(--sp-2); padding: var(--sp-4) 0; color: var(--l-text-dim); }
.pair__hs-state--off { color: var(--l-amber); }
.pair__hs-reason { font-size: var(--fs-sm); text-align: center; max-width: 420px; }
.pair__hs-running { display: flex; gap: var(--sp-4); flex-wrap: wrap; }
.pair__hs-qr { display: flex; flex-direction: column; align-items: center; gap: 6px; padding: var(--sp-2); border-radius: var(--radius-md); background: var(--l-surface-high); border: var(--stroke) solid var(--l-outline); }
.pair__hs-qr img { width: 152px; height: 152px; display: block; border-radius: var(--radius-sm); background: #fff; }
.pair__hs-qr-cap { font-size: var(--fs-xs); color: var(--l-text-dim); }
.pair__hs-detail { flex: 1; min-width: 200px; display: flex; flex-direction: column; gap: var(--sp-2); }
.pair__hs-row { display: flex; align-items: center; gap: var(--sp-2); padding: var(--sp-1) var(--sp-2) var(--sp-1) var(--sp-3); background: var(--l-surface-high); border-radius: var(--radius-md); font-size: var(--fs-sm); border: var(--stroke) solid var(--l-outline); }
.pair__hs-row > span { color: var(--l-text-dim); min-width: 64px; }
.pair__hs-row b { flex: 1; word-break: break-all; }
.pair__hs-hint { font-size: var(--fs-caption); color: var(--l-text-dim); margin: 0; line-height: 1.6; }
.pair__hs-form { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); gap: var(--sp-3); }
.pair__hs-field { display: flex; flex-direction: column; gap: 4px; font-size: var(--fs-sm); min-width: 0; }
.pair__hs-field > span { color: var(--l-text-dim); }
.pair__hs-actions { display: flex; gap: var(--sp-2); margin-top: var(--sp-1); flex-wrap: wrap; }

/* 连接提示 */
.pair__tips-list { display: flex; flex-direction: column; gap: var(--sp-2); list-style: none; padding: 0; margin: 0; }
.pair__tips-list li { display: flex; align-items: flex-start; gap: var(--sp-2); font-size: var(--fs-sm); color: var(--l-text-dim); line-height: 1.55; }
.pair__tips-list li :deep(svg) { flex: none; margin-top: 3px; color: var(--l-primary); }

@media (max-width: 900px) {
  .pair__grid { grid-template-columns: minmax(0, 1fr); }
  .pair__hs-form { grid-template-columns: 1fr; }
}
@media (max-width: 720px) {
  .pair__card { padding: var(--sp-4); }
  .pair__qr img, .pair__qr-empty { width: 188px; height: 188px; }
  .pair__steps li { align-items: flex-start; }
}
</style>