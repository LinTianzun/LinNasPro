<script setup lang="ts">
// 播放器「更多」面板 → 外置工具子菜单(E04,§8 / §9)。
//
// 这个组件只做展示与派发,不做任何安全判断:
//   - 能列出哪些工具、为什么不适用,**全部由服务端 /api/tools/available 决定**;
//     excluded[] 的 notApplicableReason 原样渲染(多端一致的唯一文案来源,前端不写死任何断言);
//   - 激活走 /api/tools/activate,按返回的 kind 分派:
//       guide      → 步骤 + 热键 + (可选)独立窗口按钮;本机判定 supported 时再给一个「抓取当前画面」的
//                    本地动作(浏览器侧 Canvas 抓帧,不发生任何上传,画面不出本机);
//       deeplink   → 把服务端给的短时效只读票据链交给系统处理(PC 优先 window.open,失败再给复制);
//       transcode  → 展示档位 + 服务端给的流地址,由用户自行播放/复制;
//       command    → 只展示服务端回执状态,不展示命令原文。
//
// 播放器画面本身不归工具管:这里绝不启动、下载或捆绑任何外部程序。
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import AggStatusTag from '@/features/browse/AggStatusTag.vue'
import ToolsCapBadge from '@/components/settings/ToolsCapBadge.vue'
import { useToolsStore } from '@/stores/tools'
import { toast } from '@/stores/toast'
import type { ActivateResp, PublicTool, ToolClient } from '@/api/modules/tools'
import { blockingHint, capabilityBadges, clientScopeLabel, toolNotApplicable } from '@/lib/toolsCapabilities'

const props = defineProps<{
  /** 正在播放文件的虚拟路径(激活票据绑定的目标)。 */
  vpath: string
  /** 当前端:浏览器永远 pc,只有 Android 壳会传 android。 */
  client?: ToolClient
  /** 播放器正在播的地址(仅用于本地抓屏说明的兜底展示)。 */
  streamSrc?: string
}>()

const emit = defineEmits<{ close: [] }>()

const tools = useToolsStore()
const client = computed<ToolClient>(() => props.client ?? 'pc')

const busyId = ref('')
const active = ref<{ tool: PublicTool; resp: ActivateResp } | null>(null)
const capture = ref<{ url: string; at: number } | null>(null)
const captureError = ref('')

/** 当前端可用条目 + 当前端「需要解释」的条目(两条都只做展示,分支判断在 lib 里)。 */
const usable = computed(() => tools.available)
const explained = computed(() =>
  tools.excluded
    .map((t) => ({ tool: t, view: toolNotApplicable(t, client.value, true) }))
    .filter((x) => x.view.kind !== 'hidden'),
)

const clientText = computed(() => (client.value === 'android' ? '手机客户端' : 'PC 浏览器'))

watch(
  () => [props.vpath, client.value] as const,
  () => {
    void tools.ensureAvailable(client.value)
  },
  { immediate: true },
)

/** 关闭子页时释放刚抓到的画面(避免 objectURL 泄漏)。 */
function clearCapture() {
  if (capture.value) URL.revokeObjectURL(capture.value.url)
  capture.value = null
  captureError.value = ''
}

onBeforeUnmount(clearCapture)

function closeAll() {
  clearCapture()
  active.value = null
  emit('close')
}

function capsOf(t: PublicTool) {
  return capabilityBadges(t.capabilities)
}

function reasonOf(t: PublicTool) {
  return toolNotApplicable(t, client.value, false)
}

/** 条目自身的 note(诚实边界)是激活前的可见文案,不在激活后才出现。 */
function noteOf(t: PublicTool): string {
  return (t.activation?.note ?? '').trim()
}

async function activate(t: PublicTool) {
  if (busyId.value) return
  if (!props.vpath) {
    toast('当前没有可激活的播放目标', 'err')
    return
  }
  busyId.value = t.id
  clearCapture()
  try {
    const resp = await tools.activate(t.id, props.vpath, client.value)
    active.value = { tool: t, resp }
  } catch (e) {
    // 服务端文案直接展示(tool_disabled / tool_not_applicable / 票据失败等)
    toast(e instanceof Error ? e.message : '激活失败', 'err')
  } finally {
    busyId.value = ''
  }
}

// ---- A 类:独立窗口 + 本地抓帧 ----

/**
 * 独立窗口地址由本端构造(服务端只下发 popout 开关):用 hash 路由的 popout 页承载同一 vpath,
 * 让用户能把纯视频窗口拖到抓屏软件可捕获的另一块区域。
 */
