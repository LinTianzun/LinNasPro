<script setup lang="ts">
// 远程访问:Tailscale 状态、一键 serve 开关、局域网地址列表、开机自启 / 托盘 / 端口。
import { onMounted, ref } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnCard from '@/components/ui/LnCard.vue'
import LnErrorState from '@/components/ui/LnErrorState.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import { remoteInfo, remoteServe, autostartSet, settingsUpdate, type RemoteInfo } from '@/api/modules/admin'
import { toast } from '@/stores/toast'
import LnPageHead from '@/components/ui/LnPageHead.vue'

const info = ref<RemoteInfo | null>(null)
const loading = ref(false)
// N-19:首屏失败必须持久可见(不能只飘一条 toast),有数据后失败走内联错误条。
const loadError = ref('')
const busy = ref(false)
const autostartBusy = ref(false)
const trayBusy = ref(false)
const portBusy = ref(false)
const portDraft = ref('')

async function load() {
  loading.value = true
  try {
    info.value = await remoteInfo()
    portDraft.value = String(info.value.port ?? '')
    loadError.value = ''
  } catch (e) {
    loadError.value = e instanceof Error ? e.message : '读取远程访问信息失败'
  } finally {
    loading.value = false
  }
}
onMounted(() => void load())

async function toggleServe() {
  if (!info.value) return
  busy.value = true
  try {
    await remoteServe(!info.value.tailscale.serveOn)
    toast(info.value.tailscale.serveOn ? '已关闭 Tailscale serve' : '已开启 Tailscale serve', 'ok')
    await load()
  } catch (e) {
    toast(e instanceof Error ? e.message : '操作失败', 'err')
  } finally {
    busy.value = false
  }
}

async function copy(text: string) {
  try {
    await navigator.clipboard.writeText(text)
    toast('已复制', 'ok')
  } catch {
    toast('复制失败', 'err')
  }
}

/** 开机自启:写 Windows 启动文件夹脚本,立即生效。 */
async function toggleAutostart() {
  if (!info.value) return
  autostartBusy.value = true
  const next = !info.value.autostart
  try {
    const r = await autostartSet(next)
    info.value.autostart = r.enabled
    toast(next ? '已开启开机自启' : '已关闭开机自启', 'ok')
  } catch (e) {
    toast(e instanceof Error ? e.message : '设置开机自启失败', 'err')
  } finally {
    autostartBusy.value = false
  }
}

/** 托盘运行:保存到配置(及自启脚本),下次启动生效。 */
async function toggleTray() {
  if (!info.value) return
  trayBusy.value = true
  const next = !info.value.trayEnabled
  try {
    await settingsUpdate({ tray: next })
    info.value.trayEnabled = next
    toast(next ? '已开启托盘运行(重启服务后生效)' : '已关闭托盘运行(重启服务后生效)', 'ok')
  } catch (e) {
    toast(e instanceof Error ? e.message : '保存托盘设置失败', 'err')
  } finally {
    trayBusy.value = false
  }
}

/** 服务端口:保存到配置,重启服务后生效。 */
async function savePort() {
  if (!info.value) return
  const p = Number(portDraft.value)
  if (!Number.isInteger(p) || p < 1024 || p > 65535) {
    toast('端口需在 1024–65535 之间', 'err')
    return
  }
  if (p === info.value.port) {
    toast('端口未变化', 'info')
    return
  }
  portBusy.value = true
  try {
    await settingsUpdate({ port: p })
    info.value.port = p
    toast('端口已保存,重启 LinNasPro 服务后生效', 'ok')
  } catch (e) {
    toast(e instanceof Error ? e.message : '保存端口失败', 'err')
  } finally {
    portBusy.value = false
  }
}

const stateText = (s: string) =>
  ({ 'not-installed': '未安装', stopped: '未运行', 'needs-login': '需要登录', starting: '启动中', running: '运行中', error: '错误' })[s] ?? s
</script>

