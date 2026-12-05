// UI 偏好:主题(10 套 + 跟随系统)。主题语义与 Android ThemeStore 对齐。
import { defineStore } from 'pinia'

export type ThemeChoice = 'system' | 'blue' | 'green' | 'amber' | 'rose' | 'teal' | 'celadon' | 'cloud' | 'sand' | 'lilac' | 'blush'
export type ThemeId = Exclude<ThemeChoice, 'system'>

export interface ThemeMeta {
  id: ThemeChoice
  label: string
  /** 主题底色(ink),用于色点预览 */
  swatch: string
  /** 主题主色(primary),用于 mini 预览条的强调色 */
  accent: string
  /** 主题表面色(surface),用于 mini 预览块背景 */
  surface: string
  dark: boolean
}

export const THEME_META: ThemeMeta[] = [
  { id: 'blue', label: '墨蓝', swatch: '#0B0D11', accent: '#6EA8FE', surface: '#14181F', dark: true },
  { id: 'green', label: '墨绿', swatch: '#06100C', accent: '#59D3A6', surface: '#0E1A15', dark: true },
  { id: 'amber', label: '琥珀', swatch: '#100D08', accent: '#E7B368', surface: '#1A150E', dark: true },
  { id: 'rose', label: '玫紫', swatch: '#120B14', accent: '#C08BD9', surface: '#1B1220', dark: true },
  { id: 'teal', label: '深湖', swatch: '#07131A', accent: '#4FB8C9', surface: '#0E1D24', dark: true },
  { id: 'celadon', label: '青瓷', swatch: '#E8F1ED', accent: '#2E7D6B', surface: '#FFFFFF', dark: false },
  { id: 'cloud', label: '云白', swatch: '#F4F6FA', accent: '#285BC8', surface: '#FFFFFF', dark: false },
  { id: 'sand', label: '暖沙', swatch: '#FAF6F1', accent: '#A0521B', surface: '#FFFFFF', dark: false },
  { id: 'lilac', label: '丁香', swatch: '#F5F4FA', accent: '#6C5CE7', surface: '#FFFFFF', dark: false },
  { id: 'blush', label: '桃粉', swatch: '#FAF1F3', accent: '#C25E75', surface: '#FFFFFF', dark: false },
]

export type UiSize = 'compact' | 'normal' | 'large'

export const SIZE_META: { id: UiSize; label: string }[] = [
  { id: 'compact', label: '紧凑' },
  { id: 'normal', label: '标准' },
  { id: 'large', label: '大' },
]

const LS_KEY = 'linnas_theme'
const LS_SIZE = 'linnas_ui_size'
const LS_NAV = 'linnas_nav_collapsed'
const MEDIA_DARK = '(prefers-color-scheme: dark)'

function readSize(): UiSize {
  const v = localStorage.getItem(LS_SIZE)
  return v === 'compact' || v === 'large' ? v : 'normal'
}

function applySize(size: UiSize) {
  document.documentElement.dataset.uiSize = size
}

function readNavCollapsed(): boolean {
  return localStorage.getItem(LS_NAV) === '1'
}

function readChoice(): ThemeChoice {
  const v = localStorage.getItem(LS_KEY)
  if (v === 'system') return 'system'
  if (v !== null && THEME_META.some((t) => t.id === (v as ThemeId))) return v as ThemeId
  return 'system'
}

function systemTheme(): ThemeId {
  return window.matchMedia(MEDIA_DARK).matches ? 'blue' : 'cloud'
}

function applyTheme(id: ThemeId) {
  document.documentElement.dataset.theme = id
  // 同步浏览器地址栏 / 状态栏颜色(Android 端同款行为)
  const meta = document.querySelector('meta[name="theme-color"]')
  const ink = getComputedStyle(document.documentElement).getPropertyValue('--l-ink').trim()
  if (meta && ink) meta.setAttribute('content', ink)
}

export const useUiStore = defineStore('ui', {
  state: () => ({
    choice: readChoice() as ThemeChoice,
    /** 实际生效的主题(跟随系统时由系统决定) */
    resolved: 'blue' as ThemeId,
    /** 浏览器在线状态(离线时顶部显示提示条) */
    online: typeof navigator === 'undefined' ? true : navigator.onLine,
    /** 界面字号 / 控件尺寸档位 */
    size: readSize() as UiSize,
    /** 桌面侧栏是否折叠为图标栏(记忆到 localStorage) */
    navCollapsed: readNavCollapsed(),
  }),
  getters: {
    resolvedMeta: (s) => THEME_META.find((t) => t.id === s.resolved),
  },
  actions: {
    setOnline(v: boolean) {
      this.online = v
    },
    init() {
      const mq = window.matchMedia(MEDIA_DARK)
      mq.addEventListener('change', () => {
        if (this.choice === 'system') this.resolveAndApply()
      })
      this.resolveAndApply()
      applySize(this.size)
    },
    setSize(size: UiSize) {
      this.size = size
      localStorage.setItem(LS_SIZE, size)
      applySize(size)
    },
    setNavCollapsed(v: boolean) {
      this.navCollapsed = v
      localStorage.setItem(LS_NAV, v ? '1' : '0')
    },
    toggleNav() {
      this.setNavCollapsed(!this.navCollapsed)
    },
    setChoice(c: ThemeChoice) {
      this.choice = c
      localStorage.setItem(LS_KEY, c)
      this.resolveAndApply()
    },
    resolveAndApply() {
      this.resolved = this.choice === 'system' ? systemTheme() : this.choice
      applyTheme(this.resolved)
    },
  },
})
