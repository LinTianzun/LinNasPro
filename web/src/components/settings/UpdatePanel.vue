<script setup lang="ts">
// 系统信息 → 检查更新：本机 release 优先，GitHub Release 兜底；下载新版服务端 exe 并做 SHA-256 校验。
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import SettingsSection from './SettingsSection.vue'
import { downloadServerUpdate, serverUpdate, type ServerUpdateInfo } from '@/api/modules/system'
import { fmtSize } from '@/lib/format'

const info = ref<ServerUpdateInfo | null>(null)
const loading = ref(false)
const checking = ref(false)
const checkingHint = ref(false)
const error = ref('')
const notice = ref('')
const downloading = ref(false)
const loaded = ref(0)
const total = ref(0)
let abortCtrl: AbortController | null = null
let alive = true
// 首次进入静默检查（可命中服务端缓存）；只有手动点「检查更新」才强制刷新 GitHub 缓存。
let firstLoad = true

const sourceLabel = computed(() => {
  switch (info.value?.source) {
    case 'local':
      return '本机 release 目录'
    case 'github':
      return 'GitHub Release'
    case 'none':
      return '未发现更新源'
    default:
      return '—'
  }
})

const sourceTone = computed(() => {
  if (info.value?.source === 'local') return 'local'
  if (info.value?.source === 'github') return 'github'
  return 'none'
})

const headline = computed(() => {
  if (!info.value) return checking.value || loading.value ? '正在检查更新…' : '尚未检查更新'
  if (info.value.hasUpdate) return `发现新版本 v${info.value.latestVersion}`
  if (info.value.source === 'none' && info.value.message) return '暂时无法检测远程更新'
  return '当前已是最新版本'
})

const subline = computed(() => {
  const v = info.value
  if (!v) {
    return checkingHint.value
      ? '正在比对本地 release 与 GitHub 最新 Release…'
      : '优先读取本机 release 目录，本机没有可用更新时再检测 GitHub。'
  }
  if (v.hasUpdate && v.source === 'local') {
    return '本机已存在更新包，直接走局域网下载，无需访问外网。'
  }
  if (v.hasUpdate && v.source === 'github') {
    return `本机未发现更新包，已从 GitHub 检测到 v${v.latestVersion}。`
  }
  if (v.source === 'none') return '可以稍后重试，或检查服务端外网连接与 GitHub 仓库权限。'
  return `已同步 ${sourceLabel.value} 的版本信息。`
})

const pct = computed(() => {
  if (total.value <= 0) return 0
  return Math.min(100, Math.round((loaded.value / total.value) * 100))
})

const progressText = computed(() => {
  if (total.value > 0) {
    return `${fmtSize(loaded.value)} / ${fmtSize(total.value)}（${pct.value}%）`
  }
  return loaded.value > 0 ? `已下载 ${fmtSize(loaded.value)}` : '正在准备下载…'
})

