import { afterEach, describe, expect, it } from 'vitest'
import { setAuthBridge } from '../client'
import { rawDownloadUrl } from './files'

afterEach(() => {
  setAuthBridge({ getToken: () => null, onUnauthorized: () => {} })
})

describe('rawDownloadUrl', () => {
  it('keeps the query string intact and never embeds the token', () => {
    setAuthBridge({ getToken: () => 'secret-token', onUnauthorized: () => {} })
    const url = rawDownloadUrl('/lib1/视频/a.mp4')
    expect(url).toContain('/api/raw?')
    expect(url).toContain('vpath=%2Flib1%2F%E8%A7%86%E9%A2%91%2Fa.mp4')
    expect(url).toContain('dl=1')
    // T-05:直链鉴权走登录下发的 HttpOnly Cookie,令牌绝不进 URL
    // (否则会留在浏览器历史、referrer 和代理日志里)。
    expect(url).not.toContain('token')
  })

  it('works without a token', () => {
    const url = rawDownloadUrl('/lib1/a.txt')
    expect(url).toBe('/api/raw?vpath=%2Flib1%2Fa.txt&dl=1')
  })
})
