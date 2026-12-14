// HTTPS 自签证书信任引导:平台识别 + 各平台手动导入证书的操作步骤。
//
// 背景:服务端启用 HTTPS 后用的是自签证书,浏览器不认就会拦页面(「不安全」)。
// Windows 本机可以让服务端直接装进信任库;其它平台只能人工导入,这里给出可照做的步骤。
//
// 本模块只做纯逻辑(识别平台 / 拼步骤文案),不碰鉴权、不含任何 token 或口令。
// 服务端接口契约见 api/modules/admin.ts(serverTlsCertUrl / serverTlsTrust)。

export type TlsPlatform = 'windows' | 'macos' | 'linux' | 'android' | 'ios' | 'unknown'

/** 证书文件名,与服务端 Content-Disposition 的 filename 保持一致。 */
const CERT_FILE_NAME = 'linnaspro-server.crt'

/**
 * 从 UA 判定运行平台。
 *
 * 判定顺序有讲究:Android 的 UA 里也含 "Linux",iOS 上各浏览器 UA 形如
 * "Mozilla/5.0 (iPhone; CPU iPhone OS ...) CriOS/...",所以先排 Android / iOS,
 * 再排 Windows / macOS / Linux。
 */
export function detectPlatform(ua: string): TlsPlatform {
  if (/Android/i.test(ua)) return 'android'
  if (/iPhone|iPad|iPod|CriOS|FxiOS/i.test(ua)) return 'ios'
  if (/Windows NT/i.test(ua)) return 'windows'
  if (/Mac OS X|Macintosh/i.test(ua)) return 'macos'
  if (/Linux|X11/i.test(ua)) return 'linux'
  return 'unknown'
}

/** 证书文件名(与服务端下发的文件名一致)。 */
export function certFileName(): string {
  return CERT_FILE_NAME
}

function windowsSteps(storeHint?: string): string[] {
  const steps = [
    `下载证书文件 ${CERT_FILE_NAME}`,
    '双击下载的证书文件,打开「安装证书」向导',
    '存储位置选择「本地计算机」(没有管理员权限时选「当前用户」)',
    '选择「将所有证书放入下列存储」',
    '点击「浏览」,选择「受信任的根证书颁发机构」',
    '点击「完成」,在安全警告对话框里点「是」',
    '重启浏览器后重新打开 https 地址',
  ]
  const hint = storeHint?.trim()
  if (hint) steps.splice(5, 0, `确认装入的信任库与服务端一致(${hint})`)
  return steps
}

function macosSteps(): string[] {
  return [
    `下载证书文件 ${CERT_FILE_NAME}`,
    '双击下载的证书文件,打开「钥匙串访问」',
    '把证书拖到左侧「登录」钥匙串',
    '双击刚导入的证书,展开「完全信任此证书时使用」',
    '勾选「始终信任」,点「关闭」',
    '完全退出并重新打开 Safari / Chrome',
  ]
}

function linuxSteps(): string[] {
  return [
    `下载证书文件 ${CERT_FILE_NAME}`,
    '把证书复制到 /usr/local/share/ca-certificates/linnaspro.crt',
    '执行 sudo update-ca-certificates',
    '重启浏览器后重新打开 https 地址',
  ]
}

function androidSteps(): string[] {
  return [
    `下载证书文件 ${CERT_FILE_NAME}`,
    '打开「设置」→ 安全 → 加密与凭据',
    '点「安装证书」,选「CA 证书」',
    `在文件选择器里选中刚下载的 ${CERT_FILE_NAME}`,
    '重启浏览器后重新打开 https 地址',
  ]
}

function iosSteps(): string[] {
  return [
    `把证书文件 ${CERT_FILE_NAME} 通过隔空投送 / AirDrop 发送到 iPhone`,
    '打开「设置」→ 通用 → VPN 与设备管理',
    '点已下载的描述文件,安装并信任',
    '打开「设置」→ 通用 → 关于本机 → 证书信任设置',
    '为该证书打开「完全信任」',
    '重启 Safari 后重新打开 https 地址',
  ]
}

function unknownSteps(): string[] {
  return [
    `下载证书文件 ${CERT_FILE_NAME}`,
    '打开系统的「证书」/「安全」工具,导入该证书文件',
    '在信任库里把它设为受信任的根证书',
    '重启浏览器后重新打开 https 地址',
  ]
}

/**
 * 各平台手动信任证书的操作步骤(中文短句,照做即可)。
 *
 * @param platform 平台,由 detectPlatform 判定
 * @param storeHint 服务端实际使用的信任库(如 CurrentUser\Root);给出时附带说明,
 *                  便于用户装到和服务端同一个库。
 */
export function trustSteps(platform: TlsPlatform, storeHint?: string): string[] {
  switch (platform) {
    case 'windows':
      return windowsSteps(storeHint)
    case 'macos':
      return macosSteps()
    case 'linux':
      return linuxSteps()
    case 'android':
      return androidSteps()
    case 'ios':
      return iosSteps()
    default:
      return unknownSteps()
  }
}

