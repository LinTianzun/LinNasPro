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
  it('分组与条目不重复,且覆盖 4 个分组 / 18 项', () => {
    expect(KEYS).toHaveLength(18)
    expect(new Set(KEYS).size).toBe(18)
    expect(SETTINGS_NAV.map((g) => g.title)).toEqual(['通用', '存储', '访问', '系统'])
  })

  it('管理员看到全部 18 项,普通用户看不到「用户与权限」「画质增强」与「外置工具」', () => {
    expect(visibleSettingsNav(true).flatMap((g) => g.items)).toHaveLength(18)
    const viewer = visibleSettingsNav(false).flatMap((g) => g.items)
    expect(viewer).toHaveLength(15)
    expect(viewer.some((it) => it.key === 'users')).toBe(false)
    expect(viewer.some((it) => it.key === 'quality')).toBe(false)
    expect(viewer.some((it) => it.key === 'tools')).toBe(false)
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
    expect(searchSettingsNav('   ', true)).toHaveLength(18)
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

  it('外置工具仅管理员可见,可按外置工具/播放器/预设关键词搜到', () => {
    expect(findSettingsNavItem('tools', true)?.adminOnly).toBe(true)
    expect(findSettingsNavItem('tools', false)).toBeNull()
    expect(searchSettingsNav('外置工具', true).map((it) => it.key)).toEqual(['tools'])
    expect(searchSettingsNav('外部播放器', true).map((it) => it.key)).toEqual(['tools'])
    expect(searchSettingsNav('预设', true).map((it) => it.key)).toEqual(['tools'])
    expect(searchSettingsNav('外置工具', false)).toHaveLength(0)
    expect(settingsNavGroupOf('tools', true)).toBe('存储')
  })

  it('反馈与建议对所有角色可见,且可按反馈/issue/GitHub 关键词搜到', () => {
    expect(findSettingsNavItem('feedback', true)?.adminOnly).toBeFalsy()
    expect(findSettingsNavItem('feedback', false)?.label).toBe('反馈与建议')
    expect(searchSettingsNav('反馈', false).map((it) => it.key)).toEqual(['feedback'])
    expect(searchSettingsNav('issue', false).map((it) => it.key)).toEqual(['feedback'])
    // GitHub 同时命中「反馈与建议」与「系统信息（检查更新）」。
    expect(searchSettingsNav('GitHub', true).map((it) => it.key)).toEqual(['system', 'feedback'])
    expect(searchSettingsNav('检查更新', false).map((it) => it.key)).toEqual(['system'])
    expect(settingsNavGroupOf('feedback', false)).toBe('系统')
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
