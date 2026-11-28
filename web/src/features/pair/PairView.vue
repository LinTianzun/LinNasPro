<script setup lang="ts">
// 手机连接:配对二维码 + 地址列表 + Windows 移动热点卡(仅管理员/单机)。
// 热点三态:不支持(原因文案 + 打开系统设置)/ 运行中(Wi-Fi 二维码 + SSID + 密码 + 已连 + 关闭)/ 未开(名称密码表单)。
import { computed, onMounted, ref } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnCard from '@/components/ui/LnCard.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import { pairInfo, type PairInfo } from '@/api/modules/admin'
import {
  hotspotStatus, hotspotAction, openSystemSettings, wifiQrUrl, type HotspotStatus,
} from '@/api/modules/system'
import { withToken } from '@/api/client'
import { toast } from '@/stores/toast'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const info = ref<PairInfo | null>(null)
const loading = ref(false)

async function load() {
  loading.value = true
  try {
    info.value = await pairInfo()
  } catch (e) {
    toast(e instanceof Error ? e.message : '读取配对信息失败', 'err')
  } finally {
    loading.value = false
  }
}
onMounted(() => {
  void load()
  if (auth.isAdmin) void loadHotspot()
})

const qrUrl = () => (info.value ? withToken('/api/pair/qr') : '')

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
const wifiQrImg = computed(() => (wifiText.value ? withToken(wifiQrUrl(wifiText.value)) : ''))
</script>

<template>
  <div class="pair">
    <LnSpinner v-if="loading && !info" class="pair__loading" />
    <template v-else-if="info">
      <LnCard class="pair__card">
        <div class="pair__qr">
          <img :src="qrUrl()" alt="配对二维码" @error="($event.target as HTMLImageElement).style.display = 'none'">
        </div>
        <p class="pair__hint">用手机 App 扫码即可自动填入服务器地址与凭据</p>
      </LnCard>

      <LnCard class="pair__card">
        <h3 class="pair__title"><LnIcon name="smartphone" :size="16" />手动输入</h3>
        <div v-for="u in info.urls" :key="u" class="pair__url">
          <span>{{ u }}</span>
          <button class="pair__copy" type="button" title="复制" @click="copy(u)"><LnIcon name="copy" :size="14" /></button>
        </div>
        <p class="pair__meta">App 在同一 WiFi 下也可通过「局域网发现」自动找到本服务器(mDNS / UDP 52701)。</p>
      </LnCard>

      <!-- 移动热点卡(仅管理员/单机) -->
      <LnCard v-if="auth.isAdmin" class="pair__card pair__hotspot">
        <div class="pair__hotspot-head">
          <h3 class="pair__title"><LnIcon name="wifi" :size="16" />Windows 移动热点</h3>
          <LnBtn variant="ghost" size="sm" icon="refresh" :loading="hsLoading" @click="loadHotspot">刷新</LnBtn>
        </div>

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
              <img v-if="wifiQrImg" :src="wifiQrImg" alt="Wi-Fi 二维码" @error="($event.target as HTMLImageElement).style.display = 'none'">
            </div>
            <div class="pair__hs-detail">
              <div class="pair__hs-row"><span>网络名称</span><b>{{ hs.ssid || '—' }}</b></div>
              <div class="pair__hs-row">
                <span>密码</span>
                <b>{{ hs.password || '（无密码）' }}</b>
                <button v-if="hs.password" class="pair__copy" type="button" title="复制密码" @click="copy(hs.password || '')"><LnIcon name="copy" :size="14" /></button>
              </div>
              <div class="pair__hs-row"><span>已连接</span><b>{{ hs.clients ?? 0 }} / {{ hs.maxClients ?? '—' }} 台</b></div>
              <p class="pair__hs-hint">用手机扫上方二维码即可加入热点,再回到本页扫码配对。</p>
              <div class="pair__hs-actions">
                <LnBtn variant="danger" size="sm" :loading="hsLoading" @click="stopHotspot">关闭热点</LnBtn>
              </div>
            </div>
          </div>
        </template>

        <!-- 未开启 -->
        <template v-else-if="hs">
          <p class="pair__hs-hint">电脑开一个 Wi-Fi 热点,手机连上后即可与本服务器同网配对。</p>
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
    </template>
  </div>
</template>

<style scoped>
.pair { display: flex; flex-direction: column; gap: var(--sp-3); }
.pair__loading { align-self: center; margin: var(--sp-8) 0; }
.pair__card { display: flex; flex-direction: column; align-items: center; gap: var(--sp-3); padding: var(--sp-6); }
.pair__qr img { width: 200px; height: 200px; border-radius: var(--radius-md); background: #fff; padding: 8px; }
.pair__hint { font-size: var(--fs-sm); color: var(--l-text-dim); }
.pair__title { display: flex; align-items: center; gap: var(--sp-2); font-size: var(--fs-md); align-self: flex-start; }
.pair__card > .pair__url:first-of-type { margin-top: var(--sp-2); }
.pair__url { display: flex; align-items: center; justify-content: space-between; gap: var(--sp-2); width: 100%; padding: var(--sp-2) var(--sp-3); background: var(--l-surface-high); border-radius: var(--radius-md); font-size: var(--fs-sm); }
.pair__copy { color: var(--l-text-dim); display: inline-flex; padding: var(--sp-1); border-radius: var(--radius-sm); }
.pair__copy:hover { color: var(--l-text); background: var(--l-outline); }
.pair__meta { font-size: var(--fs-caption); color: var(--l-text-dim); align-self: flex-start; }

/* 热点 */
.pair__hotspot { align-items: stretch; }
.pair__hotspot-head { display: flex; align-items: center; justify-content: space-between; }
.pair__hotspot-head .pair__title { align-self: auto; }
.pair__hs-state { display: flex; flex-direction: column; align-items: center; gap: var(--sp-2); padding: var(--sp-4) 0; color: var(--l-text-dim); }
.pair__hs-state--off { color: var(--l-amber); }
.pair__hs-reason { font-size: var(--fs-sm); text-align: center; max-width: 420px; }
.pair__hs-running { display: flex; gap: var(--sp-4); flex-wrap: wrap; }
.pair__hs-qr img { width: 200px; height: 200px; border-radius: var(--radius-md); background: #fff; padding: 8px; }
.pair__hs-detail { flex: 1; min-width: 220px; display: flex; flex-direction: column; gap: var(--sp-2); }
.pair__hs-row { display: flex; align-items: center; gap: var(--sp-2); padding: var(--sp-2) var(--sp-3); background: var(--l-surface-high); border-radius: var(--radius-md); font-size: var(--fs-sm); }
.pair__hs-row > span { color: var(--l-text-dim); min-width: 64px; }
.pair__hs-row b { flex: 1; word-break: break-all; }
.pair__hs-hint { font-size: var(--fs-caption); color: var(--l-text-dim); }
.pair__hs-form { display: flex; flex-direction: column; gap: var(--sp-2); }
.pair__hs-field { display: flex; flex-direction: column; gap: 4px; font-size: var(--fs-sm); }
.pair__hs-field > span { color: var(--l-text-dim); }
.pair__hs-actions { display: flex; gap: var(--sp-2); margin-top: var(--sp-1); }
</style>
