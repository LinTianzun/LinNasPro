<script setup lang="ts">
// 远程访问:Tailscale 状态与一键 HTTPS 分享、局域网地址、运行状态概览、开机自启 / 托盘 / 端口。
import { computed, onMounted, ref } from 'vue'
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

async function copy(text: string, okMsg = '已复制') {
  if (!text) return
  try {
    await navigator.clipboard.writeText(text)
    toast(okMsg, 'ok')
  } catch {
    toast('复制失败', 'err')
  }
}
function copyLanAll(): void {
  const list = info.value?.lanUrls ?? []
  if (!list.length) return
  void copy(list.join('\n'), `已复制 ${list.length} 个局域网地址`)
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

/** 后端 state 可能是 Running / NeedsLogin 这类首字母大写或下划线写法，统一归一后查中文表。 */
function stateText(s: string): string {
  const k = (s || '').trim().toLowerCase().replace(/_/g, '-').replace(/\s+/g, '-')
  const map: Record<string, string> = {
    'not-installed': '未安装',
    stopped: '未运行',
    'needs-login': '需要登录',
    needslogin: '需要登录',
    'no-state': '尚未启动',
    starting: '启动中',
    running: '运行中',
    error: '错误',
  }
  return map[k] ?? (s || '未知状态')
}
const portDirty = computed(() => !!info.value && String(info.value.port ?? '') !== portDraft.value.trim())
const remoteTone = computed(() => {
  const t = info.value?.tailscale
  if (!t) return 'idle'
  if (t.ready && t.serveOn) return 'on'
  if (t.ready) return 'ready'
  if (t.installed) return 'warn'
  return 'off'
})
const remoteSummary = computed(() => {
  const t = info.value?.tailscale
  if (!t) return '读取中'
  if (!t.installed) return '未安装 Tailscale'
  if (t.ready && t.serveOn) return '远程 HTTPS 已开启'
  if (t.ready) return 'Tailscale 已就绪，可开启分享'
  return stateText(t.state)
})
const autostartText = computed(() => {
  if (!info.value) return '—'
  return info.value.autostart ? '已开启' : '未开启'
})
</script>

<template>
  <div class="rm">
    <LnPageHead
      :crumb="[{ label: '设备与系统' }, { label: '远程访问' }]"
      title="远程访问"
      subtitle="不在家时也能访问这台 NAS：Tailscale 负责远程通道，局域网地址供同一 WiFi 下的设备直接连接。"
    >
      <template #actions>
        <span v-if="info" class="rm__state" :class="'rm__state--' + remoteTone">
          <i class="rm__state-dot" />{{ info.tailscale.ready ? (info.tailscale.serveOn ? '远程通道已开启' : '远程通道已就绪') : stateText(info.tailscale.state) }}
        </span>
        <LnBtn variant="tonal" size="sm" icon="refresh" :loading="loading" @click="load">刷新状态</LnBtn>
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
      <template v-else-if="info">
        <!-- 状态概览 -->
        <div class="rm__stats">
          <div class="rm__stat" :class="'rm__stat--' + remoteTone">
            <span class="rm__stat-ic"><LnIcon name="globe" :size="16" /></span>
            <div><b>远程访问</b><span>{{ remoteSummary }}</span></div>
          </div>
          <div class="rm__stat">
            <span class="rm__stat-ic rm__stat-ic--green"><LnIcon name="wifi" :size="16" /></span>
            <div><b>局域网地址</b><span>{{ info.lanUrls.length }} 个可直连地址</span></div>
          </div>
          <div class="rm__stat">
            <span class="rm__stat-ic rm__stat-ic--amber"><LnIcon name="server" :size="16" /></span>
            <div><b>后台运行</b><span>开机自启 {{ autostartText }} · 端口 {{ info.port }}</span></div>
          </div>
        </div>

        <div class="rm__grid">
          <!-- 左:远程访问 + 局域网 -->
          <div class="rm__col">
            <LnCard class="rm__card rm__card--remote">
              <div class="rm__row">
                <h3 class="rm__title"><span class="rm__ic rm__ic--blue"><LnIcon name="globe" :size="16" /></span>Tailscale 远程访问</h3>
                <span class="rm__pill" :class="'rm__pill--' + remoteTone">{{ stateText(info.tailscale.state) }}</span>
              </div>

              <!-- 未安装:安装引导 -->
              <template v-if="!info.tailscale.installed">
                <p class="rm__hint">
                  未检测到 Tailscale。安装并登录后，可以在任何网络下通过 Tailscale 网络访问本 NAS，无需公网 IP 与端口映射。
                </p>
                <ol class="rm__guide">
                  <li><b>安装</b><span>在服务器上安装 Tailscale 客户端并保持运行</span></li>
                  <li><b>登录</b><span>用同一账号登录，与手机处在同一个 tailnet</span></li>
                  <li><b>回到本页</b><span>点右上角「刷新状态」，再开启 HTTPS 分享</span></li>
                </ol>
                <div class="rm__ops">
                  <a class="rm__abtn rm__abtn--primary" href="https://tailscale.com/download" target="_blank" rel="noreferrer">
                    <LnIcon name="external" :size="14" /><span>下载 Tailscale</span>
                  </a>
                  <LnBtn variant="tonal" size="sm" icon="refresh" :loading="loading" @click="load">已安装，重新检测</LnBtn>
                </div>
              </template>

              <template v-else>
                <div v-if="info.tailscale.serveUrl" class="rm__serve-url">
                  <div class="rm__serve-tx">
                    <span>远程 HTTPS 地址</span>
                    <a :href="info.tailscale.serveUrl" target="_blank" rel="noreferrer">{{ info.tailscale.serveUrl }}</a>
                  </div>
                  <div class="rm__serve-ops">
                    <LnBtn variant="tonal" size="sm" icon="copy" @click="copy(info.tailscale.serveUrl || '', '已复制远程地址')">复制</LnBtn>
                    <a class="rm__abtn rm__abtn--ghost" :href="info.tailscale.serveUrl" target="_blank" rel="noreferrer">
                      <LnIcon name="external" :size="14" /><span>打开</span>
                    </a>
                  </div>
                </div>

                <div class="rm__kvgrid">
                  <div class="rm__kv">
                    <span>版本</span>
                    <span class="rm__kv-val">{{ info.tailscale.version || '—' }}</span>
                  </div>
                  <div class="rm__kv">
                    <span>主机名</span>
                    <span class="rm__kv-val">{{ info.tailscale.host || '—' }}</span>
                  </div>
                  <div class="rm__kv">
                    <span>MagicDNS</span>
                    <span class="rm__kv-val">
                      {{ info.tailscale.dnsName || '—' }}
                      <LnBtn v-if="info.tailscale.dnsName" variant="ghost" size="sm" icon="copy" title="复制 MagicDNS" @click="copy(info.tailscale.dnsName, '已复制 MagicDNS')" />
                    </span>
                  </div>
                  <div class="rm__kv">
                    <span>Tailscale IP</span>
                    <span class="rm__kv-val">
                      {{ info.tailscale.ips.join(' / ') || '—' }}
                      <LnBtn v-if="info.tailscale.ips.length" variant="ghost" size="sm" icon="copy" title="复制 IP" @click="copy(info.tailscale.ips.join(', '), '已复制 Tailscale IP')" />
                    </span>
                  </div>
                  <div v-if="info.tailscale.tailnetName" class="rm__kv">
                    <span>所属网络</span>
                    <span class="rm__kv-val">{{ info.tailscale.tailnetName }}</span>
                  </div>
                  <div v-if="info.tailscale.url && info.tailscale.url !== info.tailscale.serveUrl" class="rm__kv">
                    <span>内网地址</span>
                    <span class="rm__kv-val">
                      {{ info.tailscale.url }}
                      <LnBtn variant="ghost" size="sm" icon="copy" title="复制地址" @click="copy(info.tailscale.url, '已复制 Tailscale 地址')" />
                    </span>
                  </div>
                </div>

                <p v-if="info.tailscale.hint" class="rm__hint rm__hint--box"><LnIcon name="info" :size="14" />{{ info.tailscale.hint }}</p>
                <p v-if="info.tailscale.error" class="rm__hint rm__hint--err"><LnIcon name="alert" :size="14" />{{ info.tailscale.error }}</p>

                <div class="rm__ops">
                  <LnBtn
                    v-if="info.tailscale.ready"
                    :variant="info.tailscale.serveOn ? 'danger' : 'primary'"
                    size="sm"
                    :icon="info.tailscale.serveOn ? 'x' : 'globe'"
                    :loading="busy"
                    @click="toggleServe"
                  >
                    {{ info.tailscale.serveOn ? '关闭 HTTPS 分享' : '开启 HTTPS 分享' }}
                  </LnBtn>
                  <span v-if="info.tailscale.serveOn && info.tailscale.serveUrl" class="rm__dim">已通过 {{ info.tailscale.serveUrl }} 提供远程访问</span>
                  <span v-else class="rm__dim">开启后自动配置 HTTPS 证书，手机可直接用该地址连接。</span>
                </div>
              </template>
            </LnCard>

            <LnCard class="rm__card">
              <div class="rm__row">
                <h3 class="rm__title"><span class="rm__ic rm__ic--green"><LnIcon name="wifi" :size="16" /></span>局域网访问</h3>
                <div class="rm__head-ops">
                  <span class="rm__dim">同一 WiFi 下直接打开</span>
                  <LnBtn v-if="info.lanUrls.length > 1" variant="ghost" size="sm" icon="copy" @click="copyLanAll">复制全部</LnBtn>
                </div>
              </div>
              <div v-if="info.lanUrls.length" class="rm__urls">
                <div v-for="u in info.lanUrls" :key="u" class="rm__url">
                  <span class="rm__url-ic"><LnIcon name="server" :size="15" /></span>
                  <span class="rm__url-text">{{ u }}</span>
                  <a class="rm__abtn rm__abtn--ghost" :href="u" target="_blank" rel="noreferrer" title="在新标签打开"><LnIcon name="external" :size="14" /></a>
                  <LnBtn variant="ghost" size="sm" icon="copy" title="复制" @click="copy(u, '已复制局域网地址')" />
                </div>
              </div>
              <p v-else class="rm__hint">暂未检测到局域网地址。请确认电脑已连接网络，或检查防火墙是否拦截了局域网访问。</p>
              <div class="rm__ops">
                <router-link to="/pair" class="rm__abtn rm__abtn--tonal">
                  <LnIcon name="smartphone" :size="14" /><span>去「手机连接」扫码配对</span>
                </router-link>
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
                <span class="rm__setting-ic"><LnIcon name="play" :size="15" /></span>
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
                <span class="rm__setting-ic"><LnIcon name="monitor" :size="15" /></span>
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
                <div class="rm__setting-head">
                  <span class="rm__setting-ic"><LnIcon name="link" :size="15" /></span>
                  <div class="rm__setting-text">
                    <b>服务端口 <span v-if="info.port != null" class="rm__pill rm__pill--idle">当前 {{ info.port }}</span></b>
                    <span v-if="info.port != null">修改后需重启服务生效；手机端与书签请使用新端口访问。</span>
                    <span v-else>尚未配置端口。请在下方输入端口并保存，或在手机端「扫码配对」自动填入。</span>
                  </div>
                </div>
                <div class="rm__port">
                  <LnInput v-model="portDraft" inputmode="numeric" class="rm__port-input" aria-label="服务端口" />
                  <LnBtn variant="tonal" size="sm" :disabled="!portDirty" :loading="portBusy" @click="savePort">保存</LnBtn>
                </div>
              </div>

              <p class="rm__note"><LnIcon name="info" :size="13" />托盘与端口修改会在下次启动时生效；保存后建议重启 LinNasPro 服务。</p>
            </LnCard>
          </div>
        </div>
      </template>
    </template>
  </div>
</template>

<style scoped>
.rm { display: flex; flex-direction: column; gap: var(--sp-4); }
.rm__loading { align-self: center; margin: var(--sp-8) 0; }
/* 有数据后失败的内联错误条 */
.rm__inline {
  display: flex; align-items: center; gap: var(--sp-2); padding: var(--sp-2) var(--sp-3);
  border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-md);
  background: var(--l-surface); color: var(--l-text-dim); font-size: var(--fs-caption);
}
.rm__inline > span { flex: 1 1 auto; }

