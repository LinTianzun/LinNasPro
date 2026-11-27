// UI 偏好:主题(6 套 + 跟随系统)。主题语义与 Android ThemeStore 对齐。
import { defineStore } from 'pinia'

export type ThemeChoice = 'system' | 'blue' | 'green' | 'amber' | 'celadon' | 'cloud' | 'sand'
export type ThemeId = Exclude<ThemeChoice, 'system'>

export const THEME_META: { id: ThemeChoice; label: string; swatch: string; dark: boolean }[] = [
  { id: 'blue', label: '墨蓝', swatch: '#0B0D11', dark: true },
  { id: 'green', label: '墨绿', swatch: '#06100C', dark: true },
  { id: 'amber', label: '琥珀', swatch: '#100D08', dark: true },
  { id: 'celadon', label: '青瓷', swatch: '#E8F1ED', dark: false },
  { id: 'cloud', label: '云白', swatch: '#F4F6FA', dark: false },
  { id: 'sand', label: '暖沙', swatch: '#FAF6F1', dark: false },
]

const LS_KEY = 'linnas_theme'
const MEDIA_DARK = '(prefers-color-scheme: dark)'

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
  }),
  getters: {
    resolvedMeta: (s) => THEME_META.find((t) => t.id === s.resolved),
  },
  actions: {
    init() {
      const mq = window.matchMedia(MEDIA_DARK)
      mq.addEventListener('change', () => {
        if (this.choice === 'system') this.resolveAndApply()
      })
      this.resolveAndApply()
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
