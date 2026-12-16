import { readFileSync } from 'node:fs'
import { describe, expect, it } from 'vitest'
import { flatFallbackMessage } from './vaultErrorState'

describe('flatFallbackMessage(平铺清单错误文案三态)', () => {
  it('全部读到且无接口报错:空串,不误报', () => {
    expect(flatFallbackMessage(0, 0, '')).toBe('')
    expect(flatFallbackMessage(0, 12)).toBe('')
  })

  it('部分目录读到:内联提示(清单可能不完整),不算整块失败', () => {
    expect(flatFallbackMessage(3, 40)).toBe('有 3 个目录读取失败,清单可能不完整')
    // 不应出现「读取保险箱失败」这种整块文案
    expect(flatFallbackMessage(3, 40)).not.toContain('读取保险箱失败')
  })

  it('一条都没读到:整块错误文案', () => {
    expect(flatFallbackMessage(5, 0)).toBe('读取保险箱失败：5 个目录都读不到')
  })

  it('接口挂了但兜底读出部分文件:内联提示并带上兜底计数', () => {
    expect(flatFallbackMessage(2, 7, '网络超时')).toBe('服务端清单接口失败,兜底读出 7 个文件（2 个目录读取失败）')
    expect(flatFallbackMessage(0, 7, '网络超时')).toBe('服务端清单接口失败,兜底读出 7 个文件')
    // 依然不是整块文案
    expect(flatFallbackMessage(2, 7, '网络超时')).not.toContain('读取保险箱失败')
  })

  it('接口挂了且兜底也一条没读到:整块文案带回接口原因', () => {
    expect(flatFallbackMessage(0, 0, '网络超时')).toBe('读取保险箱失败：网络超时')
    expect(flatFallbackMessage(5, 0, '网络超时')).toBe('读取保险箱失败：网络超时')
  })
})

describe('VaultView 错误态结构护栏(N-19b,防回退成裸错误条)', () => {
  const src = readFileSync(new URL('./VaultView.vue', import.meta.url), 'utf8')

  it('模板里有「已有内容 → 内联错误条」支路', () => {
    expect(src).toContain('v-if="scopeError && scopeHasContent"')
    expect(src).toContain('class="vault__inline-error"')
    expect(src).toContain('vault-inline-error-retry')
  })

  it('模板里有「一条没读到 → LnErrorState 整块错误态」支路', () => {
    expect(src).toContain('v-else-if="scopeError && !scopeHasContent"')
    expect(src).toContain('<LnErrorState')
    expect(src).toContain('@retry="retryScope"')
  })

  it('旧的一行错误条(.vault__error)不得复活', () => {
    expect(src).not.toContain('vault__error')
    expect(src).not.toContain('<div v-if="error"')
  })

  it('错误文案走 vaultErrorState 纯函数,不回抄内联模板字符串', () => {
    expect(src).toContain("from './vaultErrorState'")
    expect(src).not.toContain('个目录读取失败,清单可能不完整')
  })
})