<template>
  <div class="rm">
    <LnPageHead
      :crumb="[{ label: '设备与系统' }, { label: '远程访问' }]"
      title="远程访问"
    >
      <template #actions>
        <span v-if="info" class="rm__state" :class="{ 'rm__state--ok': info.tailscale.ready }">
          {{ info.tailscale.ready ? '远程通道已就绪' : stateText(info.tailscale.state) }}
        </span>
      </template>
    </LnPageHead>

    <LnSpinner v-if="loading && !info" class="rm__loading" />
    <template v-else>
      <!-- 已有数据后失败:内联错误条,保留页面内容 -->
      <div v-if="loadError && info" class="rm__inline" role="alert" data-testid="remote-inline-error">
        <LnIcon name="alert" :size="14" />
        <span>{{ loadError }}</span>
        <LnBtn size="sm" variant="ghost" data-testid="remote-error-retry" @click="load">重试</LnBtn>
      </div>
      <!-- 首屏失败:整块错误态(与「没有数据」区分) -->
      <LnErrorState
        v-if="loadError && !info"
        title="远程访问信息没加载出来"
        :hint="loadError"
        :busy="loading"
        data-testid="remote-error"
        @retry="load"
      />
      <div v-else-if="info" class="rm__grid">
      <!-- 左:远程访问 -->
      <div class="rm__col">
        <LnCard class="rm__card">
          <div class="rm__row">
            <h3 class="rm__title"><span class="rm__ic rm__ic--blue"><LnIcon name="globe" :size="16" /></span>Tailscale 远程访问</h3>
            <span class="rm__state" :class="{ 'rm__state--ok': info.tailscale.ready }">{{ stateText(info.tailscale.state) }}</span>
          </div>
          <p v-if="!info.tailscale.installed" class="rm__hint">
            未检测到 Tailscale。安装并登录后，可以在任何网络下通过 Tailscale 网络访问本 NAS，无需公网 IP 与端口映射。
          </p>
          <template v-else>
            <div class="rm__kv"><span>版本</span><span>{{ info.tailscale.version || '—' }}</span></div>
            <div class="rm__kv"><span>主机名</span><span>{{ info.tailscale.host || '—' }}</span></div>
            <div class="rm__kv"><span>MagicDNS</span><span>{{ info.tailscale.dnsName || '—' }}</span></div>
            <div class="rm__kv"><span>IP</span><span>{{ info.tailscale.ips.join(' / ') || '—' }}</span></div>
            <div v-if="info.tailscale.serveUrl" class="rm__kv">
              <span>远程地址</span>
              <span class="rm__url-inline">
                <a :href="info.tailscale.serveUrl" target="_blank" rel="noreferrer">{{ info.tailscale.serveUrl }}</a>
                <LnBtn variant="ghost" size="sm" icon="copy" @click="copy(info.tailscale.serveUrl)" />
              </span>
            </div>
            <p v-if="info.tailscale.hint" class="rm__hint">{{ info.tailscale.hint }}</p>
            <p v-if="info.tailscale.error" class="rm__hint rm__hint--err">{{ info.tailscale.error }}</p>
            <div class="rm__ops">
              <LnBtn
                v-if="info.tailscale.ready"
                :variant="info.tailscale.serveOn ? 'danger' : 'primary'"
                size="sm"
                :loading="busy"
                @click="toggleServe"
              >
                {{ info.tailscale.serveOn ? '关闭 HTTPS 分享' : '开启 HTTPS 分享' }}
              </LnBtn>
              <span v-if="info.tailscale.serveOn && info.tailscale.serveUrl" class="rm__dim">已通过 {{ info.tailscale.serveUrl }} 提供远程访问</span>
            </div>
          </template>
        </LnCard>

        <LnCard class="rm__card">
          <div class="rm__row">
            <h3 class="rm__title"><span class="rm__ic rm__ic--green"><LnIcon name="wifi" :size="16" /></span>局域网访问</h3>
            <span class="rm__dim">同一 WiFi 下直接打开</span>
          </div>
          <div class="rm__urls">
            <div v-for="u in info.lanUrls" :key="u" class="rm__url">
              <span class="rm__url-text">{{ u }}</span>
              <LnBtn variant="ghost" size="sm" icon="copy" title="复制" @click="copy(u)" />
            </div>
          </div>
        </LnCard>
      </div>

      <!-- 右:运行设置 -->
      <div class="rm__col">
        <LnCard class="rm__card">
          <div class="rm__row">
            <h3 class="rm__title"><span class="rm__ic rm__ic--purple"><LnIcon name="settings" :size="16" /></span>运行设置</h3>
          </div>

          <div class="rm__setting">
            <div class="rm__setting-text">
              <b>开机自启</b>
              <span>登录 Windows 后自动在后台启动 LinNasPro。</span>
            </div>
            <button
              class="rm__switch"
              :class="{ 'rm__switch--on': info.autostart }"
              type="button"
              role="switch"
              :aria-checked="info.autostart"
              :disabled="autostartBusy"
              @click="toggleAutostart"
            ><i /></button>
          </div>

          <div class="rm__setting">
            <div class="rm__setting-text">
              <b>托盘运行</b>
              <span>静默 / 开机启动时驻留系统托盘，方便随时打开或退出。</span>
            </div>
            <button
              class="rm__switch"
              :class="{ 'rm__switch--on': info.trayEnabled }"
              type="button"
              role="switch"
              :aria-checked="info.trayEnabled"
              :disabled="trayBusy"
              @click="toggleTray"
            ><i /></button>
          </div>

          <div class="rm__setting rm__setting--port">
            <div class="rm__setting-text">
              <b>服务端口</b>
              <span v-if="info.port != null">当前 {{ info.port }}，修改后需重启服务生效。</span>
              <span v-else>尚未配置端口。请在下方输入端口并保存，或在手机端「扫码配对」自动填入。</span>
            </div>
            <div class="rm__port">
              <LnInput v-model="portDraft" inputmode="numeric" class="rm__port-input" />
              <LnBtn variant="tonal" size="sm" :loading="portBusy" @click="savePort">保存</LnBtn>
            </div>
          </div>

          <p class="rm__note"><LnIcon name="info" :size="13" />托盘与端口修改会在下次启动时生效；手机端与书签请使用新端口访问。</p>
        </LnCard>
      </div>
      </div>
    </template>
  </div>
