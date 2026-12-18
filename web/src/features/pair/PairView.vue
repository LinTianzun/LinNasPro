<script setup lang="ts">
// 手机连接:配对二维码 + 地址列表 + Windows 移动热点卡(仅管理员/单机)。
// 热点三态:不支持(原因文案 + 打开系统设置)/ 运行中(Wi-Fi 二维码 + SSID + 密码 + 已连 + 关闭)/ 未开(名称密码表单)。
import { computed, onMounted, ref } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnCard from '@/components/ui/LnCard.vue'
import LnErrorState from '@/components/ui/LnErrorState.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import { pairInfo, type PairInfo } from '@/api/modules/admin'
import {
  hotspotStatus, hotspotAction, openSystemSettings, wifiQrUrl, type HotspotStatus,
} from '@/api/modules/system'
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
onMounted(() => {
  void load()
  if (auth.isAdmin) void loadHotspot()
})

// 二维码里带的是「短时效配对码」(2 分钟有效、单次使用),不再是全局访问令牌。
// 过期后点「刷新二维码」重新签发——nonce 变化才会让浏览器重新请求这张图。
const qrNonce = ref(Date.now())
const qrFailed = ref(false)
const qrUrl = () => (info.value ? `/api/pair/qr/connect?t=${qrNonce.value}` : '')
function refreshQr() {
  qrNonce.value = Date.now()
  qrFailed.value = false
  toast('二维码已刷新，2 分钟内有效', 'ok')
}