function popoutUrl(): string {
  const r = active.value?.resp
  if (r?.kind !== 'guide' || !r.popout) return ''
  if (!props.vpath) return ''
  const q = `vpath=${encodeURIComponent(props.vpath)}&client=${encodeURIComponent(client.value)}&tool=${encodeURIComponent(active.value?.tool.id ?? '')}`
  return `#/popout?${q}`
}

function openPopout() {
  const u = popoutUrl()
  if (!u) return
  // 独立窗口用 popup:让用户能把它拖到抓屏软件能捕获的另一块屏幕上
  const w = window.open(u, 'linnas-tools-popout', 'popup,width=960,height=600')
  if (!w) toast('浏览器拦截了弹窗,请允许本站打开弹出窗口', 'err')
}

/** 浏览器本地抓帧:只在用户点击时执行,画面不出本机(不经过任何上传接口)。 */
async function grabFrame() {
  clearCapture()
  const v = document.querySelector<HTMLVideoElement>('video.pl__video, video')
  if (!v || !v.videoWidth) {
    captureError.value = '当前没有可抓取的视频画面'
    return
  }
  try {
    const c = document.createElement('canvas')
    c.width = v.videoWidth
    c.height = v.videoHeight
    const ctx = c.getContext('2d')
    if (!ctx) throw new Error('canvas unavailable')
    ctx.drawImage(v, 0, 0, c.width, c.height)
    const blob = await new Promise<Blob | null>((res) => c.toBlob((b) => res(b), 'image/png'))
    if (!blob) throw new Error('encode failed')
    capture.value = { url: URL.createObjectURL(blob), at: Date.now() }
  } catch {
    // 跨域视频会让 canvas 变成 tainted,toBlob 抛错——不猜原因,只给一句可操作提示
    captureError.value = '无法抓取画面(浏览器阻止了跨源画面读取),请改用独立窗口 + 系统截图'
  }
}

function copyText(text: string, okMsg: string) {
  void navigator.clipboard
    .writeText(text)
    .then(() => toast(okMsg, 'ok'))
    .catch(() => toast('复制失败,请手动选择文本复制', 'err'))
}

function deeplinkUrl(): string {
  const r = active.value?.resp
  return r?.kind === 'deeplink' ? r.url : ''
}

/** B 类深链模板(服务端下发的 urlTemplate,只含 {streamUrl} 占位符)。 */
function deeplinkTemplate(): string {
  const r = active.value?.resp
  return r?.kind === 'deeplink' ? (r.launch ?? '') : ''
}

function openDeeplink() {
  const u = deeplinkUrl()
  if (!u) return
  const w = window.open(u, '_blank', 'noopener')
  if (!w) toast('浏览器未允许打开外部程序,请复制链接手动打开', 'err')
}

function transcodeUrl(): string {
  const r = active.value?.resp
  return r?.kind === 'transcode' ? r.url : ''
}

/** C 类激活结果:服务端已应用并锁定单一档位,这里只展示它实际用了哪个档位。 */
function transcodeProfile(): { id: string; label: string } {
  const r = active.value?.resp
  if (r?.kind !== 'transcode') return { id: '', label: '' }
  return { id: r.profileId ?? '', label: r.profileLabel || r.profileId || '' }
}

function commandStatus(): string {
  const r = active.value?.resp
  return r?.kind === 'command' ? r.status : ''
}

function backToList() {
  clearCapture()
  active.value = null
}
</script>

