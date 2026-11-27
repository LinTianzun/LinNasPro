<script setup lang="ts">
// 远程访问:Tailscale 状态、一键 serve 开关、局域网地址列表、开机自启。
import { onMounted, ref } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnCard from '@/components/ui/LnCard.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import { remoteInfo, remoteServe, type RemoteInfo } from '@/api/modules/admin'
import { toast } from '@/stores/toast'

const info = ref<RemoteInfo | null>(null)
const loading = ref(false)
const busy = ref(false)

async function load() {
  loading.value = true
  try {
    info.value = await remoteInfo()
  } catch (e) {
    toast(e instanceof Error ? e.message : '读取远程访问信息失败', 'err')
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

const stateText = (s: string) =>
  ({ 'not-installed': '未安装', stopped: '未运行', 'needs-login': '需要登录', starting: '启动中', running: '运行中', error: '错误' })[s] ?? s
</script>

<template>
  <div class="rm">
    <LnSpinner v-if="loading && !info" class="rm__loading" />
    <template v-else-if="info">
      <LnCard class="rm__card">
        <div class="rm__row">
          <h3 class="rm__title"><LnIcon name="globe" :size="16" />局域网访问</h3>
        </div>
        <div class="rm__urls">
          <div v-for="u in info.lanUrls" :key="u" class="rm__url">
            <span class="rm__url-text">{{ u }}</span>
            <button class="rm__copy" type="button" title="复制" @click="copy(u)"><LnIcon name="copy" :size="14" /></button>
          </div>
        </div>
      </LnCard>

      <LnCard class="rm__card">
        <div class="rm__row">
          <h3 class="rm__title"><LnIcon name="wifi" :size="16" />Tailscale 远程访问</h3>
          <span class="rm__state" :class="{ 'rm__state--ok': info.tailscale.ready }">{{ stateText(info.tailscale.state) }}</span>
        </div>
        <p v-if="!info.tailscale.installed" class="rm__hint">
          未检测到 Tailscale。安装并登录后,可以在任何网络下通过 Tailscale 网络访问本 NAS,无需公网 IP 与端口映射。
        </p>
        <template v-else>
          <div class="rm__kv"><span>版本</span><span>{{ info.tailscale.version || '—' }}</span></div>
          <div class="rm__kv"><span>主机名</span><span>{{ info.tailscale.host || '—' }}</span></div>
          <div class="rm__kv"><span>_MAGICDNS_</span><span>{{ info.tailscale.dnsName || '—' }}</span></div>
          <div class="rm__kv"><span>IP</span><span>{{ info.tailscale.ips.join(' / ') || '—' }}</span></div>
          <div v-if="info.tailscale.serveUrl" class="rm__kv">
            <span>远程地址</span>
            <span class="rm__url-inline">
              <a :href="info.tailscale.serveUrl" target="_blank" rel="noreferrer">{{ info.tailscale.serveUrl }}</a>
              <button class="rm__copy" type="button" @click="copy(info.tailscale.serveUrl)"><LnIcon name="copy" :size="13" /></button>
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
        <div class="rm__row"><h3 class="rm__title"><LnIcon name="settings" :size="16" />系统</h3></div>
        <div class="rm__kv"><span>开机自启</span><span>{{ info.autostart ? '已启用' : '未启用' }}</span></div>
        <div class="rm__kv"><span>托盘运行</span><span>{{ info.tray ? '是' : '否' }}</span></div>
        <div class="rm__kv"><span>服务端口</span><span>{{ info.port }}</span></div>
      </LnCard>
    </template>
  </div>
</template>

<style scoped>
.rm { display: flex; flex-direction: column; gap: var(--sp-3); }
.rm__loading { align-self: center; margin: var(--sp-8) 0; }
.rm__card { display: flex; flex-direction: column; gap: var(--sp-3); }
.rm__row { display: flex; align-items: center; justify-content: space-between; gap: var(--sp-2); }
.rm__title { display: flex; align-items: center; gap: var(--sp-2); font-size: var(--fs-md); }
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
.rm__url-text { word-break: break-all; user-select: all; }
.rm__copy { color: var(--l-text-dim); display: inline-flex; padding: var(--sp-1); border-radius: var(--radius-sm); flex: none; }
.rm__copy:hover { color: var(--l-text); background: var(--l-outline); }
.rm__kv { display: flex; justify-content: space-between; gap: var(--sp-3); font-size: var(--fs-sm); }
.rm__kv > span:first-child { color: var(--l-text-dim); flex: none; }
.rm__kv > span:last-child { text-align: right; word-break: break-all; }
.rm__url-inline { display: inline-flex; align-items: center; gap: var(--sp-1); }
.rm__hint { font-size: var(--fs-sm); color: var(--l-text-dim); }
.rm__hint--err { color: var(--l-danger); }
.rm__ops { display: flex; align-items: center; gap: var(--sp-3); flex-wrap: wrap; }
.rm__dim { font-size: var(--fs-caption); color: var(--l-text-dim); }
</style>