/* 顶部状态概览 */
.rm__stats { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: var(--sp-3); }
.rm__stat {
  display: flex; align-items: center; gap: var(--sp-3); padding: var(--sp-3) var(--sp-4);
  border-radius: var(--radius-lg); border: var(--stroke) solid var(--l-outline); background: var(--l-surface);
  transition: border-color var(--dur-fast) var(--ease);
}
.rm__stat:hover { border-color: var(--l-primary); }
.rm__stat-ic { width: 34px; height: 34px; flex: none; display: grid; place-items: center; border-radius: var(--radius-md); background: var(--l-surface-high); color: var(--l-primary); }
.rm__stat-ic--green { color: var(--l-success); }
.rm__stat-ic--amber { color: var(--l-amber); }
.rm__stat b { display: block; font-size: var(--fs-sm); color: var(--l-text); }
/* 只命中文字行:图标底板本身也是 span,不能被 block/margin-top 挤歪 */
.rm__stat > div > span { display: block; margin-top: 2px; font-size: var(--fs-caption); color: var(--l-text-dim); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.rm__stat > div { min-width: 0; }
.rm__stat--on .rm__stat-ic { color: var(--l-success); }
.rm__stat--warn .rm__stat-ic, .rm__stat--off .rm__stat-ic { color: var(--l-amber); }

.rm__grid { display: grid; grid-template-columns: minmax(0, 1.1fr) minmax(0, 1fr); gap: var(--sp-4); align-items: start; }
.rm__col { display: flex; flex-direction: column; gap: var(--sp-4); min-width: 0; }
.rm__card { display: flex; flex-direction: column; gap: var(--sp-3); }
.rm__row { display: flex; align-items: center; justify-content: space-between; gap: var(--sp-2); flex-wrap: wrap; }
.rm__head-ops { display: inline-flex; align-items: center; gap: var(--sp-1); }
.rm__title { display: flex; align-items: center; gap: var(--sp-2); font-size: var(--fs-md); font-weight: 600; color: var(--l-text); }
.rm__ic { width: 30px; height: 30px; display: grid; place-items: center; border-radius: var(--radius-sm); flex: none; }
.rm__ic--blue { background: var(--l-surface-high); color: var(--l-primary); }
.rm__ic--green { background: var(--l-surface-high); color: var(--l-success); }
.rm__ic--purple { background: var(--l-surface-high); color: var(--l-primary); }
.rm__state {
  display: inline-flex; align-items: center; gap: 6px; font-size: var(--fs-caption); font-weight: 600;
  color: var(--l-text-dim); border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-pill); padding: 4px 10px;
}
.rm__state-dot { width: 7px; height: 7px; border-radius: 50%; background: var(--l-outline); }
.rm__state--on, .rm__state--ready { color: var(--l-success); border-color: var(--l-success); }
.rm__state--on .rm__state-dot, .rm__state--ready .rm__state-dot { background: var(--l-success); }
.rm__state--warn, .rm__state--off { color: var(--l-amber); border-color: var(--l-amber); }
.rm__state--warn .rm__state-dot, .rm__state--off .rm__state-dot { background: var(--l-amber); }
.rm__pill { display: inline-flex; align-items: center; padding: 2px 9px; border-radius: var(--radius-pill); font-size: var(--fs-xs); font-weight: 600; border: var(--stroke) solid var(--l-outline); color: var(--l-text-dim); white-space: nowrap; }
.rm__pill--on { color: var(--l-success); border-color: var(--l-success); }
.rm__pill--ready { color: var(--l-primary); border-color: var(--l-primary); }
.rm__pill--warn, .rm__pill--idle { color: var(--l-amber); border-color: var(--l-amber); }
.rm__pill--off { color: var(--l-danger); border-color: var(--l-danger); }

