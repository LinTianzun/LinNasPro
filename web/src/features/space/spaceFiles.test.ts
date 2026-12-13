import { describe, expect, it } from 'vitest'
import type { SpaceAttachment, SpaceMessage } from '@/api/modules/space'
import {
  collectSpaceFiles,
  fileKindOf,
  formatFileSize,
  groupSpaceFiles,
  thumbUrlOf,
} from './spaceFiles'

function att(id: string, name: string, mime: string, size = 1024, extra: Partial<SpaceAttachment> = {}): SpaceAttachment {
  return { id, name, mime, size, created: 0, url: `/api/space/attachment?id=${id}`, ...extra }
}

function msg(seq: number, attachments: SpaceAttachment[], over: Partial<SpaceMessage> = {}): SpaceMessage {
  return {
    seq,
    kind: 'file',
    text: '',
    sender: '小林',
    created: 1000 + seq,
    deviceName: 'Pixel 7',
    attachments,
    ...over,
  }
}

describe('fileKindOf', () => {
  it('按 MIME 判定图片/视频/文档', () => {
    expect(fileKindOf(att('1', 'a.png', 'image/png'))).toBe('image')
    expect(fileKindOf(att('2', 'a.mp4', 'video/mp4'))).toBe('video')
    expect(fileKindOf(att('3', 'a.pdf', 'application/pdf'))).toBe('doc')
    expect(fileKindOf(att('4', 'a.txt', 'text/plain'))).toBe('doc')
    expect(fileKindOf(att('5', 'a.docx', 'application/vnd.openxmlformats-officedocument.wordprocessingml.document'))).toBe('doc')
  })

  it('MIME 缺失或通用二进制时按扩展名兜底', () => {
    expect(fileKindOf(att('6', 'pic.jpg', ''))).toBe('image')
    expect(fileKindOf(att('7', 'clip.mkv', 'application/octet-stream'))).toBe('video')
    expect(fileKindOf(att('8', 'doc.md', 'application/octet-stream'))).toBe('doc')
  })

  it('音频/压缩包/无扩展名归入其他', () => {
    expect(fileKindOf(att('9', 'a.mp3', 'audio/mpeg'))).toBe('other')
    expect(fileKindOf(att('10', 'a.zip', 'application/zip'))).toBe('other')
    expect(fileKindOf(att('11', 'README', ''))).toBe('other')
  })
})

describe('formatFileSize', () => {
  it('1024 进位并省略多余小数', () => {
    expect(formatFileSize(0)).toBe('0 B')
    expect(formatFileSize(-5)).toBe('0 B')
    expect(formatFileSize(512)).toBe('512 B')
    expect(formatFileSize(2048)).toBe('2.0 KB')
    expect(formatFileSize(100 * 1024 * 1024)).toBe('100 MB')
    expect(formatFileSize(1536 * 1024 * 1024)).toBe('1.5 GB')
  })
})

describe('collectSpaceFiles / groupSpaceFiles', () => {
  const messages: SpaceMessage[] = [
    msg(1, [att('i1', 'a.png', 'image/png'), att('d1', 'a.pdf', 'application/pdf')], { created: 100 }),
    msg(2, [att('v1', 'a.mp4', 'video/mp4'), att('o1', 'a.zip', 'application/zip')], { created: 200 }),
    msg(3, [att('i1', 'a.png', 'image/png')], { created: 300 }), // 重复 id 应被去重
  ]

  it('拍平并去重', () => {
    const files = collectSpaceFiles(messages)
    expect(files.map((f) => f.attachment.id)).toEqual(['i1', 'd1', 'v1', 'o1'])
    expect(files[0].sender).toBe('小林')
    expect(files[0].deviceName).toBe('Pixel 7')
    expect(files[0].seq).toBe(1)
  })

  it('按 图片/视频/文档/其他 顺序分组,组内时间倒序,丢弃空组', () => {
    const groups = groupSpaceFiles(messages)
    expect(groups.map((g) => g.kind)).toEqual(['image', 'video', 'doc', 'other'])
    expect(groups.map((g) => g.label)).toEqual(['图片', '视频', '文档', '其他'])
    const image = groups.find((g) => g.kind === 'image')!
    expect(image.items[0].attachment.id).toBe('i1')
  })

  it('没有附件时返回空数组', () => {
    expect(groupSpaceFiles([msg(1, [])])).toEqual([])
  })
})

describe('thumbUrlOf', () => {
  it('优先用服务端签名 thumbUrl', () => {
    const a = att('x', 'v.mp4', 'video/mp4', 100, { thumbUrl: '/api/space/attachment/thumb?id=x&exp=1&sig=abc&w=320' })
    expect(thumbUrlOf(a)).toBe('/api/space/attachment/thumb?id=x&exp=1&sig=abc&w=320')
  })

  it('缺 thumbUrl 时按 id 回落', () => {
    const u = thumbUrlOf(att('x', 'v.mp4', 'video/mp4'))
    expect(u).toContain('/api/space/attachment/thumb')
    expect(u).toContain('id=x')
    expect(u).toContain('w=320')
  })
})
