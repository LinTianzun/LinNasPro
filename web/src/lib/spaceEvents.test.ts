import { describe, expect, it } from 'vitest'
import { parseSseChunk } from './spaceEvents'

describe('parseSseChunk', () => {
  it('解析 message / delete / catchup 事件', () => {
    const buf =
      'retry: 3000\n\n' +
      'event: catchup\ndata: {"type":"catchup","seq":7}\n\n' +
      'event: message\ndata: {"type":"message","seq":8}\n\n' +
      'event: delete\ndata: {"type":"delete","seq":6}\n\n'
    const r = parseSseChunk(buf)
    expect(r.events).toEqual([
      { type: 'catchup', seq: 7 },
      { type: 'message', seq: 8 },
      { type: 'delete', seq: 6 },
    ])
    expect(r.rest).toBe('')
  })

  it('跨块缓冲:半截事件留到下一次', () => {
    const first = parseSseChunk('event: message\ndata: {"type":"message","se')
    expect(first.events).toEqual([])
    expect(first.rest).toBe('event: message\ndata: {"type":"message","se')
    const second = parseSseChunk(first.rest + 'q":9}\n\n')
    expect(second.events).toEqual([{ type: 'message', seq: 9 }])
    expect(second.rest).toBe('')
  })

  it('忽略心跳、注释与非法数据', () => {
    const r = parseSseChunk(': ping\n\nevent: bad\ndata: nope\n\ndata: {"type":"x","seq":1}\n\n')
    expect(r.events).toEqual([])
    expect(r.rest).toBe('')
  })

  it('兼容 CRLF 换行', () => {
    const r = parseSseChunk('event: message\r\ndata: {"type":"message","seq":3}\r\n\r\n')
    expect(r.events).toEqual([{ type: 'message', seq: 3 }])
  })
})
