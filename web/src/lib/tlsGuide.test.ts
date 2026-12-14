import { describe, expect, it } from 'vitest'
import { certFileName, detectPlatform, trustSteps, type TlsPlatform } from './tlsGuide'

// 典型 UA 样本(覆盖各平台与两条容易误判的:Android UA 含 "Linux"、
// iOS Chrome UA 含 "like Mac OS X",所以判定顺序必须先排 Android / iOS)。
const UA = {
  windows:
    'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36',
  macos:
    'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.4 Safari/605.1.15',
  linux:
    'Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36',
  android:
    'Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36',
  ios:
    'Mozilla/5.0 (iPhone; CPU iPhone OS 17_4 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) CriOS/120.0.0.0 Mobile/15E148 Safari/604.1',
  unknown: 'curl/8.5.0',
}

const ALL_PLATFORMS: TlsPlatform[] = ['windows', 'macos', 'linux', 'android', 'ios', 'unknown']

describe('detectPlatform', () => {
  it('识别 Windows(macOS / Linux 之前的顺序保证)', () => {
    expect(detectPlatform(UA.windows)).toBe('windows')
  })

  it('识别 macOS', () => {
    expect(detectPlatform(UA.macos)).toBe('macos')
  })

  it('识别 Linux', () => {
    expect(detectPlatform(UA.linux)).toBe('linux')
  })

  it('识别 Android(UA 里也含 Linux,须优先命中 Android)', () => {
    expect(detectPlatform(UA.android)).toBe('android')
  })

  it('识别 iOS(UA 里含 like Mac OS X,须优先命中 iOS)', () => {
    expect(detectPlatform(UA.ios)).toBe('ios')
  })

  it('认不出时返回 unknown', () => {
    expect(detectPlatform(UA.unknown)).toBe('unknown')
    expect(detectPlatform('')).toBe('unknown')
  })
})

describe('trustSteps', () => {
  it('每个平台都给出可执行的非空步骤', () => {
    for (const p of ALL_PLATFORMS) {
      const steps = trustSteps(p)
      expect(steps.length, `${p} 应有步骤`).toBeGreaterThan(0)
      for (const s of steps) expect(typeof s).toBe('string')
      for (const s of steps) expect(s.trim().length, `${p} 的步骤不应为空串`).toBeGreaterThan(0)
    }
  })

  it('Windows 步骤提到受信任的根证书颁发机构', () => {
    const steps = trustSteps('windows').join('\n')
    expect(steps).toContain('受信任的根证书颁发机构')
    expect(steps).toContain('安装证书')
  })

  it('macOS 步骤提到钥匙串', () => {
    expect(trustSteps('macos').join('\n')).toContain('钥匙串')
  })

  it('Linux 步骤提到 update-ca-certificates', () => {
    expect(trustSteps('linux').join('\n')).toContain('update-ca-certificates')
  })

  it('Android 步骤提到安装证书', () => {
    expect(trustSteps('android').join('\n')).toContain('安装证书')
  })

  it('iOS 步骤提到完全信任', () => {
    expect(trustSteps('ios').join('\n')).toContain('完全信任')
  })

  it('unknown 也给出通用导入步骤', () => {
    const steps = trustSteps('unknown')
    expect(steps.length).toBeGreaterThan(0)
    expect(steps.join('\n')).toContain('证书')
  })

  it('给出信任库提示时,Windows 步骤里带上该提示', () => {
    const steps = trustSteps('windows', 'CurrentUser\\Root')
    expect(steps.join('\n')).toContain('CurrentUser\\Root')
    // 带了提示时步骤数比不带时多一条
    expect(steps.length).toBe(trustSteps('windows').length + 1)
  })

  it('步骤里不含 token / 密码之类的敏感值', () => {
    for (const p of ALL_PLATFORMS) {
      const text = trustSteps(p).join('\n').toLowerCase()
      expect(text, `${p} 步骤不应出现 token`).not.toContain('token')
      expect(text, `${p} 步骤不应出现 password`).not.toContain('password')
      expect(text, `${p} 步骤不应出现 passwd`).not.toContain('passwd')
    }
  })

  it('步骤都提到证书文件名', () => {
    for (const p of ALL_PLATFORMS) {
      expect(trustSteps(p).join('\n')).toContain(certFileName())
    }
  })
})

describe('certFileName', () => {
  it('与服务端 Content-Disposition 的文件名一致', () => {
    expect(certFileName()).toBe('linnaspro-server.crt')
  })
})
