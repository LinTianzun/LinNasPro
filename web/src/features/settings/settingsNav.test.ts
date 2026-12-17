import { describe, expect, it } from 'vitest'
import {
  SETTINGS_NAV,
  findSettingsNavItem,
  searchSettingsNav,
  settingsNavGroupOf,
  visibleSettingsNav,
} from './settingsNav'

const KEYS = SETTINGS_NAV.flatMap((g) => g.items.map((it) => it.key))

describe('settingsNav', () => {
  it('分组与条目不重复,且覆盖 4 个分组 / 16 项', () => {
    expect(KEYS).toHaveLength(16)
    expect(new Set(KEYS).size).toBe(16)
    expect(SETTINGS_NAV.map((g) => g.title)).toEqual(['通用', '存储', '访问', '系统'])
  })

  it('管理员看到全部 16 项,普通用户看不到「用户与权限」与「画质增强」', () => {
    expect(visibleSettingsNav(true).flatMap((g) => g.items)).toHaveLength(16)
    const viewer = visibleSettingsNav(false).flatMap((g) => g.items)
    expect(viewer).toHaveLength(14)
    expect(viewer.some((it) => it.key === 'users')).toBe(false)
    expect(viewer.some((it) => it.key === 'quality')).toBe(false)
  })

  it('每项都有标签、说明与图标(左侧导航 1:1 渲染的必备字段)', () => {
    for (const it of SETTINGS_NAV.flatMap((g) => g.items)) {
      expect(it.label.length).toBeGreaterThan(0)
      expect(it.desc.length).toBeGreaterThan(0)
      expect(it.icon.length).toBeGreaterThan(0)
    }
  })

  it('搜索按口语关键词命中(转码 / 开机 / 密码)', () => {
    expect(searchSettingsNav('转码', true).map((it) => it.key)).toEqual(['transcode'])
    expect(searchSettingsNav('开机', true).map((it) => it.key)).toEqual(['wol'])
    const pwd = searchSettingsNav('密码', true).map((it) => it.key)
    expect(pwd).toContain('security')
  })

  it('搜索大小写不敏感、可匹配标签与说明,空 query 返回全部', () => {
    expect(searchSettingsNav('WOL', true).map((it) => it.key)).toEqual(['wol'])
    expect(searchSettingsNav('指纹', true).map((it) => it.key)).toEqual(['tls'])
    expect(searchSettingsNav('外观', true).map((it) => it.key)).toEqual(['appearance'])
    expect(searchSettingsNav('   ', true)).toHaveLength(16)
    expect(searchSettingsNav('不存在的词', true)).toHaveLength(0)
  })

  it('非管理员搜索也搜不到「用户」分组', () => {
    expect(searchSettingsNav('用户', false)).toHaveLength(0)
    expect(searchSettingsNav('用户', true).map((it) => it.key)).toEqual(['users'])
  })

  it('画质增强仅管理员可见,可按画质关键词搜到', () => {
    expect(findSettingsNavItem('quality', true)?.adminOnly).toBe(true)
    expect(findSettingsNavItem('quality', false)).toBeNull()
    expect(searchSettingsNav('画质', true).map((it) => it.key)).toEqual(['quality'])
    expect(searchSettingsNav('画质', false)).toHaveLength(0)
    expect(settingsNavGroupOf('quality', true)).toBe('存储')
  })

  it('findSettingsNavItem 能按 key 取到条目,非管理员取管理项为 null', () => {
    expect(findSettingsNavItem('trash', true)?.label).toBe('回收站与清理')
    expect(findSettingsNavItem('users', true)?.adminOnly).toBe(true)
    expect(findSettingsNavItem('users', false)).toBeNull()
    expect(findSettingsNavItem('nope', true)).toBeNull()
  })

  it('settingsNavGroupOf 能反查条目所属分组', () => {
    expect(settingsNavGroupOf('transcode', true)).toBe('存储')
    expect(settingsNavGroupOf('wol', true)).toBe('访问')
    expect(settingsNavGroupOf('users', false)).toBe('')
  })
})