const checkedText = computed(() => {
  const ts = info.value?.checkedAt
  if (!ts) return ''
  const d = new Date(ts * 1000)
  const pad = (n: number) => String(n).padStart(2, '0')
  return `上次检查：${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
})

async function check(manual = false) {
  if (loading.value) return
  loading.value = true
  checking.value = true
  checkingHint.value = true
  error.value = ''
  notice.value = ''
  try {
    const res = await serverUpdate(manual || !firstLoad)
    if (!alive) return
    info.value = res
  } catch (e) {
    if (!alive) return
    error.value = e instanceof Error && e.message ? e.message : '检查更新失败，请稍后重试'
  } finally {
    firstLoad = false
    if (alive) {
      loading.value = false
      checking.value = false
      checkingHint.value = false
    }
  }
}

function saveBlob(blob: Blob, fileName: string) {
  const href = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = href
  a.download = fileName
  a.style.display = 'none'
  document.body.appendChild(a)
  a.click()
  a.remove()
  window.setTimeout(() => URL.revokeObjectURL(href), 15_000)
}

async function download() {
  const v = info.value
  if (!v || !v.hasUpdate || !v.downloadUrl || downloading.value) return
  downloading.value = true
  loaded.value = 0
  total.value = v.size && v.size > 0 ? v.size : 0
  error.value = ''
  notice.value = ''
  abortCtrl = new AbortController()
  try {
    const res = await downloadServerUpdate(
      v.downloadUrl,
      (l, t) => {
        if (!alive) return
        loaded.value = l
        if (t > 0) total.value = t
      },
      abortCtrl.signal,
    )
    if (!alive) return
    const expected = (v.sha256 || '').trim().toLowerCase()
    if (expected) {
      if (!res.sha256) {
        error.value = '当前浏览器环境无法计算 SHA-256，已取消保存以免拿到损坏的安装包。请改用 HTTPS 或 localhost 访问后重试。'
        return
      }
      if (res.sha256 !== expected) {
        error.value = '更新包 SHA-256 校验失败，未保存文件。请重新检查更新后再下载。'
        return
      }
    }
    const name = v.fileName || res.fileName
    saveBlob(res.blob, name)
    notice.value = expected
      ? `SHA-256 校验通过，已开始保存 ${name}。退出托盘中的 LinNasPro，替换旧 exe 后重启即可完成更新。`
      : `已开始保存 ${name}。该更新包未提供校验值，请确认来源可信后替换旧 exe 并重启。`
  } catch (e) {
    if (!alive) return
    if (e instanceof DOMException && e.name === 'AbortError') {
      notice.value = '已取消下载。'
    } else {
      error.value = e instanceof Error && e.message ? e.message : '下载失败，请稍后重试'
    }
  } finally {
    if (alive) {
      downloading.value = false
      abortCtrl = null
    }
  }
}

function cancelDownload() {
  abortCtrl?.abort()
}

onMounted(() => {
  void check(false)
})

onBeforeUnmount(() => {
  alive = false
  abortCtrl?.abort()
})
</script>

<template>
  <SettingsSection
    id="set-update"
    title="检查更新"
    desc="优先使用本机 release 目录里的更新包；本机没有可用更新时，再检测 GitHub 最新 Release。"
  >
    <div class="upd" data-testid="update-panel">
      <div class="upd__state" :class="[`upd__state--${sourceTone}`, { 'is-update': info?.hasUpdate }]" role="status">
        <span class="upd__dot" aria-hidden="true" />
        <span class="upd__state-tx">
          <b>{{ headline }}</b>
          <small>{{ subline }}</small>
        </span>
        <span v-if="info" class="upd__badge" :class="`upd__badge--${sourceTone}`">{{ sourceLabel }}</span>
      </div>

      <template v-if="info">
        <div class="upd__kv"><span>当前版本</span><span>v{{ info.currentVersion }}</span></div>
        <div class="upd__kv"><span>最新版本</span><span>v{{ info.latestVersion }}</span></div>
        <div class="upd__kv">
          <span>更新来源</span>
          <span>{{ sourceLabel }}<template v-if="info.repo">（{{ info.repo }}）</template></span>
        </div>
        <div v-if="info.fileName" class="upd__kv">
          <span>安装包</span>
          <span>{{ info.fileName }}<template v-if="info.size"> · {{ fmtSize(info.size) }}</template></span>
        </div>
      </template>

      <div v-if="info?.hasUpdate && info.notes" class="upd__notes">
        <p class="upd__notes-title">更新日志</p>
        <div class="upd__notes-body">{{ info.notes }}</div>
      </div>

      <p v-if="info?.message" class="upd__msg" role="status">{{ info.message }}</p>
      <p v-if="error" class="upd__msg upd__msg--err" role="alert">{{ error }}</p>
      <p v-if="notice" class="upd__msg upd__msg--ok" role="status">{{ notice }}</p>

      <div v-if="downloading || (loaded > 0 && total > 0 && !notice && !error)" class="upd__prog">
        <div class="upd__bar" role="progressbar" :aria-valuenow="total > 0 ? pct : undefined" aria-valuemin="0" aria-valuemax="100">
          <i :class="{ 'is-indeterminate': total <= 0 }" :style="total > 0 ? { width: pct + '%' } : undefined" />
        </div>
        <span class="upd__prog-tx tnum">{{ progressText }}</span>
      </div>

      <p v-if="info?.hasUpdate && info.downloadUrl" class="upd__hint">
        更新的是 Windows 服务端 exe（Web 管理端内嵌其中）。下载完成后退出托盘里的 LinNasPro，替换旧 exe 并重启即可；数据目录、配置和媒体库不受影响。
      </p>
      <p v-else-if="info && !info.hasUpdate && info.htmlUrl" class="upd__hint">
        也可以在 <a :href="info.htmlUrl" target="_blank" rel="noopener noreferrer">GitHub Release</a> 查看完整发布说明。
      </p>

      <div class="upd__foot">
        <span class="upd__dim">{{ checkedText || '检查结果会缓存在服务端，手动检查会立即刷新' }}</span>
        <div class="upd__actions">
          <LnBtn
            v-if="downloading"
            variant="ghost"
            size="sm"
            @click="cancelDownload"
          >
            取消下载
          </LnBtn>
          <LnBtn
            variant="tonal"
            size="sm"
            icon="refresh"
            :loading="checking"
            :disabled="downloading"
            data-testid="update-check"
            @click="check(true)"
          >
            检查更新
          </LnBtn>
          <LnBtn
            v-if="info?.hasUpdate && info.downloadUrl"
            variant="primary"
            size="sm"
            icon="download"
            :loading="downloading"
            :disabled="downloading"
            data-testid="update-download"
            @click="download"
          >
            下载新版服务端
          </LnBtn>
        </div>
      </div>
    </div>
  </SettingsSection>
</template>

<style scoped>
.upd { display: flex; flex-direction: column; gap: var(--sp-2); }
.upd__state {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 12px;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface-high);
  min-width: 0;
}
.upd__state.is-update {
  border-color: var(--l-primary);
  border-color: color-mix(in srgb, var(--l-primary) 55%, var(--l-outline));
  background: var(--l-surface-high);
  background: color-mix(in srgb, var(--l-primary) 8%, var(--l-surface-high));
}
.upd__dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  flex: none;
  background: var(--l-text-dim);
}
.upd__state--local .upd__dot,
.upd__state--github .upd__dot { background: var(--l-success); }
.upd__state--none .upd__dot { background: var(--l-danger, #e5534b); }
.upd__state-tx { display: flex; flex-direction: column; gap: 3px; min-width: 0; flex: 1; }
.upd__state-tx b { font-size: var(--fs-sm); font-weight: 600; color: var(--l-text); line-height: 1.35; }
.upd__state-tx small { font-size: var(--fs-caption); color: var(--l-text-dim); line-height: 1.45; }
.upd__badge {
  flex: none;
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  border: var(--stroke) solid var(--l-outline);
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
  background: var(--l-surface);
  white-space: nowrap;
}
.upd__badge--local,
.upd__badge--github {
  color: var(--l-primary);
  border-color: var(--l-primary);
  border-color: color-mix(in srgb, var(--l-primary) 35%, var(--l-outline));
}
.upd__kv {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: var(--sp-3);
  padding: 7px 0;
  font-size: var(--fs-sm);
  line-height: 1.5;
}
.upd__kv + .upd__kv {
  border-top: var(--stroke) solid var(--l-outline);
  border-top: var(--stroke) solid color-mix(in srgb, var(--l-outline) 45%, transparent);
}
.upd__kv > span:first-child { flex: none; font-weight: 500; color: var(--l-text-dim); }
.upd__kv > span:last-child { text-align: right; word-break: break-word; min-width: 0; }
.upd__notes {
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  padding: 10px 12px;
  background: var(--l-surface);
  min-width: 0;
}
.upd__notes-title { margin: 0 0 6px; font-size: var(--fs-caption); font-weight: 600; color: var(--l-text-dim); }
.upd__notes-body {
  max-height: 190px;
  overflow: auto;
  white-space: pre-wrap;
  word-break: break-word;
  font-size: var(--fs-caption);
  line-height: 1.6;
  color: var(--l-text);
}
.upd__msg {
  margin: 0;
  padding: 8px 10px;
  border-radius: var(--radius-sm);
  border: var(--stroke) solid var(--l-outline);
  background: var(--l-surface);
  font-size: var(--fs-caption);
  line-height: 1.55;
  color: var(--l-text-dim);
  word-break: break-word;
}
.upd__msg--err {
  color: var(--l-danger, #e5534b);
  border-color: var(--l-danger, #e5534b);
  border-color: color-mix(in srgb, var(--l-danger, #e5534b) 35%, var(--l-outline));
}
.upd__msg--ok {
  color: var(--l-success);
  border-color: var(--l-success);
  border-color: color-mix(in srgb, var(--l-success) 35%, var(--l-outline));
}
.upd__prog { display: flex; flex-direction: column; gap: 5px; }
.upd__bar {
  height: 6px;
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
  overflow: hidden;
}
.upd__bar i {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: var(--l-primary);
  transition: width 160ms ease;
}
.upd__bar i.is-indeterminate { width: 35%; animation: upd-indet 1.1s ease-in-out infinite; }
@keyframes upd-indet {
  from { transform: translateX(-100%); }
  to { transform: translateX(300%); }
}
.upd__prog-tx { font-size: var(--fs-caption); color: var(--l-text-dim); }
.upd__hint { margin: 0; font-size: var(--fs-caption); line-height: 1.55; color: var(--l-text-dim); }
.upd__hint a { color: var(--l-primary); }
.upd__foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-2);
  flex-wrap: wrap;
  padding-top: 2px;
}
.upd__dim { font-size: var(--fs-caption); color: var(--l-text-dim); }
.upd__actions { display: flex; align-items: center; gap: var(--sp-2); flex-wrap: wrap; }
@media (max-width: 720px) {
  .upd__state { flex-wrap: wrap; }
  .upd__badge { margin-left: 18px; }
}
@media (prefers-reduced-motion: reduce) {
  .upd__bar i, .upd__bar i.is-indeterminate { transition: none; animation: none; }
}
</style>