/* 远程地址 */
.rm__serve-url {
  display: flex; align-items: center; justify-content: space-between; gap: var(--sp-3); flex-wrap: wrap;
  padding: var(--sp-3) var(--sp-4); border-radius: var(--radius-md);
  border: var(--stroke) solid var(--l-primary); background: var(--l-surface-high);
}
.rm__serve-tx { display: flex; flex-direction: column; gap: 2px; min-width: 0; flex: 1; }
.rm__serve-tx span { font-size: var(--fs-caption); color: var(--l-text-dim); }
.rm__serve-tx a { font-size: var(--fs-sm); font-weight: 600; color: var(--l-primary); word-break: break-all; text-decoration: none; }
.rm__serve-tx a:hover { text-decoration: underline; }
.rm__serve-ops { display: inline-flex; align-items: center; gap: var(--sp-1); flex: none; }

.rm__kvgrid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: var(--sp-2); }
.rm__kv {
  display: flex; flex-direction: column; align-items: stretch; gap: 3px; font-size: var(--fs-sm);
  padding: var(--sp-2) var(--sp-3); border-radius: var(--radius-md); background: var(--l-surface-high); border: var(--stroke) solid var(--l-outline);
  min-width: 0;
}
.rm__kv > span:first-child { color: var(--l-text-dim); flex: none; font-size: var(--fs-xs); }
.rm__kv-val {
  display: flex; align-items: center; justify-content: space-between; gap: var(--sp-1);
  min-width: 0; width: 100%; text-align: left; overflow-wrap: anywhere; word-break: break-word;
  font-size: var(--fs-caption); font-weight: 600; color: var(--l-text); font-variant-numeric: tabular-nums;
}
.rm__hint { font-size: var(--fs-sm); color: var(--l-text-dim); line-height: 1.65; margin: 0; }
.rm__hint--box { display: flex; align-items: flex-start; gap: 6px; padding: var(--sp-2) var(--sp-3); border-radius: var(--radius-md); background: var(--l-surface-high); font-size: var(--fs-caption); }
.rm__hint--box :deep(svg) { flex: none; margin-top: 2px; }
.rm__hint--err { display: flex; align-items: flex-start; gap: 6px; color: var(--l-danger); font-size: var(--fs-caption); }
.rm__ops { display: flex; align-items: center; gap: var(--sp-2); flex-wrap: wrap; margin-top: var(--sp-1); }
.rm__dim { font-size: var(--fs-caption); color: var(--l-text-dim); }
.rm__guide { display: flex; flex-direction: column; gap: var(--sp-2); list-style: none; margin: 0; padding: var(--sp-3); border-radius: var(--radius-md); background: var(--l-surface-high); counter-reset: gstep; }
.rm__guide li { display: flex; align-items: center; gap: var(--sp-2); font-size: var(--fs-sm); color: var(--l-text-dim); counter-increment: gstep; }
.rm__guide li b { display: inline-flex; align-items: center; gap: 6px; color: var(--l-text); font-weight: 600; flex: none; }
.rm__guide li b::before { content: counter(gstep); width: 18px; height: 18px; display: grid; place-items: center; border-radius: 50%; background: var(--l-primary); color: var(--l-surface); font-size: var(--fs-xs); font-weight: 700; }

