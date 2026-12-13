import { describe, expect, it } from 'vitest'
import {
  dirMapOf,
  findRootByKey,
  isRootSelected,
  moveRootCursor,
  rootKey,
} from './vaultRootSelect'
import type { VaultRootStat } from '@/api/modules/vault'

function stat(patch: Partial<VaultRootStat>): VaultRootStat {
  return {
    id: '',
    libId: '',
    name: '保险箱',
    libName: '保险箱',
    usedBytes: 0,
    totalBytes: 0,
    freeBytes: 0,
    files: 0,
    available: true,
    ...patch,
  }
}

const primary = stat({ id: '', name: '默认保险箱' })
const lib1 = stat({ id: 'lib1', name: '家庭影音', usedBytes: 2 * 1024 ** 3, totalBytes: 10 * 1024 ** 3, files: 3 })
const roots = [primary, lib1]

describe('rootKey(根 id 归一)', () => {
  it('主根空 id 归一成 primary', () => {
    expect(rootKey(primary)).toBe('primary')
    expect(rootKey(lib1)).toBe('lib1')
  })
})

describe('isRootSelected(根卡选中态)', () => {
  it('按 id 命中:即使对象引用不同也算选中', () => {
    expect(isRootSelected(stat({ id: 'lib1' }), lib1)).toBe(true)
  })
  it('主根用 primary 比对', () => {
    expect(isRootSelected(stat({ id: '' }), primary)).toBe(true)
    expect(isRootSelected(stat({ id: 'lib1' }), primary)).toBe(false)
  })
  it('未选中时任何卡都不算选中', () => {
    expect(isRootSelected(null, primary)).toBe(false)
    expect(isRootSelected(undefined, lib1)).toBe(false)
  })
})

describe('findRootByKey(按 id 取根详情)', () => {
  it('primary / lib id 都能取到', () => {
    expect(findRootByKey(roots, 'primary')).toBe(primary)
    expect(findRootByKey(roots, 'lib1')).toBe(lib1)
  })
  it('找不到返回 null', () => {
    expect(findRootByKey(roots, 'nope')).toBeNull()
  })
})

describe('dirMapOf(设置接口的库目录映射)', () => {
  it('主根空 id 归一为 primary,其余按 id', () => {
    expect(dirMapOf([
      { id: '', dir: 'D:/vault' },
      { id: 'lib1', dir: 'E:/media/.linNasVault' },
    ])).toEqual({ primary: 'D:/vault', lib1: 'E:/media/.linNasVault' })
  })
  it('缺省 / null 返回空映射(目录列留空,不影响总览)', () => {
    expect(dirMapOf(null)).toEqual({})
    expect(dirMapOf(undefined)).toEqual({})
  })
})

describe('moveRootCursor(方向键在根卡间移动)', () => {
  it('未选中(-1)向下从第一张开始,向上停在第一张', () => {
    expect(moveRootCursor(-1, 1, 2)).toBe(0)
    expect(moveRootCursor(-1, -1, 2)).toBe(0)
  })
  it('正常上下移动并夹在边界', () => {
    expect(moveRootCursor(0, 1, 2)).toBe(1)
    expect(moveRootCursor(1, 1, 2)).toBe(1)
    expect(moveRootCursor(1, -1, 2)).toBe(0)
  })
  it('空列表返回 -1', () => {
    expect(moveRootCursor(-1, 1, 0)).toBe(-1)
  })
})