async function copy(text: string) {
  try {
    await navigator.clipboard.writeText(text)
    toast('已复制', 'ok')
  } catch {
    toast('复制失败', 'err')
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
</script>

<template>
  <div class="pair">
    <LnPageHead
      :crumb="[{ label: '设备与系统' }, { label: '手机连接' }]"
      title="手机连接"
    />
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
      <div v-else-if="info" class="pair__grid" :class="{ 'pair__grid--sub': auth.isAdmin }">
      <div class="pair__col">
        <LnCard class="pair__card pair__card--qr">
          <h3 class="pair__title"><LnIcon name="smartphone" :size="16" />扫码配对</h3>
          <div class="pair__qr">
            <template v-if="info.urls?.length">
              <img decoding="async" :src="qrUrl()" alt="配对二维码" @error="qrFailed = true">
              <div v-if="qrFailed" class="pair__qr-empty" data-testid="pair-qr-empty">
                <LnIcon name="smartphone" :size="28" />
                <span>二维码生成中…加载失败，请点「刷新二维码」重试。</span>
              </div>
            </template>
            <div v-else class="pair__qr-empty" data-testid="pair-qr-empty">
              <LnIcon name="smartphone" :size="28" />
              <span>暂无可用地址，请先在「远程访问」或系统设置中启用。</span>
            </div>
          </div>
          <ol class="pair__steps">
            <li>在手机打开 LinNasPro App</li>
            <li>用 App 内的「扫一扫」对准二维码</li>
            <li>自动填入地址与凭据，确认连接</li>
          </ol>
          <p class="pair__hint">
            二维码含一次性配对码，<strong>2 分钟内有效</strong>；过期或已扫过一次就点下面重新生成。
            <button class="pair__refresh" type="button" @click="refreshQr">刷新二维码</button>
          </p>
        </LnCard>

        <LnCard class="pair__card">
          <h3 class="pair__title"><LnIcon name="link" :size="16" />手动输入</h3>
          <div v-for="u in info.urls" :key="u" class="pair__url">
            <span>{{ u }}</span>
            <LnBtn variant="ghost" size="sm" icon="copy" title="复制" @click="copy(u)" />
          </div>
          <p class="pair__meta">App 在同一 WiFi 下也可通过「局域网发现」自动找到本服务器(mDNS / UDP 52781)。</p>
        </LnCard>
      </div>

      <!-- 右列:移动热点(管理员) + 连接提示 -->
      <div class="pair__col">
        <LnCard v-if="auth.isAdmin" class="pair__card pair__hotspot">
          <div class="pair__hotspot-head">
            <h3 class="pair__title"><LnIcon name="wifi" :size="16" />Windows 移动热点</h3>
            <LnBtn variant="ghost" size="sm" icon="refresh" :loading="hsLoading" @click="loadHotspot">刷新</LnBtn>
          </div>
          <p class="pair__meta">电脑开一个 Wi-Fi 热点，手机连上后即可与本服务器同网配对。</p>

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
              </div>
              <div class="pair__hs-detail">
                <div class="pair__hs-row"><span>网络名称</span><b>{{ hs.ssid || '—' }}</b></div>
                <div class="pair__hs-row">
                  <span>密码</span>
                  <b>{{ hs.password || '（无密码）' }}</b>
                  <LnBtn v-if="hs.password" variant="ghost" size="sm" icon="copy" title="复制密码" @click="copy(hs.password || '')" />
                </div>
                <div class="pair__hs-row"><span>已连接</span><b>{{ hs.clients ?? 0 }} / {{ hs.maxClients ?? '—' }} 台</b></div>
                <p class="pair__hs-hint">用手机扫上方二维码即可加入热点，再回到本页扫码配对。</p>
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
              <label class="pair__hs-field"><span>密码(至少 8 位)</span><LnInput v-model="password" type="password" placeholder="至少 8 位;留空则开放网络" /></label>
            </div>
            <div class="pair__hs-actions">
              <LnBtn variant="primary" size="sm" :loading="hsLoading" @click="startHotspot">开启热点</LnBtn>
              <LnBtn variant="tonal" size="sm" @click="openSettings">系统设置</LnBtn>
            </div>
          </template>
        </LnCard>

        <LnCard class="pair__card pair__tips">
          <h3 class="pair__title"><LnIcon name="info" :size="16" />连接提示</h3>
          <ul class="pair__tips-list">
            <li>手机与电脑需连接同一个 WiFi 或热点</li>
            <li>扫码无反应时，可在 App 中手动输入上方地址</li>
            <li>Windows 防火墙需放行本服务端口(默认 52780)</li>
            <li>不在同一网络时，可用 Tailscale 远程访问</li>
          </ul>
        </LnCard>
      </div>
      </div>
    </template>
  </div>
</template>

<style scoped>
.pair { display: flex; flex-direction: column; gap: var(--sp-4); }
.pair__sub { font-size: var(--fs-sm); color: var(--l-text-dim); }
.pair__loading { align-self: center; margin: var(--sp-8) 0; }
/* 有数据后失败的内联错误条 */
.pair__inline {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  padding: var(--sp-2) var(--sp-3);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface);
  color: var(--l-text-dim);
  font-size: var(--fs-sm);
}
.pair__inline > span { flex: 1 1 auto; }
.pair__grid { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, 1.1fr); gap: var(--sp-4); align-items: stretch; }
.pair__col { display: flex; flex-direction: column; gap: var(--sp-4); min-width: 0; }
/* 管理员:两列共用两行,右列卡片高度按行与左列对齐(热点=二维码卡,提示=手动输入卡)。 */
.pair__grid--sub { grid-template-rows: auto auto; }
.pair__grid--sub .pair__col { display: grid; grid-template-rows: subgrid; grid-row: span 2; }
.pair__card { display: flex; flex-direction: column; gap: var(--sp-3); padding: var(--sp-5); }
.pair__card--qr { align-items: center; text-align: center; }
.pair__card--qr .pair__title { align-self: center; }
.pair__qr {
  padding: var(--sp-3);
  border-radius: var(--radius-lg);
  background: #fff;
  box-shadow: var(--sh-ink-panel);
}
.pair__qr img { width: 200px; height: 200px; display: block; border-radius: var(--radius-sm); }
.pair__qr-empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: var(--sp-2);
  width: 200px;
  height: 200px;
  border-radius: var(--radius-sm);
  background: var(--l-surface-high);
  color: var(--l-text-dim);
  font-size: var(--fs-caption);
  text-align: center;
  padding: var(--sp-3);
  box-sizing: border-box;
}
.pair__steps { display: flex; flex-direction: column; gap: var(--sp-1); list-style: none; counter-reset: step; text-align: left; width: 100%; }
.pair__steps li { display: flex; align-items: center; gap: var(--sp-2); font-size: var(--fs-sm); color: var(--l-text-dim); counter-increment: step; }
.pair__steps li::before {
  content: counter(step);
  width: 20px;
  height: 20px;
  flex: none;
  display: grid;
  place-items: center;
  border-radius: 50%;
  background: var(--l-primary); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-primary) 18%, transparent);
  color: var(--l-primary);
  font-size: var(--fs-xs);
  font-weight: 700;
}
.pair__hint { font-size: var(--fs-sm); color: var(--l-text-dim); }
.pair__title { display: flex; align-items: center; gap: var(--sp-2); font-size: var(--fs-md); align-self: flex-start; }
.pair__card > .pair__url:first-of-type { margin-top: var(--sp-1); }
.pair__url { display: flex; align-items: center; justify-content: space-between; gap: var(--sp-2); width: 100%; padding: var(--sp-2) var(--sp-3); background: var(--l-surface-high); border-radius: var(--radius-md); font-size: var(--fs-sm); font-variant-numeric: tabular-nums; }
.pair__meta { font-size: var(--fs-caption); color: var(--l-text-dim); }
.pair__hint { font-size: var(--fs-caption); color: var(--l-text-dim); text-align: left; line-height: 1.7; }
.pair__hint strong { color: var(--l-text); font-weight: 600; }
.pair__refresh { margin-left: var(--sp-1); color: var(--l-primary); font-size: var(--fs-caption); text-decoration: underline; }

