import { serverTls, serverTlsTrust, type ServerTls, type ServerTlsTrustResult } from '@/api/modules/admin'
import { certFileName, detectPlatform, trustSteps } from '@/lib/tlsGuide'
import { toast } from '@/stores/toast'
import type { Ref } from 'vue'
import type { SettingsInfo } from '@/api/modules/admin'

export function useSettingsTls(deps: {
  info: Ref<SettingsInfo | null>
}) {
export function useSettingsTls() {
const tls = ref<ServerTls | null>(null)
const tlsLoading = ref(false)

async function loadTls() {
  tlsLoading.value = true
  try {
    tls.value = await serverTls()
  } catch (e) {
    toast(e instanceof Error ? e.message : '读取 HTTPS/TLS 状态失败', 'err')
  } finally {
    tlsLoading.value = false
  }
}

function fmtNotAfter(rfc3339: string): string {
  if (!rfc3339) return '—'
  const d = new Date(rfc3339)
  if (Number.isNaN(d.getTime())) return rfc3339
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
}

async function copyTlsFingerprint() {
  if (!tls.value?.fingerprintColon) return
  try {
    await navigator.clipboard.writeText(tls.value.fingerprintColon)
    toast('证书指纹已复制', 'ok')
  } catch {
    toast('复制失败,请手动选择文本', 'err')
  }
}

// ---- 证书信任引导:浏览器不认自签证书时,下载证书并导入系统信任库 ----

/** 服务端返回的信任结果(成功 / 需手动操作 / 执行失败)。 */
const tlsTrust = ref<ServerTlsTrustResult | null>(null)
const tlsTrustBusy = ref(false)
const tlsTrustError = ref('')

/**
 * 手动操作步骤。
 * 优先用「当前这台浏览器」的本地步骤 —— 服务端返回的 steps 描述的是「跑服务端的
 * 那台电脑」,而浏览器很可能在手机或另一台 PC 上;本地步骤为空时才回退服务端 steps。
 */
const tlsTrustSteps = computed<string[]>(() => {
  const res = tlsTrust.value
  if (!res || res.ok) return []
  const local = trustSteps(detectPlatform(navigator.userAgent))
  return local.length ? local : (res.steps ?? [])
})

/** 下载自签证书(PEM):公开接口,不需要带 X-Token,直接 <a download>。 */
function downloadTlsCert() {
  const a = document.createElement('a')
  a.href = serverTlsCertUrl()
  a.download = certFileName()
  a.rel = 'noopener'
  a.style.display = 'none'
  document.body.appendChild(a)
  a.click()
  a.remove()
  toast(`证书已开始下载(${certFileName()})`, 'ok')
}

/** 让服务端把证书装进本机信任库(仅管理员;Windows 本机可用)。 */
async function trustTlsCert() {
  tlsTrustBusy.value = true
  tlsTrustError.value = ''
  tlsTrust.value = null
  try {
    const res = await serverTlsTrust()
    tlsTrust.value = res
    // supported=false 是「这台机器不支持自动安装」,不算错误,走手动步骤;
    // supported=true 但 ok=false 是「本机执行失败」,要把失败原因摆出来。
    if (!res.ok && res.supported) {
      tlsTrustError.value = res.message || '自动信任失败,请按下面的步骤手动操作'
    }
  } catch (e) {
    tlsTrustError.value = e instanceof Error ? e.message : '信任证书失败,请稍后重试'
  } finally {
    tlsTrustBusy.value = false
  }
}

  return {
    tls, tlsLoading,
    tlsTrust, tlsTrustBusy, tlsTrustError, tlsTrustSteps,
    fmtNotAfter, copyTlsFingerprint, downloadTlsCert, trustTlsCert, loadTls,
  }
}
