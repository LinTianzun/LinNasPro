// 浏览器端稳定设备标识:同一浏览器(含 WebView 的 localStorage)只算一台设备,
// 供设备管理与对话空间判断「消息是否本机发出」。
import { browserOf, osOf } from './deviceName'

const KEY = 'linnas_device_id'

function randomId(): string {
  const c = globalThis.crypto as Crypto | undefined
  if (c && typeof c.randomUUID === 'function') return c.randomUUID()
  return `${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 12)}`
}

/** 本机的稳定设备 ID(首次使用时生成并保存在 localStorage)。 */
export function localDeviceId(): string {
  try {
    const existing = localStorage.getItem(KEY)
    if (existing) return existing
    const id = randomId()
    localStorage.setItem(KEY, id)
    return id
  } catch {
    return 'web-local'
  }
}

/** 从 UA 推断可读的浏览器/系统名,例如「Chrome · Windows」。 */
export function localDeviceName(): string {
  const ua = typeof navigator !== 'undefined' ? navigator.userAgent : ''
  if (!ua) return '浏览器'
  return `${browserOf(ua)} · ${osOf(ua)}`
}
