import { describe, expect, it } from 'vitest'
import { closeMenu, toggleMenu } from './playerMenu'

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
})
