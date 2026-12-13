import { describe, expect, it } from 'vitest'
import {
  dirMapOf,
  findRootByKey,
  isRootSelected,
  moveRootCursor,
  rootCapacityText,
  rootKey,
  rootPctText,
  rootUsedPct,
  rootWritableText,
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

describe('rootCapacityText(容量文案统一为「保险箱已占用」)', () => {
  const fmt = (n: number) => `${n}B`
  it('有总容量时给出「保险箱已占用 X / 共 Y」,措辞统一', () => {
    const text = rootCapacityText(stat({ usedBytes: 2048, totalBytes: 10240 }), fmt)
    expect(text).toBe('保险箱已占用 2048B / 共 10240B')
  })
  it('容量未知 / 为 0 时只给「保险箱已占用 X」', () => {
    expect(rootCapacityText(stat({ usedBytes: 512, totalBytes: 0 }), fmt)).toBe('保险箱已占用 512B')
  })
  it('不可用给「暂不可用」,空输入给「—」', () => {
    expect(rootCapacityText(stat({ available: false, usedBytes: 1, totalBytes: 2 }), fmt)).toBe('暂不可用')
    expect(rootCapacityText(null, fmt)).toBe('—')
  })
})

describe('rootUsedPct / rootPctText(占用条与比例)', () => {
  it('按 used/total 取整并封顶 100', () => {
    expect(rootUsedPct(stat({ usedBytes: 5, totalBytes: 10 }))).toBe(50)
    expect(rootUsedPct(stat({ usedBytes: 99, totalBytes: 10 }))).toBe(100)
  })
  it('0 容量 / 空输入的比例为 0,展示文案给「—」', () => {
    expect(rootUsedPct(stat({ usedBytes: 5, totalBytes: 0 }))).toBe(0)
    expect(rootUsedPct(null)).toBe(0)
    expect(rootPctText(0, 0)).toBe('—')
    expect(rootPctText(50, 100)).toBe('50%')
  })
})

describe('rootWritableText(可写 / 只读)', () => {
  it('接口给了 writable 就照它', () => {
    expect(rootWritableText(true, true)).toBe('可写')
    expect(rootWritableText(false, true)).toBe('只读')
  })
  it('未下发 writable 时按可用性兜底:可用视为可写,不可用未知', () => {
    expect(rootWritableText(undefined, true)).toBe('可写')
    expect(rootWritableText(undefined, false)).toBe('—')
  })
})
