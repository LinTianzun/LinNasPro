// 设备显示名推导(纯函数,便于单测):
// 优先级 name(客户端上报名) > UA 推导「浏览器 · 系统」> 「未知设备」。
// App 的 OkHttp UA(LinNasPro-Android/...)识别为「LinNasPro Android App」。

const APP_UA_PREFIX = 'linnaspro-android/'

/** 从 UA 识别浏览器名(Edge/Chrome/Firefox/Safari/浏览器)。 */
export function browserOf(ua: string): string {
  const s = ua || ''
  // Edge 的 UA 同时含 Chrome,Safari,需先判断。
  if (/Edg(e|A|iOS)?\//i.test(s) || /Edge\//i.test(s)) return 'Edge'
  if (/OPR\//i.test(s) || /Opera/i.test(s)) return 'Opera'
  if (/Firefox\//i.test(s) || /FxiOS\//i.test(s)) return 'Firefox'
  if (/Chrome\//i.test(s) || /CriOS\//i.test(s)) return 'Chrome'
  if (/Safari\//i.test(s)) return 'Safari'
  return '浏览器'
}

/** 从 UA 识别操作系统名(Android/iOS/Windows 10/11/macOS/Linux)。 */
export function osOf(ua: string): string {
  const s = ua || ''
  if (/Android/i.test(s)) return 'Android'
  if (/iPhone|iPad|iPod/i.test(s)) return 'iOS'
  if (/Windows NT 10\.0/i.test(s)) {
    // Windows 11 的 UA 仍是 NT 10.0;无可靠区分,统一标注 10/11。
    return 'Windows 10/11'
  }
  if (/Windows/i.test(s)) return 'Windows'
  if (/Macintosh|Mac OS X/i.test(s)) return 'macOS'
  if (/Linux/i.test(s)) return 'Linux'
  return '未知系统'
}

/** App(OkHttp UA)判定。 */
export function isAppUa(ua: string): boolean {
  return (ua || '').trim().toLowerCase().startsWith(APP_UA_PREFIX)
}

/**
 * 设备显示名:name > App 名 > 浏览器 · 系统 > 未知设备。
 */
export function deviceName(name: string | undefined, ua: string): string {
  const n = (name ?? '').trim()
  if (n) return n
  if (isAppUa(ua)) return 'LinNasPro Android App'
  const b = browserOf(ua)
  const o = osOf(ua)
  if (b === '浏览器' && o === '未知系统') return '未知设备'
  return `${b} · ${o}`
}
