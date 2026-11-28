import { afterEach, describe, expect, it } from 'vitest'
import { setAuthBridge } from '../client'
import { rawDownloadUrl } from './files'

afterEach(() => {
  setAuthBridge({ getToken: () => null, onUnauthorized: () => {} })
})

describe('rawDownloadUrl', () => {
  it('appends token after an existing query string', () => {
    setAuthBridge({ getToken: () => 'secret-token', onUnauthorized: () => {} })
    const url = rawDownloadUrl('/lib1/视频/a.mp4')
    expect(url).toContain('/api/raw?')
    expect(url).toContain('vpath=%2Flib1%2F%E8%A7%86%E9%A2%91%2Fa.mp4')
    expect(url).toContain('dl=1')
    expect(url).toContain('&token=secret-token')
    expect(url).not.toContain('?token=')
  })

  it('works without a token', () => {
    const url = rawDownloadUrl('/lib1/a.txt')
    expect(url).toBe('/api/raw?vpath=%2Flib1%2Fa.txt&dl=1')
  })
})