<template>
  <div class="exttools" data-testid="pl-exttools" @click.stop>
    <!-- 列表页 -->
    <template v-if="!active">
      <div class="exttools__head">
        <span>外置工具</span>
        <span class="exttools__meta">{{ clientText }}</span>
        <LnBtn size="sm" variant="ghost" icon="x" title="关闭" @click="closeAll" />
      </div>

      <p v-if="tools.availableLoading && usable.length === 0" class="exttools__hint">正在读取可用工具…</p>
      <p v-else-if="tools.availableError" class="exttools__hint exttools__hint--err">
        {{ tools.availableError }}
        <LnBtn size="sm" variant="ghost" icon="refresh" @click="tools.loadAvailable(client, true)">重试</LnBtn>
      </p>
      <p v-else-if="usable.length === 0 && explained.length === 0" class="exttools__hint">
        管理员还没有启用任何外置工具。
      </p>

      <ul v-if="usable.length > 0" class="exttools__list">
        <li v-for="t in usable" :key="t.id" class="exttools__item" :data-tool="t.id">
          <div class="exttools__row">
            <LnIcon :name="t.icon || 'link'" :size="16" />
            <span class="exttools__name">{{ t.name }}</span>
            <AggStatusTag v-if="t.localCapture === 'supported'" label="本机可用" tone="ok" />
            <AggStatusTag v-else-if="t.localCapture === 'unknown'" label="无法确认本机" tone="warn" />
            <ToolsCapBadge v-for="c in capsOf(t)" :key="c.value" :value="c.value" compact />
          </div>
          <p v-if="t.description" class="exttools__desc">{{ t.description }}</p>
          <p v-if="noteOf(t)" class="exttools__note">{{ noteOf(t) }}</p>
          <p v-if="blockingHint(t.capabilities)" class="exttools__err">{{ blockingHint(t.capabilities) }}</p>
          <div class="exttools__foot">
            <span class="exttools__scope">{{ (t.clients ?? []).map(clientScopeLabel).join(' / ') }}</span>
            <LnBtn
              size="sm"
              variant="primary"
              :loading="busyId === t.id"
              :data-testid="`pl-ext-${t.id}`"
              @click="activate(t)"
            >使用</LnBtn>
          </div>
        </li>
      </ul>

      <!-- excluded[]:服务端文案原样渲染,前端不写死任何「为什么不可用」 -->
      <div v-if="explained.length > 0" class="exttools__excluded" data-testid="pl-ext-excluded">
        <div class="exttools__subhead">当前端不可用</div>
        <ul class="exttools__list">
          <li v-for="x in explained" :key="x.tool.id" class="exttools__item exttools__item--off" :data-excluded="x.tool.id">
            <div class="exttools__row">
              <LnIcon :name="x.tool.icon || 'link'" :size="16" />
              <span class="exttools__name">{{ x.tool.name }}</span>
            </div>
            <!-- view.reason 即服务端 notApplicableReason,一字不改 -->
            <p class="exttools__desc" :data-testid="`pl-ext-reason-${x.tool.id}`">{{ x.view.reason }}</p>
          </li>
        </ul>
      </div>
    </template>

    <!-- 激活页 -->
    <template v-else>
      <div class="exttools__head">
        <LnBtn size="sm" variant="ghost" icon="prev" @click="backToList">返回</LnBtn>
        <span>{{ active.tool.name }}</span>
      </div>

      <p v-if="noteOf(active.tool)" class="exttools__note">{{ noteOf(active.tool) }}</p>

      <!-- A 类指引 -->
      <template v-if="active.resp.kind === 'guide'">
        <p v-if="reasonOf(active.tool).kind === 'blocked'" class="exttools__err">{{ reasonOf(active.tool).reason }}</p>
        <ol class="exttools__steps">
          <li v-for="(g, i) in active.tool.activation?.guide ?? active.resp.tool.activation?.guide ?? []" :key="i">{{ g }}</li>
        </ol>
        <div v-if="(active.tool.activation?.hotkeys ?? active.resp.tool.activation?.hotkeys ?? []).length" class="exttools__keys">
          <span class="exttools__subhead">热键提示</span>
          <kbd v-for="h in active.tool.activation?.hotkeys ?? active.resp.tool.activation?.hotkeys ?? []" :key="h">{{ h }}</kbd>
        </div>
        <div class="exttools__actions">
          <LnBtn v-if="popoutUrl()" variant="primary" size="sm" icon="pip" data-testid="pl-ext-popout" @click="openPopout">
            独立窗口
          </LnBtn>
          <LnBtn size="sm" icon="video" data-testid="pl-ext-grab" @click="grabFrame">抓取当前画面</LnBtn>
        </div>
        <p class="exttools__hint">
          「抓取当前画面」只在本机浏览器里截一帧,不会上传;之后把窗口交给已安装的抓屏/超分软件即可。
        </p>
        <p v-if="captureError" class="exttools__err">{{ captureError }}</p>
        <figure v-if="capture" class="exttools__shot">
          <img :src="capture.url" alt="当前画面" />
          <figcaption>
            <span>已抓取一帧(仅在本机内存里)</span>
            <a :href="capture.url" :download="`frame-${capture.at}.png`">
              <LnBtn size="sm" variant="ghost" icon="download">保存到本机</LnBtn>
            </a>
          </figcaption>
        </figure>
      </template>

      <!-- B 类深链 -->
      <template v-else-if="active.resp.kind === 'deeplink'">
        <p class="exttools__desc">
          服务端已签发一个短时效只读链接({{ active.resp.expiresIn }} 秒内有效),交给系统注册的外部播放器打开。
        </p>
        <div class="exttools__actions">
          <LnBtn variant="primary" size="sm" icon="play" data-testid="pl-ext-open" @click="openDeeplink">交给外部播放器</LnBtn>
          <LnBtn size="sm" icon="copy" @click="copyText(deeplinkUrl(), '链接已复制')">复制链接</LnBtn>
        </div>
        <p v-if="active.resp.note" class="exttools__hint">{{ active.resp.note }}</p>
        <p v-else-if="deeplinkTemplate()" class="exttools__hint">深链模板:{{ deeplinkTemplate() }}</p>
      </template>

      <!-- C 类 transcode -->
      <template v-else-if="active.resp.kind === 'transcode'">
        <div class="exttools__keys">
          <span class="exttools__subhead">档位</span>
          <AggStatusTag :label="transcodeProfile().label" tone="ok" />
        </div>
        <p v-if="active.resp.note" class="exttools__hint">{{ active.resp.note }}</p>
        <p class="exttools__hint">链接 {{ active.resp.expiresIn }} 秒内有效,含只读凭据,请勿转发。</p>
        <div class="exttools__actions">
          <LnBtn size="sm" icon="copy" @click="copyText(transcodeUrl(), '转码流地址已复制')">复制流地址</LnBtn>
        </div>
      </template>

      <!-- C 类受限命令 -->
      <template v-else>
        <p class="exttools__hint">服务端受限命令已受理:{{ commandStatus() || '未知状态' }}</p>
      </template>
    </template>
  </div>
