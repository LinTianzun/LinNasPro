import { describe, expect, it } from 'vitest'
import { vaultCrumbPath, vaultRelFromCrumb } from './vaultPath'

describe('vaultCrumbPath', () => {
  it('根目录返回 /v', () => {
    expect(vaultCrumbPath('')).toBe('/v')
    expect(vaultCrumbPath('/')).toBe('/v')
  })

  it('一级文件夹必须带斜杠,否则会拼成 /va 导致面包屑丢层级', () => {
    expect(vaultCrumbPath('a')).toBe('/v/a')
  })

  it('多级与首尾斜杠归一', () => {
    expect(vaultCrumbPath('a/b')).toBe('/v/a/b')
    expect(vaultCrumbPath('/a/b/')).toBe('/v/a/b')
  })
})

describe('vaultRelFromCrumb', () => {
  it('根面包屑返回空串', () => {
    expect(vaultRelFromCrumb('/v')).toBe('')
    expect(vaultRelFromCrumb('/v/')).toBe('')
  })

  it('逐级路径还原为相对路径', () => {
    expect(vaultRelFromCrumb('/v/a')).toBe('a')
    expect(vaultRelFromCrumb('/v/a/b')).toBe('a/b')
  })

  it('不误伤以 v 开头的路径段', () => {
    expect(vaultRelFromCrumb('/v/video')).toBe('video')
  })
})
