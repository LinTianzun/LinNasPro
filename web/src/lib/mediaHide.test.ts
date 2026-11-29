// mediaHide.ts 纯逻辑单测:前缀隐藏、大小写不敏感、相似前缀不误伤。
import { describe, expect, it } from 'vitest'
import { isPathMediaHidden, mediaHiddenPrefixes, normalizeRel } from './mediaHide'
import type { Library } from '@/api/modules/system'

const libs: Library[] = [
  { id: 'lib1', name: 'L1', path: '/l1', enabled: true, mediaHide: ['photos/private', '/videos\\x/'] },
  { id: 'lib2', name: 'L2', path: '/l2', enabled: true, mediaHide: ['music'] },
]

describe('normalizeRel', () => {
  it('反斜杠转正斜杠并去首尾斜杠', () => {
    expect(normalizeRel('\\videos\\x\\')).toBe('videos/x')
    expect(normalizeRel('  /photos/private/ ')).toBe('photos/private')
  })
})

describe('mediaHiddenPrefixes', () => {
  it('展开为 /libId/rel 完整虚拟前缀', () => {
    expect(new Set(mediaHiddenPrefixes(libs))).toEqual(
      new Set(['/lib1/photos/private', '/lib1/videos/x', '/lib2/music']),
    )
  })
})

describe('isPathMediaHidden', () => {
  const cases: [string, boolean][] = [
    ['/lib1/photos/private', true],
    ['/lib1/photos/private/a.jpg', true],
    ['/lib1/Photos/PRIVATE/sub/b.png', true], // 大小写不敏感
    ['/lib1/photos/private2/a.jpg', false], // 相似前缀不应命中
    ['/lib1/photos/a.jpg', false],
    ['/lib1/videos/x/y.mp4', true],
    ['/lib2/music/song.mp3', true],
    ['/lib2/music2/song.mp3', false],
    ['/lib3/anything.jpg', false],
  ]
  for (const [vpath, want] of cases) {
    it(`${vpath} → ${want}`, () => {
      expect(isPathMediaHidden(vpath, libs)).toBe(want)
    })
  }
})