</template>

<style scoped>
.rm { display: flex; flex-direction: column; gap: var(--sp-4); }
.rm__sub { margin-top: 4px; font-size: var(--fs-sm); color: var(--l-text-dim); }
.rm__loading { align-self: center; margin: var(--sp-8) 0; }
/* 有数据后失败的内联错误条 */
.rm__inline {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  padding: var(--sp-2) var(--sp-3);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface);
  color: var(--l-text-dim);
  font-size: var(--fs-caption);
}
.rm__inline > span { flex: 1 1 auto; }
.rm__grid { display: grid; grid-template-columns: minmax(0, 1.1fr) minmax(0, 1fr); gap: var(--sp-4); align-items: stretch; }
.rm__col { display: flex; flex-direction: column; gap: var(--sp-4); min-width: 0; }
.rm__col { display: flex; flex-direction: column; gap: var(--sp-4); min-width: 0; }
.rm__card { display: flex; flex-direction: column; gap: var(--sp-3); flex: 1; }
.rm__row { display: flex; align-items: center; justify-content: space-between; gap: var(--sp-2); }
.rm__title { display: flex; align-items: center; gap: var(--sp-2); font-size: var(--fs-md); }
.rm__ic { width: 30px; height: 30px; display: grid; place-items: center; border-radius: var(--radius-sm); flex: none; }
.rm__ic--blue { background: rgb(40 91 200 / 0.16); background: color-mix(in srgb, var(--l-primary) 16%, transparent); color: var(--l-primary); }
.rm__ic--green { background: rgb(22 163 74 / 0.16); background: color-mix(in srgb, var(--l-success) 16%, transparent); color: var(--l-success); }
.rm__ic--purple { background: rgb(183 156 255 / 0.18); background: color-mix(in srgb, #B79CFF 18%, transparent); color: #B79CFF; }
.rm__state { font-size: var(--fs-caption); color: var(--l-text-dim); border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-pill); padding: 2px 10px; }
.rm__state--ok { color: var(--l-success); border-color: var(--l-success); }

.rm__urls { display: flex; flex-direction: column; gap: var(--sp-1); }
.rm__url {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-2);
  padding: var(--sp-2) var(--sp-3);
  background: var(--l-surface-high);
  border-radius: var(--radius-md);
  font-size: var(--fs-sm);
}
.rm__url-text { word-break: break-all; user-select: all; font-variant-numeric: tabular-nums; }
.rm__kv { display: flex; justify-content: space-between; gap: var(--sp-3); font-size: var(--fs-sm); padding-bottom: var(--sp-1); border-bottom: 1px dashed rgb(15 23 42 / 0.08); border-bottom: 1px dashed color-mix(in srgb, var(--l-text) 8%, transparent); }
.rm__kv > span:first-child { color: var(--l-text-dim); flex: none; }
.rm__kv > span:last-child { text-align: right; word-break: break-all; }
.rm__url-inline { display: inline-flex; align-items: center; gap: var(--sp-1); }
.rm__hint { font-size: var(--fs-sm); color: var(--l-text-dim); }
.rm__hint--err { color: var(--l-danger); }
.rm__ops { display: flex; align-items: center; gap: var(--sp-3); flex-wrap: wrap; }
.rm__dim { font-size: var(--fs-caption); color: var(--l-text-dim); }

/* 运行设置 */
.rm__setting {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-3);
  padding: var(--sp-3);
  border-radius: var(--radius-md);
  background: var(--l-surface-high);
}
.rm__setting-text { display: flex; flex-direction: column; gap: 3px; min-width: 0; }
.rm__setting-text b { font-size: var(--fs-sm); }
.rm__setting-text span { font-size: var(--fs-caption); color: var(--l-text-dim); }
.rm__setting--port { align-items: flex-start; flex-direction: column; }
.rm__port { display: flex; align-items: center; gap: var(--sp-2); width: 100%; }
.rm__port-input { width: 120px; }
.rm__switch {
  position: relative;
  width: 46px;
  height: 26px;
  flex: none;
  border-radius: var(--radius-pill);
  background: var(--l-outline);
  transition: background var(--dur) var(--ease);
}
.rm__switch i {
  position: absolute;
  top: 3px;
  left: 3px;
  width: 20px;
  height: 20px;
  border-radius: 50%;
  background: #fff;
  transition: transform var(--dur) var(--ease);
  box-shadow: var(--sh-ink-tight);
}
.rm__switch--on { background: var(--l-primary); }
.rm__switch--on i { transform: translateX(20px); }
.rm__switch:disabled { opacity: 0.6; }
.rm__note { display: flex; align-items: center; gap: 6px; font-size: var(--fs-caption); color: var(--l-text-dim); }

@media (max-width: 900px) {
  .rm__grid { grid-template-columns: minmax(0, 1fr); }
}
</style>
