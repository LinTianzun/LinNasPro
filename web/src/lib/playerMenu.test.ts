import { describe, expect, it } from 'vitest'
import { canOpenExternalTools, closeMenu, externalToolsDisabledHint, toggleMenu } from './playerMenu'

describe('外置工具入口可用性(E04)', () => {
  it('有文件且已真正开始播放才可点', () => {
    expect(canOpenExternalTools({ vpath: '/lib1/a.mkv', playing: true })).toBe(true)
  })

  it('没有 vpath 一律不可点(票据没有绑定目标)', () => {
    expect(canOpenExternalTools({ vpath: '', playing: true })).toBe(false)
    expect(canOpenExternalTools({})).toBe(false)
  })

  it('有文件但还没开始播放不可点', () => {
    expect(canOpenExternalTools({ vpath: '/lib1/a.mkv', playing: false })).toBe(false)
  })

  it('说明文案按原因分流,可点时为空串', () => {
    expect(externalToolsDisabledHint({ vpath: '/lib1/a.mkv', playing: true })).toBe('')
    expect(externalToolsDisabledHint({})).toContain('播放一个视频')
    expect(externalToolsDisabledHint({ vpath: '/lib1/a.mkv', playing: false })).toContain('还没开始播放')
  })
})

describe('toggleMenu', () => {
  it('同一入口再次点击关闭', () => {
    expect(toggleMenu('rate', 'rate')).toBeNull()
    expect(toggleMenu(null, 'rate')).toBe('rate')
  })

  it('打开新入口时自动关掉旧入口(互斥)', () => {
    expect(toggleMenu('ep', 'sub')).toBe('sub')
    expect(toggleMenu('more', 'rate')).toBe('rate')
    expect(toggleMenu('help', 'more')).toBe('more')
  })

  it('关闭入口恒为 null', () => {
    expect(closeMenu()).toBeNull()
  })

  it('画质/滤镜子菜单同样互斥', () => {
    expect(toggleMenu('more', 'quality')).toBe('quality')
    expect(toggleMenu('quality', 'filter')).toBe('filter')
    expect(toggleMenu('filter', 'more')).toBe('more')
    expect(toggleMenu('quality', 'quality')).toBeNull()
  })

  it('外置工具子菜单与画质/滤镜/更多互斥(同一时刻只有一个浮层)', () => {
    expect(toggleMenu('more', 'exttools')).toBe('exttools')
    expect(toggleMenu('exttools', 'quality')).toBe('quality')
    expect(toggleMenu('quality', 'exttools')).toBe('exttools')
    expect(toggleMenu('exttools', 'exttools')).toBeNull()
    expect(toggleMenu('exttools', 'help')).toBe('help')
  })
})
