import { describe, expect, it } from 'vitest'
import { Sha256, sha256Hex } from './sha256'

const enc = (s: string) => new TextEncoder().encode(s)

describe('Sha256 增量摘要', () => {
  it('匹配标准测试向量', () => {
    expect(sha256Hex(new Uint8Array(0))).toBe('e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855')
    expect(sha256Hex(enc('abc'))).toBe('ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad')
    expect(sha256Hex(enc('abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq'))).toBe(
      '248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1',
    )
  })

  it('分片更新与一次性计算一致（跨 64 字节边界/尾部 56+）', () => {
    const data = enc('LinNasPro update payload — 0123456789 '.repeat(137))
    const oneShot = sha256Hex(data)
    for (const split of [1, 7, 55, 56, 63, 64, 65, 127, 1024]) {
      const h = new Sha256()
      for (let i = 0; i < data.length; i += split) h.update(data.subarray(i, Math.min(data.length, i + split)))
      expect(h.digestHex(), `split=${split}`).toBe(oneShot)
    }
  })

  it('百万个 a 的向量正确', () => {
    const chunk = new Uint8Array(1000).fill(97)
    const h = new Sha256()
    for (let i = 0; i < 1000; i++) h.update(chunk)
    expect(h.digestHex()).toBe('cdc76e5c9914fb9281a1c7e284d73e67f1809a48a497200e046d39ccc7112cd0')
  })
})