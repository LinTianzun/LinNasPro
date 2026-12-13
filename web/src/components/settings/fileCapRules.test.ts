import { describe, expect, it } from 'vitest'
import {
  DEFAULT_MAX_FILE_MB,
  MAX_FILE_MB_LIMIT,
  maxFileMBFromServer,
  normalizeMaxFileMB,
} from './fileCapRules'

describe('fileCapRules 常量', () => {
  it('默认值与服务端一致:新装 10 GB,上限 100 TB', () => {
    expect(DEFAULT_MAX_FILE_MB).toBe(10240)
    expect(MAX_FILE_MB_LIMIT).toBe(104857600)
  })
})

describe('normalizeMaxFileMB', () => {
  it('0 表示不限制,原样保留', () => {
    expect(normalizeMaxFileMB(0)).toBe(0)
  })
  it('正常值原样保留', () => {
    expect(normalizeMaxFileMB(1024)).toBe(1024)
    expect(normalizeMaxFileMB(10240)).toBe(10240)
  })
  it('负数按 0 处理(不限制)', () => {
    expect(normalizeMaxFileMB(-1)).toBe(0)
    expect(normalizeMaxFileMB(-99999)).toBe(0)
  })
  it('超过上限夹到上限', () => {
    expect(normalizeMaxFileMB(MAX_FILE_MB_LIMIT)).toBe(MAX_FILE_MB_LIMIT)
    expect(normalizeMaxFileMB(MAX_FILE_MB_LIMIT + 1)).toBe(MAX_FILE_MB_LIMIT)
    expect(normalizeMaxFileMB(Number.MAX_SAFE_INTEGER)).toBe(MAX_FILE_MB_LIMIT)
  })
  it('数字字符串转成数字', () => {
    expect(normalizeMaxFileMB('2048')).toBe(2048)
    expect(normalizeMaxFileMB(' 512 ')).toBe(512)
    expect(normalizeMaxFileMB('0')).toBe(0)
  })
  it('空值 / 非数字按 0 处理', () => {
    expect(normalizeMaxFileMB('')).toBe(0)
    expect(normalizeMaxFileMB(null)).toBe(0)
    expect(normalizeMaxFileMB(undefined)).toBe(0)
    expect(normalizeMaxFileMB('abc')).toBe(0)
    expect(normalizeMaxFileMB(Number.NaN)).toBe(0)
  })
})

describe('maxFileMBFromServer', () => {
  it('服务端没给值时按新装默认值展示', () => {
    expect(maxFileMBFromServer(undefined)).toBe(DEFAULT_MAX_FILE_MB)
    expect(maxFileMBFromServer(null)).toBe(DEFAULT_MAX_FILE_MB)
  })
  it('服务端给了值就按该值展示(升级过的老配置是 0 = 不限制)', () => {
    expect(maxFileMBFromServer(0)).toBe(0)
    expect(maxFileMBFromServer(512)).toBe(512)
  })
})