/* 局域网地址 */
.rm__urls { display: flex; flex-direction: column; gap: var(--sp-2); }
.rm__url {
  display: flex; align-items: center; gap: var(--sp-2); padding: var(--sp-1) var(--sp-2) var(--sp-1) var(--sp-3);
  background: var(--l-surface-high); border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-md);
  font-size: var(--fs-sm); transition: border-color var(--dur-fast) var(--ease);
}
.rm__url:hover { border-color: var(--l-primary); }
.rm__url-ic { display: inline-flex; color: var(--l-text-dim); flex: none; }
.rm__url-text { flex: 1; min-width: 0; word-break: break-all; user-select: all; font-variant-numeric: tabular-nums; }

/* 运行设置 */
.rm__setting { display: flex; align-items: center; justify-content: space-between; gap: var(--sp-3); padding: var(--sp-3); border-radius: var(--radius-md); background: var(--l-surface-high); border: var(--stroke) solid var(--l-outline); }
.rm__setting-ic { width: 28px; height: 28px; flex: none; display: grid; place-items: center; border-radius: var(--radius-sm); background: var(--l-surface); color: var(--l-primary); }
.rm__setting-text { flex: 1; display: flex; flex-direction: column; gap: 3px; min-width: 0; }
.rm__setting-text b { display: inline-flex; align-items: center; gap: 6px; font-size: var(--fs-sm); color: var(--l-text); }
.rm__setting-text span { font-size: var(--fs-caption); color: var(--l-text-dim); line-height: 1.5; }
.rm__setting--port { align-items: stretch; flex-direction: column; }
.rm__setting-head { display: flex; align-items: flex-start; gap: var(--sp-2); }
.rm__port { display: flex; align-items: center; gap: var(--sp-2); width: 100%; }
.rm__port-input { flex: 1; max-width: 200px; }
.rm__switch { position: relative; width: 46px; height: 26px; flex: none; border-radius: var(--radius-pill); background: var(--l-outline); transition: background var(--dur) var(--ease); cursor: pointer; }
.rm__switch i { position: absolute; top: 3px; left: 3px; width: 20px; height: 20px; border-radius: 50%; background: #fff; transition: transform var(--dur) var(--ease); box-shadow: var(--sh-ink-tight); }
.rm__switch--on { background: var(--l-primary); }
.rm__switch--on i { transform: translateX(20px); }
.rm__switch:disabled { opacity: 0.6; cursor: progress; }
.rm__switch:focus-visible { outline: 2px solid var(--l-primary); outline-offset: 2px; }
.rm__note { display: flex; align-items: center; gap: 6px; font-size: var(--fs-caption); color: var(--l-text-dim); margin: 0; line-height: 1.5; }

/* 链接形态按钮(外链/路由跳转用 <a>/<router-link>,复用按钮观感) */
.rm__abtn {
  display: inline-flex; align-items: center; justify-content: center; gap: 6px; padding: 6px 12px;
  border-radius: var(--radius-md); border: var(--stroke) solid transparent; font-size: var(--fs-caption);
  font-weight: 600; line-height: 1.4; text-decoration: none; color: var(--l-primary);
  background: transparent; cursor: pointer; transition: background var(--dur-fast) var(--ease), border-color var(--dur-fast) var(--ease);
}
.rm__abtn:hover { background: var(--l-surface-high); border-color: var(--l-outline); }
.rm__abtn--primary { background: var(--l-primary); color: var(--l-surface); }
.rm__abtn--primary:hover { background: var(--l-primary); border-color: var(--l-primary); opacity: 0.92; }
.rm__abtn--tonal { background: var(--l-surface-high); border-color: var(--l-outline); }
.rm__abtn--tonal:hover { border-color: var(--l-primary); }
.rm__abtn--ghost { padding: 6px 8px; }
@media (max-width: 1200px) {
  .rm__stats { grid-template-columns: repeat(3, minmax(0, 1fr)); }
  .rm__kvgrid { grid-template-columns: 1fr; }
}
@media (max-width: 900px) {
  .rm__stats { grid-template-columns: 1fr; }
  .rm__grid { grid-template-columns: minmax(0, 1fr); }
}
@media (max-width: 720px) {
  .rm__serve-url { flex-direction: column; align-items: stretch; }
  .rm__serve-ops { justify-content: flex-start; }
  .rm__port-input { max-width: none; }
}
</style>