</template>

<style scoped>
.exttools {
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
  width: min(360px, 86vw);
  max-height: min(70vh, 560px);
  overflow: auto;
  padding: var(--sp-3);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface);
  color: var(--l-text);
}
.exttools__head {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  font-size: var(--fs-sm);
  font-weight: var(--fw-semibold);
}
.exttools__head > span:first-of-type { flex: 1; min-width: 0; }
.exttools__meta { font-weight: var(--fw-regular); font-size: var(--fs-caption); color: var(--l-text-dim); }
.exttools__subhead { font-size: var(--fs-caption); color: var(--l-text-dim); }
.exttools__list { display: flex; flex-direction: column; gap: var(--sp-2); margin: 0; padding: 0; list-style: none; }
.exttools__item {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: var(--sp-2);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-sm);
  background: var(--l-surface-high);
}
/* 悬停只改描边与底色(不再叠 box-shadow) */
.exttools__item:hover { border-color: var(--l-primary); border-color: color-mix(in srgb, var(--l-primary) 45%, var(--l-outline)); }
.exttools__item--off { opacity: 0.7; }
.exttools__row { display: flex; align-items: center; flex-wrap: wrap; gap: 6px; }
.exttools__name { font-size: var(--fs-sm); font-weight: var(--fw-medium); }
.exttools__desc { margin: 0; font-size: var(--fs-caption); color: var(--l-text); line-height: 1.55; }
.exttools__note { margin: 0; font-size: var(--fs-caption); color: var(--l-text-dim); line-height: 1.55; }
.exttools__hint { margin: 0; font-size: var(--fs-caption); color: var(--l-text-dim); display: flex; align-items: center; gap: 6px; flex-wrap: wrap; line-height: 1.55; }
.exttools__hint--err,
.exttools__err { color: var(--l-danger); font-size: var(--fs-caption); margin: 0; line-height: 1.55; }
.exttools__foot { display: flex; align-items: center; justify-content: space-between; gap: var(--sp-2); }
.exttools__scope { font-size: var(--fs-micro); color: var(--l-text-dim); }
.exttools__excluded { display: flex; flex-direction: column; gap: var(--sp-2); margin-top: var(--sp-2); }
.exttools__steps { margin: 0; padding-left: 18px; display: flex; flex-direction: column; gap: 4px; font-size: var(--fs-caption); line-height: 1.6; }
.exttools__keys { display: flex; align-items: center; flex-wrap: wrap; gap: 6px; }
.exttools__keys kbd {
  padding: 1px 7px;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-xs);
  background: var(--l-ink);
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: var(--fs-micro);
}
.exttools__actions { display: flex; flex-wrap: wrap; gap: var(--sp-2); }
.exttools__shot { margin: 0; display: flex; flex-direction: column; gap: 4px; }
.exttools__shot img { width: 100%; border-radius: var(--radius-xs); border: var(--stroke) solid var(--l-outline); }
.exttools__shot figcaption {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-2);
  font-size: var(--fs-micro);
  color: var(--l-text-dim);
}
.exttools__shot figcaption a { text-decoration: none; }
</style>
