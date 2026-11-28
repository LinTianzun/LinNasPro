// @vitest-environment jsdom
import { describe, expect, it } from 'vitest'
import { browserOf, deviceName, isAppUa, osOf } from './deviceName'

const CHROME_WIN = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36'
const EDGE_WIN = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36 Edg/120.0'
const SAFARI_MAC = 'Mozilla/5.0 (Macintosh; Intel Mac OS X 13_0) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Safari/605.1.15'
const FIREFOX_LINUX = 'Mozilla/5.0 (X11; Linux x86_64; rv:120.0) Gecko/20100101 Firefox/120.0'
const CHROME_ANDROID = 'Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36'
const SAFARI_IOS = 'Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1'
const APP_UA = 'LinNasPro-Android/1.8.16 (Pixel 8; Android 14)'

describe('browserOf', () => {
  it('识别主流浏览器', () => {
    expect(browserOf(CHROME_WIN)).toBe('Chrome')
    expect(browserOf(EDGE_WIN)).toBe('Edge')
    expect(browserOf(SAFARI_MAC)).toBe('Safari')
    expect(browserOf(FIREFOX_LINUX)).toBe('Firefox')
  })
  it('未知 UA 回退「浏览器」', () => {
    expect(browserOf('curl/8.0')).toBe('浏览器')
  })
})

describe('osOf', () => {
  it('识别系统', () => {
    expect(osOf(CHROME_WIN)).toBe('Windows 10/11')
    expect(osOf(SAFARI_MAC)).toBe('macOS')
    expect(osOf(FIREFOX_LINUX)).toBe('Linux')
    expect(osOf(CHROME_ANDROID)).toBe('Android')
    expect(osOf(SAFARI_IOS)).toBe('iOS')
  })
})

describe('isAppUa', () => {
  it('识别 App UA', () => {
    expect(isAppUa(APP_UA)).toBe(true)
    expect(isAppUa('  linnaspro-android/2.0 (X; Android 13)')).toBe(true)
    expect(isAppUa(CHROME_WIN)).toBe(false)
  })
})

describe('deviceName', () => {
  it('上报名优先', () => {
    expect(deviceName('我的手机', CHROME_WIN)).toBe('我的手机')
    expect(deviceName('  我的手机  ', APP_UA)).toBe('我的手机')
  })
  it('空名回退 App 识别', () => {
    expect(deviceName('', APP_UA)).toBe('LinNasPro Android App')
    expect(deviceName(undefined, APP_UA)).toBe('LinNasPro Android App')
  })
  it('浏览器 · 系统', () => {
    expect(deviceName('', CHROME_WIN)).toBe('Chrome · Windows 10/11')
    expect(deviceName(undefined, CHROME_ANDROID)).toBe('Chrome · Android')
    expect(deviceName('', SAFARI_IOS)).toBe('Safari · iOS')
  })
  it('完全无法识别回退「未知设备」', () => {
    expect(deviceName('', '')).toBe('未知设备')
  })
})