/* 热点 */
.pair__hotspot { align-items: stretch; }
.pair__hotspot-head { display: flex; align-items: center; justify-content: space-between; }
.pair__hotspot-head .pair__title { align-self: auto; }
.pair__hs-state { display: flex; flex-direction: column; align-items: center; gap: var(--sp-2); padding: var(--sp-4) 0; color: var(--l-text-dim); }
.pair__hs-state--off { color: var(--l-amber); }
.pair__hs-reason { font-size: var(--fs-sm); text-align: center; max-width: 420px; }
.pair__hs-running { display: flex; gap: var(--sp-4); flex-wrap: wrap; }
.pair__hs-qr { padding: var(--sp-2); border-radius: var(--radius-md); background: #fff; }
.pair__hs-qr img { width: 160px; height: 160px; display: block; }
.pair__hs-detail { flex: 1; min-width: 200px; display: flex; flex-direction: column; gap: var(--sp-2); }
.pair__hs-row { display: flex; align-items: center; gap: var(--sp-2); padding: var(--sp-2) var(--sp-3); background: var(--l-surface-high); border-radius: var(--radius-md); font-size: var(--fs-sm); }
.pair__hs-row > span { color: var(--l-text-dim); min-width: 64px; }
.pair__hs-row b { flex: 1; word-break: break-all; }
.pair__hs-hint { font-size: var(--fs-caption); color: var(--l-text-dim); }
.pair__hs-form { display: flex; flex-direction: column; gap: var(--sp-2); }
.pair__hs-field { display: flex; flex-direction: column; gap: 4px; font-size: var(--fs-sm); }
.pair__hs-field > span { color: var(--l-text-dim); }
.pair__hs-actions { display: flex; gap: var(--sp-2); margin-top: var(--sp-1); }

/* 连接提示 */
.pair__tips { margin-top: auto; }
.pair__grid--sub .pair__tips { margin-top: 0; }
.pair__tips-list { display: flex; flex-direction: column; gap: var(--sp-2); list-style: none; padding: 0; }
.pair__tips-list li { display: flex; align-items: flex-start; gap: var(--sp-2); font-size: var(--fs-sm); color: var(--l-text-dim); line-height: 1.5; }
.pair__tips-list li::before {
  content: '';
  width: 6px;
  height: 6px;
  margin-top: 7px;
  flex: none;
  border-radius: 50%;
  background: var(--l-primary);
}

/* 命中区扩展(不改视觉):伪元素把可点区撑到 ≥36 桌面 / ≥44 移动 */
.pair__refresh, .pair__url .ln-btn { position: relative; }
.pair__refresh::after, .pair__url .ln-btn::after { content: ''; position: absolute; inset: -7px; border-radius: inherit; }

@media (max-width: 900px) {
  .pair__grid { grid-template-columns: minmax(0, 1fr); }
  .pair__grid--sub { grid-template-rows: none; }
  .pair__grid--sub .pair__col { display: flex; grid-row: auto; }
  .pair__grid--sub .pair__tips { margin-top: 0; }
}
</style>
